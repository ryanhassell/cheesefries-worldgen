package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import java.util.*;

/** Immutable chunk pages keep a small weather pass from copying a whole climate cell's snow cover. */
final class SnowMarkerMap extends AbstractMap<Long,Integer> {
    private static final int SHARD_BITS=8,SHARD_COUNT=1<<SHARD_BITS;
    private final Map<Long,Map<Long,Integer>>[] shards;
    private final int count;
    final Object identity=new Object(),parentIdentity;
    final Set<Long> changed;

    private SnowMarkerMap(Map<Long,Map<Long,Integer>>[] shards,int count,SnowMarkerMap parent,Set<Long> changed) {
        this.shards=shards.clone();this.count=count;this.parentIdentity=parent==null?null:parent.identity;this.changed=changed;
    }
    static long chunk(long position) {
        var pos=BlockPos.of(position);
        return net.minecraft.world.level.ChunkPos.pack(pos.getX()>>4,pos.getZ()>>4);
    }
    static SnowMarkerMap copyOf(Map<Long,Integer> input) {
        if(input instanceof SnowMarkerMap ready)return ready;
        if(input instanceof Editor editor)return editor.freeze();
        if(input==null)throw new IllegalArgumentException("missing surface-snow markers");
        var mutable=emptyShards();
        for(var entry:input.entrySet()) {
            validate(entry.getKey(),entry.getValue());
            long chunk=chunk(entry.getKey());
            mutable[shard(chunk)].computeIfAbsent(chunk,ignored->new HashMap<>()).put(entry.getKey(),entry.getValue());
        }
        var frozen=emptyShards();
        for(int i=0;i<SHARD_COUNT;i++) {
            mutable[i].replaceAll((key,page)->MarkerPage.copyOf(page));
            frozen[i]=Collections.unmodifiableMap(new HashMap<>(mutable[i]));
        }
        return new SnowMarkerMap(frozen,input.size(),null,Set.of());
    }
    static Map<Long,Integer> edit(Map<Long,Integer> input){return new Editor(copyOf(input));}
    static void validate(Long key,Integer value) {
        if(key==null||value==null||value<1||value>8)throw new IllegalArgumentException("invalid surface-snow marker");
    }
    @Override public Integer get(Object key) {
        if(!(key instanceof Long pos))return null;
        long chunk=chunk(pos);var page=shards[shard(chunk)].get(chunk);return page==null?null:page.get(pos);
    }
    @Override public boolean containsKey(Object key){return get(key)!=null;}
    @Override public int size(){return count;}
    @Override public Set<Entry<Long,Integer>> entrySet(){return entries(shards,count);}

    private static Set<Entry<Long,Integer>> entries(Map<Long,Map<Long,Integer>>[] shards,int count) {
        return new AbstractSet<>() {
            @Override public int size(){return count;}
            @Override public Iterator<Entry<Long,Integer>> iterator() {
                return new Iterator<>() {
                    private int shard;
                    private Iterator<Map<Long,Integer>> pages=Collections.emptyIterator();
                    private Iterator<Entry<Long,Integer>> inner=Collections.emptyIterator();
                    @Override public boolean hasNext(){
                        while(!inner.hasNext()) {
                            while(!pages.hasNext()&&shard<SHARD_COUNT)pages=shards[shard++].values().iterator();
                            if(!pages.hasNext())return false;
                            inner=pages.next().entrySet().iterator();
                        }
                        return true;
                    }
                    @Override public Entry<Long,Integer> next(){if(!hasNext())throw new NoSuchElementException();var entry=inner.next();return Map.entry(entry.getKey(),entry.getValue());}
                };
            }
        };
    }
    @SuppressWarnings("unchecked") private static Map<Long,Map<Long,Integer>>[] emptyShards() {
        var result=(Map<Long,Map<Long,Integer>>[])new Map<?,?>[SHARD_COUNT];
        Arrays.setAll(result,ignored->new HashMap<>());return result;
    }
    private static int shard(long chunk){long mixed=chunk^(chunk>>>33);mixed*=0xff51afd7ed558ccdL;mixed^=mixed>>>33;return (int)mixed&(SHARD_COUNT-1);}
    int sharedShards(SnowMarkerMap other){int shared=0;for(int i=0;i<SHARD_COUNT;i++)if(shards[i]==other.shards[i])shared++;return shared;}
    static int shardCount(){return SHARD_COUNT;}
    int sharedPageShards(SnowMarkerMap other,long position) {
        long chunk=chunk(position);var left=shards[shard(chunk)].get(chunk);var right=other.shards[shard(chunk)].get(chunk);
        if(!(left instanceof MarkerPage a)||!(right instanceof MarkerPage b))return 0;
        return a.sharedShards(b);
    }
    static int pageShardCount(){return MarkerPage.SHARD_COUNT;}

    /** A chunk page is itself persistent, since a normal sweep changes only one of its at-most-256 columns. */
    private static final class MarkerPage extends AbstractMap<Long,Integer> {
        private static final int SHARD_COUNT=16;
        private final Map<Long,Integer>[] shards;private final int count;
        private MarkerPage(Map<Long,Integer>[] shards,int count){this.shards=shards.clone();this.count=count;}
        static MarkerPage copyOf(Map<Long,Integer> input) {
            if(input instanceof MarkerPage ready)return ready;
            if(input instanceof PageEditor editor)return editor.freeze();
            var mutable=emptyPageShards();
            input.forEach((position,layers)->{validate(position,layers);mutable[pageShard(position)].put(position,layers);});
            for(int i=0;i<SHARD_COUNT;i++)mutable[i]=Collections.unmodifiableMap(new HashMap<>(mutable[i]));
            return new MarkerPage(mutable,input.size());
        }
        static Map<Long,Integer> edit(Map<Long,Integer> input){return new PageEditor(copyOf(input));}
        @Override public Integer get(Object key){return key instanceof Long position?shards[pageShard(position)].get(position):null;}
        @Override public boolean containsKey(Object key){return get(key)!=null;}
        @Override public int size(){return count;}
        @Override public Set<Entry<Long,Integer>> entrySet(){return pageEntries(shards,count);}
        int sharedShards(MarkerPage other){int shared=0;for(int i=0;i<SHARD_COUNT;i++)if(shards[i]==other.shards[i])shared++;return shared;}
        @SuppressWarnings("unchecked") private static Map<Long,Integer>[] emptyPageShards(){
            var result=(Map<Long,Integer>[])new Map<?,?>[SHARD_COUNT];Arrays.setAll(result,ignored->new HashMap<>());return result;
        }
        private static int pageShard(long position){long mixed=position^(position>>>32);mixed*=0xd6e8feb86659fd93L;mixed^=mixed>>>32;return (int)mixed&(SHARD_COUNT-1);}
        private static Set<Entry<Long,Integer>> pageEntries(Map<Long,Integer>[] shards,int count){return new AbstractSet<>() {
            @Override public int size(){return count;}
            @Override public Iterator<Entry<Long,Integer>> iterator(){return new Iterator<>() {
                int shard;Iterator<Entry<Long,Integer>> entries=Collections.emptyIterator();
                @Override public boolean hasNext(){while(!entries.hasNext()&&shard<SHARD_COUNT)entries=shards[shard++].entrySet().iterator();return entries.hasNext();}
                @Override public Entry<Long,Integer> next(){if(!hasNext())throw new NoSuchElementException();var entry=entries.next();return Map.entry(entry.getKey(),entry.getValue());}
            };}
        };}
        private static final class PageEditor extends AbstractMap<Long,Integer> {
            private final MarkerPage base;private final Map<Integer,Map<Long,Integer>> dirty=new HashMap<>();private int count;
            PageEditor(MarkerPage base){this.base=base;count=base.size();}
            private Map<Long,Integer> shard(long position){int shard=pageShard(position);return dirty.computeIfAbsent(shard,i->new HashMap<>(base.shards[i]));}
            @Override public Integer get(Object key){if(!(key instanceof Long position))return null;var map=dirty.get(pageShard(position));return map==null?base.get(position):map.get(position);}
            @Override public boolean containsKey(Object key){return get(key)!=null;}
            @Override public Integer put(Long key,Integer value){validate(key,value);Integer old=get(key);if(Objects.equals(old,value))return old;shard(key).put(key,value);if(old==null)count++;return old;}
            @Override public Integer remove(Object key){Integer old=get(key);if(old==null)return null;long position=(Long)key;shard(position).remove(position);count--;return old;}
            @Override public int size(){return count;}
            @Override public Set<Entry<Long,Integer>> entrySet(){return freeze().entrySet();}
            MarkerPage freeze(){if(dirty.isEmpty())return base;var next=base.shards.clone();dirty.forEach((shard,map)->next[shard]=Collections.unmodifiableMap(new HashMap<>(map)));return new MarkerPage(next,count);}
        }
    }
    private static final class Editor extends AbstractMap<Long,Integer> {
        private final SnowMarkerMap base;
        private final Map<Long,Map<Long,Integer>> dirty=new HashMap<>();
        private final Set<Long> changed=new HashSet<>();
        private int count;
        Editor(SnowMarkerMap base){this.base=base;count=base.size();}
        private Map<Long,Integer> page(long position) {
            long chunk=chunk(position);
            return dirty.computeIfAbsent(chunk,key->MarkerPage.edit(base.shards[shard(chunk)].getOrDefault(key,Map.of())));
        }
        @Override public Integer get(Object key) {
            if(!(key instanceof Long pos))return null;
            var page=dirty.get(chunk(pos));return page==null?base.get(pos):page.get(pos);
        }
        @Override public boolean containsKey(Object key){return get(key)!=null;}
        @Override public Integer put(Long key,Integer value) {
            validate(key,value);Integer old=get(key);if(Objects.equals(old,value))return old;
            page(key).put(key,value);changed.add(key);if(old==null)count++;return old;
        }
        @Override public Integer remove(Object key) {
            Integer old=get(key);if(old==null)return null;
            long pos=(Long)key;page(pos).remove(pos);changed.add(pos);count--;return old;
        }
        @Override public int size(){return count;}
        @Override public Set<Entry<Long,Integer>> entrySet(){return freeze().entrySet();}
        SnowMarkerMap freeze() {
            if(changed.isEmpty())return base;
            var next=base.shards.clone();var changedShards=new HashMap<Integer,Map<Long,Map<Long,Integer>>>();
            dirty.forEach((key,page)->{
                int shard=shard(key);var directory=changedShards.computeIfAbsent(shard,
                        ignored->new HashMap<>(base.shards[shard]));
                if(page.isEmpty())directory.remove(key);else directory.put(key,MarkerPage.copyOf(page));
            });
            changedShards.forEach((shard,directory)->next[shard]=Collections.unmodifiableMap(new HashMap<>(directory)));
            return new SnowMarkerMap(next,count,base,Set.copyOf(changed));
        }
    }
}
