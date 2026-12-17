package org.realisticworldgen.fabric;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
public final class SeasonalCanopyWriteCapture {
    public interface Scope extends AutoCloseable {@Override void close();}
    private record Context(long model,java.util.IdentityHashMap<ChunkAccess,java.util.LinkedHashMap<Long,SeasonalCanopyChunkProvenance.Leaf>> writes) {}
    private static final ThreadLocal<Context> ACTIVE=new ThreadLocal<>();
    private SeasonalCanopyWriteCapture() {}
    public static Scope begin(long model){if(model==0||ACTIVE.get()!=null)throw new IllegalStateException("nested canopy capture");var context=new Context(model,new java.util.IdentityHashMap<>());ACTIVE.set(context);return ()->finish(context);}
    public static void changed(ChunkAccess chunk,BlockPos pos,BlockState after){var context=ACTIVE.get();if(context==null)return;
        long position=pos.asLong();var leaf=SeasonalCanopyChunkProvenance.leaf(position,after);
        var writes=context.writes().get(chunk);SeasonalCanopyChunkProvenance.State attached=null;
        if(leaf==null)synchronized(chunk){attached=chunk.getAttached(SeasonalCanopyAttachment.TYPE);}
        if(!recordChange(attached,writes,position,leaf))return;
        if(writes==null) {writes=new java.util.LinkedHashMap<>();writes.put(position,leaf);context.writes().put(chunk,writes);}
    }
    private static void finish(Context context){
        if(ACTIVE.get()!=context)throw new IllegalStateException("stale canopy capture scope");
        try {context.writes().forEach((chunk,writes)->{
            mergeAttached(chunk,()->chunk.getAttached(SeasonalCanopyAttachment.TYPE),
                    next->chunk.setAttached(SeasonalCanopyAttachment.TYPE,next),context.model(),writes);
        });} finally {ACTIVE.remove();}
    }

    /** Per-target atomic read/merge/write; separate chunks never contend on one global capture lock. */
    static SeasonalCanopyChunkProvenance.State mergeAttached(Object targetLock,
            java.util.function.Supplier<SeasonalCanopyChunkProvenance.State> load,
            java.util.function.Consumer<SeasonalCanopyChunkProvenance.State> store,long model,
            java.util.Map<Long,SeasonalCanopyChunkProvenance.Leaf> writes) {
        if(targetLock==null||load==null||store==null)throw new IllegalArgumentException("missing canopy attachment target");
        synchronized(targetLock) {
            var next=merge(load.get(),model,writes);store.accept(next);return next;
        }
    }
    static SeasonalCanopyChunkProvenance.State merge(SeasonalCanopyChunkProvenance.State old,long model,
                                                      java.util.Map<Long,SeasonalCanopyChunkProvenance.Leaf> writes) {
        var merged=new java.util.LinkedHashMap<Long,SeasonalCanopyChunkProvenance.Leaf>();
        // A model change invalidates every old ownership assertion. Retire it and retain only exact writes captured
        // by this decoration scope; scanning the chunk here could accidentally claim player leaves.
        var playerEdits=old==null?java.util.Set.<Long>of():old.playerEdits();
        if(old!=null&&old.modelFingerprint()==model)old.leaves().forEach(v->merged.put(v.position(),v));
        writes.forEach((position,kind)->{if(kind==null||playerEdits.contains(position))merged.remove(position);else merged.put(position,kind);});
        return new SeasonalCanopyChunkProvenance.State(SeasonalCanopyChunkProvenance.SCHEMA,model,
                java.util.List.copyOf(merged.values()),0,playerEdits);
    }

    /** Records leaves and exact owned removals, but does not allocate entries for unrelated decoration writes. */
    static boolean recordChange(SeasonalCanopyChunkProvenance.State attached,
                                java.util.Map<Long,SeasonalCanopyChunkProvenance.Leaf> writes,long position,
                                SeasonalCanopyChunkProvenance.Leaf leaf) {
        if(leaf==null&&!owned(attached,position)&&(writes==null||writes.get(position)==null))return false;
        if(writes!=null)writes.put(position,leaf);
        return true;
    }

    private static boolean owned(SeasonalCanopyChunkProvenance.State state,long position) {
        if(state==null)return false;
        var leaves=state.leaves();int low=0,high=leaves.size()-1;
        while(low<=high) {int middle=(low+high)>>>1;long found=leaves.get(middle).position();
            if(found<position)low=middle+1;else if(found>position)high=middle-1;else return true;}
        return false;
    }
}
