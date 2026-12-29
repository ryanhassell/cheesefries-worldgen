package org.realisticworldgen.fabric;

import java.util.BitSet;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;
import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;
import org.realisticworldgen.planet.CubeAtlas;
import org.realisticworldgen.planet.Deposit;
import org.realisticworldgen.planet.Deposits;
import org.realisticworldgen.planet.Deposits.Ore;
import org.realisticworldgen.planet.Fumaroles;
import org.realisticworldgen.planet.HostOres;
import org.realisticworldgen.planet.Lithology;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.RockFamily;
import org.realisticworldgen.planet.Soil;

/** Worker-only search of the planet's original geology. No chunks, registries or level access.
 * As with /planet locate, a later cave, decoration or excavation is not part of this prediction. */
final class ProspectingLocator {
    private static final int TILE=Deposits.TILE;
    // PlanetChunkGenerator paints this many distinct beds, plus the height of the local scarp.
    private static final int COVER=40;

    static MineralSurvey.Find find(PlanetModel model,BlockPos origin,Ore ore,BooleanSupplier cancelled) {
        return find(model,origin,ore,cancelled,List.of());
    }

    static MineralSurvey.Find find(PlanetModel model,BlockPos origin,Ore ore,BooleanSupplier cancelled,
                                   List<BlockPos> exhausted) {
        return find(model,origin,ore,cancelled,exhausted,null);
    }

    // Snapshot only. The worker must never consult the live border or load terrain.
    // Compare block centres just like MineralSurvey.Ground.inside, including fractional edges.
    record Bounds(double minX,double maxX,double minZ,double maxZ) {
        boolean contains(int x,int z) {return overlaps(x,x,z,z);}
        boolean overlaps(int left,int right,int north,int south) {
            return right+.5>=minX&&left+.5<maxX&&south+.5>=minZ&&north+.5<maxZ;
        }
    }

    static MineralSurvey.Find find(PlanetModel model,BlockPos origin,Ore ore,BooleanSupplier cancelled,
                                   List<BlockPos> exhausted,Bounds bounds) {
        if(cancelled.getAsBoolean()||ore==null||Deposits.Type.carrying(ore).isEmpty()) return null;
        var deposits=Deposits.of(model);
        if(cancelled.getAsBoolean()) return null;
        return new ProspectingLocator(model,origin,ore,deposits,cancelled,exhausted,bounds).search();
    }

    // A null body denotes a rectangle of siting tiles, otherwise an ore body's block columns.
    private record Area(Deposit body,int left,int right,int north,int south,double lower) {}
    private final PriorityQueue<Area> open=new PriorityQueue<>(Comparator.comparingDouble(Area::lower));
    private final PlanetModel model;
    private final PlanetSites.Query query;
    private final Ore ore;
    private final Deposits deposits;
    private final BitSet hosts;
    private final BooleanSupplier cancelled;
    private final List<BlockPos> exhausted;
    private final Bounds bounds;
    private final int side;
    private final boolean wrapped,contacts;
    private MineralSurvey.Find best;
    // Prefer dry ground, then the table's survey depth, then a standard paper centre.
    // Neither a deep-only deposit nor a deposit straddling a map seam is "absent".
    private static final int WET=4,DEEP=2,EDGE=1;
    private int quality=Integer.MAX_VALUE;
    private double distance=Double.POSITIVE_INFINITY;

    private ProspectingLocator(PlanetModel model,BlockPos origin,Ore ore,Deposits deposits,BooleanSupplier cancelled,
                               List<BlockPos> exhausted,Bounds bounds) {
        this.bounds=bounds;
        this.exhausted=exhausted;
        this.model=model;
        this.ore=ore;
        this.deposits=deposits;
        this.cancelled=cancelled;
        side=model.config.side();
        wrapped=model.config.topology()==PlanetConfig.Topology.WRAPPED;
        query=new PlanetSites.Query(model,origin.getX()+.5,origin.getZ()+.5,Double.POSITIVE_INFINITY,1,Long.MAX_VALUE);
        hosts=deposits.hostCellSet(ore);
        // Deposits.aureoleBodies sites these in the intrusion's tile, sometimes OUTSIDE
        // the cell or even the tile of the resulting body. The ordinary host gate can miss them.
        contacts=switch(ore) {
            case IRON,COPPER,LEAD,ZINC,RUBY,LAPIS,EMERALD -> true;
            default -> false;
        };
    }

    private MineralSurvey.Find search() {
        for(var body:deposits.guaranteed()) offer(body);
        if(!hosts.isEmpty()||contacts) for(int face=0;face<model.config.faces();face++) {
            int x=model.config.faces()==1?-side/2:(int)CubeAtlas.originX(side,face);
            int z=model.config.faces()==1?-side/2:(int)CubeAtlas.originZ(side,face);
            enqueue(null,x,x+side-1,z,z+side-1);
        }
        while(!open.isEmpty()) {
            if(cancelled.getAsBoolean()) return null;
            var a=open.remove();
            if(quality==0&&a.lower>=distance) break;
            if(a.body==null) {
                if(!contacts&&!gated(a)) continue;
                int tx=Math.floorDiv(a.left,TILE),tz=Math.floorDiv(a.north,TILE);
                if(tx==Math.floorDiv(a.right,TILE)&&tz==Math.floorDiv(a.south,TILE)) {
                    if(!contacts||gated(a)||deposits.aureoles(tx,tz).length>0)
                        for(var body:deposits.tile(tx,tz)) offer(body);
                    continue;
                }
            } else if(a.right-a.left<8&&a.south-a.north<8) {
                for(int z=a.north;z<=a.south;z++) for(int x=a.left;x<=a.right;x++) {
                    if(cancelled.getAsBoolean()) return null;
                    probe(a.body,x,z);
                }
                continue;
            }
            // Split tiles on tile boundaries, then bodies on block boundaries.
            int step=a.body==null?TILE:1;
            int x0=Math.floorDiv(a.left,step),x1=Math.floorDiv(a.right,step);
            int z0=Math.floorDiv(a.north,step),z1=Math.floorDiv(a.south,step);
            if(x1-x0>=z1-z0) {
                int cut=(x0+(x1-x0)/2+1)*step;
                enqueue(a.body,a.left,cut-1,a.north,a.south);
                enqueue(a.body,cut,a.right,a.north,a.south);
            } else {
                int cut=(z0+(z1-z0)/2+1)*step;
                enqueue(a.body,a.left,a.right,a.north,cut-1);
                enqueue(a.body,a.left,a.right,cut,a.south);
            }
        }
        return cancelled.getAsBoolean()?null:best;
    }

    // Same coarse gate as PlanetSites.depositSites, applied to whole tiles without
    // rebuilding the same list once for every overlapping cell. Never mutate the cached set.
    private boolean gated(Area a) {
        var grid=model.grid;
        // CubeAtlas.columnCentre already adds half a block on the cube.
        double end=model.config.topology()==PlanetConfig.Topology.CUBE?.499999:.999999;
        int first=grid.cellAt(a.left,a.north),last=grid.cellAt(a.right+end,a.south+end);
        int width=grid.x(last)-grid.x(first);
        for(int start=first;start<=last;start+=grid.n) {
            int cell=hosts.nextSetBit(start);
            if(cell<0||cell>last) break;
            if(cell<=start+width) return true;
        }
        return false;
    }

    private void offer(Deposit body) {
        if(!body.type.carries(ore)||body.type==Deposits.Type.KIMBERLITE_PIPE&&body.c<=0) return;
        enqueue(body,body.minX,body.maxX,body.minZ,body.maxZ);
    }

    // Minimum possible distance to any block centre, using /locate's nearest image.
    // Deposits.near looks less than one full tile beyond the requested block in each axis.
    private void enqueue(Deposit body,int left,int right,int north,int south) {
        int pad=body==null?TILE:0;
        // A body may extend in from the next siting tile. Wrapped images need canonical checks below.
        if(bounds!=null&&!wrapped&&!bounds.overlaps(left-pad,right+pad,north-pad,south+pad))return;
        var centre=query.image((left+right+1)*.5,(north+south+1)*.5);
        double dx=Math.max(0,Math.abs(centre[0]-query.x())-(right-left)*.5-pad);
        double dz=Math.max(0,Math.abs(centre[1]-query.z())-(south-north)*.5-pad);
        double lower=Math.hypot(dx,dz);
        if(quality!=0||lower<distance) open.add(new Area(body,left,right,north,south,lower));
    }

    private int canonical(int p) {
        return wrapped?Math.floorMod(p+side/2,side)-side/2:p;
    }

    private void probe(Deposit body,int bx,int bz) {
        int x=canonical(bx),z=canonical(bz);
        if(model.config.topology()==PlanetConfig.Topology.CUBE) {
            if(CubeAtlas.faceAt(side,x+.5,z+.5)<0) return;
        } else if(x< -side/2||x>=side/2||z< -side/2||z>=side/2) return;
        if(bounds!=null&&!bounds.contains(x,z))return;
        // A marker identifies a column. Exclude every image and body at that X.
        for(int i=0;i<exhausted.size();i++) {
            var old=exhausted.get(i);
            if(old.getX()==x&&old.getZ()==z)return;
        }
        double range=query.distance(x+.5,z+.5);
        int base=MineralSurvey.onPaper(x)&&MineralSurvey.onPaper(z)?0:EDGE;
        if(base>quality||base==quality&&range>=distance) return;
        PlanetModel.Sample column=null;
        int top=0,minDepth=1,reach=-1;
        for(int y=body.maxY;y>=body.minY;y--) {
            if(!MineralSurvey.matches(body,bx,y,bz,ore)) continue;
            if(column==null) {
                if(!body.promoted&&!body.type.hosts.contains(model.geology.at(x+.5,z+.5))) return;
                column=model.column(x,z);
                top=column.top(model.config.seaLevel());
                if(Double.isFinite(column.water())&&column.water()>top) base+=WET;
                minDepth=Math.max(1,Surfaces.sandDepth(column));
            }
            int depth=top-y;
            if(depth<minDepth) continue;
            int rank=base+(depth>MineralSurvey.DEPTH?DEEP:0);
            if(rank>quality||rank==quality&&range>=distance) return;
            if(reach<0&&(depth<Soil.MAX_DEPTH||depth>=COVER&&country(body))) {
                double w=model.column(x-4,z).height(),e=model.column(x+4,z).height();
                double n=model.column(x,z-4).height(),s=model.column(x,z+4).height();
                reach=COVER+(int)Math.max(0,column.height()-Math.min(Math.min(w,e),Math.min(n,s)));
                if(depth<Soil.MAX_DEPTH&&Fumaroles.dryGround(model.config.seaLevel(),column.height(),column.water())) {
                    double slope=Math.max(Math.abs(e-w),Math.abs(s-n))/8;
                    minDepth=Math.max(minDepth,Soil.blocks(slope,column.temperature(),column.moisture(),column.uplift(),model.seed,x,z));
                    if(depth<minDepth) continue;
                }
            }
            if(!host(body,ore,x,y,z,top,reach)||!owns(body,x,y,z,top,reach)) continue;
            best=new MineralSurvey.Find(ore,new BlockPos(x,top,z),depth);
            distance=range;
            quality=rank;
            return;
        }
    }

    // DepositBlocks lays in type/seed order. Require the exact canonical block to
    // occur in that query too (especially for a shifted body crossing a seam).
    private boolean owns(Deposit body,int x,int y,int z,int top,int reach) {
        for(var d:deposits.near(x,z,x,z)) {
            if(d.seed==body.seed&&d.type==body.type&&MineralSurvey.matches(d,x,y,z,ore)) return true;
            var part=d.partAtDepth(x,y,z,top-y);
            if(part==Deposits.Part.NONE||part==Deposits.Part.AMBER) continue;
            if(!d.promoted&&!d.type.hosts.contains(model.geology.at(x+.5,z+.5))) continue;
            if(d.type.fossil()&&!d.type.units.contains(model.lithology.unit(x,z,y))) continue;
            if(country(d)) {
                if(part==Deposits.Part.GANGUE&&d.type!=Deposits.Type.PEGMATITE_EMERALD
                        &&d.type!=Deposits.Type.FLUORITE_VEIN) continue;
                var kind=part==Deposits.Part.SECOND?d.type.second:d.type.ore;
                if((part==Deposits.Part.ORE||part==Deposits.Part.SECOND)&&!host(d,kind,x,y,z,top,reach)) continue;
            }
            return false;
        }
        return false;
    }

    private static boolean country(Deposit body) {
        return switch(body.type) {
            case COAL_SEAM,REDBED_COPPER,IRON_CRUST,PEGMATITE_EMERALD -> true;
            default -> !body.type.rowUnits.isEmpty();
        };
    }

    // Use the actual bed for a country-rock ore. In particular a platinum reef's
    // outline can run far beyond the peridotite it needs, including below the painted beds.
    private boolean host(Deposit body,Ore kind,int x,int y,int z,int top,int reach) {
        if(body.promoted||!country(body)) return true;
        if(top-y>=(reach<0?COVER:reach)) return kind.isOriginal();
        var profile=model.lithology.profile(x,z);
        var unit=profile.at(y);
        if(!body.type.rowUnits.isEmpty()&&!body.type.rowUnits.contains(unit)) return false;
        var marble=deposits.marbleColumn(x,z,top,profile);
        if(marble!=null&&marble.marbleAt(y,unit)) return kind==Ore.EMERALD;
        if(!body.type.rowUnits.isEmpty()) return true;
        var family=RockFamily.expandedBed(profile,y)?RockFamily.of(unit,model.geology.at(x,z)):null;
        String rock=family!=null?(family.newRock?"realistic_worldgen:":"minecraft:")+family.id():switch(unit) {
            case GNEISS,GREYWACKE -> HostOres.STONE;
            case LIMESTONE -> "minecraft:calcite";
            case KARST -> "realistic_worldgen:karst";
            case GRANITE,DIORITE,ANDESITE,DEEPSLATE,TUFF,BASALT -> "minecraft:"+RockFamily.original(unit).id();
            case DOLERITE -> "realistic_worldgen:dolerite";
            case BRECCIA -> "minecraft:blackstone";
            case MUDSTONE -> "minecraft:terracotta";
            case SANDSTONE -> "minecraft:sandstone";
            case RED_SANDSTONE -> "minecraft:red_sandstone";
            case SERPENTINITE -> "realistic_worldgen:serpentinite";
            case PERIDOTITE -> "realistic_worldgen:peridotite";
            case DOLOMITE -> "realistic_worldgen:limestone";
            default -> null;
        };
        return HostOres.id(kind,rock)!=null;
    }
}
