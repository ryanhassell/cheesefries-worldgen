package org.realisticworldgen.fabric;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.planet.*;

/** SB-HM3. One weathered outcrop on a convex hard-rock moor crest, with a fan of
 *  broken rock below it. Plans read the model and biome law only. The last step
 *  checks actual post-carver support, and only in the chunk being generated. */
final class MoorTors {
    static final Identifier MOOR=Identifier.parse("realistic_worldgen:heather_moor");
    // A peak is at most 26 blocks from the cell centre on either axis. A rock
    // can reach 36 blocks down the slope, with 5 blocks of scatter and radius.
    static final int REACH=72;
    record Crest(int x,int y,int z,int score) {}
    record Run(double dx,double dz,int length) {}
    record Column(int x,int z,int ground,int top,boolean debris) {}
    record Site(Crest crest,Run run,Lithology.Unit unit,List<Column> columns) {}

    // Generator-local and bounded. No chunks, levels, registries or block states in a plan.
    private final Map<Integer,Optional<Site>> cache=new LinkedHashMap<>();
    private PlanetModel owner;

    private Optional<Site> at(PlanetModel m,PlanetBiomeSource source,int cell) {
        synchronized(cache) {
            if(m!=owner) {cache.clear();owner=m;}
            var held=cache.get(cell);
            if(held!=null) return held;
        }
        var result=Optional.ofNullable(plan(m,source,cell));
        synchronized(cache) {
            if(m==owner) {
                if(cache.size()>=64) cache.remove(cache.keySet().iterator().next());
                cache.put(cell,result);
            }
        }
        return result;
    }

    static boolean hard(Lithology.Unit u) {return u==Lithology.Unit.GRANITE||u==Lithology.Unit.GNEISS;}

    /** Cheap upland envelope, like the moor locator. The survey and each rock
     *  still have to pass the actual moor rule and the block biome below. */
    static boolean candidate(PlanetModel m,int cell) {
        if(m.height(cell)<=m.config.seaLevel()||m.relief(cell)<35||m.relief(cell)>255) return false;
        var g=m.grid;
        double u=g.u(cell),v=g.v(cell);
        double rain=m.regionalMoisture(0,u,v,m.continental(cell));
        if(rain<.47||rain>PeatBogs.RAIN_FULL+.03||Pressure.of(m).landness(0,u,v)>.78
                ||PeatBogs.band(m.ecoregions().thermal(0,u,v,m.height(cell)))<=0) return false;
        var c=g.block(0,g.x(cell),g.z(cell));
        return hard(m.lithology.unit(c[0],c[1],Math.floor(m.height(cell))));
    }

    private static boolean exposed(PlanetModel m,int cell) {
        if(!candidate(m,cell)) return false;
        var grid=m.grid;
        var c=grid.block(0,grid.x(cell),grid.z(cell));
        int x=((int)Math.floor(c[0])&~3)+2,z=((int)Math.floor(c[1])&~3)+2;
        int count=0;
        for(int i=0;i<5;i++) {
            int a=x+(i==1?16:i==2?-16:0),b=z+(i==3?16:i==4?-16:0);
            var s=m.column(a,b);
            if(MoorDeltaBiomes.moor(m,a,b,s)&&hard(m.lithology.unit(a,b,Math.floor(s.height())))&&++count>=2) return true;
        }
        return false;
    }

    /** Compete within the exposed rock belt. Higher cold peaks outside it
     *  would otherwise suppress the entire moor on small planets. */
    static boolean winner(PlanetModel m,int cell) {
        if(!exposed(m,cell)) return false;
        double pitch=m.config.cellWidth();
        int range=(int)(200/pitch);
        for(int i=-range;i<=range;i++) for(int j=-range;j<=range;j++) {
            if(i==0&&j==0||Math.hypot(i,j)*pitch>200) continue;
            int other=m.grid.neighbor(cell,i,j);
            if((m.height(other)>m.height(cell)||m.height(other)==m.height(cell)&&other<cell)
                    &&exposed(m,other)) return false;
        }
        return true;
    }

    private record Ground(PlanetModel model,BiomeManager zoom) {
        int y(int x,int z) {return model.column(x,z).top(model.config.seaLevel());}
        boolean moor(int x,int z) {
            var m=model;
            var s=m.column(x,z);
            int y=s.top(m.config.seaLevel());
            if(!MoorDeltaBiomes.moor(m,x,z,s)||!hard(m.lithology.unit(x,z,y))) return false;
            var g=m.grid;
            int cell=g.cellAt(x,z);
            if(m.landmarks.site(cell)!=null) {
                var p=g.facePoint(x,z);
                if(m.landmarks.inFootprint(cell,(p.u()+1)*g.n*.5-.5,(p.v()+1)*g.n*.5-.5)) return false;
            }
            var pos=new BlockPos(x,y,z);
            return zoom.getNoiseBiome(x>>2,y>>2,z>>2).is(MOOR)
                    &&zoom.getBiome(pos).is(MOOR)&&zoom.getBiome(pos.above()).is(MOOR);
        }
    }
    private static List<Crest> crests(Ground g,int cx,int cz) {
        var out=new ArrayList<Crest>();
        for(int x=cx-24;x<=cx+24;x+=4) for(int z=cz-24;z<=cz+24;z+=4) {
            int y=g.y(x,z);
            int e=y-g.y(x+4,z),w=y-g.y(x-4,z),n=y-g.y(x,z-4),s=y-g.y(x,z+4);
            int convex=e+w+n+s;
            // A spine can rise gently along its strike. Reject steep banks and bowls.
            if(convex<2||Math.min(Math.min(e,w),Math.min(n,s)) < -2
                    ||Math.max(Math.max(e,w),Math.max(n,s))>5||!g.moor(x,z)) continue;
            if(!g.moor(x+3,z)||!g.moor(x-3,z)||!g.moor(x,z+3)||!g.moor(x,z-3)) continue;
            int crossFall=Math.abs(e-w)+Math.abs(n-s);
            out.add(new Crest(x,y,z,2*y+convex-3*crossFall));
        }
        out.sort(Comparator.comparingInt(Crest::score).reversed());
        return out;
    }

    private static Run downhill(Ground g,Crest p,long seed) {
        Run best=null;
        int score=0;
        double angle=Noise.unit(seed)*Math.PI;
        for(int i=0;i<16;i++,angle+=Math.PI/8) {
            double dx=Math.cos(angle),dz=Math.sin(angle);
            int last=p.y;
            for(int d=4;d<=36;d+=4) {
                int x=p.x+(int)Math.round(d*dx),z=p.z+(int)Math.round(d*dz);
                int y=g.y(x,z);
                if(y>last+2||last-y>6||!g.moor(x,z)) break;
                last=y;
                int fall=p.y-y;
                if(d<24||fall<3) continue;
                int quality=d+Math.min(12,fall)-Math.abs(fall-d/3);
                if(quality>score) {best=new Run(dx,dz,d);score=quality;}
            }
        }
        return best;
    }

    static Site plan(PlanetModel m,PlanetBiomeSource source,int cell) {
        if(!winner(m,cell)) return null;
        var grid=m.grid;
        var c=grid.block(0,grid.x(cell),grid.z(cell));
        if(Math.max(Math.abs(c[0]),Math.abs(c[1]))+REACH>=m.config.side()/2.) return null;
        var g=new Ground(m,new BiomeManager(source.createResolver(null),BiomeManager.obfuscateSeed(m.seed)));
        int tried=0;
        for(var p:crests(g,((int)Math.floor(c[0])&~3)+2,((int)Math.floor(c[1])&~3)+2)) {
            if(++tried>6) break;
            long seed=Noise.mix(m.seed^0x484D33544F52L^((long)p.x<<32)^(p.z&0xffffffffL));
            var run=downhill(g,p,seed);
            if(run==null) continue;
            var site=shape(g,p,run,seed,cell);
            if(site!=null) return site;
        }
        return null;
    }

    private static Site shape(Ground g,Crest p,Run run,long seed,int cell) {
        var rng=new SplittableRandom(seed);
        var unit=g.model.lithology.unit(p.x,p.z,p.y);
        var rock=new LinkedHashMap<Long,Column>();
        int rise=Math.clamp((int)Math.round(g.model.relief(cell)/36)+rng.nextInt(3,6),5,11);
        double strike=Math.PI*rng.nextDouble(),cos=Math.cos(strike),sin=Math.sin(strike);
        double major=rng.nextDouble(4.8,7.2),minor=rng.nextDouble(3.2,4.6);
        double joint=rng.nextDouble(-2,2),skew=rng.nextDouble(-.35,.35);
        double cross=rng.nextDouble(-2.2,2.2);
        int lower=rng.nextInt(2,Math.min(5,rise-1));
        int middle=rise-lower>=4?rise-rng.nextInt(2,Math.min(5,rise-lower-1)):rise;
        double slip=rng.nextDouble(-1.4,1.4),shift=rng.nextDouble(-.85,.85);

        // Round the corners of each sheet and move its weathering front.
        // A vertical joint can cut back to the low sill. Every higher slab
        // sits on the same column of rock, even over a steep patch of soil.
        for(int i=-9;i<=9;i++) for(int j=-9;j<=9;j++) {
            int x=p.x+i,z=p.z+j;
            double u=i*cos+j*sin,v=j*cos-i*sin;
            double wear=.22*Noise.value(seed+1,x/2.4,0,z/2.4);
            double split=u-joint+skew*v;
            int level=0;
            for(int layer=0;layer<3;layer++) {
                double a=Math.abs(u-layer*slip*.65)/(major-layer*.92);
                double b=Math.abs(v-layer*shift*.65)/(minor-layer*.63);
                if(a*a*a+b*b*b>1+wear) break;
                if(layer>0&&(Math.abs(split)<.51||split>0&&Math.abs(v-cross)<.48)) break;
                level=layer==0?lower:layer==1?middle:rise;
                if(level==rise) break;
            }
            if(level==0) continue;
            int floor=g.y(x,z);
            int top=p.y+level;
            if(Math.abs(split)<.37) top=p.y+1;
            if(split<0) top-=1;
            if(top<=floor||p.y-floor>5||top-floor>14||!g.moor(x,z)) continue;
            rock.put(BlockPos.asLong(x,0,z),new Column(x,z,floor,top,false));
        }
        if(rock.size()<32) return null;
        int crown=0;
        for(var c:rock.values()) if(c.top>=p.y+4) crown++;
        if(crown<12) return null;
        int body=rock.size(),end=0;
        // Broken ledges just below the stack give way to isolated, smaller fragments.
        double bend=rng.nextDouble(-2.5,2.5);
        for(double d=5;d<=run.length+.5;d+=rng.nextDouble(1.0,2.35)+d*.034) {
            double spread=d/run.length;
            double side=Math.sin(spread*Math.PI)*bend+rng.nextDouble(-2.6,2.6);
            int x=p.x+(int)Math.round(d*run.dx-side*run.dz);
            int z=p.z+(int)Math.round(d*run.dz+side*run.dx);
            int size=spread<.45?rng.nextInt(2,4):spread<.76?rng.nextInt(1,3):1;
            int y=g.y(x,z);
            if(y>=p.y&&d>10) continue;
            for(int i=-1;i<=1;i++) for(int j=-1;j<=1;j++) {
                int distance=Math.abs(i)+Math.abs(j);
                if(distance>0&&(size==1||distance==2||size==2&&rng.nextDouble()<.65)) continue;
                int a=x+i,b=z+j,floor=g.y(a,b);
                int h=y+size-distance-floor;
                if(h<1||h>3||!g.moor(a,b)) continue;
                var next=new Column(a,b,floor,floor+h,true);
                if(rock.putIfAbsent(BlockPos.asLong(a,0,b),next)==null) end=Math.max(end,(int)Math.round(d));
            }
        }
        if(end<24||rock.size()<body+9) return null;
        return new Site(p,run,unit,weather(rock));
    }

    /** A corner that has lost its neighbours weathers faster than a continuous
     *  sheet. Read the entire original outline, including across chunk edges. */
    static List<Column> weather(Map<Long,Column> rock) {
        var worn=new ArrayList<Column>(rock.size());
        for(var c:rock.values()) {
            int height=c.top-c.ground;
            if(!c.debris&&height>3) {
                int open=0;
                for(int i=-1;i<=1;i++) for(int j=-1;j<=1;j++) {
                    var other=rock.get(BlockPos.asLong(c.x+i,0,c.z+j));
                    if(other==null||other.debris||other.top<c.top-2) open+=i*j==0?2:1;
                }
                if(open>=4) {
                    int loss=Math.min(height-2,1+(open-4)/2+Math.max(0,height-6)/2);
                    c=new Column(c.x,c.z,c.ground,c.top-loss,false);
                }
            }
            worn.add(c);
        }
        return List.copyOf(worn);
    }

    void place(PlanetModel m,PlanetBiomeSource source,ChunkAccess chunk,LandBoulderBlocks.Palette palette) {
        if(m.config.topology()!=PlanetConfig.Topology.BOUNDED||m.config.cellWidth()<64
                ||!source.moorDeltaClaimsEnabled()||!source.hasHeatherMoor()
                ||!(chunk instanceof ProtoChunk proto)||chunk.isUpgrading()
                ||!proto.getHighestGeneratedStatus().isBefore(ChunkStatus.FULL)
                ||!chunk.getAllStarts().isEmpty()||!chunk.getBlockEntitiesPos().isEmpty()) return;
        for(var refs:chunk.getAllReferences().values()) if(!refs.isEmpty()) return;
        boolean moor=false;
        for(var section:chunk.getSections()) {
            if(section.getBiomes().maybeHas(h->h.is(MOOR))) {moor=true;break;}
        }
        if(!moor) return;
        int x=chunk.getPos().getMinBlockX(),z=chunk.getPos().getMinBlockZ();
        var grid=m.grid;
        int from=grid.cellAt(x-REACH,z-REACH),to=grid.cellAt(x+15+REACH,z+15+REACH);
        for(int i=grid.x(from);i<=grid.x(to);i++) for(int j=grid.z(from);j<=grid.z(to);j++) {
            var site=at(m,source,grid.index(0,i,j));
            if(site.isPresent()) lay(site.get(),chunk,palette,m.seed);
        }
    }

    private static boolean ground(BlockState s,BlockState stone) {
        return s==stone||s.is(Blocks.STONE)||s.is(Blocks.GRANITE)||s.is(Blocks.DIRT)
                ||s.is(Blocks.COARSE_DIRT)||s.is(Blocks.GRASS_BLOCK)||s.is(Blocks.PODZOL);
    }

    static void lay(Site site,ChunkAccess chunk,LandBoulderBlocks.Palette palette,long seed) {
        int x0=chunk.getPos().getMinBlockX(),z0=chunk.getPos().getMinBlockZ();
        var pos=new BlockPos.MutableBlockPos();
        for(var c:site.columns) {
            int x=c.x,z=c.z,y=c.ground;
            if(x<x0||z<z0||x>x0+15||z>z0+15||y-2<=chunk.getMinY()||c.top>=chunk.getMaxY()) continue;
            if(Heights.top(chunk,Heightmap.Types.WORLD_SURFACE_WG,x-x0,z-z0)!=y
                    ||!chunk.getBiome(x,y,z).is(MOOR)||!chunk.getBiome(x,y+1,z).is(MOOR)) continue;
            BlockState stone=palette.rock(site.unit,seed,x,y,z);
            if(!stone.isSolidRender()||!stone.getFluidState().isEmpty()||stone.hasBlockEntity()) continue;
            boolean safe=true;
            for(int h=y-2;h<=c.top;h++) {
                var state=chunk.getBlockState(pos.set(x,h,z));
                if(h<=y?!ground(state,stone):!state.is(Blocks.AIR)) {safe=false;break;}
            }
            if(safe) for(int h=y+1;h<=c.top;h++) chunk.setBlockState(pos.set(x,h,z),stone,0);
        }
    }
}
