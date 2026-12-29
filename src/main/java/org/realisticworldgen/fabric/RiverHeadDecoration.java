package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BubbleColumnBlock;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.MultifaceBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.material.Fluids;
import org.realisticworldgen.planet.CaveRivers;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.RiverNetwork;
import org.realisticworldgen.planet.riverform.Headwaters;
import org.realisticworldgen.planet.riverform.RiverFeatures;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/** RR-10 (RIVER-REALISM 3.7 and 3.8). THE BLOCKS OF A RIVER'S HEAD: what a spring, a seep, a snowmelt hollow, a glacier apron, a lake
 *  outlet, a headcut or a dry gully looks like once the sampler (RR-8, RR-9) has made its ground and water, and the boil pool in
 *  front of a cave river's resurgence mouth. Vanilla blocks and the one mod block {@code spring_vent} only; no soul sand.
 *
 *  <p>HOW. The terrain says where the pool, the meadow, the hollow or the groove is; this pass reads the blocks the generator has
 *  already laid and DRESSES them. It is a pure function of (the site, the column and the blocks of the column itself): a column's
 *  result never depends on the chunk it is decorated in or on the order of the chunks, because it writes only inside its own
 *  column and reads another column only for water (which this pass never removes) and for the formed ground height from the model
 *  (never from a block another chunk may or may not have decorated yet).
 *
 *  <p>WATER. Nothing is written into standing water except the BED (the top solid block under it), the {@code spring_vent} there
 *  and the {@code bubble_column[drag=false]} in the water directly above the vent. Plants, boulders and stone go on dry ground.
 *
 *  <p>SWITCHES. With {@code RiverFormOptions.headwaters} off there is no {@link Headwaters} source and the pass does nothing, so
 *  the world is {@code main}'s bit for bit. */
public final class RiverHeadDecoration {
    /** A block grid the pass reads and writes: the chunk generator's level, or a test's map. */
    public interface Canvas {
        BlockState get(int x,int y,int z);
        /** Silently ignores a height outside the world. */
        void set(int x,int y,int z,BlockState state);
    }
    /** The model's formed ground: the estimated top solid block of a column, pure and chunk independent. */
    public interface Ground {
        int top(int x,int z);
    }
    /** One head, in BLOCK coordinates. {@code look} is the realised terrain look (null where the head has none: a lake outlet, a
     *  shallow runoff hollow); {@code lx/lz} are the rill line from its downstream end (index 0) to its source, {@code wet} the index of
     *  the wet start; {@code (cx, cz)} the look's centre, {@code (ux, uz)} the unit upslope heading. */
    public record Site(long seed,int head,RiverNetwork.Source source,RiverFeatures.Kind look,boolean fallback,
                       double cx,double cz,double radius,int level,double ux,double uz,double extra,
                       double[] lx,double[] lz,int wet,boolean seep,double seepX,double seepZ,double pocket,
                       double temperature,double moisture,double arid) {
        boolean warm() {return temperature>=.55;}
        boolean cold() {return temperature<.3;}
    }
    /** The boil pool in front of one resurging cave-river mouth (3.8): lined where water stands, lined dry where it does not (no water is placed). */
    public record Boil(long seed,long id,double cx,double cz,double radius) {}

    private static final double STEP=Headwaters.STEP;
    private static final long A=0x9e3779b97f4a7c15L,B=0x632be59bd9b4e019L,C=0x85157af5d66d8415L;

    // ---------------------------------------------------------------------------------------------------------------------
    // The pure core: dress the 16 by 16 columns of the chunk whose minimum corner is (minX, minZ).
    // ---------------------------------------------------------------------------------------------------------------------
    public static void decorate(Canvas canvas,Ground ground,int minX,int minZ,List<Site> sites,List<Boil> boils) {
        decorate(canvas,ground,minX,minZ,sites,boils,List.of(),List.of());
    }
    /** SV-8a. The same pass plus the seep-start plans (SeepStart): a head that carries a plan skips main's {@code hollow()} dressing, and each
     *  plan is applied after every site, its own columns of this chunk only, at every wrap offset that reaches the chunk (WRAPPED), leaving
     *  structure columns untouched by plans. Ordinary heads and boils avoid structures at their own height. */
    public static void decorate(Canvas canvas,Ground ground,int minX,int minZ,List<Site> sites,List<Boil> boils,List<SeepStart.Plan> plans,List<BoundingBox> boxes) {
        var planHeads=new java.util.HashSet<Integer>();
        for(var plan:plans) planHeads.add(plan.head);
        var ordered=new ArrayList<>(sites);
        ordered.sort(Comparator.comparingInt(Site::head));
        for(var site:ordered) {
            double[] b=bounds(site);
            if(b[2]<minX||b[0]>minX+15||b[3]<minZ||b[1]>minZ+15) continue;
            int x0=Math.max(minX,(int)Math.floor(b[0])),x1=Math.min(minX+15,(int)Math.ceil(b[2]));
            int z0=Math.max(minZ,(int)Math.floor(b[1])),z1=Math.min(minZ+15,(int)Math.ceil(b[3]));
            boolean seepHead=planHeads.contains(site.head());
            for(int z=z0;z<=z1;z++) for(int x=x0;x<=x1;x++) column(canvas,ground,site,x,z,seepHead,boxes);
        }
        var orderedPlans=new ArrayList<>(plans);
        orderedPlans.sort(Comparator.comparingInt(plan->plan.head));
        for(var plan:orderedPlans) SeepStart.apply(canvas,plan,minX,minZ,boxes);
        for(var boil:boils) {
            double r=boil.radius()+1.5;
            if(boil.cx()+r<minX||boil.cx()-r>minX+15||boil.cz()+r<minZ||boil.cz()-r>minZ+15) continue;
            for(int z=Math.max(minZ,(int)Math.floor(boil.cz()-r));z<=Math.min(minZ+15,(int)Math.ceil(boil.cz()+r));z++)
                for(int x=Math.max(minX,(int)Math.floor(boil.cx()-r));x<=Math.min(minX+15,(int)Math.ceil(boil.cx()+r));x++)
                    boilColumn(canvas,ground,boil,x,z,boxes);
        }
    }

    /** The block box a site can touch: {minX, minZ, maxX, maxZ}. */
    public static double[] bounds(Site s) {
        double reach=switch(s.look()==null?RiverFeatures.Kind.HEADCUT:s.look()) {
            case POOL,KARST_POOL -> s.radius()+3;
            case SEEP_MEADOW,SNOW_HOLLOW,APRON -> s.radius()+2;
            case SEEP -> 6;
            default -> 16;
        };
        double[] b={s.cx()-reach,s.cz()-reach,s.cx()+reach,s.cz()+reach};
        if(s.look()==null||s.look()==RiverFeatures.Kind.SNOW_HOLLOW||s.look()==RiverFeatures.Kind.APRON||s.look()==RiverFeatures.Kind.HEADCUT||s.source()==RiverNetwork.Source.DRY_GULLY) {
            for(int i=0;i<s.lx().length;i++) {
                b[0]=Math.min(b[0],s.lx()[i]-3);b[1]=Math.min(b[1],s.lz()[i]-3);b[2]=Math.max(b[2],s.lx()[i]+3);b[3]=Math.max(b[3],s.lz()[i]+3);
            }
        }
        if(s.seep()) {
            b[0]=Math.min(b[0],s.seepX()-s.pocket()-4);b[1]=Math.min(b[1],s.seepZ()-s.pocket()-4);
            b[2]=Math.max(b[2],s.seepX()+s.pocket()+4);b[3]=Math.max(b[3],s.seepZ()+s.pocket()+4);
        }
        return b;
    }

    // ---- block predicates ---------------------------------------------------------------------------------------------
    static boolean boxed(List<BoundingBox> boxes,int x,int z,int lo,int hi) {
        for(var b:boxes) if(lo<=b.maxY()&&hi>=b.minY()&&x>=b.minX()&&x<=b.maxX()&&z>=b.minZ()&&z<=b.maxZ()) return true;
        return false;
    }

    /** After vanilla features, even an unboxed bed can hold loot. Inspect the state without loading a block entity. */
    static boolean protectedBlock(BlockState s) {
        return !s.isAir()&&(s.hasBlockEntity()||s.is(EruptionWritesLevel.PLAYER_BUILT)||s.is(Blocks.STRUCTURE_VOID)
                ||s.getDestroySpeed(net.minecraft.world.level.EmptyBlockGetter.INSTANCE,BlockPos.ZERO)<0
                ||s.getValueOrElse(net.minecraft.world.level.block.state.properties.BlockStateProperties.WATERLOGGED,false));
    }
    static boolean water(BlockState s) {return s.getFluidState().isSourceOfType(Fluids.WATER)&&!protectedBlock(s);}
    static boolean free(BlockState s) {return s.isAir()||(s.canBeReplaced()&&s.getFluidState().isEmpty()&&!protectedBlock(s));}
    static boolean solid(BlockState s) {
        return !s.isAir()&&s.getFluidState().isEmpty()&&s.isSolid()&&!s.is(Blocks.SNOW)&&!s.is(BlockTags.LEAVES)&&!s.is(BlockTags.LOGS);
    }
    /** Soil a plant takes root in. By block as well as by tag, so a fixture without loaded tags reads the same. */
    static boolean soil(BlockState s) {
        return s.is(Blocks.GRASS_BLOCK)||s.is(Blocks.DIRT)||s.is(Blocks.PODZOL)||s.is(Blocks.COARSE_DIRT)||s.is(Blocks.MOSS_BLOCK)
                ||s.is(BlockTags.DIRT)||s.is(BlockTags.GRASS_BLOCKS);
    }
    /** What sugar cane and dead bushes stand on: soil, mud, sand. */
    static boolean caneBase(BlockState s) {
        return soil(s)||s.is(Blocks.MUD)||s.is(Blocks.SAND)||s.is(Blocks.RED_SAND)||s.is(BlockTags.SAND);
    }
    /** The spring vent block, for the tests (the one place outside the registration that names it). */
    static net.minecraft.world.level.block.Block vent() {return WorldgenContent.SPRING_VENT;}
    static double roll(long seed,int x,int z,int salt) {return Noise.unit(seed^(x*A)^(z*B)^(salt*C));}
    static double vnoise(long seed,double x,double z) {
        double fx=x/3,fz=z/3,ix=Math.floor(fx),iz=Math.floor(fz),tx=fx-ix,tz=fz-iz;
        tx=tx*tx*(3-2*tx);tz=tz*tz*(3-2*tz);
        double a=roll(seed,(int)ix,(int)iz,0x7E5),b=roll(seed,(int)ix+1,(int)iz,0x7E5),c=roll(seed,(int)ix,(int)iz+1,0x7E5),e=roll(seed,(int)ix+1,(int)iz+1,0x7E5);
        return (a+(b-a)*tx)+((c+(e-c)*tx)-(a+(b-a)*tx))*tz;
    }

    /** One column: where the bed is and how deep the water over it stands. */
    private static final class Col {
        final Canvas c;final Ground gd;final Site s;final int x,z;int g,depth;
        Col(Canvas c,Ground gd,Site s,int x,int z) {this.c=c;this.gd=gd;this.s=s;this.x=x;this.z=z;}
        BlockState at(int dy) {return c.get(x,g+dy,z);}
        void put(int dy,BlockState st) {c.set(x,g+dy,z,st);}
        double r(int salt) {return roll(s.seed(),x,z,salt);}
        boolean waterAround(int dy) {
            return water(c.get(x+1,g+dy,z))||water(c.get(x-1,g+dy,z))||water(c.get(x,g+dy,z+1))||water(c.get(x,g+dy,z-1));
        }
    }
    // Vanilla plants are already standing here. The feature pass writes without
    // neighbour updates, so replacing a foot or its soil can strand the top.
    private record Surface(int y,BlockState bed,BlockState cover) {
        boolean tall() {
            return (cover.is(Blocks.TALL_GRASS)||cover.is(Blocks.LARGE_FERN))
                    &&cover.getValue(DoublePlantBlock.HALF)==DoubleBlockHalf.LOWER;
        }

        void finish(Canvas c,int x,int z) {
            boolean pair=tall();
            if(!pair&&!cover.is(Blocks.SHORT_GRASS)&&!cover.is(Blocks.FERN)) return;
            if(c.get(x,y+1,z)==cover) {
                // These four vanilla plants all root on SUPPORTS_VEGETATION.
                var floor=c.get(x,y,z);
                if(floor==bed||floor.is(BlockTags.SUPPORTS_VEGETATION)) return;
                c.set(x,y+1,z,Blocks.AIR.defaultBlockState());
                if(!c.get(x,y+1,z).isAir()) return;
            }
            if(pair) {
                var upper=c.get(x,y+2,z);
                if(upper.is(cover.getBlock())&&upper.getValue(DoublePlantBlock.HALF)==DoubleBlockHalf.UPPER&&free(upper))
                    c.set(x,y+2,z,Blocks.AIR.defaultBlockState());
            }
        }
    }

    /** The surface of a column: the highest solid block with open air or water over it within two blocks of the model's estimate. */
    private static Surface surface(Canvas c,Ground gd,int x,int z) {
        int g0=gd.top(x,z);
        for(int y=g0+1;y>=g0-2;y--) {
            var bed=c.get(x,y,z);
            if(!solid(bed)) continue;
            var above=c.get(x,y+1,z);
            if(BulrushBlock.foot(above)) return null;
            // A frozen bank can be the only water for cane, even outside a protected plot.
            if(bed.is(BlockTags.SUPPORTS_SUGAR_CANE_ADJACENTLY))
                for(var side:Direction.Plane.HORIZONTAL)
                    if(c.get(x+side.getStepX(),y+1,z+side.getStepZ()).is(Blocks.SUGAR_CANE)) return null;
            if(water(above)||free(above)) return protectedBlock(bed)?null:new Surface(y,bed,above);
        }
        return null;
    }
    private static int waterDepth(Canvas c,int x,int g,int z) {
        int n=0;
        while(n<8&&water(c.get(x,g+1+n,z))) n++;
        return n;
    }

    private static void column(Canvas canvas,Ground ground,Site s,int x,int z,boolean seepHead,List<BoundingBox> boxes) {
        var surface=surface(canvas,ground,x,z);
        if(surface==null) return;
        int g=surface.y();
        var col=new Col(canvas,ground,s,x,z);
        col.g=g;col.depth=waterDepth(canvas,x,g,z);
        // Plants and rocks reach two above the bed, bubbles four, karst lichen the step above water.
        int reach=s.look()==RiverFeatures.Kind.KARST_POOL?Math.max(2,col.depth+(int)Math.ceil(s.extra())):4;
        if(boxed(boxes,x,z,g,g+reach)) return;
        double dx=x-s.cx(),dz=z-s.cz(),d=StrictMath.hypot(dx,dz),up=d<1e-9?0:(dx*s.ux()+dz*s.uz())/d;
        var look=s.look();
        if(look==null) {
            if(s.source()==RiverNetwork.Source.LAKE) lakeWeir(col);
            else if(s.source()==RiverNetwork.Source.RUNOFF_UPLAND&&seepHead) {}      // SV-8a: a seep start replaces the fern and carpet speckle
            else if(s.source()==RiverNetwork.Source.RUNOFF_UPLAND||s.source()==RiverNetwork.Source.DRY_GULLY) hollow(col,d);
        } else switch(look) {
            case POOL -> { if(s.fallback()) notch(col,d,up,dx,dz); else pool(col,d,up); }
            case KARST_POOL -> { if(s.fallback()) notch(col,d,up,dx,dz); else karst(col,d,up,dx,dz); }
            case SEEP -> notch(col,d,up,dx,dz);
            case SEEP_MEADOW -> meadow(col,d);
            case SNOW_HOLLOW -> snowHollow(col,d);
            case APRON -> apron(col,d);
            case HEADCUT -> headcut(col,dx,dz);
            default -> {}
        }
        if(s.source()==RiverNetwork.Source.DRY_GULLY) gully(col);
        if(s.seep()) seep(col);
        surface.finish(canvas,x,z);
    }

    // ---- SPRING: a pool of clean sand and gravel with the vent in its floor ------------------------------------------------
    private static void pool(Col k,double d,double up) {
        var s=k.s;
        if(k.depth>=1&&d<=s.radius()+.5) {
            double r=k.r(1);
            boolean clay=vnoise(s.seed(),k.x,k.z)>.68;
            k.put(0,clay?Blocks.CLAY.defaultBlockState():r<.62?Blocks.GRAVEL.defaultBlockState():Blocks.SAND.defaultBlockState());
            // THE VENT: the one column nearest the pool's centre, with the water column the vanilla bubbles ride on.
            if(k.x==(int)Math.floor(s.cx()+.5)&&k.z==(int)Math.floor(s.cz()+.5)) {
                k.put(0,WorldgenContent.SPRING_VENT.defaultBlockState());
                var column=Blocks.BUBBLE_COLUMN.defaultBlockState().setValue(BubbleColumnBlock.DRAG_DOWN,false);
                for(int i=1;i<=Math.min(k.depth,4);i++) if(water(k.at(i))) k.put(i,column);
            }
            return;
        }
        if(k.depth>=1||d<=s.radius()+.5||d>s.radius()+2.5) return;
        if(!solid(k.at(0))) return;
        double r=k.r(2);
        if(up>=.1&&r<.4) {
            k.put(0,Blocks.MOSSY_COBBLESTONE.defaultBlockState());
            if(k.r(3)<.22) {                                              // a boulder, one or two high, plain stone
                int h=k.r(4)<.4?2:1;
                boolean fits=true;
                for(int i=1;i<=h;i++) fits&=free(k.at(i));
                if(fits) for(int i=1;i<=h;i++) k.put(i,Blocks.STONE.defaultBlockState());
            }
            return;
        }
        if(r<.62&&soil(k.at(0))) k.put(0,Blocks.MOSS_BLOCK.defaultBlockState());
        if(s.warm()&&k.r(5)<.4&&caneBase(k.at(0))&&k.waterAround(0)) {    // sugar cane on a warm sand rim
            k.put(0,Blocks.SAND.defaultBlockState());
            int h=k.r(6)<.4?2:1;
            boolean fits=true;
            for(int i=1;i<=h;i++) fits&=free(k.at(i));
            if(fits) for(int i=1;i<=h;i++) k.put(i,Blocks.SUGAR_CANE.defaultBlockState());
            return;
        }
        if(!free(k.at(1))) return;
        if(s.warm()&&vnoise(s.seed()^7,k.x,k.z)>.72&&free(k.at(2))) {      // small dripleaf on a patch of clay
            k.put(0,Blocks.CLAY.defaultBlockState());
            dripleaf(k);
            return;
        }
        if(!soil(k.at(0))) return;
        double p=k.r(7);
        if(p<.16&&free(k.at(2))) doublePlant(k,Blocks.LARGE_FERN);
        else if(p<.34) k.put(1,Blocks.FERN.defaultBlockState());
        else if(p<.55) k.put(1,Blocks.MOSS_CARPET.defaultBlockState());
        else if(p<.66) k.put(1,flower(s,k.r(8)));
    }
    private static BlockState flower(Site s,double r) {
        if(s.cold()) return (r<.5?Blocks.LILY_OF_THE_VALLEY:Blocks.AZURE_BLUET).defaultBlockState();
        if(s.warm()) return (r<.5?Blocks.CORNFLOWER:Blocks.AZURE_BLUET).defaultBlockState();
        return (r<.34?Blocks.LILY_OF_THE_VALLEY:r<.67?Blocks.AZURE_BLUET:Blocks.CORNFLOWER).defaultBlockState();
    }
    private static void doublePlant(Col k,net.minecraft.world.level.block.Block block) {
        k.put(1,block.defaultBlockState());
        k.put(2,block.defaultBlockState().setValue(DoublePlantBlock.HALF,DoubleBlockHalf.UPPER));
    }
    private static void dripleaf(Col k) {
        k.put(1,Blocks.SMALL_DRIPLEAF.defaultBlockState());
        k.put(2,Blocks.SMALL_DRIPLEAF.defaultBlockState().setValue(DoublePlantBlock.HALF,DoubleBlockHalf.UPPER));
    }

    // ---- KARST_SPRING: a tufa-rimmed boil pool, clear deep water, a lichen-hung rock step upstream ---------------------------
    private static void karst(Col k,double d,double up,double dx,double dz) {
        var s=k.s;
        boolean step=s.extra()>0;
        if(k.depth>=1&&d<=s.radius()+.5) {
            double r=k.r(1);
            k.put(0,r<.5?Blocks.GRAVEL.defaultBlockState():r<.8?Blocks.SAND.defaultBlockState():Blocks.CALCITE.defaultBlockState());
            if(step&&up>.3&&d>=s.radius()-1.2) {                          // glow lichen on the face of the step, above the water
                var toward=dominant(dx,dz);
                for(int i=1;i<=(int)Math.ceil(s.extra());i++) {
                    int y=k.g+k.depth+i;
                    if(!free(k.c.get(k.x,y,k.z))||k.r(10+i)>=.35) continue;
                    if(k.gd.top(k.x+toward.getStepX(),k.z+toward.getStepZ())>=y)
                        k.c.set(k.x,y,k.z,Blocks.GLOW_LICHEN.defaultBlockState().setValue(MultifaceBlock.getFaceProperty(toward),true));
                }
            }
            return;
        }
        if(k.depth>=1||d<=s.radius()+.5||d>s.radius()+2.5||!solid(k.at(0))) return;
        if(step&&up>0) {                                                  // the step: moss on its top
            if(k.r(2)<.3&&soil(k.at(0))) k.put(0,Blocks.MOSS_BLOCK.defaultBlockState());
            if(k.r(3)<.5&&free(k.at(1))) k.put(1,Blocks.MOSS_CARPET.defaultBlockState());
            return;
        }
        double r=k.r(4);
        if(r<.6) {
            k.put(0,Blocks.CALCITE.defaultBlockState());                   // the tufa rim
            if(k.r(5)<.3&&free(k.at(1))) k.put(1,Blocks.CALCITE.defaultBlockState());   // a one block ledge
        }
        if(k.r(6)<.1) k.put(0,Blocks.DRIPSTONE_BLOCK.defaultBlockState());
    }
    private static Direction dominant(double dx,double dz) {
        return Math.abs(dx)>=Math.abs(dz)?(dx>=0?Direction.EAST:Direction.WEST):(dz>=0?Direction.SOUTH:Direction.NORTH);
    }

    // ---- BREAK_SPRING and a pool that did not fit: a notch at the foot of the slope --------------------------------------
    private static void notch(Col k,double d,double up,double dx,double dz) {
        var s=k.s;
        if(k.depth>=1||d<=1.5||d>4.5||!solid(k.at(0))) return;
        if(up>=0&&k.r(1)<.2) {                                            // boulders on the upslope side
            k.put(0,Blocks.MOSSY_COBBLESTONE.defaultBlockState());
            if(k.r(2)<.5&&free(k.at(1))) k.put(1,Blocks.STONE.defaultBlockState());
            return;
        }
        if(up<.3||d>3.5) return;
        if(soil(k.at(0))&&free(k.at(1))) {                                // moss and fern up the face
            double p=k.r(3);
            if(p<.4) k.put(1,Blocks.MOSS_CARPET.defaultBlockState());
            else if(p<.65) k.put(1,Blocks.FERN.defaultBlockState());
        }
        var uphill=dominant(s.ux(),s.uz());                               // glow lichen on the shaded (upslope) side
        for(int i=1;i<=2;i++) {
            int y=k.g+i;
            if(free(k.c.get(k.x,y,k.z))&&!solid(k.c.get(k.x,y,k.z))&&k.r(8+i)<.2&&k.gd.top(k.x+uphill.getStepX(),k.z+uphill.getStepZ())>=y) {
                k.c.set(k.x,y,k.z,Blocks.GLOW_LICHEN.defaultBlockState().setValue(MultifaceBlock.getFaceProperty(uphill),true));
                break;
            }
        }
    }

    // ---- SEEP and WETLAND: a mud meadow with pockets ----------------------------------------------------------------------
    private static void meadow(Col k,double d) {
        var s=k.s;
        if(d>s.radius()) return;
        if(k.depth>=1) {k.put(0,Blocks.MUD.defaultBlockState());return;}
        if(!solid(k.at(0))) return;
        double r=k.r(1);
        if(r<.28) k.put(0,Blocks.MUD.defaultBlockState());
        else if(r<.46&&soil(k.at(0))) k.put(0,Blocks.MOSS_BLOCK.defaultBlockState());
        if(!free(k.at(1))) return;
        boolean base=soil(k.at(0))||k.at(0).is(Blocks.MUD);
        if(s.warm()&&k.waterAround(0)&&k.r(2)<.4&&caneBase(k.at(0))) {     // sugar cane on the wet edges
            int h=k.r(3)<.4?2:1;
            boolean fits=true;
            for(int i=1;i<=h;i++) fits&=free(k.at(i));
            if(fits) for(int i=1;i<=h;i++) k.put(i,Blocks.SUGAR_CANE.defaultBlockState());
            return;
        }
        if(!base) return;
        double p=k.r(4);
        if(p<.3&&free(k.at(2))) doublePlant(k,Blocks.TALL_GRASS);
        else if(p<.5) k.put(1,Blocks.FERN.defaultBlockState());
        else if(p<.65) k.put(1,Blocks.MOSS_CARPET.defaultBlockState());
        else if(p<.73&&s.warm()&&s.moisture()>=.7) k.put(1,Blocks.BLUE_ORCHID.defaultBlockState());   // only where the column is already swamp
    }

    // ---- SNOWMELT: snow in the hollow, ice at the source, gravel and stone in the grooves ----------------------------------
    private static void snowHollow(Col k,double d) {
        var s=k.s;
        if(d<1.2&&k.depth<1&&solid(k.at(0))) {
            // The vanilla snow pass ran first. Retire its layer only if we changed its support.
            var old=k.at(0);
            k.put(0,Blocks.PACKED_ICE.defaultBlockState());
            if(old!=k.at(0)&&k.at(1).is(Blocks.SNOW)) k.put(1,Blocks.AIR.defaultBlockState());
            return;
        }
        var near=nearLine(s,0,s.lx().length-1,k.x,k.z);
        boolean groove=near.dist()<=1.2&&near.at()>=0;
        if(groove&&d<=s.radius()+4) {
            if(k.depth>=1||solid(k.at(0))) k.put(0,k.r(1)<.6?Blocks.GRAVEL.defaultBlockState():Blocks.STONE.defaultBlockState());
            return;
        }
        if(d>s.radius()||k.depth>=1||!solid(k.at(0))) return;
        if(free(k.at(1))&&k.r(2)<.8) {
            // Measure shelter across the rill. Opposite samples cancel a uniform slope.
            // Ground is the immutable model, never the neighbouring chunk's decorated surface.
            var across=dominant(-s.uz(),s.ux());
            int dx=2*across.getStepX(),dz=2*across.getStepZ();
            int relief=k.gd.top(k.x-dx,k.z-dz)+k.gd.top(k.x+dx,k.z+dz)-2*k.g;
            int layers=Math.clamp((int)Math.round(1+.5*relief+k.r(3)),1,3);
            drift(k,layers);
        }
    }

    // Exposed layers become surface_snow. Check the actual bed after any apron rubble.
    private static void drift(Col k,int layers) {
        if(!SurfaceSnowBlock.refusesSnow(k.at(0)))
            k.put(1,Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS,layers));
    }

    // ---- GLACIER: a gravel and cobble apron with ice chunks and snow on the banks ----------------------------------------
    private static final Identifier QUARTZITE=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"quartzite");

    // Leave the hard ribs standing, including shoulders over ordinary stone.
    // A null result keeps the bed. Ice and snow still settle on it as before.
    static BlockState apronRubble(Identifier bed,double roll) {
        if(QUARTZITE.equals(bed)||roll>=.72) return null;
        return (roll<.5?Blocks.GRAVEL:Blocks.COBBLESTONE).defaultBlockState();
    }

    private static void apron(Col k,double d) {
        var s=k.s;
        if(d>=s.radius()||k.depth>=1) return;
        var bed=k.at(0);
        if(!solid(bed)) return;
        var rubble=apronRubble(BuiltInRegistries.BLOCK.getKey(bed.getBlock()),k.r(1));
        if(rubble!=null) k.put(0,rubble);
        for(int i=0;i<2;i++) {                                            // one or two chunks of ice, at hashed spots in the apron
            double ang=roll(s.seed(),s.head(),i,0x1CE)*2*StrictMath.PI,rad=s.radius()*(.3+.4*roll(s.seed(),s.head(),i,0x1CF));
            if(k.x==(int)Math.floor(s.cx()+StrictMath.cos(ang)*rad+.5)&&k.z==(int)Math.floor(s.cz()+StrictMath.sin(ang)*rad+.5)) {
                int h=1+(roll(s.seed(),s.head(),i,0x1D0)<.5?1:0);
                boolean fits=true;
                for(int j=1;j<=h;j++) fits&=free(k.at(j));
                if(fits) for(int j=1;j<=h;j++) k.put(j,Blocks.PACKED_ICE.defaultBlockState());
                return;
            }
        }
        var near=nearLine(s,0,s.lx().length-1,k.x,k.z);
        if(near.dist()<=4&&near.dist()>1.2&&free(k.at(1))&&k.r(2)<.55)
            drift(k,k.r(3)<.5?1:2);
    }

    // ---- LAKE: one row of cobblestone across the outlet, on the bed ---------------------------------------------------------
    private static void lakeWeir(Col k) {
        var s=k.s;
        if(k.depth<1||k.depth>2) return;
        double dx=k.x-s.cx(),dz=k.z-s.cz(),along=dx*s.ux()+dz*s.uz(),across=-dx*s.uz()+dz*s.ux();
        if(Math.abs(along)<=.5&&Math.abs(across)<=3.2) k.put(0,Blocks.COBBLESTONE.defaultBlockState());   // the bed only: no block goes into the water
    }

    // ---- RUNOFF_UPLAND: a headcut's coarse bed, or a mossy hollow -------------------------------------------------------------
    private static void headcut(Col k,double dx,double dz) {
        var s=k.s;
        double along=dx*s.ux()+dz*s.uz(),across=-dx*s.uz()+dz*s.ux();
        double len=6+6*roll(s.seed(),s.head(),0,0x4C1);
        if(along<0||along>len||Math.abs(across)>1.6) return;
        if(k.depth<1&&!solid(k.at(0))) return;
        if(k.r(1)<.75) k.put(0,(s.arid()>=.4?Blocks.GRAVEL:Blocks.COARSE_DIRT).defaultBlockState());
    }
    private static void hollow(Col k,double d) {
        var s=k.s;
        if(s.look()!=null||s.lx().length<2) return;
        if(s.wet()==s.lx().length-1) {
            // A fully wet run ends at the hollow centre. There is no dry segment
            // to project onto. Dress only bare banks, leaving existing cover in place.
            if(s.source()!=RiverNetwork.Source.RUNOFF_UPLAND||s.seep()||d>2.2||!k.at(1).isAir()) return;
        } else {
            var near=nearLine(s,s.wet(),s.lx().length-1,k.x,k.z);
            if(near.dist()>2.2||near.at()-s.wet()>6/STEP||!free(k.at(1))) return;
        }
        if(k.depth>=1||!solid(k.at(0))) return;
        if(s.arid()>=.5) return;                                          // an arid head gets the gully and the seep instead
        double p=k.r(1);
        if(soil(k.at(0))) {
            if(p<.3) k.put(1,Blocks.FERN.defaultBlockState());
            else if(p<.7) k.put(1,Blocks.MOSS_CARPET.defaultBlockState());
        }
    }

    // ---- DRY_GULLY: a gravel or sand groove with dead bushes fading out upslope ----------------------------------------------
    private static void gully(Col k) {
        var s=k.s;
        if(s.lx().length<2) return;
        var near=nearLine(s,Math.min(s.wet(),s.lx().length-1),s.lx().length-1,k.x,k.z);
        if(k.depth>=1) return;
        double span=Math.max(1,s.lx().length-1-s.wet()),t=Math.clamp((near.at()-s.wet())/span,0,1);
        if(near.dist()<=1.0&&solid(k.at(0))) {
            k.put(0,(k.r(1)<.55?Blocks.GRAVEL:Blocks.SAND).defaultBlockState());
        } else if(near.dist()<=2.6&&near.dist()>1.0&&solid(k.at(0))&&free(k.at(1))&&k.r(2)<.14*(1-t)
                &&caneBase(k.at(0))) {
            k.put(1,Blocks.DEAD_BUSH.defaultBlockState());
        }
    }

    // ---- the arid seep: a damp mud pocket with a one block pool and cane ---------------------------------------------------------
    private static void seep(Col k) {
        var s=k.s;
        double d=StrictMath.hypot(k.x-s.seepX(),k.z-s.seepZ());
        if(d>s.pocket()+3) return;
        if(k.depth>=1) {if(d<=s.pocket()) k.put(0,Blocks.MUD.defaultBlockState());return;}
        if(!solid(k.at(0))) return;
        if(d<=s.pocket()) {k.put(0,(k.r(1)<.7?Blocks.MUD:Blocks.COARSE_DIRT).defaultBlockState());return;}
        if(s.temperature()>=.35&&free(k.at(1))&&k.waterAround(0)&&caneBase(k.at(0))&&k.r(2)<.45) {
            k.put(0,Blocks.COARSE_DIRT.defaultBlockState());
            int h=k.r(3)<.4?2:1;
            if(h==2&&!free(k.at(2))) h=1;
            for(int i=1;i<=h;i++) k.put(i,Blocks.SUGAR_CANE.defaultBlockState());
        }
    }

    /** Distance from a point to the part of the site's rill line between two vertices, and the (fractional) vertex index nearest. */
    private record Near(double dist,double at) {}
    private static Near nearLine(Site s,int from,int to,int x,int z) {
        double best=Double.MAX_VALUE,at=-1;
        double[] lx=s.lx(),lz=s.lz();
        for(int i=Math.max(0,from);i<to&&i+1<lx.length;i++) {
            double ax=lx[i],az=lz[i],bx=lx[i+1]-ax,bz=lz[i+1]-az,len2=bx*bx+bz*bz;
            double t=len2<1e-9?0:Math.clamp(((x-ax)*bx+(z-az)*bz)/len2,0,1);
            double d=StrictMath.hypot(x-(ax+bx*t),z-(az+bz*t));
            if(d<best) {best=d;at=i+t;}
        }
        return new Near(best,at);
    }

    // ---- 3.8: the boil pool in front of a resurgence mouth ----------------------------------------------------------------------
    private static void boilColumn(Canvas canvas,Ground ground,Boil boil,int x,int z,List<BoundingBox> boxes) {
        double d=StrictMath.hypot(x-boil.cx(),z-boil.cz());
        if(d>boil.radius()+1.2) return;
        var surface=surface(canvas,ground,x,z);
        if(surface==null) return;
        int g=surface.y();
        if(boxed(boxes,x,z,g,g+(surface.tall()?2:1))) return;
        int depth=waterDepth(canvas,x,g,z);
        double r=roll(boil.seed(),x,z,0xB01);
        if(depth>=1) {
            if(d<=boil.radius()) canvas.set(x,g,z,r<.6?Blocks.GRAVEL.defaultBlockState():Blocks.MOSSY_COBBLESTONE.defaultBlockState());
            return;
        }
        if(d<=boil.radius()) {                                           // no standing water in front of the mouth: the basin is lined dry (gravel and mossy stone)
            canvas.set(x,g,z,r<.6?Blocks.GRAVEL.defaultBlockState():Blocks.MOSSY_COBBLESTONE.defaultBlockState());
        } else if(r<.3) canvas.set(x,g,z,Blocks.MOSSY_COBBLESTONE.defaultBlockState());
        else if(r<.6&&free(surface.cover())&&soil(surface.bed())) canvas.set(x,g+1,z,Blocks.MOSS_CARPET.defaultBlockState());
        surface.finish(canvas,x,z);
    }

    // ---------------------------------------------------------------------------------------------------------------------
    // The generator side: sites from the model, a canvas over the level.
    // ---------------------------------------------------------------------------------------------------------------------
    private final PlanetModel model;
    private final Headwaters headwaters;
    private final List<Headwaters.Plan> plans;
    private final double[][] planBox;           // block box of each plan, with the margin
    private final double[][] shift;             // metres to blocks, per plan
    private final ConcurrentHashMap<Integer,Optional<Site>> sites=new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long,Optional<Boil>> boils=new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Integer,SeepStart.Evaluation> seeps=new ConcurrentHashMap<>();
    private SeepStart.ModelView seepView;

    public RiverHeadDecoration(PlanetModel model) {
        this.model=model;
        this.headwaters=model.channels==null?null:model.channels.source(Headwaters.class);
        this.plans=headwaters==null?List.of():headwaters.plans();
        planBox=new double[plans.size()][];shift=new double[plans.size()][];
        double cw=model.config.cellWidth();
        for(int i=0;i<plans.size();i++) {
            var p=plans.get(i);
            double[] b0=model.grid.block(p.face(),p.x()[0]/cw,p.z()[0]/cw);
            double sx=b0[0]-p.x()[0],sz=b0[1]-p.z()[0];
            shift[i]=new double[]{sx,sz};
            planBox[i]=new double[]{p.minX()+sx-22,p.minZ()+sz-22,p.maxX()+sx+22,p.maxZ()+sz+22};
        }
    }

    /** The pass for one chunk, called beside {@code placeSprayAccents}. */
    public void decorate(WorldGenLevel level,ChunkAccess chunk,int minY,int topY) {decorate(level,chunk,minY,topY,null);}
    /** SV-8a: with {@code structures}, the seep-start plans of the heads round this chunk are applied too (columns under a structure box are left alone). */
    public void decorate(WorldGenLevel level,ChunkAccess chunk,int minY,int topY,StructureManager structures) {
        if(headwaters==null) return;
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        var found=new ArrayList<Site>();
        for(int i=0;i<plans.size();i++) {
            var box=planBox[i];
            if(box[2]<minX||box[0]>minX+15||box[3]<minZ||box[1]>minZ+15) continue;
            site(i).ifPresent(found::add);
        }
        var boils=boilsNear(minX,minZ);
        var seepPlans=seepPlansNear(minX,minZ);
        if(found.isEmpty()&&boils.isEmpty()&&seepPlans.isEmpty()) return;
        var pos=new BlockPos.MutableBlockPos();
        Canvas canvas=new Canvas() {
            @Override public BlockState get(int x,int y,int z) {return level.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {
                if(y<=minY||y>topY||x<minX||x>minX+15||z<minZ||z>minZ+15) return;   // own columns only
                level.setBlock(pos.set(x,y,z),state,2);
            }
        };
        int sea=model.config.seaLevel();
        List<BoundingBox> boxes=structures==null?List.of():StructureReach.boxesAround(level,chunk,structures,true,false);
        decorate(canvas,(x,z)->model.column(x,z).top(sea),minX,minZ,found,boils,seepPlans,boxes);
    }

    /** The seep-start evaluation of the head at plan index {@code index} (cached per head, like {@code sites}): a plan, or the reason there is none. */
    SeepStart.Evaluation seep(int index) {
        var plan=plans.get(index);
        // Built OUTSIDE the map: a cold build takes tens of milliseconds, and computeIfAbsent would hold the map's bin (and every other head
        // that hashes into it) on a worldgen thread meanwhile. The build is pure, so two threads racing build the same evaluation and either wins.
        var have=seeps.get(plan.head());
        if(have!=null) return have;
        var s=site(index);
        var built=s.isEmpty()?new SeepStart.Evaluation(SeepStart.Reason.CLASS,"no site",null,null,null,null,null,0,0,0,0):SeepStart.evaluate(seepView(),s.get());
        var raced=seeps.putIfAbsent(plan.head(),built);
        return raced!=null?raced:built;
    }
    private SeepStart.ModelView seepView() {
        var v=seepView;
        if(v==null) seepView=v=SeepStart.view(model);
        return v;
    }
    /** The plans of the heads whose box can reach the chunk (at any wrap offset on a WRAPPED planet). */
    List<SeepStart.Plan> seepPlansNear(int minX,int minZ) {
        var out=new ArrayList<SeepStart.Plan>();
        int side=model.config.topology()==org.realisticworldgen.planet.PlanetConfig.Topology.WRAPPED?model.config.side():0;
        for(int i=0;i<plans.size();i++) {
            var box=planBox[i];
            boolean near=false;
            for(int oz=side==0?0:-side;oz<=side&&!near;oz+=side==0?1:side) for(int ox=side==0?0:-side;ox<=side&&!near;ox+=side==0?1:side)
                near=box[2]+ox>=minX&&box[0]+ox<=minX+15&&box[3]+oz>=minZ&&box[1]+oz<=minZ+15;
            if(!near) continue;
            var e=seep(i);
            if(e.plan()!=null) out.add(e.plan());
        }
        return out;
    }

    /** How many heads carry a plan (the locate search walks them by index). */
    int planCount() {return plans.size();}
    /** The site of the head at plan index {@code index} (cached; what the generator dresses). */
    Optional<Site> site(int index) {
        var plan=plans.get(index);
        return cachedSite(sites,plan.head(),()->build(index,plan));
    }
    static Optional<Site> cachedSite(ConcurrentHashMap<Integer,Optional<Site>> sites,int head,Supplier<Site> build) {
        var have=sites.get(head);
        if(have!=null) return have;
        // While model.column waits for erosion, this worker can start a neighboring chunk in the same
        // map bin. Build outside the reservation and share the first published site, as for seeps.
        var built=Optional.ofNullable(build.get());
        var raced=sites.putIfAbsent(head,built);
        return raced!=null?raced:built;
    }
    private Site build(int index,Headwaters.Plan plan) {
        var profile=headwaters.profile(plan.head());
        var main=profile.main();
        double sx=shift[index][0],sz=shift[index][1];
        int n=main.points();
        double[] lx=new double[n],lz=new double[n];
        for(int i=0;i<n;i++) {lx[i]=main.x()[i]+sx;lz[i]=main.z()[i]+sz;}
        var source=model.rivers.source(plan.head());
        var head=profile.kindHead();
        double cx,cz,radius,ux,uz,extra;int level;RiverFeatures.Kind look=null;boolean fallback=false;
        if(head!=null) {
            look=head.kind();fallback=head.fallback();
            cx=head.cx()+sx;cz=head.cz()+sz;radius=head.radius();ux=head.ux();uz=head.uz();extra=head.extra();level=(int)Math.floor(head.level());
        } else {
            int a=main.wetTo();
            double px=main.x()[a],pz=main.z()[a];
            double hx,hz;
            if(a>=1) {hx=px-main.x()[a-1];hz=pz-main.z()[a-1];}
            else if(main.source()>=1) {hx=main.x()[1]-px;hz=main.z()[1]-pz;}
            else {hx=plan.x()[1]-plan.x()[0];hz=plan.z()[1]-plan.z()[0];}
            double hl=StrictMath.hypot(hx,hz);
            if(hl<1e-9) {hx=1;hz=0;hl=1;}
            ux=hx/hl;uz=hz/hl;
            boolean lake=source==RiverNetwork.Source.LAKE;
            cx=(lake?plan.x()[0]:px)+sx;cz=(lake?plan.z()[0]:pz)+sz;radius=0;extra=0;level=(int)Math.floor(main.level()[a]);
            if(lake) {
                hx=plan.x().length>1?plan.x()[1]-plan.x()[0]:1;hz=plan.x().length>1?plan.z()[1]-plan.z()[0]:0;
                hl=StrictMath.hypot(hx,hz);
                if(hl<1e-9) {hx=1;hz=0;hl=1;}
                ux=hx/hl;uz=hz/hl;
            }
        }
        var climate=model.column((int)Math.floor(cx+.5),(int)Math.floor(cz+.5));
        return new Site(model.seed^(plan.head()*A),plan.head(),source,look,fallback,cx,cz,radius,level,ux,uz,extra,lx,lz,main.wetTo(),
                profile.seep(),profile.seepX()+sx,profile.seepZ()+sz,profile.pocket(),climate.temperature(),climate.moisture(),plan.arid());
    }

    List<Boil> boilsNear(int minX,int minZ) {
        var caves=model.caveRivers();
        if(caves==null) return List.of();
        var out=new ArrayList<Boil>();
        var seen=new java.util.HashSet<Long>();
        for(int dz=-6;dz<=22;dz+=28) for(int dx=-6;dx<=22;dx+=28) {
            for(var river:caves.tileRivers(minX+dx,minZ+dz)) {
                if(!seen.add(river.id())) continue;
                var boil=boil(river);
                if(boil==null) continue;
                double r=boil.radius()+2;
                if(boil.cx()+r<minX||boil.cx()-r>minX+15||boil.cz()+r<minZ||boil.cz()-r>minZ+15) continue;
                out.add(boil);
            }
        }
        out.sort(Comparator.comparingLong(Boil::id));
        return out;
    }
    /** The boil pool in front of one cave river's mouth, or null where the river does not resurge. */
    Boil boil(CaveRivers.River river) {
        if(!river.resurges()) return null;
        return boils.computeIfAbsent(river.id(),id->Optional.ofNullable(boilOf(river))).orElse(null);
    }
    private Boil boilOf(CaveRivers.River river) {
        var caves=model.caveRivers();
        double[] m=river.mouth();
        double[] mouth=caves.world((int)m[0],m[1],m[2]),inRiver=caves.world((int)m[0],m[3],m[4]);
        double vx=inRiver[0]-mouth[0],vz=inRiver[1]-mouth[1],vl=StrictMath.hypot(vx,vz);
        if(vl<1e-9) return null;
        long seed=model.seed^(river.id()*B);
        double radius=1.5+1.0*Noise.unit(seed),cx=mouth[0]+vx/vl*2,cz=mouth[1]+vz/vl*2;
        return new Boil(seed,river.id(),cx,cz,radius);
    }
    /** Whether water already stands within the pool disc (reports and tests); RR-10 places no water of its own. */
    boolean standingWater(double cx,double cz,double radius) {
        for(int z=(int)Math.floor(cz-radius);z<=(int)Math.ceil(cz+radius);z++) for(int x=(int)Math.floor(cx-radius);x<=(int)Math.ceil(cx+radius);x++) {
            var s=model.column(x,z);
            if(Double.isFinite(s.water())&&Math.floor(s.water())>Math.floor(s.height())) return true;
        }
        return false;
    }

    /** Every stamped head's site (tests and reports). */
    List<Site> allSites() {
        var out=new ArrayList<Site>();
        for(int i=0;i<plans.size();i++) site(i).ifPresent(out::add);
        return out;
    }
    /** Sites near a chunk, for tests and reports (the same list the pass dresses). */
    public List<Site> sitesNear(int minX,int minZ) {
        var out=new ArrayList<Site>();
        for(int i=0;i<plans.size();i++) {
            var box=planBox[i];
            if(box[2]<minX||box[0]>minX+15||box[3]<minZ||box[1]>minZ+15) continue;
            site(i).ifPresent(out::add);
        }
        return out;
    }
}
