package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.fabric.mob.MobSpawns;
import org.realisticworldgen.planet.Freezing;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/** R363, from play: "beaver dams and otter furrows or whatever should be findable with locate". THE WALRUS GROUNDS A
 *  WORLD STARTS WITH.
 *
 *  A walrus roots clams out of the sediment with its whiskers and leaves furrows in the floor
 *  ({@code RootSeabedGoal}); the animals made them at runtime, so none existed anywhere a locator could point to. The
 *  model already has the two places this needs: a HAUL-OUT ({@link MobSpawns#walrusCoastColumn}: frozen shore within
 *  {@code HAUL_OUT_TOP} of the sea, a clam bed within reach) and a CLAM BED ({@link MobSpawns#clamBedColumn}: soft
 *  floor in frozen sea no deeper than the animal dives). A ground is a haul-out and the clam bed off it within
 *  {@link #FIELD} blocks, ploughed in lanes: a furrow block on the floor, in a line a few blocks long, in rows the way
 *  the herd works, broken where the animals stopped.
 *
 *  Nothing here moves water: a furrow is a waterlogged block laid into a block of the sea's own standing water, and
 *  the water it replaces is the water it holds. */
final class WalrusFurrows {
    private WalrusFurrows() {}
    /** The side of the tile a haul-out is looked for in, and how far off it the herd ploughs. */
    static final int TILE=128,FIELD=48;
    /** The lattice a tile is searched on for a haul-out. */
    static final int LATTICE=8;
    /** The spacing of the rows the herd ploughs, and how much of each row is furrow. */
    static final double ROW=6,LANE=.09,BROKEN=.3;
    private static final long SALT=0x3A17_05E5L;

    /** A haul-out: where a herd lies up, on the shore over its clam bed. */
    record Haulout(int x,int z,double bearing,long seed) {}
    private static final Map<PlanetModel,ConcurrentHashMap<Long,Optional<Haulout>>> TILES=Collections.synchronizedMap(new WeakHashMap<>());

    /** The haul-out of a tile, found on its first asking and remembered, or empty. A pure function of the model. */
    static Optional<Haulout> haulout(PlanetModel model,int tx,int tz) {
        var tiles=TILES.computeIfAbsent(model,m->new ConcurrentHashMap<>());
        return cached(tiles,tx,tz,()->find(model,tx,tz));
    }
    static Optional<Haulout> cached(ConcurrentHashMap<Long,Optional<Haulout>> tiles,int tx,int tz,Supplier<Optional<Haulout>> search) {
        Long key=(long)tx<<32^(tz&0xFFFFFFFFL);
        var have=tiles.get(key);
        if(have!=null) return have;
        // While waiting for erosion a worker can run another chunk's search in the same map bin.
        // Search outside the map reservation. Both searches are pure, so keep the first completed result.
        var found=search.get();
        var raced=tiles.putIfAbsent(key,found);
        return raced!=null?raced:found;
    }
    private static Optional<Haulout> find(PlanetModel model,int tx,int tz) {
        int x0=tx*TILE,z0=tz*TILE;
        int half=model.config.topology()==PlanetConfig.Topology.WRAPPED?model.config.side()/2:Integer.MAX_VALUE;
        // The cheap gate first: frozen sea near the tile's middle, or none of it can be a haul-out.
        var mid=model.column(x0+TILE/2,z0+TILE/2);
        if(!Freezing.freezesMovingWater(mid.temperature())) return Optional.empty();
        if(Math.abs(mid.height()-model.config.seaLevel())>60) return Optional.empty();
        long seed=Noise.mix(model.seed^SALT^(long)tx*0x9E3779B97F4A7C15L^(long)tz*0xC2B2AE3D27D4EB4FL);
        Haulout best=null;double rank=Double.MAX_VALUE;
        for(int j=0;j<TILE/LATTICE;j++) for(int i=0;i<TILE/LATTICE;i++) {
            int x=x0+i*LATTICE+LATTICE/2,z=z0+j*LATTICE+LATTICE/2;
            // A custom planet can end partway through a tile. Only its own half-open
            // interval contributes sites. The adjacent copy supplies the remainder.
            if(x< -half||x>=half||z< -half||z>=half) continue;
            var s=model.column(x,z);
            double above=s.height()-model.config.seaLevel();
            if(above<0||above>MobSpawns.HAUL_OUT_TOP) continue;
            if(!MobSpawns.walrusCoastColumn(model,x,z)) continue;
            double r=Noise.unit(seed^((long)i*31+j));
            if(r<rank) {rank=r;best=new Haulout(x,z,2*Math.PI*Noise.unit(seed^0x5EL),seed);}
        }
        return Optional.ofNullable(best);
    }
    /** The haul-outs whose ground can reach a rectangle. */
    static List<Haulout> near(PlanetModel model,int minX,int minZ,int maxX,int maxZ) {
        return near(model.config,minX,minZ,maxX,maxZ,(tx,tz)->haulout(model,tx,tz).orElse(null));
    }
    @FunctionalInterface interface TileLookup {Haulout at(int tx,int tz);}
    static List<Haulout> near(PlanetConfig config,int minX,int minZ,int maxX,int maxZ,TileLookup tiles) {
        int x0=minX-FIELD,z0=minZ-FIELD,x1=maxX+FIELD,z1=maxZ+FIELD;
        var out=new ArrayList<Haulout>();
        if(config.topology()!=PlanetConfig.Topology.WRAPPED) {
            collect(tiles,x0,z0,x1,z1,0,0,out);
            return out;
        }
        int side=config.side(),half=side/2;
        // Split at the planet edges before consulting the tile cache. Translate
        // only the returned centres so the caller still writes local coordinates.
        for(int iz=Math.floorDiv(z0+half,side);iz<=Math.floorDiv(z1+half,side);iz++)
            for(int ix=Math.floorDiv(x0+half,side);ix<=Math.floorDiv(x1+half,side);ix++) {
                int dx=ix*side,dz=iz*side;
                collect(tiles,Math.max(-half,x0-dx),Math.max(-half,z0-dz),
                        Math.min(half-1,x1-dx),Math.min(half-1,z1-dz),dx,dz,out);
            }
        return out;
    }
    private static void collect(TileLookup tiles,int x0,int z0,int x1,int z1,int dx,int dz,List<Haulout> out) {
        for(int tz=Math.floorDiv(z0,TILE);tz<=Math.floorDiv(z1,TILE);tz++)
            for(int tx=Math.floorDiv(x0,TILE);tx<=Math.floorDiv(x1,TILE);tx++) {
                var h=tiles.at(tx,tz);
                if(h==null||h.x()<x0||h.x()>x1||h.z()<z0||h.z()>z1) continue;
                out.add(dx==0&&dz==0?h:new Haulout(h.x()+dx,h.z()+dz,h.bearing(),h.seed()));
            }
    }
    /** How many furrows the herd has worn into a column of a haul-out's ground, 0 where none: on the clam bed, within
     *  the ground, on a row, where the row is not broken. */
    static int furrows(PlanetModel model,Haulout h,int x,int z) {
        double dx=x+.5-h.x(),dz=z+.5-h.z();
        if(dx*dx+dz*dz>FIELD*FIELD) return 0;
        double cb=Math.cos(h.bearing()),sb=Math.sin(h.bearing());
        double along=dx*cb+dz*sb,across=-dx*sb+dz*cb;
        // Rows across the bed, bent a little so no row is a ruled line.
        double row=across/ROW+.35*Noise.value(h.seed()^0x71L,along/17,0,across/17);
        double f=row-Math.floor(row);
        if(Math.abs(f-.5)>LANE) return 0;
        // Broken where the animals stopped and moved on.
        if(Noise.value(h.seed()^0x72L,along/7.5,0,Math.floor(row)*3.1)<BROKEN) return 0;
        if(model.config.topology()==PlanetConfig.Topology.WRAPPED) {
            int side=model.config.side(),half=side/2;
            x=Math.floorMod(x+half,side)-half;
            z=Math.floorMod(z+half,side)-half;
        }
        if(!MobSpawns.clamBedColumn(model,x,z)) return 0;
        return 1+(int)(Noise.unit(Noise.mix(h.seed()^((long)x*0x9E3779B97F4A7C15L)^((long)z*0xC2B2AE3D27D4EB4FL)))*3);
    }

    interface Store {
        BlockState get(int x,int y,int z);
        void set(int x,int y,int z,BlockState state);
    }
    /** Lays the furrows of every ground reaching a 16 by 16 chunk: on the floor, into the sea's own standing water. */
    static void build(PlanetModel model,int minX,int minZ,int bottom,Store store) {
        var grounds=near(model,minX,minZ,minX+15,minZ+15);
        if(grounds.isEmpty()) return;
        int sea=model.config.seaLevel();
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int bx=minX+x,bz=minZ+z,worn=0;
            for(var h:grounds) worn=Math.max(worn,furrows(model,h,bx,bz));
            if(worn==0) continue;
            // The floor: the first block under the sea's water that is not water.
            int y=sea;
            while(y>bottom&&store.get(bx,y,bz).is(Blocks.WATER)) y--;
            // On the floor UNDER the sea, never at its surface, where a furrow would stand in the one block of water a
            // shore's own air can be beside.
            if(y+1>=sea||y<=bottom) continue;
            var over=store.get(bx,y+1,bz);
            if(!over.is(Blocks.WATER)||!over.getFluidState().isSource()||!store.get(bx,y,bz).isSolid()) continue;
            store.set(bx,y+1,bz,WorldgenContent.SEABED_FURROWS.defaultBlockState()
                    .setValue(SeabedFurrowsBlock.FURROWS,Math.min(SeabedFurrowsBlock.MAX,worn))
                    .setValue(SeabedFurrowsBlock.WATERLOGGED,true));
        }
    }
}
