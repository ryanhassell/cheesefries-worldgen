package org.realisticworldgen.fabric.bird;

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.LongPredicate;

/** BIRDS-NESTS 2.9 (BN-9). THE LEDGER OF ACTIVE CLUTCHES, per level, in memory, not saved: every nest with a clutch in
 *  it (or about to have one) as a position and a few facts, so that the people who ask "how many nests are about?" (the
 *  per-player cap, the egg raiders of BN-10, the census) never scan blocks.
 *
 *  An entry is registered when a bird chooses a site ({@code planned}: it counts against the cap at once, so sixteen birds
 *  deciding in one tick cannot all pass the check, and it lapses after {@link #PLANNED_TTL} ticks), and again when the
 *  first egg is laid or a clutch ticks (a worldgen clutch registers itself on its first random tick). It is refreshed by
 *  every lay, crack and hatch. A query drops what has not been refreshed for three days, and the live-level queries also
 *  drop a nest whose block no longer holds a clutch (so an emptied nest leaves without anyone telling the ledger).
 *  At most {@link #MAX} entries, oldest first out.
 *
 *  THE CAP ({@link #allows}): a bird may start a clutch only when fewer than {@link #ACTIVE_CAP} active clutches lie within
 *  {@link #CAP_RADIUS} blocks of the nearest player and fewer than {@link #SPECIES_CAP} of its own species. */
public final class NestLedger {
    public static final int MAX=2048,STALE=3*24000,PLANNED_TTL=6000,ACTIVE_CAP=16,SPECIES_CAP=4,CAP_RADIUS=96;
    private static final Map<Level,NestLedger> LEVELS=Collections.synchronizedMap(new WeakHashMap<>());

    /** What the ledger knows of one nest. {@code planned}: chosen but no egg laid yet. */
    public record Entry(BirdEggs.Species species,BirdNestBlock.Kind kind,long lastSeen,long lastRaid,boolean planned) {
        boolean stale(long now) {return now-lastSeen>(planned?PLANNED_TTL:STALE);}
    }
    public record Hit(BlockPos pos,Entry entry) {}

    private final Long2ObjectLinkedOpenHashMap<Entry> map=new Long2ObjectLinkedOpenHashMap<>();

    public NestLedger() {}
    public static NestLedger of(Level level) {return LEVELS.computeIfAbsent(level,l->new NestLedger());}

    private void put(BlockPos pos,Entry entry) {
        map.remove(pos.asLong());
        map.put(pos.asLong(),entry);
        while(map.size()>MAX) map.removeFirst();
    }
    /** A bird has chosen this site: it counts against the cap until an egg is laid or a day passes. */
    public synchronized void plan(BlockPos pos,BirdEggs.Species species,BirdNestBlock.Kind kind,long now) {
        var old=map.get(pos.asLong());
        if(old!=null&&!old.planned()) return;
        put(pos,new Entry(species,kind,now,old==null?Long.MIN_VALUE:old.lastRaid(),true));
    }
    /** An egg laid, or a clutch ticked: registers or refreshes, and the nest is no longer merely planned. */
    public synchronized void register(BlockPos pos,BirdEggs.Species species,BirdNestBlock.Kind kind,long now) {
        var old=map.get(pos.asLong());
        put(pos,new Entry(species,kind,now,old==null?Long.MIN_VALUE:old.lastRaid(),false));
    }
    public synchronized void remove(BlockPos pos) {map.remove(pos.asLong());}
    /** A raider took an egg from this nest (BN-10 reads {@code lastRaid} for its daily cooldown). */
    public synchronized void raided(BlockPos pos,long now) {
        var old=map.get(pos.asLong());
        if(old!=null) map.put(pos.asLong(),new Entry(old.species(),old.kind(),old.lastSeen(),now,old.planned()));
    }
    public synchronized Entry get(BlockPos pos,long now) {
        var e=map.get(pos.asLong());
        if(e!=null&&e.stale(now)) {map.remove(pos.asLong());return null;}
        return e;
    }
    public synchronized int size() {return map.size();}

    /** Every live entry within {@code r} blocks (horizontally, and 24 up or down) of the point. */
    public synchronized List<Hit> near(BlockPos centre,int r,long now) {return near(centre,r,now,null);}
    private List<Hit> near(BlockPos centre,int r,long now,LongPredicate stillThere) {
        var out=new ArrayList<Hit>();
        var drop=new ArrayList<Long>();
        long r2=(long)r*r;
        for(var e:map.long2ObjectEntrySet()) {
            var entry=e.getValue();
            if(entry.stale(now)||stillThere!=null&&!entry.planned()&&!stillThere.test(e.getLongKey())) {drop.add(e.getLongKey());continue;}
            var pos=BlockPos.of(e.getLongKey());
            long dx=pos.getX()-centre.getX(),dz=pos.getZ()-centre.getZ();
            if(dx*dx+dz*dz<=r2&&Math.abs(pos.getY()-centre.getY())<=24) out.add(new Hit(pos,entry));
        }
        for(long k:drop) map.remove(k);
        return out;
    }
    /** The active clutches within {@code r} of the point (planned ones count). */
    public synchronized List<Hit> activeNear(BlockPos centre,int r,long now) {return near(centre,r,now,null);}

    /** THE CAP, pure: fewer than {@link #ACTIVE_CAP} active clutches within {@link #CAP_RADIUS} of {@code player}, and
     *  fewer than {@link #SPECIES_CAP} of {@code species}. */
    public synchronized boolean allows(BlockPos player,BirdEggs.Species species,long now) {
        var active=near(player,CAP_RADIUS,now,null);
        if(active.size()>=ACTIVE_CAP) return false;
        int own=0;
        for(var h:active) if(h.entry().species()==species) own++;
        return own<SPECIES_CAP;
    }

    // ------------------------------------------------------------------------------------------ the live level

    /** Whether a nest block still holds what the ledger says (a clutch or nestlings in it). */
    private static LongPredicate holds(LevelReader level) {
        return k->{
            var pos=BlockPos.of(k);
            if(!level.hasChunkAt(pos)) return true;
            var state=level.getBlockState(pos);
            return Nests.anyNest(state)&&Nests.eggs(state)>0;
        };
    }
    /** The cap, asked of the live level, with emptied nests dropped first. */
    public static boolean allows(Level level,BlockPos nearestPlayer,BirdEggs.Species species) {
        var ledger=of(level);
        synchronized(ledger) {
            ledger.near(nearestPlayer,CAP_RADIUS,level.getGameTime(),holds(level));
            return ledger.allows(nearestPlayer,species,level.getGameTime());
        }
    }
    /** Live entries near a point, emptied nests dropped (BN-10's raiders). */
    public static List<Hit> nearLive(Level level,BlockPos centre,int r) {
        var ledger=of(level);
        synchronized(ledger) {return ledger.near(centre,r,level.getGameTime(),holds(level));}
    }
    /** Registers or refreshes the clutch at this block; an emptied or missing nest leaves the ledger. */
    public static void touch(Level level,BlockPos pos) {
        var state=level.getBlockState(pos);
        var ledger=of(level);
        if(!Nests.anyNest(state)||Nests.eggs(state)<=0) {ledger.remove(pos);return;}
        ledger.register(pos,Nests.speciesOf(state),Nests.kindOf(state),level.getGameTime());
    }
}
