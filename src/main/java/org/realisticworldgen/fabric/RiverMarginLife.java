package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.Fluids;
import org.realisticworldgen.fabric.mob.MobSpawns;
import org.realisticworldgen.planet.RiverMargins;
import org.realisticworldgen.planet.Year;

/** R473. FROGSPAWN IN SPRING: the one thing at a river's margin that is not a fixture of the world but an EVENT in it,
 *  so it is laid while the world is running and not when the chunk is made.
 *
 *  A frog spawns in the first warm weeks of the year, in water that does not move -- the shallow, sheltered slack of an
 *  inside bend or a backwater, the same water the reeds grow in -- and the clutch hatches into tadpoles a few minutes
 *  later, which is vanilla's own {@code FrogspawnBlock} doing its own job: this lays the block with a real block update,
 *  so the hatch tick is scheduled exactly as it is when a frog lays one.
 *
 *  <h2>What it costs</h2>
 *  Everything is behind the cheapest gate that can refuse: the tick count, then the time of year (one modulo), then
 *  whether the level is a planet at all. Out of spring, and on any level that is not one of ours, this is a clock read
 *  every thirty seconds and nothing else.
 *
 *  <h2>Rare</h2>
 *  One clutch at a time in the water round a player ({@link #CROWD}), a roll against {@link RiverMargins#SPAWN_CHANCE}
 *  weighted by how deep into the spring the year is, and only on the best water within reach. A player who walks a
 *  slack river in spring finds spawn in the reeds now and then; in summer there is none anywhere. */
public final class RiverMarginLife {
    private RiverMarginLife() {}

    /** How often the laying is even considered, in ticks: every thirty seconds, which out of season is one modulo. */
    static final int LOOK_EVERY=600;
    /** How far from a player a clutch may be laid, and how near it may not: far enough off that nobody watches one
     *  appear, near enough that they find it. */
    static final int REACH=42,CLOSEST=12;
    /** Columns tried at one laying: a margin is a thin thing in a big box. */
    static final int TRIES=30;
    /** How far a clutch keeps other clutches off: one at a time in the water round a player. */
    static final int CROWD=14;
    /** The deepest still water a frog lays its spawn in. */
    static final int DEEPEST=2;

    public static void register() {
        ServerTickEvents.END_SERVER_TICK.register(server->{
            if(!SupplementalSpawns.custom()||server.getTickCount()%LOOK_EVERY!=0) return;
            for(var player:server.getPlayerList().getPlayers()) {
                if(!player.isAlive()||player.isSpectator()) continue;
                if(player.level() instanceof ServerLevel level) lay(level,player.blockPosition());
            }
        });
    }

    /** Lays one clutch on the best still margin water round a position, or nothing, which is the usual answer. */
    static void lay(ServerLevel level,BlockPos at) {
        if(!SupplementalSpawns.stock(level)) return;
        float season=RiverMargins.spawningSeason(org.realisticworldgen.fabric.season.Seasons.localPhase(level,at));
        if(season<=0) return;
        var planet=MobSpawns.planet(level);
        if(planet==null) return;
        var random=level.getRandom();
        if(random.nextFloat()>=RiverMargins.SPAWN_CHANCE*season) return;
        BlockPos best=null;double quality=0;
        for(int t=0;t<TRIES;t++) {
            int x=at.getX()+random.nextInt(REACH*2)-REACH,z=at.getZ()+random.nextInt(REACH*2)-REACH;
            if(Math.abs(x-at.getX())<CLOSEST&&Math.abs(z-at.getZ())<CLOSEST) continue;
            if(!level.hasChunkAt(x,z)) continue;
            var s=planet.column(x,z);
            if(!RiverMargins.margin(planet,s,x,z)) continue;
            var reach=RiverMargins.reach(planet,x,z);
            double water=RiverMargins.frogWater(planet,s,reach);
            if(water<=quality||water<RiverMargins.SPAWN_WATER) continue;
            var site=still(level,x,z);
            if(site==null) continue;
            if(!org.realisticworldgen.fabric.season.FrogBrumation.frogspawnAllowedAt(level,site)) continue;
            best=site;quality=water;
        }
        if(best==null||crowded(level,best)) return;
        // A real block update, so vanilla's own onPlace schedules the hatch: what is laid here hatches into tadpoles
        // exactly as a clutch a frog laid does.
        level.setBlock(best,Blocks.FROGSPAWN.defaultBlockState(),net.minecraft.world.level.block.Block.UPDATE_ALL);
    }

    /** The block a clutch would lie in over a column: the air over still, shallow water with nothing moving beside it.
     *  Null where the column's real blocks are not that, whatever the model said. */
    static BlockPos still(ServerLevel level,int x,int z) {
        var chunks=level.getChunkSource();
        if(chunks.getChunkNow(x>>4,z>>4)==null) return null;
        int top=Heights.top(level,Heightmap.Types.WORLD_SURFACE,x,z);
        var surface=new BlockPos(x,top,z);
        // OPEN water, and not merely water: the column's top block must be a plain block of water, not a waterlogged
        // reed, a blade of seagrass or anything else standing in it. A fluid-state test passes all of those, because a
        // waterlogged block's fluid IS a water source -- and once the margins filled the shallows with reed, that test
        // matched a reed bed's own columns and then failed further down on the block over them, so no clutch could be
        // laid anywhere: 0 from 120 looks at the height of the spawning season. A frog lays its spawn in the open water
        // between the stands, which is where the rule leaves it (RiverMargins.reedFromDensity), not inside one.
        if(!level.getBlockState(surface).is(Blocks.WATER)) return null;
        var at=surface.above();
        if(!level.getBlockState(at).isAir()) return null;
        int depth=1;
        while(depth<=DEEPEST&&level.getFluidState(surface.below(depth)).is(net.minecraft.tags.FluidTags.WATER)) depth++;
        if(depth>DEEPEST) return null;
        // Never with water beside it at its own level: that is water a step above this, which would wash the clutch
        // away -- and which is the one thing that would leave an open face in a river (RunningWater).
        // An unavailable side is unknown. Reconsider the site on a later pass without loading the bank.
        for(var d:Direction.Plane.HORIZONTAL) {
            var side=at.relative(d);
            var chunk=chunks.getChunkNow(side.getX()>>4,side.getZ()>>4);
            if(chunk==null||!chunk.getFluidState(side).isEmpty()) return null;
        }
        return Blocks.FROGSPAWN.defaultBlockState().canSurvive(level,at)?at:null;
    }

    /** Whether there is already a clutch in the water round here. */
    static boolean crowded(ServerLevel level,BlockPos at) {
        var cursor=new BlockPos.MutableBlockPos();
        for(int dz=-CROWD;dz<=CROWD;dz++) for(int dx=-CROWD;dx<=CROWD;dx++) for(int dy=-2;dy<=2;dy++) {
            cursor.set(at.getX()+dx,at.getY()+dy,at.getZ()+dz);
            if(!level.hasChunkAt(cursor.getX(),cursor.getZ())) continue;
            if(level.getBlockState(cursor).is(Blocks.FROGSPAWN)) return true;
        }
        return false;
    }
}
