package org.realisticworldgen.fabric;

import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;

/**
 * Water the river does not run (design 3.3.4): the footprint of every active beaver pond, per level.
 *
 * <p>A pond over a channel column raises the water to {@code maxY + 1} and above, which the river test would count as
 * river, so swimmers would be pushed into the dam and the duckweed seeded on a new pond would be washed out by the
 * river speed under it. {@link BeaverPond#fill} registers the pond's columns here and {@link BeaverPond#drain} (what a
 * breach and a failed dam both end in) removes them; {@code RiverFlow.sampleColumn} and
 * {@code RiverCurrentRuntime.velocity} read the set and report no river for a column in it, so the push, the leaves
 * and the duckweed all see still water.</p>
 *
 * <p>The set is a SET of columns, not a count: {@code fill} runs once per pond step (every 200 ticks while a colony is
 * there), so a restart or an overlap that clears a column is healed by the next step, and nothing is saved. It lives on
 * the server only; a client level is never registered, so a client copy reads exactly what it did before.</p>
 *
 * <p>Thread safety: any thread. The level key is its identity and is held weakly.</p>
 */
public final class StandingWater {
    private StandingWater() {}

    private static final Map<Object,Set<Long>> LEVELS=Collections.synchronizedMap(new WeakHashMap<>());

    // A change is published once per chunk, including removal of the final pond cell.
    private static final Map<Object,Set<Long>> CHANGED=new WeakHashMap<>();
    private static void changed(Object level,int x,int z) {
        synchronized(CHANGED) {
            CHANGED.computeIfAbsent(level,k->new java.util.HashSet<>()).add(key(x>>4,z>>4));
        }
    }
    static Set<Long> drainChanges(Object level) {
        synchronized(CHANGED) {
            var chunks=CHANGED.remove(level);
            return chunks==null?Set.of():chunks;
        }
    }

    /** The packed (x, z) key of a column; the same packing {@link BlockPos#asLong} would give with y 0, kept apart from it. */
    public static long key(int x,int z) {return (long)x<<32^(z&0xffffffffL);}

    /** True when the column (x, z) of this level is a registered pond column. A null level (or a client) is never standing. */
    public static boolean contains(Object level,int x,int z) {
        if(level==null)return false;
        Set<Long> set=LEVELS.get(level);
        return set!=null&&!set.isEmpty()&&set.contains(key(x,z));
    }

    /** Registers the pond's columns, given as {@link BlockPos#asLong} of each column's floor (a {@code BeaverPond.Plan}'s columns). */
    public static void add(Object level,long[] packedFloors) {
        if(level==null||packedFloors==null||packedFloors.length==0)return;
        Set<Long> set=LEVELS.computeIfAbsent(level,k->ConcurrentHashMap.newKeySet());
        for(long packed:packedFloors) {
            int x=BlockPos.getX(packed),z=BlockPos.getZ(packed);
            if(set.add(key(x,z)))changed(level,x,z);
        }
    }

    /**
     * Removes the pond's columns whose floor is at or above {@code downTo}: a column with water left standing below
     * that level is still a pond, and only the columns the drain emptied go back to the river.
     */
    public static void remove(Object level,long[] packedFloors,int downTo) {
        if(level==null||packedFloors==null)return;
        Set<Long> set=LEVELS.get(level);
        if(set==null)return;
        for(long packed:packedFloors)if(BlockPos.getY(packed)>=downTo) {
            int x=BlockPos.getX(packed),z=BlockPos.getZ(packed);
            if(set.remove(key(x,z)))changed(level,x,z);
        }
    }

    /** How many columns of this level are registered (reports and tests). */
    public static int size(Object level) {
        Set<Long> set=level==null?null:LEVELS.get(level);
        return set==null?0:set.size();
    }

    /** Forgets every column of this level (server stop, tests). */
    public static void clear(Object level) {
        if(level==null)return;
        var before=LEVELS.remove(level);
        if(before!=null)for(long column:before)changed(level,(int)(column>>32),(int)column);
    }
}
