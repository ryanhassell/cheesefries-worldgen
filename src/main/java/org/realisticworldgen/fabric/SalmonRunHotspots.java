package org.realisticworldgen.fabric;

import java.util.Collections;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

/**
 * Where the salmon are leaping (design 3.10): a ring of the last {@link #RING} leaps per level, in server memory (never
 * saved). A predator reads {@link #nearest} to stand where the run is stacked up (RL-33). Thread safe: the ring is
 * synchronised, and the level key is held weakly.
 */
public final class SalmonRunHotspots {
    private SalmonRunHotspots() {}

    public enum Kind {FALL,STEP,ROCK}

    /** One leap: where it started and when (game time, ticks). */
    public record Leap(long time,long pos,Kind kind) {}

    /** The ring size, the window a leap counts in (ticks), the leaps a spot needs, and how close leaps pool into one spot. */
    public static final int RING=64,WINDOW=2400,MIN_LEAPS=3;
    public static final double POOL=4.0;

    private static final Map<Object,Ring> LEVELS=Collections.synchronizedMap(new WeakHashMap<>());

    private static final class Ring {
        final Leap[] leaps=new Leap[RING];
        // Keep each identity in its own ring slot. Two fish can leap at the very same place and tick.
        final UUID[] sources=new UUID[RING];
        int next,size;
        synchronized void add(Leap leap,UUID salmon) {
            leaps[next]=leap;
            sources[next]=salmon;
            next=(next+1)%RING;
            if(size<RING)size++;
        }
        synchronized int count() {return size;}
        synchronized void collect(long now,UUID salmon,java.util.List<Leap> out) {
            for(int i=0;i<size;i++) {
                int slot=Math.floorMod(next-size+i,RING);
                if(salmon!=null&&!salmon.equals(sources[slot])) continue;
                Leap leap=leaps[slot];
                if(now-leap.time()>=0&&now-leap.time()<WINDOW) out.add(leap);
            }
        }
    }

    /** Records a leap of this level at its current game time. */
    public static void record(Level level,BlockPos pos,Kind kind) {record(level,level.getGameTime(),pos,kind);}

    /** Records a leap at an explicit game time (tests, previews). The level is any object the caller keeps. */
    public static void record(Object level,long time,BlockPos pos,Kind kind) {
        record(level,time,pos,kind,null);
    }

    /** A witnessed breach. Keep the UUID only for the lifetime of this in-memory ring entry. */
    public static void record(Object level,long time,BlockPos pos,Kind kind,UUID salmon) {
        if(level==null||pos==null||kind==null)return;
        LEVELS.computeIfAbsent(level,k->new Ring()).add(new Leap(time,pos.asLong(),kind),salmon);
    }

    /** The leaps within {@link #WINDOW} ticks before {@code now}, oldest first. */
    public static java.util.List<Leap> recent(Object level,long now) {
        return recent(level,now,null);
    }

    /** Station readers see all cues. A contact reader can ask for only the fish already targeted. */
    static java.util.List<Leap> recent(Object level,long now,UUID salmon) {
        Ring ring=level==null?null:LEVELS.get(level);
        java.util.List<Leap> out=new java.util.ArrayList<>();
        if(ring!=null)ring.collect(now,salmon,out);
        return out;
    }

    /** How many leaps the ring holds at all, including the stale ones (tests). */
    public static int stored(Object level) {
        Ring ring=level==null?null:LEVELS.get(level);
        return ring==null?0:ring.count();
    }

    /**
     * The leap position nearest to {@code from} within {@code range} blocks that has at least {@link #MIN_LEAPS} recent leaps
     * within {@link #POOL} blocks of it (itself included), or null. A stale leap (older than {@link #WINDOW}) counts for nothing.
     */
    public static BlockPos nearest(Object level,long now,BlockPos from,double range) {
        java.util.List<Leap> recent=recent(level,now);
        if(recent.size()<MIN_LEAPS)return null;
        BlockPos best=null;double bestD=Double.MAX_VALUE;
        for(Leap leap:recent) {
            BlockPos at=BlockPos.of(leap.pos());
            double d=at.distSqr(from);
            if(d>range*range||d>=bestD)continue;
            int near=0;
            for(Leap other:recent)if(BlockPos.of(other.pos()).distSqr(at)<=POOL*POOL)near++;
            if(near>=MIN_LEAPS) {best=at;bestD=d;}
        }
        return best;
    }

    /** Forgets this level's leaps (server stop, tests). */
    public static void clear(Object level) {if(level!=null)LEVELS.remove(level);}
}
