package org.realisticworldgen.fabric;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.phys.AABB;
import org.realisticworldgen.planet.VolcanicGas;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** VOLCANOES-V2 2.16 "Mobs" (VO-7): what the volcanic gas does to animals that are not players. The same rule as the
 *  player's, nothing new: a mob whose EYES are in gas loses air exactly as water takes it, and the bubble bar they do not
 *  have is replaced by the dead-animal clue on the pool floor.
 *
 *  <h2>The sweep</h2>
 *  Every {@link #EVERY} ticks, for each loaded gas chunk within {@link #REACH} blocks of a player, the living entities
 *  whose eyes are in gas use the SAME set-based accumulator as players ({@link Breath.Tracker}): air = the last value the
 *  sweep set - {@link #EVERY} L, so the vanilla +4 a tick that a mob out of water gets back in between never refills it.
 *  At 0 the vanilla beat holds (air -4 per sweep from 0 to -20, then 2 damage of the type {@code volcanic_gas}, i.e. 2
 *  every 20 ticks). They choke and die like drowning.
 *
 *  <h2>Path finding and spawning</h2>
 *  A node whose feet or head stand in c >= {@link VolcanicGas#DANGER} is {@code DAMAGING} (impassable), and one in
 *  {@link VolcanicGas#HARM} to {@link VolcanicGas#DANGER} is {@code DAMAGING_IN_NEIGHBOR} (malus 8): see
 *  {@link #pathType}, called by {@code PathfindingContextGasMixin}. Natural spawning is refused where c >= HARM at the
 *  spawn position ({@link #refusesSpawn}, {@code NaturalSpawnerGasMixin}). A mob with a mind whose air is under
 *  {@link #ESCAPE_AIR} in gas runs uphill ({@code Safety.Choke}).
 *
 *  Immune: players (the player service's), anything that can breathe underwater (undead, fish, axolotls: as with water),
 *  anything whose eyes are under water, and anything dead. Gear is a player's matter and never protects. */
public final class VolcanicGasMobs {
    private VolcanicGasMobs() {}
    /** Ticks between sweeps. */
    public static final int EVERY=4;
    /** Blocks from a player within which gas chunks are swept. */
    public static final int REACH=128;
    /** The share of the air bar under which an animal in gas runs for clean air. */
    public static final double ESCAPE_AIR=.6;

    // ---------------------------------------------------------------- pure rules

    /** Whether an entity of this kind, in this state, is breathed on by the gas at all. */
    public static boolean exposed(boolean alive,boolean player,boolean canBreatheUnderwater,boolean eyesInWater) {
        return alive&&!player&&!canBreatheUnderwater&&!eyesInWater;
    }
    public static boolean exposed(LivingEntity e) {
        return exposed(e.isAlive(),e instanceof Player,e.canBreatheUnderwater(),e.isEyeInFluid(FluidTags.WATER));
    }

    /** The path type of a block that stands in gas of concentration {@code c}, given what it was: passable ground and air
     *  become {@code DAMAGING} (malus -1, never entered) at c >= .3 and {@code DAMAGING_IN_NEIGHBOR} (malus 8) from .05; a
     *  block that was already something worse, or water, lava or rock, keeps its own type. */
    public static PathType pathType(PathType was,double c) {
        if(was!=PathType.OPEN&&was!=PathType.WALKABLE) return was;
        if(c>=VolcanicGas.DANGER) return PathType.DAMAGING;
        if(c>=VolcanicGas.HARM) return PathType.DAMAGING_IN_NEIGHBOR;
        return was;
    }
    /** The path type of the block at x, y, z (its centre) as the gas leaves it. */
    public static PathType pathType(PathType was,VolcanicGas gas,int x,int y,int z) {
        return pathType(was,null,gas,x,y,z);
    }
    /** The same, with the gas scaled by the state of the volcano that owns it (VO-12) on a server {@code level}. */
    public static PathType pathType(PathType was,Level level,VolcanicGas gas,int x,int y,int z) {
        if(gas==null||was!=PathType.OPEN&&was!=PathType.WALKABLE) return was;
        return pathType(was,VolcanoUnrest.concentration(level,gas,x,y+.5,z));
    }

    /** Whether natural spawning is refused for a concentration. */
    public static boolean refusesSpawn(double c) {return c>=VolcanicGas.HARM;}
    /** Whether a mob would be spawned into gas at this block: its feet block or its head block (about 1.5 up) holds any. */
    public static boolean refusesSpawn(VolcanicGas gas,int x,int y,int z) {
        return refusesSpawn(null,gas,x,y,z);
    }
    /** The same, with the gas scaled by its volcano's state (VO-12). */
    public static boolean refusesSpawn(Level level,VolcanicGas gas,int x,int y,int z) {
        if(gas==null) return false;
        return refusesSpawn(VolcanoUnrest.concentration(level,gas,x,y+.5,z))||refusesSpawn(VolcanoUnrest.concentration(level,gas,x,y+1.5,z));
    }

    /** Whether an animal with this much air in gas of this concentration should run for clean air. */
    public static boolean choking(int air,int maxAir,double c) {return c>=VolcanicGas.HARM&&air<maxAir*ESCAPE_AIR;}

    // ---------------------------------------------------------------- the level

    /** The planet's gas for a level, or null where it is not a planet of this mod (or not a server level). */
    public static VolcanicGas gasOf(Level level) {
        if(level instanceof ServerLevel server&&server.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator)
            return generator.model().volcanicGas();
        return null;
    }
    /** The concentration at an entity's eyes. */
    public static double atEyes(VolcanicGas gas,LivingEntity e) {
        return VolcanoUnrest.concentration(e.level(),gas,e.getBlockX(),e.getEyeY(),e.getBlockZ());
    }
    /** Whether a mob is in gas now (it is asked only once its air has fallen, so it costs nothing in clean air). */
    public static boolean inGas(Mob mob) {
        var gas=gasOf(mob.level());
        return gas!=null&&atEyes(gas,mob)>=VolcanicGas.HARM;
    }
    /** Whether a mob should be running for clean air this tick: short of air, in gas, not under water. */
    public static boolean choking(Mob mob) {
        return !mob.canBreatheUnderwater()&&!mob.isEyeInFluid(FluidTags.WATER)
                &&mob.getAirSupply()<mob.getMaxAirSupply()*ESCAPE_AIR&&inGas(mob);
    }

    /** The damage source of the empty-bar beat: our type, or drowning where a datapack removed it. */
    public static DamageSource source(LivingEntity e) {
        return e.level().registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.DAMAGE_TYPE)
                .get(VolcanicGasService.DAMAGE_TYPE).map(DamageSource::new).orElseGet(()->e.damageSources().drown());
    }

    // ---------------------------------------------------------------- the sweep

    /** The breath of every entity the sweeps are holding in gas: dropped the sweep after it leaves, so its next breath is
     *  vanilla's own. */
    public static final class Sweep {
        private static final class Held {final Breath.Tracker breath=new Breath.Tracker();long seen;}
        private final Map<UUID,Held> held=new HashMap<>();

        /** Entities held now. */
        public int size() {return held.size();}

        /** One entity, one sweep, at concentration {@code c} at its eyes: sets its air supply and returns the beats that
         *  landed (each is {@link Breath#DAMAGE} of damage, to be dealt by the caller). Zero below the threshold, and the
         *  entity is forgotten. */
        public int apply(LivingEntity e,long now,double c) {
            double loss=Breath.loss(c);
            if(loss<=0) {held.remove(e.getUUID());return 0;}
            var h=held.computeIfAbsent(e.getUUID(),id->new Held());
            h.seen=now;
            var step=h.breath.tick(now,e.getAirSupply(),loss);
            e.setAirSupply(step.air());
            return step.hurts();
        }
        /** Forgets whatever this sweep did not touch (left the gas, died, unloaded). */
        public void end(long now) {held.values().removeIf(h->h.seen!=now);}

        /** The whole sweep for one level: every loaded gas chunk within {@link #REACH} of a player, every exposed
         *  non-player living entity in it. Runs on the server thread; the caller ends the sweep with {@link #end} after
         *  every level has run. */
        public void run(ServerLevel level,VolcanicGas gas,long now) {
            var done=new LongOpenHashSet();
            double reach2=(double)(REACH+16)*(REACH+16);
            for(var player:level.players()) {
                int pcx=Math.floorDiv(player.getBlockX(),16),pcz=Math.floorDiv(player.getBlockZ(),16);
                for(int dx=-REACH/16;dx<=REACH/16;dx++) for(int dz=-REACH/16;dz<=REACH/16;dz++) {
                    int cx=pcx+dx,cz=pcz+dz;
                    double mx=cx*16+8-player.getX(),mz=cz*16+8-player.getZ();
                    if(mx*mx+mz*mz>reach2||!done.add(ChunkPos.pack(cx,cz))||!gas.touches(cx,cz)||!level.hasChunk(cx,cz)) continue;
                    var chunk=gas.chunk(cx,cz);
                    var box=box(chunk,cx,cz);
                    if(box==null) continue;
                    for(var e:level.getEntitiesOfClass(LivingEntity.class,box,VolcanicGasMobs::exposed)) {
                        // Straddling a chunk border, an entity is found by both; the one its column is in takes it.
                        if(Math.floorDiv(e.getBlockX(),16)!=cx||Math.floorDiv(e.getBlockZ(),16)!=cz) continue;
                        int hurts=apply(e,now,VolcanoUnrest.scaled(level,chunk,VolcanicGas.concentration(chunk,e.getBlockX(),e.getEyeY(),e.getBlockZ())));
                        for(int i=0;i<hurts&&e.isAlive();i++) e.hurtServer(level,source(e),Breath.DAMAGE);
                    }
                }
            }
        }
    }

    /** The box that holds every point of a chunk's gas (its pool and its vents' haze), or null for a chunk with none. */
    static AABB box(VolcanicGas.GasChunk chunk,int cx,int cz) {
        double lo=Double.POSITIVE_INFINITY,hi=Double.NEGATIVE_INFINITY;
        if(chunk.top()!=null)
            for(int i=0;i<256;i++) {
                float top=chunk.top()[i],floor=chunk.floor()[i];
                if(top>floor&&Float.isFinite(top)&&Float.isFinite(floor)) {hi=Math.max(hi,top);lo=Math.min(lo,floor);}
            }
        for(var v:chunk.vents()) {hi=Math.max(hi,v.y()+VolcanicGas.HAZE_REACH);lo=Math.min(lo,v.y()-1);}
        if(lo>hi) return null;
        // Eyes are above the feet: widen the box a little each way so an entity whose body is in the gas is found.
        return new AABB(cx*16,lo-2,cz*16,cx*16+16,hi+2,cz*16+16);
    }

    /** A block position's feet block for spawning checks. */
    public static boolean refusesSpawn(VolcanicGas gas,BlockPos pos) {return refusesSpawn(gas,pos.getX(),pos.getY(),pos.getZ());}
    public static boolean refusesSpawn(Level level,VolcanicGas gas,BlockPos pos) {return refusesSpawn(level,gas,pos.getX(),pos.getY(),pos.getZ());}
}
