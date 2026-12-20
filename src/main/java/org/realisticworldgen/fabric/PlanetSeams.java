package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.planet.CubeAtlas;
import org.realisticworldgen.planet.PlanetConfig;
import java.util.EnumSet;
import java.util.Map;
import java.util.WeakHashMap;

/** Everything the engine needs to treat a WRAPPED or CUBE planet's seams as places rather than walls: carrying
 *  entities across, keeping structures from being cut in half by one, folding portal destinations onto the
 *  planet, and loading the far side of a seam before a player reaches it. The coordinate mathematics lives in
 *  pure classes — PlanetWrapping.wrap for the plane, CubeAtlas for the cube — so it is unit tested; this class
 *  only applies it to Minecraft objects. A BOUNDED planet has no seams and nothing here touches it.
 *
 *  THE TRANSFER is a single engine teleport of the ROOT vehicle, which carries its passengers and tells a
 *  controlling player's client, so a mounted player crosses mounted. Facing and motion are expressed RELATIVE to
 *  the entity's own state, with ROTATE_DELTA turning its velocity by the same quarter turns as its yaw. That
 *  matters most for players: the client owns a player's velocity, and the server's copy is stale, so the old
 *  absolute teleport — which sent a velocity of zero — stopped every player dead at the wrap seam. A pure
 *  translation (every wrapped seam, and the cube's belt closing on itself) moves position relatively too, so
 *  a player's own movement during the round trip to the client is kept rather than rubber-banded. */
public final class PlanetSeams {
    private PlanetSeams() {}
    /** How far past its own tile an entity must be before it is carried, as on the wrapped plane. */
    public static final double MARGIN=8;
    /** Players within this many blocks of a seam have the ground past it held loaded. */
    private static final double PRELOAD=48;
    /** Blocks of clearance a structure's box must keep from a seam: vanilla adapts the terrain around jigsaw
     *  pieces for up to twelve blocks, and that skirt would otherwise be cut at the seam too. */
    private static final int STRUCTURE_CLEARANCE=16;
    /** The face each entity last stood on. Crossing near a cube corner is ambiguous from position alone —
     *  the notch between two tiles is claimed by both — and the face it came from is what decides it. Weak, so
     *  a removed entity does not keep an entry alive. */
    private static final Map<Entity,Integer> HOME=new WeakHashMap<>();

    public static void register() {
        ServerTickEvents.END_SERVER_TICK.register(server->{
            boolean preload=server.getTickCount()%20==0;
            for(ServerLevel level:server.getAllLevels()) {
                if(!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator)) continue;
                var config=generator.config;
                if(config.topology()==PlanetConfig.Topology.BOUNDED) continue;
                // Collected first and moved after: a teleport re-files the entity in the level's section storage,
                // which is the very collection being iterated.
                var moves=new java.util.ArrayList<Map.Entry<Entity,CubeAtlas.Place>>();
                for(Entity entity:level.getAllEntities()) {
                    if(entity.isPassenger()||entity.isRemoved()) continue;
                    var landing=destination(config,entity);
                    if(landing!=null) moves.add(Map.entry(entity,landing));
                    // A seamless cube loads the far side of a seam through its own chunk tickets (CubeSeams neighbours).
                    else if(preload&&config.topology()==PlanetConfig.Topology.WRAPPED&&entity instanceof net.minecraft.server.level.ServerPlayer) preloadAcross(level,config,entity);
                }
                for(var move:moves) carry(level,move.getKey(),move.getValue());
            }
        });
    }
    /** Where a root entity must be carried this tick, or null. Also records the face it stands on. */
    static CubeAtlas.Place destination(PlanetConfig config,Entity entity) {
        double x=entity.getX(),z=entity.getZ();int side=config.side();
        if(config.topology()==PlanetConfig.Topology.WRAPPED) {
            double wx=PlanetWrapping.wrap(x,side),wz=PlanetWrapping.wrap(z,side);
            return wx==x&&wz==z?null:new CubeAtlas.Place(0,wx,wz,0);
        }
        int face=CubeAtlas.faceAt(side,x,z);
        if(face>=0) {HOME.put(entity,face);return null;}
        var landing=CubeAtlas.transfer(side,x,z,HOME.getOrDefault(entity,-1),MARGIN);
        if(landing!=null) HOME.put(entity,landing.face());
        return landing;
    }
    /** Moves a root entity, its passengers and its riders' view of it to a landing, turning its frame. */
    public static void carry(ServerLevel level,Entity entity,CubeAtlas.Place landing) {
        var relatives=EnumSet.of(Relative.Y,Relative.Y_ROT,Relative.X_ROT,Relative.DELTA_X,Relative.DELTA_Y,Relative.DELTA_Z);
        Vec3 position;
        double lift=clearance(level,entity,landing);
        if(landing.turns()==0) {
            relatives.add(Relative.X);relatives.add(Relative.Z);
            position=new Vec3(landing.x()-entity.getX(),lift,landing.z()-entity.getZ());
        } else {
            relatives.add(Relative.ROTATE_DELTA);
            position=new Vec3(landing.x(),lift,landing.z());
        }
        entity.teleport(new TeleportTransition(level,position,Vec3.ZERO,90f*landing.turns(),0f,relatives,TeleportTransition.DO_NOTHING));
    }
    /** Upward nudge that clears the landing of blocks. The landform either side of a seam is identical, but
     *  what stands on it is not — past a seam the trees and boulders are those of the unfolded copy — so an
     *  entity can arrive inside a trunk. Lifting it at most a few blocks is the whole remedy; an unloaded landing
     *  is left alone rather than guessed at. */
    private static double clearance(ServerLevel level,Entity entity,CubeAtlas.Place landing) {
        var box=entity.getBoundingBox().move(landing.x()-entity.getX(),0,landing.z()-entity.getZ());
        if(!level.hasChunkAt(BlockPos.containing(landing.x(),entity.getY(),landing.z()))) return 0;
        for(int dy=0;dy<=6;dy++) if(level.noCollision(entity,box.move(0,dy,0))) return dy;
        return 0;
    }
    /** Holds the ground just past the nearest seam loaded while a player approaches it, so the landing is
     *  generated before they arrive instead of after. Chunks either side of a seam are not neighbours in chunk
     *  space; this is what stands in for that on the server. */
    private static void preloadAcross(ServerLevel level,PlanetConfig config,Entity player) {
        int side=config.side();double x=player.getX(),z=player.getZ(),step=MARGIN+4;
        double[][] probes;
        if(config.topology()==PlanetConfig.Topology.WRAPPED) {
            double half=side*.5;
            probes=new double[][]{{half+step,z},{-half-step,z},{x,half+step},{x,-half-step}};
            for(double[] p:probes) {
                if(Math.abs(p[0]-x)+Math.abs(p[1]-z)>PRELOAD+step) continue;
                ticket(level,PlanetWrapping.wrap(p[0],side),PlanetWrapping.wrap(p[1],side));
            }
            return;
        }
        int face=CubeAtlas.faceAt(side,x,z);if(face<0) return;
        double ox=CubeAtlas.originX(side,face),oz=CubeAtlas.originZ(side,face);
        probes=new double[][]{{ox-step,z},{ox+side+step,z},{x,oz-step},{x,oz+side+step}};
        for(int s=0;s<4;s++) {
            if(CubeAtlas.edge(face,s).seamless()||Math.abs(probes[s][0]-x)+Math.abs(probes[s][1]-z)>PRELOAD+step) continue;
            var p=CubeAtlas.fold(side,probes[s][0],probes[s][1],face);
            ticket(level,p.x(),p.z());
        }
    }
    private static void ticket(ServerLevel level,double x,double z) {
        level.getChunkSource().addTicketWithRadius(TicketType.PORTAL,new ChunkPos(Math.floorDiv((int)Math.floor(x),16),Math.floorDiv((int)Math.floor(z),16)),2);
    }
    /** Drops any structure whose box reaches past a seam or stands outside the planet. The part past the seam
     *  would exist only in the unfolded copy of the ground, never where the seam leads, so a player crossing
     *  through it would watch half a village vanish. The structure is not moved or trimmed — both would invent
     *  a layout vanilla did not choose — only not placed, exactly as if its site had failed its biome check. */
    static void discardStructuresAcrossSeams(PlanetConfig config,ChunkAccess chunk) {
        if(config.topology()==PlanetConfig.Topology.BOUNDED) return;
        var kept=new java.util.HashMap<>(chunk.getAllStarts());
        for(var entry:chunk.getAllStarts().entrySet()) {
            var start=entry.getValue();
            if(start.getPieces().isEmpty()) continue;
            var box=start.getBoundingBox();int pad=STRUCTURE_CLEARANCE;
            if(!onPlanet(config,box.minX()-pad,box.minZ()-pad,box.maxX()+pad,box.maxZ()+pad))
                kept.remove(entry.getKey());
        }
        if(kept.size()!=chunk.getAllStarts().size()) chunk.setAllStarts(kept);
    }
    /** True if every block of the X/Z box lies on the planet itself, clear of every seam. */
    public static boolean onPlanet(PlanetConfig config,int minX,int minZ,int maxX,int maxZ) {
        int half=config.side()/2;
        return switch(config.topology()) {
            case BOUNDED->true;
            case WRAPPED->minX>=-half&&minZ>=-half&&maxX<half&&maxZ<half;
            case CUBE->CubeAtlas.containsBox(config.side(),minX,minZ,maxX,maxZ);
        };
    }
    /** A Nether portal's destination on a planet, folded onto the planet before the engine searches for or
     *  builds a portal there. Unfolded, a return trip from Nether coordinates beyond the seam built its portal in
     *  ground outside the planet, and the seam handler then carried the player off it — leaving a portal
     *  nothing could reach and a player with no portal home. Y and every non-planet level are untouched. */
    public static BlockPos foldPortalTarget(ServerLevel destination,BlockPos target) {
        if(!(destination.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator)) return target;
        var config=generator.config;int side=config.side();
        return switch(config.topology()) {
            case BOUNDED->target;
            case WRAPPED->{
                int half=side/2;
                yield new BlockPos(Math.floorMod(target.getX()+half,side)-half,target.getY(),Math.floorMod(target.getZ()+half,side)-half);
            }
            case CUBE->{
                var p=CubeAtlas.fold(side,target.getX()+.5,target.getZ()+.5);
                yield new BlockPos((int)Math.floor(p.x()),target.getY(),(int)Math.floor(p.z()));
            }
        };
    }
}
