package org.realisticworldgen.client;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import org.realisticworldgen.fabric.RealisticWorldgen;
import org.realisticworldgen.atlas.AtlasSample;
import org.realisticworldgen.atlas.AtlasStore;

/** Regional names derived solely from the public survey. Names are shared by players
 *  with different amounts of exploration. A label can only sit on an observed chunk. */
final class AtlasPlaces {
    private AtlasPlaces() {}
    record Place(int x,int z,String text,boolean water,int rank,String type,int col,int row) {}
    // The book can draw terrain and pins before the landmark index is ready.
    // Packet lists are immutable. Changing access, survey or sea level drops
    // the old result even when its computation has already started.
    static final class Index {
        private List<AtlasStore.Cell> source;
        private int sea;
        private CompletableFuture<List<Place>> labels;

        List<Place> ready(List<AtlasStore.Cell> points,int seaLevel,Executor worker) {
            if(source!=points||sea!=seaLevel) {
                clear();
                source=points;
                sea=seaLevel;
                labels=CompletableFuture.supplyAsync(()->{
                    try {return names(points,seaLevel);}
                    catch(RuntimeException error) {
                        RealisticWorldgen.LOGGER.warn("Could not index the current atlas page",error);
                        return List.of();
                    }
                },worker);
            }
            return labels.getNow(List.of());
        }

        void clear() {
            if(labels!=null) labels.cancel(false);
            source=null;
            labels=null;
        }
    }

    private enum Type {
        FALLS(128,12), VOLCANO(1024,10), PEAK(640,8), LAKE(768,8), RIVER(1536,9), FOREST(1152,4),
        RANGE(960,5), MARSH(896,6), DESERT(1152,5), BAY(1536,6), PRAIRIE(1280,3);
        final int width,rank;
        Type(int width,int rank) {this.width=width;this.rank=rank;}
    }
    private record District(Type type,int col,int row) {}
    private static final String[] ROOTS=("Alder Ash Aspen Autumn Badger Barley Birch Black Blue Bracken Briar Bright Bronze Cedar " +
            "Chalk Chestnut Cinder Cloud Copper Crane Crow Deep Deer Dove Eagle East Elder Elk Ember Falcon Fern Flint Fox Frost " +
            "Gold Granite Gray Green Hazel Heron High Honey Iron Juniper King Larch Laurel Little Long Maple Mist Moon Moss North " +
            "Oak Otter Pine Raven Red Reed Rose Rowan Salt Sand Silver Slate Snow South Spring Star Stone Storm Sun Swan Swift " +
            "Thorn West White Wild Willow Wind Winter Wolf Wren").split(" ");
    private static final String[] ENDS="bank bay beck bell brook burn cliff crest dell fall field ford glen haven hill holm hollow mark mere mill moor pine ridge rock shade spring stone vale view water wick wood".split(" ");
    private static int mix(int h) {
        h=(h^(h>>>16))*0x7feb352d;
        h=(h^(h>>>15))*0x846ca68b;
        return h^(h>>>16);
    }
    private static Type feature(AtlasSample s,int sea) {
        if(s.has(AtlasSample.WATERFALL)) return Type.FALLS;
        String b=s.biome();
        if(b.endsWith(":volcano")||b.endsWith(":caldera")) return Type.VOLCANO;
        if(s.has(AtlasSample.RIVER)||b.contains("river")) return Type.RIVER;
        if(s.has(AtlasSample.LAKE)||b.contains("lake")) return Type.LAKE;
        if(b.contains("_bay")) return Type.BAY;
        if(s.has(AtlasSample.WATER)) return null;
        return switch(AtlasInk.kind(s,sea)) {
            case 1,9,14 -> Type.PEAK;
            case 2,13,33,34,35,39 -> Type.RANGE;
            case 3,4,27,29,30,32 -> Type.FOREST;
            case 5,28,38,40 -> Type.MARSH;
            case 6,16,25,36 -> Type.DESERT;
            case 8,15,26,31,37,AtlasInk.PLAINS -> Type.PRAIRIE;
            default -> null;
        };
    }

    private static final class Cluster {
        final District district;
        final int hash;
        int count,riverCells,lakeEvidence,x,z;
        double best=Double.NEGATIVE_INFINITY;
        Cluster(District district) {
            this.district=district;
            hash=mix(0x34e713ef^district.col*387773^district.row*128201^district.type.name().hashCode());
        }
        void visit(AtlasSample s) {
            count++;
            // Older surveys have only the biome name. Keep those candidates until
            // the first surveyed channel, then choose the closest channel to centre.
            if(district.type==Type.RIVER) {
                if(s.has(AtlasSample.RIVER)) {
                    riverCells++;
                    if(riverCells==1) best=Double.NEGATIVE_INFINITY;
                } else if(riverCells>0) return;
            } else if(district.type==Type.LAKE) {
                // A lake biome can include dry banks. Prefer surveyed lake cells,
                // then water on older pages, before relying on the biome alone.
                int evidence=s.has(AtlasSample.LAKE)?2:s.has(AtlasSample.WATER)?1:0;
                if(evidence<lakeEvidence) return;
                if(evidence>lakeEvidence) {
                    lakeEvidence=evidence;
                    best=Double.NEGATIVE_INFINITY;
                }
            }
            int width=district.type.width,wx=16*s.chunkX()+8,wz=16*s.chunkZ()+8;
            double dx=(double)wx/width-district.col,dz=(double)wz/width-district.row;
            double score=-(dx*dx+dz*dz);
            if(district.type==Type.PEAK||district.type==Type.VOLCANO) score+=s.height();
            if(score>best) {x=wx;z=wz;best=score;}
        }
        Place label() {
            var type=district.type;
            String root=ROOTS[Math.floorMod(hash,ROOTS.length)];
            String end=ENDS[Math.floorMod(mix(hash),ENDS.length)];
            String name=root+(root.equalsIgnoreCase(end)?"":end);
            String text=switch(type) {
                case FALLS -> name+" Falls";
                case VOLCANO -> "Mt. "+root+"fire";
                case PEAK -> "Mt. "+name;
                case LAKE -> "Lake "+name;
                case RIVER -> name+" River";
                case FOREST -> name+" Woods";
                case MARSH -> name+" Marsh";
                case RANGE -> name+" Hills";
                case DESERT -> name+" Sands";
                case BAY -> name+" Bay";
                case PRAIRIE -> name+" Vale";
            };
            return new Place(x,z,text,type==Type.FALLS||type==Type.LAKE||type==Type.RIVER||type==Type.BAY,type.rank,
                    type.name().toLowerCase(Locale.ROOT),district.col,district.row);
        }
    }

    static List<Place> names(List<AtlasStore.Cell> points,int sea) {
        var regions=new LinkedHashMap<District,Cluster>();
        for(var cell:points) {
            var s=cell.sample();
            var type=feature(s,sea);
            if(type==null) continue;
            int width=type.width;
            var key=new District(type,Math.floorDiv(s.chunkX()*16+8+width/2,width),
                    Math.floorDiv(s.chunkZ()*16+8+width/2,width));
            regions.computeIfAbsent(key,Cluster::new).visit(s);
        }
        return regions.values().stream().filter(c->c.count>=switch(c.district.type) {
            case FALLS,VOLCANO -> 1;
            case RIVER,LAKE,PEAK,BAY -> 2;
            default -> 5;
        }).sorted(Comparator.comparingInt((Cluster c)->c.district.type.rank)
                .thenComparingInt(c->c.riverCells).thenComparingInt(c->c.count).reversed())
                .map(Cluster::label).toList();
    }
}
