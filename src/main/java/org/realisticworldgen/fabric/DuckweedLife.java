package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import org.realisticworldgen.planet.RiverLifeSpeeds;
import org.realisticworldgen.planet.Year;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.IntUnaryOperator;
import java.util.function.LongToDoubleFunction;

/**
 * The live life of duckweed (RIVER-LIFE 3.9, RL-11): the film is washed out by a current that is too brisk for its
 * shelter and creeps out over still water in a warm, dry spell. Pure decisions only, so the cycle can be asserted without
 * a world; {@link DuckweedBlock} reads the world and carries the decisions out.
 *
 * <p><b>The rule.</b> With {@code v} the water's speed in blocks per tick under the block and {@code e(s)} the shelter
 * factor of the block's shelter class {@code s} ({@link RiverLifeSpeeds#shelterFactor}), duckweed washes where
 * {@code v x e(s) > DUCK_WASH} and spreads only where {@code v x e(s) < DUCK_GROW}. The two thresholds leave a band in
 * between where a film neither grows nor goes, so the line does not flicker. P3's cap keeps generated duckweed at
 * {@code s <= 1}, whose generated line ({@code base x e(s) <= .010}) therefore never washes at {@code s = 1}.</p>
 *
 * <p><b>Natural water only.</b> A neighbour is colonised only if it is a river column or standing water (a hook RL-14b
 * fills with its pond set; until then only river columns count) and its chunk has been inhabited for under
 * {@link #INHABITED_LIMIT} ticks, so a player's moat, canal or garden pool that happens to join a lake never grows a
 * film.</p>
 *
 * <p><b>Thread safety:</b> stateless except {@link #STANDING}, a volatile hook; safe on any thread.</p>
 */
public final class DuckweedLife {
    private DuckweedLife() {}

    /** A chunk lived in for longer than this is a player's (the same limit as the beavers' felling rule, 3.11). */
    public static final long INHABITED_LIMIT=72_000L;
    /** A neighbour already holding this many duckweed among the nine cells round it takes no more. */
    public static final int NINE_CAP=6;
    /** The local spring or summer weight above which the film spreads. */
    public static final float SEASON_MIN=.3F;
    /** Chance in two that a block over a too-brisk current goes on a random tick. */
    public static final int WASH_ONE_IN=2;
    /** Chance in six that a calm block spreads on a random tick. */
    public static final int SPREAD_ONE_IN=6;
    /** The shelter class of duckweed with no recorded shelter (old worlds, a placed item). */
    public static final int DEFAULT_SHELTER=2;
    /** A new beaver pond is seeded with a film once in this many (3 to 6 blocks of it). */
    public static final int POND_ONE_IN=3;
    public static final int POND_MIN=3,POND_MAX=6;

    public enum Action {NONE,WASH,SPREAD}

    /** Whether a column is standing water no channel owns: the pond set of RL-14b (3.3.4) registers here. Default none. */
    public interface Standing {boolean at(net.minecraft.world.level.BlockGetter level,BlockPos pos);}
    public static volatile Standing STANDING=(level,pos)->false;

    /** {@code v x e(s)}: the speed the film feels. */
    public static double felt(double speed,int shelter) {
        return Math.abs(speed)*RiverLifeSpeeds.shelterFactor(shelter);
    }

    public static boolean washes(double speed,int shelter) {return felt(speed,shelter)>RiverLifeSpeeds.DUCK_WASH;}

    public static boolean grows(double speed,int shelter) {return felt(speed,shelter)<RiverLifeSpeeds.DUCK_GROW;}

    /** The local season's phase: the north's year, turned half round south of the equator. */
    public static float localPhase(long seasonTick,boolean southern) {return org.realisticworldgen.fabric.season.Seasons.localSeason(seasonTick,southern);}

    public static boolean spreadSeason(float localPhase) {
        return Year.spring(localPhase)>SEASON_MIN||Year.summer(localPhase)>SEASON_MIN;
    }

    /**
     * What one random tick does to one block. {@code rng.applyAsInt(n)} is a draw in [0, n); it is asked for the wash
     * chance only over a brisk current and for the spread chance only when the block could spread, so the draws are
     * few and a test can script them.
     */
    public static Action decide(double speed,int shelter,float localPhase,float temperature,IntUnaryOperator rng) {
        if(washes(speed,shelter)) return rng.applyAsInt(WASH_ONE_IN)==0?Action.WASH:Action.NONE;
        if(temperature>0&&spreadSeason(localPhase)&&grows(speed,shelter))
            return rng.applyAsInt(SPREAD_ONE_IN)==0?Action.SPREAD:Action.NONE;
        return Action.NONE;
    }

    /** Whether a neighbouring column counts as natural water: a river column or standing water. */
    public static boolean natural(boolean riverColumn,boolean standing) {return riverColumn||standing;}

    /** Whether the film may take a neighbour: calm enough for its shelter, not crowded, natural, and not a player's chunk. */
    public static boolean mayColonise(double neighbourSpeed,int shelter,int duckweedInNine,boolean natural,long inhabitedTicks) {
        return natural&&inhabitedTicks<INHABITED_LIMIT&&duckweedInNine<NINE_CAP&&grows(neighbourSpeed,shelter);
    }

    // ------------------------------------------------------------------------------------------- a new beaver pond

    private static long mix(long keystone,long salt) {
        long h=keystone*0x9E3779B97F4A7C15L+salt;
        h^=h>>>32;h*=0xD6E8FEB86659FD93L;h^=h>>>32;
        return h;
    }

    /** Whether the pond at this keystone is seeded: p = 1/3, deterministic in the keystone so a restart never re-rolls. */
    public static boolean pondSeeded(long keystone) {
        return Math.floorMod(mix(keystone,0xD0C5EEDL),POND_ONE_IN)==0;
    }

    /** How many blocks of film the pond at this keystone is seeded with, 3 to 6. */
    public static int pondSeedCount(long keystone) {
        return POND_MIN+Math.floorMod(mix(keystone,0xD0C5EE1L),POND_MAX-POND_MIN+1);
    }

    /**
     * The quietest edge of a pond: up to {@code count} edge columns (a plan column with a horizontal neighbour that is
     * not in the plan), slowest first, ties in a fixed order scattered by the keystone. {@code columns} are packed
     * BlockPos longs as {@code BeaverPond.Plan.columns()} holds them; {@code speed} gives a column's water speed in
     * blocks per tick from the same packed long.
     */
    public static List<BlockPos> quietestEdge(long[] columns,long keystone,LongToDoubleFunction speed,int count) {
        Set<Long> in=new HashSet<>();
        for(long packed:columns) in.add(key(BlockPos.getX(packed),BlockPos.getZ(packed)));
        record Edge(long packed,double speed,long scatter) {}
        List<Edge> edges=new ArrayList<>();
        for(long packed:columns) {
            int x=BlockPos.getX(packed),z=BlockPos.getZ(packed);
            boolean edge=!in.contains(key(x+1,z))||!in.contains(key(x-1,z))||!in.contains(key(x,z+1))||!in.contains(key(x,z-1));
            if(edge) edges.add(new Edge(packed,Math.abs(speed.applyAsDouble(packed)),mix(keystone,packed)));
        }
        edges.sort((a,b)->{
            int c=Double.compare(a.speed(),b.speed());
            return c!=0?c:Long.compare(a.scatter(),b.scatter());
        });
        List<BlockPos> out=new ArrayList<>();
        for(Edge e:edges) {
            if(out.size()>=count) break;
            out.add(BlockPos.of(e.packed()));
        }
        return out;
    }

    private static long key(int x,int z) {return (long)x<<32^(z&0xffffffffL);}
}
