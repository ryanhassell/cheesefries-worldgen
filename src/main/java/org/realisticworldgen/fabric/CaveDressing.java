package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.MultifaceBlock;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.SpeleothemThickness;
import org.realisticworldgen.planet.CaveDecorDials;
import org.realisticworldgen.planet.CaveBreakdown;
import org.realisticworldgen.planet.CaveEnvironment;
import org.realisticworldgen.planet.CaveSolver;
import org.realisticworldgen.planet.Deposit;
import org.realisticworldgen.planet.Deposits;
import org.realisticworldgen.planet.Speleothems;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.RockFamily;
import org.realisticworldgen.planet.SolverCarve;

import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongArray;

/** PLAN-subsurface L5 and G, FIRST VERSION: THE DRESSING OF THE SOLVER'S CAVES (pkg/speleo: the speleothems are the mod's own, one family per mineral).
 *
 *  {@link SolverBlocks} carves the passages and leaves them bare: the host rock, a calcite rim at a pool. This lays what the cave's own conditions
 *  ({@link CaveEnvironment}: humidity, drip, carbonate, cold, light, the size of the hall) say would be there:
 *  <ul>
 *  <li><b>speleothems</b>: stalactites and stalagmites in CLUSTERS of varied length (a noise group with bare rock between, the longest at the middle of a group), of
 *      the MINERAL the water carries ({@link Speleothems}: calcite from limestone, karst and dolomite, gypsum from the evaporites, salt, opal from sandstone, and the oxides
 *      of an ore body; none from a granite or a basalt, and never vanilla's pointed dripstone, which is the dripstone cave biome's); COLUMNS where a stalactite and a
 *      stalagmite meet (one cell wide, pinched at the waist) and thick columns on a site grid (each cell as wide as an hourglass profile makes it); flowstone
 *      (travertine and calcite) over wet limestone walls, floors and roofs in noise patches; in the cold a frozen drip is an icicle;</li>
 *  <li><b>breakdown</b>: a bounded fall of stable angular breccia and limestone in selected wide, dry rooms (the solver's rooms have no debris), loose boulders on the floors, gravel and sand
 *      banks along the sides of a vadose canyon, silt and clay where an epiphreatic floor is damp, and the bed of a pool (solid for solid) clay and gravel;</li>
 *  <li><b>life where the light and the damp say so</b>: grass and ferns under a mouth, moss and moss carpet in the twilight, hanging roots under a thin cover, vines on
 *      bright damp walls, glow lichen on damp dark rock; nothing green in the dark but the lichen, and none in the cold;</li>
 *  <li><b>frost</b> where the cold field says so: snow on the floor and ice on the wall in the light of a mouth, icicles for stalactites.</li>
 *  </ul>
 *  Decoration densities are named in {@link CaveDecorDials}; the physical fall bounds and clearance live with {@link CaveBreakdown}.
 *
 *  <h3>The rules it keeps</h3>
 *  <ul>
 *  <li><b>Order independence.</b> A chunk's pass reads only its own blocks ({@link Store}) and the planet model ({@link SolverCarve.Volume}, {@link CaveEnvironment}); it writes
 *      only inside its own sixteen columns. Every decision is a function of a position (a hash or a noise) and the cave's own codes, so two chunks that share a cluster
 *      or a column site each lay their own part of it from the same numbers. The world view the test hands it refuses any read or write outside the chunk.</li>
 *  <li><b>Nothing floats.</b> Every block is laid on the block under it (a stalagmite, rubble, moss, a plant, snow) or under the block over it (a stalactite, roots, an
 *      icicle) or against the wall (a vine, lichen), in the same column or the column beside it; a column of a thick formation is built from the floor up and from the roof down
 *      and stops at the first cell it cannot take.</li>
 *  <li><b>Water is protected.</b> A cell that holds water, and every cell face-adjacent to one (the air over a pool, the rim, the wall and the floor round it), is never
 *      turned into anything that is not solid, and nothing goes into one (no formation, no plant, no rubble). ONE exception, and only a swap of a solid for a solid: the
 *      rock a pool lies on becomes clay or gravel (the {@code BED} kind), which keeps the pool shut exactly as the rock did. And ONE exception of a different kind (DECO-BLOCKS DB-8,
 *      {@link CavePearls}): a shallow drip pool under a calcite stalactite takes {@code cave_pearls[waterlogged=true]} in its bottom water cell. That block's fluid state is the
 *      water SOURCE, so the cell stays a water source and the pool is exactly the pool (the count of sources in the store is the same before and after).</li>
 *  <li><b>It only dresses carved cells:</b> every block it lays is in a cell the carve made air, or a rock cell face-adjacent to one; a chunk no passage reaches costs the
 *      carve's gate.</li>
 *  </ul> */
public final class CaveDressing {
    private CaveDressing() {}

    /** What the pass reads and writes: one chunk's blocks. */
    public interface Store {
        BlockState get(int x,int y,int z);
        void set(int x,int y,int z,BlockState state);
    }
    /** What counts as host rock (the wall's own stone, which a crust may replace): the game reads tags, a test its own blocks. */
    public interface Kinds {boolean rock(BlockState state);}
    /** Cells reserved by a named cave morphology. Generic dressing must leave these cells unchanged. */
    public interface Reserve {boolean at(int x,int y,int z);}
    public static final Reserve NO_RESERVE=(x,y,z)->false;

    /** What a pass laid, by kind: counted in blocks. */
    public enum Kind {STALACTITE,STALAGMITE,COLUMN,FLOWSTONE,CRUST,RUBBLE,BANK,BED,MOSS,GRASS,PLANT,ROOT,VINE,LICHEN,FROST,ICICLE,PEARL}
    private static final Kind[] KINDS=Kind.values();
    public static final AtomicLong CHUNKS=new AtomicLong(),NANOS=new AtomicLong(),PROTECTED_REFUSED=new AtomicLong();
    public static final AtomicLongArray LAID=new AtomicLongArray(KINDS.length);
    public static String tally() {
        var sb=new StringBuilder();
        sb.append(CHUNKS.get()).append(" chunks dressed in ").append(NANOS.get()/1_000_000).append(" ms; blocks laid:");
        for(var k:KINDS) sb.append(' ').append(k.name().toLowerCase(java.util.Locale.ROOT)).append(' ').append(LAID.get(k.ordinal()));
        sb.append("; refused inside protected cells ").append(PROTECTED_REFUSED.get());
        return sb.toString();
    }

    /** A TEST HOOK, null in the game: a family to lay in every cave whatever the rock, so a test can prove the rules of each mineral's blocks (the world's own rock gives a test
     *  planet mostly limestone, so only calcite would be exercised). */
    static volatile Speleothems.Family FORCE_FAMILY;

    /** The one switch (a baseline for A/B): {@code -Drealistic_worldgen.decor.off=true} dresses nothing. */
    public static final boolean OFF=Boolean.getBoolean("realistic_worldgen.decor.off");

    // ------------------------------------------------------------------------------------------------ palette (existing blocks)
    private static final class P {
        static final BlockState TRAVERTINE=WorldgenContent.TRAVERTINE.defaultBlockState(),CALCITE=Blocks.CALCITE.defaultBlockState();
        static final BlockState BRECCIA=RockContent.rock(RockFamily.BRECCIA).defaultBlockState(),LIMESTONE=RockContent.rock(RockFamily.LIMESTONE).defaultBlockState(),
                LIMESTONE_GRAVEL=RockContent.gravel(RockFamily.LIMESTONE).defaultBlockState(),GRAVEL=Blocks.GRAVEL.defaultBlockState(),SAND=Blocks.SAND.defaultBlockState(),
                CLAY=Blocks.CLAY.defaultBlockState(),COBBLE=Blocks.COBBLESTONE.defaultBlockState();
        static final BlockState GRASS=Blocks.GRASS_BLOCK.defaultBlockState(),MOSS=Blocks.MOSS_BLOCK.defaultBlockState(),MOSS_CARPET=Blocks.MOSS_CARPET.defaultBlockState(),
                SHORT_GRASS=Blocks.SHORT_GRASS.defaultBlockState(),FERN=Blocks.FERN.defaultBlockState(),ROOTS=Blocks.HANGING_ROOTS.defaultBlockState(),
                ROOTED_DIRT=Blocks.ROOTED_DIRT.defaultBlockState();
        static final BlockState ICE=Blocks.ICE.defaultBlockState(),PACKED_ICE=Blocks.PACKED_ICE.defaultBlockState();
    }
    /** One segment of a speleothem of {@code length} blocks, {@code index} blocks from its root, pointing down (a stalactite) or up. The thicknesses are the ones the block itself would settle to. */
    static SpeleothemThickness thickness(int index,int length) {
        return index>=length-1?SpeleothemThickness.TIP:index==length-2?SpeleothemThickness.FRUSTUM:index==0?SpeleothemThickness.BASE:SpeleothemThickness.MIDDLE;
    }
    static BlockState icicle(Direction tip,SpeleothemThickness t) {return WorldgenContent.ICICLE.segment(tip,t);}

    /** Host rock: what the carved walls are made of. The lithology maps KARST (the weathered limestone) to the mod's {@code karst} block ({@code tags/block/lithology/karst.json}, in
     *  {@code base_stone_overworld}); a floor or a wall of it takes moss, flowstone and the rest like any other rock. Dripstone block is NOT host rock: it is vanilla's own
     *  decoration of a dripstone cave and is never laid here. */
    public static final Kinds GAME_KINDS=state->state.is(net.minecraft.tags.BlockTags.BASE_STONE_OVERWORLD)||state.is(Blocks.CALCITE)||state.is(RockContent.ROCKS_TAG)
            ||state.is(net.minecraft.tags.BlockTags.TERRACOTTA)||state.is(Blocks.SANDSTONE)||state.is(Blocks.RED_SANDSTONE);

    private static final long SALT=0xD3C0A7E5L;

    // ------------------------------------------------------------------------------------------------ the pass
    /** Dresses the chunk whose north-west block is (minX, minZ). Returns the blocks laid by kind (indexed by {@link Kind#ordinal}), or null where no passage is. */
    public static int[] dress(SolverCarve carve,CaveEnvironment env,int minX,int minZ,int minY,int maxY,Store store,Kinds kinds) {
        return dress(carve,env,minX,minZ,minY,maxY,NO_RESERVE,store,kinds);
    }
    /** Dresses a chunk while leaving a named morphology's planned solids and retained navigation cells untouched. */
    public static int[] dress(SolverCarve carve,CaveEnvironment env,int minX,int minZ,int minY,int maxY,Reserve reserve,Store store,Kinds kinds) {
        if(OFF||!carve.touches(minX,minZ)) return null;
        var v=carve.volume(minX,minZ);
        if(v==null||v.air==0) return null;
        // MC-12a (R19): inside a quicksilver region the region pass dresses every cave; the solver's generic dressing leaves it alone.
        if(env.model()!=null){var mc=org.realisticworldgen.planet.MercuryCaves.of(env.model());if(mc.regions().touches(minX,minZ)){var inner=reserve;reserve=(x,y,z)->inner.at(x,y,z)||mc.membership(x,y,z)>=org.realisticworldgen.planet.QuicksilverRegions.CLAIM;}}
        long t0=System.nanoTime();
        var run=new Run(env,v,env.context(minX,minZ),minX,minZ,Math.max(minY,v.yLo),Math.min(maxY,v.yHi),reserve,store,kinds);
        run.columns();
        run.pearls();
        run.walls();
        CHUNKS.incrementAndGet();NANOS.addAndGet(System.nanoTime()-t0);
        for(int i=0;i<KINDS.length;i++) if(run.laid[i]>0) LAID.addAndGet(i,run.laid[i]);
        PROTECTED_REFUSED.addAndGet(run.refused);
        return run.laid;
    }

    private static final class Run {
        final CaveEnvironment env;final SolverCarve.Volume v;final CaveEnvironment.Context ctx;
        final int minX,minZ,lo,hi;final Reserve reserve;final Store store;final Kinds kinds;
        final CaveBreakdown breakdownModel;
        final java.util.Map<Integer,CaveBreakdown.Body> breakdown;
        final int[] laid=new int[KINDS.length];int refused;
        /** the copper and iron bodies that reach this chunk (their drip is malachite and limonite), or null where none does */
        final java.util.List<Deposit> ores;
        /** owners by 4 by 4 by 4 bucket, for the wall pass (a segment per bucket is enough for a field) */
        final java.util.HashMap<Long,Integer> bucket=new java.util.HashMap<>();
        Run(CaveEnvironment env,SolverCarve.Volume v,CaveEnvironment.Context ctx,int minX,int minZ,int lo,int hi,Reserve reserve,Store store,Kinds kinds) {
            this.env=env;this.v=v;this.ctx=ctx;this.minX=minX;this.minZ=minZ;this.lo=lo;this.hi=hi;this.reserve=reserve;this.store=store;this.kinds=kinds;
            breakdownModel=CaveBreakdown.of(env.model());
            var falls=new java.util.HashMap<Integer,CaveBreakdown.Body>();
            for(var body:breakdownModel.nearChunk(minX,minZ)) for(int segment:body.segments()) falls.put(segment,body);
            this.breakdown=java.util.Map.copyOf(falls);
            var near=Deposits.of(env.model()).near(minX,minZ,minX+15,minZ+15).stream().filter(d->Speleothems.of(d.type)!=null).toList();
            this.ores=near.isEmpty()?null:near;
        }

        // -------------------------------------------------------------------------- reads
        boolean inChunk(int x,int z) {return x>=minX&&x<minX+16&&z>=minZ&&z<minZ+16;}
        /** A cell that holds water, or is face-adjacent to a cell that does: protected (the carve's own raw codes, the ring of one column included). */
        boolean prot(int x,int y,int z) {
            if(v.raw(x,y,z)==SolverCarve.WATER) return true;
            return v.raw(x+1,y,z)==SolverCarve.WATER||v.raw(x-1,y,z)==SolverCarve.WATER||v.raw(x,y,z+1)==SolverCarve.WATER||v.raw(x,y,z-1)==SolverCarve.WATER
                    ||v.raw(x,y+1,z)==SolverCarve.WATER||v.raw(x,y-1,z)==SolverCarve.WATER;
        }
        static boolean solid(BlockState s) {return s.getFluidState().isEmpty()&&s.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE,BlockPos.ZERO);}
        /** A cell the carve made air, that is air now, and is not protected. */
        boolean free(int x,int y,int z) {
            if(y<lo||y>hi||reserve.at(x,y,z)||v.code(x,y,z)!=SolverCarve.AIR||prot(x,y,z)) return false;
            return store.get(x,y,z).isAir();
        }
        double h(int x,int y,int z,long salt) {return env.hash(x,y,z,SALT^salt);}

        // -------------------------------------------------------------------------- writes
        void put(int x,int y,int z,BlockState s,Kind kind) {
            if(reserve.at(x,y,z)) return;
            store.set(x,y,z,s);laid[kind.ordinal()]++;
        }
        /** A solid for a solid at a cell that may be protected (a pool's bed only): never anything that is not a full solid block. */
        void swapSolid(int x,int y,int z,BlockState s,Kind kind) {
            if(reserve.at(x,y,z)) return;
            if(!solid(s)) throw new IllegalStateException("a swap must be a full solid block: "+s);
            store.set(x,y,z,s);laid[kind.ordinal()]++;
        }
        /** Puts a block in a cell only if the cell is free; counts a refusal inside protected cells. */
        boolean place(int x,int y,int z,BlockState s,Kind kind) {
            if(y<lo||y>hi||reserve.at(x,y,z)||v.code(x,y,z)!=SolverCarve.AIR) return false;
            if(prot(x,y,z)) {refused++;return false;}
            if(!store.get(x,y,z).isAir()) return false;
            put(x,y,z,s,kind);return true;
        }

        // -------------------------------------------------------------------------- the cave pearls (DB-8): after the columns, in the same store, so the stalactites are there to be seen
        void pearls() {
            int n=CavePearls.lay(new CavePearls.Site() {
                @Override public int[] spans(int x,int z) {return v.spans(x,z);}
                @Override public boolean carvedWater(int x,int y,int z) {return v.code(x,y,z)==SolverCarve.WATER;}
                @Override public CavePearls.Water water(int x,int y,int z,int airY) {
                    int own=ctx.owner(x,airY+1,z);
                    if(own<0) return null;
                    var E=env.seg(own);
                    int[] sp=v.spans(x,z);
                    int top=y;
                    for(int k=0;k+1<sp.length;k+=2) if(sp[k]==y) top=sp[k+1];
                    int cy=top+1;
                    boolean roofOk=cy<=v.ground(x,z)&&hostCode(v.code(x,cy,z))&&!prot(x,cy,z)&&solid(store.get(x,cy,z));
                    boolean calcite=familyAt(x,z,cy,y-1,roofOk,v.ground(x,z))==Speleothems.Family.CALCITE;
                    return new CavePearls.Water(E.drip(),E.carbonate(),E.cold()>=CaveDecorDials.COLD_FROST,calcite);
                }
                @Override public double hash(int x,int y,int z,long salt) {return h(x,y,z,salt);}
            },store,reserve,minX,minZ,lo,hi);
            laid[Kind.PEARL.ordinal()]+=n;
        }

        // -------------------------------------------------------------------------- the columns
        void columns() {
            for(int x=minX;x<minX+16;x++) for(int z=minZ;z<minZ+16;z++) {
                int[] sp=v.spans(x,z);
                if(sp.length==0) continue;
                int ground=v.ground(x,z);
                for(int k=0;k<sp.length;k+=2) span(x,z,sp[k],sp[k+1],ground);
            }
        }

        void span(int x,int z,int sLo,int sHi,int ground) {
            int airLo=-1;
            for(int y=sLo;y<=sHi;y++) if(v.code(x,y,z)==SolverCarve.AIR) {airLo=y;break;}
            boolean pool=airLo!=sLo;
            int own=ctx.owner(x,(airLo<0?sLo:airLo)+1,z);
            if(own<0) return;
            var E=env.seg(own);
            // THE BED of a pool: the rock the water lies on, solid for solid
            if(pool&&v.code(x,sLo,z)==SolverCarve.WATER) bed(x,z,sLo,E);
            if(airLo<0) return;
            int top=sHi;
            double L=ctx.light(x,airLo,z);
            boolean cold=E.cold()>=CaveDecorDials.COLD_FROST;
            // the floor and the roof as the blocks are
            int fy=airLo-1;
            var fb=store.get(x,fy,z);
            boolean floorOk=!pool&&hostCode(v.code(x,fy,z))&&!prot(x,fy,z)&&solid(fb);
            int cy=top+1;
            var cb=store.get(x,cy,z);
            boolean roofOk=cy<=ground&&hostCode(v.code(x,cy,z))&&!prot(x,cy,z)&&solid(cb);
            boolean floorHost=floorOk&&kinds.rock(fb),roofHost=roofOk&&kinds.rock(cb);
            // ---- the floor: raise it (rubble, banks, boulders), then its surface
            int floorTop=airLo;boolean placedTop=false;
            if(floorOk) {
                int gapNow=top-airLo+1;
                var fall=breakdown.get(own);
                // A roof fall belongs in a closed dry hall. A lit throat or any water/rim cell anywhere through this
                // column vetoes the whole body column, rather than relying on a partial pile to stop at the first refusal.
                boolean roomDebrisVeto=fall!=null&&(entranceColumn(x,z,airLo,top)||protectedColumn(x,z,airLo,top));
                if(roomDebrisVeto) fall=null;
                int raise=raise(x,z,airLo,gapNow,E,own,fall,roomDebrisVeto);
                int built=0;
                for(int i=0;i<raise;i++) {
                    var s=heap(E,x,airLo+i,z,i==raise-1,fall);
                    if(!place(x,airLo+i,z,s,E.type()==CaveSolver.Type.ROOM?Kind.RUBBLE:Kind.BANK)) break;
                    built++;
                }
                if(built>0) {floorTop=airLo+built;placedTop=true;fy=floorTop-1;fb=store.get(x,fy,z);}
            }
            boolean surfaceOk=floorOk&&(placedTop||floorHost);
            int gap=top-floorTop+1;
            if(surfaceOk) floorSurface(x,z,fy,floorTop,L,E,own,gap,cold);
            // ---- the speleothems, columns and what stands on the floor
            boolean cellTaken=false;
            if(gap>=1) {
                // nothing stands up out of the floor at a mouth: a stalagmite in the sun at the top of a throat is not a cave's
                boolean stands=ground-floorTop>CaveDecorDials.MOUTH_FLOOR;
                if(floorOk||roofOk) cellTaken=speleothems(x,z,floorTop,top,floorOk&&stands,roofOk,E,cold,L,ground);
                if(!cellTaken&&floorOk) floorCover(x,z,floorTop,L,E,cold,fy);
                if(roofOk) roof(x,z,cy,top,floorTop,roofHost,ground,L,E,cold,cb);
            }
        }

        private static boolean hostCode(byte code) {return code==SolverCarve.KEEP||code==SolverCarve.ROCK;}

        boolean protectedColumn(int x,int z,int lo,int hi) {
            for(int y=lo;y<=hi;y++) if(prot(x,y,z)) return true;
            return false;
        }
        boolean entranceColumn(int x,int z,int lo,int hi) {
            for(int y=lo;y<=hi;y++) if(ctx.light(x,y,z)>=CaveDecorDials.LIGHT_TWILIGHT) return true;
            return false;
        }

        // -------------------------------------------------------------------------- pool beds
        void bed(int x,int z,int sLo,CaveEnvironment.Seg E) {
            int by=sLo-1;
            if(!hostCode(v.code(x,by,z))) return;
            var old=store.get(x,by,z);
            if(!kinds.rock(old)) return;
            double n=env.field(0xBED1L,x,by,z,6);
            double hh=h(x,by,z,0xBED2L);
            // clay in the still, damp, deep; gravel where there is a current (a canyon bottom), a patch each
            if(n<CaveDecorDials.BED_CLAY*(.5+.5*E.humidity())&&E.type()!=CaveSolver.Type.VADOSE) swapSolid(x,by,z,P.CLAY,Kind.BED);
            else if(env.field(0xBED3L,x,by,z,5)<CaveDecorDials.BED_GRAVEL*(hh<.5?1:.6)) swapSolid(x,by,z,hh<.6?P.LIMESTONE_GRAVEL:P.GRAVEL,Kind.BED);
        }

        // -------------------------------------------------------------------------- rubble and banks
        /** How many blocks the floor of a column is raised by: a heap in a room, a bank in a canyon, a loose boulder. */
        int raise(int x,int z,int airLo,int gap,CaveEnvironment.Seg E,int own,CaveBreakdown.Body fall,boolean roomDebrisVeto) {
            int max=gap-CaveBreakdown.MIN_CLEARANCE;
            if(max<=0) return 0;
            switch(E.type()) {
                case ROOM: {
                    if(roomDebrisVeto) return 0;
                    if(fall!=null) return breakdownModel.rubbleHeight(fall,x,z,gap);
                    return h(x,airLo,z,0x40F4L)<CaveDecorDials.BOULDER_ROOM?1+(h(x,airLo,z,0x40F5L)<.4?1:0):0;
                }
                case VADOSE: {
                    var fr=ctx.frame(own,x+.5,z+.5);
                    if(fr!=null) {
                        double u=Math.abs(fr[0]);
                        double side=Noise.smooth(Noise.clamp((u-.35)/.6,0,1));
                        double bump=.45+.55*env.field(0xBA1L,x,0,z,5);
                        int hgt=(int)Math.floor(CaveDecorDials.BANK_MAX*side*bump+h(x,airLo,z,0xBA2L)*.8);
                        if(hgt>0) return Math.min(hgt,max);
                    }
                    return 0;
                }
                default:
                    return h(x,airLo,z,0x40F6L)<CaveDecorDials.BOULDER_PASSAGE?1:0;
            }
        }
        /** A block of a heap or bank: breccia, limestone and gravel in a room (gravel on top), gravel and sand in a canyon. */
        BlockState heap(CaveEnvironment.Seg E,int x,int y,int z,boolean topCell,CaveBreakdown.Body fall) {
            double r=h(x,y,z,0x4EA9L);
            if(E.type()==CaveSolver.Type.VADOSE) {
                return env.field(0xBA3L,x,0,z,7)<CaveDecorDials.CANYON_SAND?P.SAND:r<.7?P.LIMESTONE_GRAVEL:P.GRAVEL;
            }
            // Collapse bodies are stable angular host rubble: no gravity block can later fall through a neighbouring void.
            if(fall!=null) {
                boolean core=breakdownModel.core(fall,x,z);
                return core?(r<.58?P.BRECCIA:r<.86?P.LIMESTONE:P.COBBLE)
                        :(r<.62?P.BRECCIA:r<.88?P.LIMESTONE:P.CALCITE);
            }
            if(topCell&&r<.4) return P.LIMESTONE_GRAVEL;
            return r<.50?P.BRECCIA:r<.68?P.LIMESTONE:r<.84?P.LIMESTONE_GRAVEL:r<.94?P.COBBLE:P.CALCITE;
        }

        // -------------------------------------------------------------------------- the floor's surface: life, then flowstone, then silt and gravel
        void floorSurface(int x,int z,int fy,int floorTop,double L,CaveEnvironment.Seg E,int own,int gap,boolean cold) {
            var old=store.get(x,fy,z);
            // life: grass in the bright, moss in the twilight, damp only, never in the cold
            if(L>=CaveDecorDials.LIGHT_TWILIGHT&&E.humidity()>=CaveDecorDials.HUMID_MOSS&&!cold) {
                double t=(L-CaveDecorDials.LIGHT_TWILIGHT)/(1-CaveDecorDials.LIGHT_TWILIGHT);
                double patch=env.field(0x3055L,x,0,z,5.5);
                if(L>=CaveDecorDials.LIGHT_BRIGHT) {
                    if(patch<CaveDecorDials.GRASS_SHARE) {swapAt(x,fy,z,P.GRASS,Kind.GRASS);return;}
                } else if(patch<CaveDecorDials.MOSS_FLOOR*(.25+.75*t)) {swapAt(x,fy,z,P.MOSS,Kind.MOSS);return;}
            }
            double wet=E.drip()*E.carbonate();
            if(wet>.05&&!cold) {
                double n=env.field(0xF10AL,x,fy,z,CaveDecorDials.CRUST_SCALE);
                if(n<CaveDecorDials.CRUST_FLOOR*Math.min(1,wet*1.6)) {swapAt(x,fy,z,crustOver(store.get(x,fy,z),x,fy,z,.62,.25),Kind.FLOWSTONE);return;}
            }
            if(E.type()==CaveSolver.Type.EPIPHREATIC||E.type()==CaveSolver.Type.ROOM) {
                if(E.humidity()>.6&&env.field(0x5117L,x,0,z,7)<CaveDecorDials.SILT_FLOOR*E.humidity()) {swapAt(x,fy,z,P.CLAY,Kind.BED);return;}
            }
            if(E.type()==CaveSolver.Type.VADOSE) {
                var fr=ctx.frame(own,x+.5,z+.5);
                if(fr!=null&&Math.abs(fr[0])<.45&&env.field(0xBA4L,x,0,z,4.5)<CaveDecorDials.CANYON_GRAVEL) {
                    swapAt(x,fy,z,h(x,fy,z,0xBA5L)<.65?P.LIMESTONE_GRAVEL:P.GRAVEL,Kind.BANK);
                }
            }
        }
        /** Swaps the floor block (host rock, or a block this pass laid) for another full block: solid for solid. */
        void swapAt(int x,int y,int z,BlockState s,Kind kind) {
            if(reserve.at(x,y,z)) return;
            if(prot(x,y,z)) {refused++;return;}
            var old=store.get(x,y,z);
            if(old==s||!solid(old)) return;
            store.set(x,y,z,s);laid[kind.ordinal()]++;
        }
        /** A flowstone or crust block by hash: travertine over a share {@code tr}, calcite for the rest ({@code ca} is kept for the callers' signature: the share the old third block took). */
        BlockState crustBlock(int x,int y,int z,double tr,double ca) {
            double r=h(x,y,z,0xC805L);
            return r<tr+ca*.4?P.TRAVERTINE:P.CALCITE;
        }
        /** The same over a given host (the crust over a host that is already that block is skipped by the callers' {@code s!=wall} test). */
        BlockState crustOver(BlockState host,int x,int y,int z,double tr,double ca) {
            return crustBlock(x,y,z,tr,ca);
        }

        // -------------------------------------------------------------------------- speleothems
        /** The mineral the water of this column lays down (planet/Speleothems.java): the ore body the roof is in, if one (copper's malachite, iron's limonite), else what the rock
         *  over the cave gives it. Null where the rock gives the water nothing to lay down (a granite, a basalt, a mudstone ...). Reads only the planet model. */
        Speleothems.Family familyAt(int x,int z,int roofY,int floorY,boolean roofOk,int ground) {
            if(FORCE_FAMILY!=null) return FORCE_FAMILY;
            var profile=env.model().lithology.profile(x+.5,z+.5);
            return Speleothems.at(profile,ores,x,z,roofOk?roofY:floorY,Math.min(ground,(roofOk?roofY:floorY)+CaveDecorDials.SOURCE_REACH));
        }
        BlockState point(Speleothems.Family fam,boolean iced,Direction tip,int index,int length) {
            if(iced) return icicle(tip,thickness(index,length));
            if(fam==Speleothems.Family.HALITE)
                return WorldgenContent.POINTED_HALITE.defaultBlockState().setValue(PointedHaliteBlock.POINTING,tip)
                        .setValue(PointedHaliteBlock.THICKNESS,index>=length-1?PointedHaliteBlock.Thickness.TIP:PointedHaliteBlock.Thickness.BASE);
            return SpeleoContent.speleothem(fam).segment(tip,thickness(index,length));
        }

        /** Stalactites, stalagmites and columns in one column of the span. Returns whether the first air cell over the floor was taken. */
        boolean speleothems(int x,int z,int floorTop,int top,boolean floorOk,boolean roofOk,CaveEnvironment.Seg E,boolean cold,double L,int ground) {
            int gap=top-floorTop+1;
            boolean iced=E.cold()>=CaveDecorDials.COLD_ICICLES;
            // the most any mineral could be here (supply 1): bare rock and an empty cluster cost nothing more than this
            double a=iced?env.adornment(E,x+.5,z+.5):env.adornment(E,x+.5,z+.5,1);
            if(a<=0.002) return false;
            double cl=env.clump(x+.5,z+.5);
            // ice gathers in a mouth's light, where the freeze and the thaw alternate
            if(iced) cl=Math.max(cl,CaveDecorDials.ICE_MOUTH*L);
            if(cl<=0.0005) return false;
            Speleothems.Family fam=null;
            double dens=1,lens=1;
            if(!iced) {
                fam=familyAt(x,z,top+1,floorTop-1,roofOk,ground);
                if(fam==null) return false;
                double supply=switch(fam) {
                    case CALCITE->E.carbonate();
                    case GYPSUM->E.sulfate();
                    case HALITE->E.chloride();
                    case OPAL->E.silica()*(1-E.carbonate())*CaveDecorDials.SILICA_SUPPLY;
                    // familyAt has already found the actual iron/copper deposit. Regional host rock alone
                    // cannot veto an ore body in limestone or another otherwise poor source rock.
                    case LIMONITE,MALACHITE->CaveDecorDials.ORE_SUPPLY;
                };
                a=env.adornment(E,x+.5,z+.5,FORCE_FAMILY!=null?1:supply);
                if(a<=0.002) return false;
                dens=fam.density();lens=fam.length();
            }
            double aa=Math.min(1,a);
            boolean taken=false;
            // thick columns on the site grid (an ice cave's are blocks of ice)
            boolean columns=iced||fam.column;
            if(floorOk&&roofOk&&gap>=3&&gap<=CaveDecorDials.COLUMN_GAP_MAX&&columns) {
                double d=nearestSite(x+.5,z+.5);
                if(d>=0&&column(x,z,floorTop,top,d,iced,fam)) return true;
            }
            int ls=0,lm=0;
            if(roofOk&&gap>=3) {
                double p=CaveDecorDials.STALACTITE_P*aa*cl*dens;
                if(h(x,top,z,0x57A1L)<p) ls=length(x,z,top,gap-CaveDecorDials.CLEARANCE,aa,cl,lens,0x57A2L);
            }
            if(floorOk&&gap>=3) {
                double p=CaveDecorDials.STALAGMITE_P*aa*cl*dens;
                if(h(x,floorTop,z,0x57A3L)<p) lm=length(x,z,floorTop,gap-CaveDecorDials.CLEARANCE,aa,cl,lens,0x57A4L);
            }
            if(columns&&ls>0&&lm>0&&ls+lm>=gap-CaveDecorDials.JOIN_GAP&&floorOk&&roofOk&&h(x,floorTop,z,0x57A7L)<CaveDecorDials.JOIN_SHARE) {
                joinColumn(x,z,floorTop,top,iced,fam);
                return true;
            }
            if(ls>0&&lm>0) lm=Math.min(lm,Math.max(1,gap-ls-CaveDecorDials.CLEARANCE));
            if(ls>0) hang(x,z,top,ls,iced,fam);
            if(lm>0) {
                // a stalagmite only where its base cell is a free air cell on a solid floor
                if(stand(x,z,floorTop,lm,iced,fam)) taken=true;
            }
            return taken;
        }
        /** A length from 1 to the most the room allows, longer at the middle of a cluster and in an adorned cave, and shorter in a mineral that grows slowly ({@code lens}). */
        int length(int x,int z,int y,int room,double aa,double cl,double lens,long salt) {
            int max=Math.min((int)Math.round((CaveDecorDials.MAX_LEN_BASE+CaveDecorDials.MAX_LEN_SHOW*aa)*lens),room);
            if(max<1) return 0;
            double u=h(x,y,z,salt);
            double f=Math.pow(u,1.5)*(.3+.7*cl);
            return Math.max(1,Math.min(max,1+(int)Math.floor(f*max)));
        }
        void hang(int x,int z,int top,int len,boolean iced,Speleothems.Family fam) {
            int n=0;
            // build from the root downwards; stop at a cell that is not free (so nothing hangs from nothing)
            for(int i=0;i<len;i++) {
                int y=top-i;
                if(!free(x,y,z)) break;
                n++;
            }
            if(n==0) return;
            // the tip must not stand beside water: free() already refuses protected cells
            for(int i=0;i<n;i++) put(x,top-i,z,point(fam,iced,Direction.DOWN,i,n),iced?Kind.ICICLE:Kind.STALACTITE);
        }
        boolean stand(int x,int z,int floorTop,int len,boolean iced,Speleothems.Family fam) {
            int n=0;
            for(int i=0;i<len;i++) {
                if(!free(x,floorTop+i,z)) break;
                n++;
            }
            if(n==0) return false;
            for(int i=0;i<n;i++) put(x,floorTop+i,z,point(fam,iced,Direction.UP,i,n),iced?Kind.ICICLE:Kind.STALAGMITE);
            return true;
        }
        /** A stalactite and a stalagmite that have met: a column from the floor to the roof, one cell wide, pinched at its waist and spreading into the floor and the roof
         *  (a column of an ice cave is blocks of ice). */
        void joinColumn(int x,int z,int floorTop,int top,boolean iced,Speleothems.Family fam) {
            int built=0;
            for(int y=floorTop;y<=top;y++) {
                if(!free(x,y,z)) break;
                built++;
            }
            if(built<top-floorTop+1) {
                // part of the way only: it stands on the floor as a stalagmite
                if(built>0) stackTipUp(x,z,floorTop,built,iced,fam);
                return;
            }
            if(!iced) {flatColumn(x,z,floorTop,top,fam);return;}   // no 3D box column blocks: a mineral column is always the flat language
            for(int y=floorTop;y<=top;y++) {
                put(x,y,z,columnCell(x,y,z,fam),Kind.COLUMN);
            }
        }
        /** One segment of a flat column: the root (base), the shaft (middle), and where the two formations meet the mineral's tip_merge. */
        BlockState mergeBlock(Speleothems.Family fam,Direction tip,int index,int length) {
            var th=index>=length-1?SpeleothemThickness.TIP_MERGE:index==0?SpeleothemThickness.BASE:SpeleothemThickness.MIDDLE;
            return SpeleoContent.speleothem(fam).segment(tip,th);
        }
        /** A column in the flat language: a stalactite from the roof and a stalagmite from the floor, each a base, a run of middles and a tip_merge, meeting in the middle of the gap. */
        void flatColumn(int x,int z,int floorTop,int top,Speleothems.Family fam) {
            int gap=top-floorTop+1,ls=(gap+1)/2,lm=gap-ls;
            for(int i=0;i<ls;i++) put(x,top-i,z,mergeBlock(fam,Direction.DOWN,i,ls),Kind.COLUMN);
            for(int i=0;i<lm;i++) put(x,floorTop+i,z,mergeBlock(fam,Direction.UP,i,lm),Kind.COLUMN);
        }
        /** The cell of a thick column's site in the flat language: a whole column where the waist of the hourglass is wide enough at this cell and every cell is free, else, where the ends are, a
         *  stalagmite and a stalactite of a third of the gap each. Returns whether the first cell over the floor was taken. */
        boolean flatSite(int x,int z,int floorTop,int top,double r,double d,Speleothems.Family fam) {
            int gap=top-floorTop+1;
            boolean allFree=true;
            for(int y=floorTop;y<=top&&allFree;y++) if(!free(x,y,z)) allFree=false;
            if(allFree&&widthAt(r,d,.5)>=CaveDecorDials.COLUMN_MIN_WIDTH) {flatColumn(x,z,floorTop,top,fam);return true;}
            if(widthAt(r,d,0)<CaveDecorDials.COLUMN_MIN_WIDTH) return false;
            int n=(gap-CaveDecorDials.CLEARANCE)/2;
            if(n<1) return false;
            n=Math.max(1,Math.min(n,(gap+2)/3));
            boolean took=false;
            int m=0;
            for(int i=0;i<n;i++) {if(!free(x,floorTop+i,z)) break;m++;}
            if(m>0) {for(int i=0;i<m;i++) put(x,floorTop+i,z,point(fam,false,Direction.UP,i,m),Kind.STALAGMITE);took=true;}
            m=0;
            for(int i=0;i<n;i++) {if(!free(x,top-i,z)) break;m++;}
            for(int i=0;i<m;i++) put(x,top-i,z,point(fam,false,Direction.DOWN,i,m),Kind.STALACTITE);
            return took;
        }
        void stackTipUp(int x,int z,int floorTop,int n,boolean iced,Speleothems.Family fam) {
            for(int i=0;i<n;i++) put(x,floorTop+i,z,point(fam,iced,Direction.UP,i,n),iced?Kind.ICICLE:Kind.STALAGMITE);
        }
        /** One cell of an ice column (a mineral column is never a block of its own: it is the flat language, {@link #flatColumn}): the old banded blocks of ice. */
        BlockState columnCell(int x,int y,int z,Speleothems.Family fam) {
            double r=env.hash(Math.floorDiv(x,2),Math.floorDiv(y,3),Math.floorDiv(z,2),SALT^0xC0105L);
            return r<.6?P.ICE:P.PACKED_ICE;
        }
        /** The distance from (px, pz) to the footprint of the nearest column site that covers it, as {@code radius - distance} packed with the radius (>= 0 means inside), or -1 where none. */
        double nearestSite(double px,double pz) {
            int S=CaveDecorDials.COLUMN_SITE;
            int ci=(int)Math.floor(px/S),cj=(int)Math.floor(pz/S);
            double best=-1;
            for(int i=ci-1;i<=ci+1;i++) for(int j=cj-1;j<=cj+1;j++) {
                double jx=env.hash(i,7,j,SALT^0x517EL),jz=env.hash(i,8,j,SALT^0x517FL);
                double sx=(i+.2+.6*jx)*S,sz=(j+.2+.6*jz)*S;
                double d=Math.hypot(px-sx,pz-sz);
                double r=CaveDecorDials.COLUMN_R_MIN+(CaveDecorDials.COLUMN_R_MAX-CaveDecorDials.COLUMN_R_MIN)*Math.pow(env.hash(i,9,j,SALT^0x5180L),1.6);
                if(d>r) continue;
                double p=CaveDecorDials.COLUMN_SITE_P*Math.min(1,env.region(sx,sz))*env.clump(sx,sz);
                if(env.hash(i,10,j,SALT^0x5181L)>=p) continue;
                // a pointer to the site: radius and distance in one number
                double fit=r-d;
                if(fit>best) {best=fit;lastRadius=r;lastDistance=d;}
            }
            return best;
        }
        double lastRadius,lastDistance;
        /** The width (texels, 0 to 16) of the column of a site in one cell at height {@code y}: the site is an hourglass of radius {@code r} blocks (widest at the floor and the roof), and
         *  the cell is at distance {@code d} from its axis, so the middle of a thick column is whole blocks and its edge thins to nothing; a thin site is one cell, not full. */
        static double widthAt(double r,double d,double t) {
            double k=Math.abs(2*t-1);
            double rho=r*(.55+.45*k*k);
            return Noise.clamp(16*(rho-d+.5),0,16);
        }
        /** The width of the cell at {@code y}, at its middle. */
        static int cellWidth(double r,double d,int y,int floorTop,int gap) {return (int)Math.round(widthAt(r,d,(y-floorTop+.5)/gap));}
        /** The thick column of a site over one column of the span: an hourglass built from both ends inwards, each cell as wide as the profile makes it. Where the two halves meet it is a
         *  column; where a cell is too thin before they do, each half stops and is finished with a point. Returns whether it took the first cell over the floor. */
        boolean column(int x,int z,int floorTop,int top,double fit,boolean iced,Speleothems.Family fam) {
            double r=lastRadius,d=lastDistance;
            int gap=top-floorTop+1;
            if(!iced) return flatSite(x,z,floorTop,top,r,d,fam);
            int lo=floorTop-1;   // last y of the floor stump
            for(int y=floorTop;y<=top;y++) {
                int w=cellWidth(r,d,y,floorTop,gap);
                if(w<CaveDecorDials.COLUMN_MIN_WIDTH||!free(x,y,z)) break;
                lo=y;
            }
            int hi=top+1;    // first y of the roof stump
            for(int y=top;y>=floorTop&&y>lo;y--) {
                int w=cellWidth(r,d,y,floorTop,gap);
                if(w<CaveDecorDials.COLUMN_MIN_WIDTH||!free(x,y,z)) break;
                hi=y;
            }
            boolean took=lo>=floorTop;
            if(lo<floorTop&&hi>top) return false;
            if(hi<=lo+1) {
                // the halves met: a column the whole way
                for(int y=floorTop;y<=top;y++) put(x,y,z,columnCell(x,y,z,fam),Kind.COLUMN);
                return true;
            }
            // two stumps, each ending in a point (ice: the blocks only)
            for(int y=floorTop;y<=lo;y++) put(x,y,z,columnCell(x,y,z,fam),Kind.COLUMN);
            for(int y=top;y>=hi;y--) put(x,y,z,columnCell(x,y,z,fam),Kind.COLUMN);
            if(!iced) {
                int room=hi-lo-1-CaveDecorDials.CLEARANCE;
                int cap=Math.min(2,room/2);
                if(lo>=floorTop&&cap>0) {
                    int n=0;
                    for(int i=0;i<cap;i++) {if(!free(x,lo+1+i,z)) break;n++;}
                    for(int i=0;i<n;i++) put(x,lo+1+i,z,point(fam,false,Direction.UP,i,n),Kind.STALAGMITE);
                }
                if(hi<=top&&cap>0) {
                    int n=0;
                    for(int i=0;i<cap;i++) {if(!free(x,hi-1-i,z)) break;n++;}
                    for(int i=0;i<n;i++) put(x,hi-1-i,z,point(fam,false,Direction.DOWN,i,n),Kind.STALACTITE);
                }
            }
            return took;
        }

        // -------------------------------------------------------------------------- what stands on the floor, and the roof
        void floorCover(int x,int z,int floorTop,double L,CaveEnvironment.Seg E,boolean cold,int fy) {
            var below=store.get(x,fy,z);
            if(!solid(below)) return;
            if(cold) {
                if(L>0.02&&E.cold()>=CaveDecorDials.COLD_FROST&&below.getFluidState().isEmpty()) {
                    double n=env.field(0x5A0AL,x,0,z,5);
                    if(n<CaveDecorDials.SNOW_FLOOR*Math.min(1,L*1.4)) {
                        int layers=1+(int)Math.floor(3*h(x,floorTop,z,0x5A0BL)*L);
                        place(x,floorTop,z,Blocks.SNOW.defaultBlockState().setValue(BlockStateProperties.LAYERS,Math.min(4,layers)),Kind.FROST);
                    }
                }
                return;
            }
            if(below.is(Blocks.GRASS_BLOCK)) {
                if(h(x,floorTop,z,0x6A55L)<CaveDecorDials.PLANT_SHARE) place(x,floorTop,z,h(x,floorTop,z,0x6A56L)<.3?P.FERN:P.SHORT_GRASS,Kind.PLANT);
            } else if(below.is(Blocks.MOSS_BLOCK)) {
                if(h(x,floorTop,z,0x6A57L)<CaveDecorDials.MOSS_CARPET) place(x,floorTop,z,P.MOSS_CARPET,Kind.MOSS);
            }
        }
        void roof(int x,int z,int cy,int top,int floorTop,boolean roofHost,int ground,double L,CaveEnvironment.Seg E,boolean cold,BlockState cb) {
            // hanging roots: where the ground over the roof is thin enough for a tree's roots to reach
            int cover=ground-cy;
            if(!cold&&cover<=CaveDecorDials.ROOT_DEPTH&&E.humidity()>=.3&&top>=floorTop+2) {
                double p=env.patch(0x4009L,x+.5,z+.5,7)<CaveDecorDials.ROOT_PATCH?CaveDecorDials.ROOT_P*(1-(double)cover/CaveDecorDials.ROOT_DEPTH):0;
                if(h(x,top,z,0x4007L)<p&&free(x,top,z)) {
                    // a root may be many blocks long in a damp mouth: a hanging root of three states, laid base, middles, tip
                    double damp=.5+.5*E.humidity();
                    int len=1+(int)Math.floor(Math.pow(h(x,top,z,0x4008L),CaveDecorDials.ROOT_LEN_POWER)*CaveDecorDials.ROOT_LEN*damp);
                    int n=0;
                    for(int i=0;i<len&&top-i>=floorTop+1;i++) {if(!free(x,top-i,z)) break;n++;}
                    for(int i=0;i<n;i++) place(x,top-i,z,SpeleoContent.HANGING_ROOT.segment(i,n),Kind.ROOT);
                    return;
                }
            }
            // a roof crust over dripping limestone (and glow lichen in damp dark)
            double wet=E.drip()*E.carbonate();
            if(roofHost&&wet>.05&&!cold) {
                double n=env.field(0xCE17L,x,cy,z,CaveDecorDials.CRUST_SCALE);
                if(n<CaveDecorDials.CRUST_CEIL*Math.min(1,wet*1.6)) {swapAt(x,cy,z,crustOver(cb,x,cy,z,.15,.45),Kind.CRUST);return;}
            }
            if(L<CaveDecorDials.LIGHT_TWILIGHT&&E.humidity()>=CaveDecorDials.HUMID_LICHEN&&lichenWater(E)&&!cold&&roofHost) {
                double n=env.field(0x11C4L,x,cy,z,4);
                if(n<CaveDecorDials.LICHEN_SHARE*E.humidity()&&free(x,top,z)) {
                    place(x,top,z,Blocks.GLOW_LICHEN.defaultBlockState().setValue(MultifaceBlock.getFaceProperty(Direction.UP),true),Kind.LICHEN);
                }
            }
        }

        // -------------------------------------------------------------------------- the walls
        /** Glow lichen grows where there is water near: a dripping roof or a lake in the passage. */
        static boolean lichenWater(CaveEnvironment.Seg E) {return E.drip()>=CaveDecorDials.LICHEN_DRIP||E.water()==CaveSolver.Water.LAKE;}

        void walls() {
            for(int x=minX;x<minX+16;x++) for(int z=minZ;z<minZ+16;z++) {
                int[] sp=v.spans(x,z);
                for(int k=0;k<sp.length;k+=2) for(int y=sp[k];y<=sp[k+1];y++) {
                    if(v.code(x,y,z)!=SolverCarve.AIR) continue;
                    wallsAround(x,y,z);
                }
            }
        }
        static final int[][] SIDES={{1,0},{-1,0},{0,1},{0,-1}};
        static final Direction[] FACES={Direction.EAST,Direction.WEST,Direction.SOUTH,Direction.NORTH};
        int ownerAt(int x,int y,int z) {
            long key=((long)(x>>2)&0xFFFFF)<<40|((long)(y>>2)&0xFFFFF)<<20|((long)(z>>2)&0xFFFFF);
            var o=bucket.get(key);
            if(o==null) {o=ctx.owner(x,y,z);bucket.put(key,o);}
            return o;
        }
        void wallsAround(int x,int y,int z) {
            for(int d=0;d<4;d++) {
                int wx=x+SIDES[d][0],wz=z+SIDES[d][1];
                if(!inChunk(wx,wz)||reserve.at(wx,y,wz)||!hostCode(v.code(wx,y,wz))||prot(wx,y,wz)) continue;
                var wall=store.get(wx,y,wz);
                if(!solid(wall)||!kinds.rock(wall)) continue;
                int own=ownerAt(x,y,z);
                if(own<0) continue;
                var E=env.seg(own);
                double L=ctx.light(x,y,z);
                boolean cold=E.cold()>=CaveDecorDials.COLD_FROST;
                double wet=E.drip()*E.carbonate();
                if(cold&&L>0.02) {
                    if(env.field(0x1CE1L,wx,y,wz,5)<CaveDecorDials.ICE_WALL*Math.min(1,L*1.5)) {
                        store.set(wx,y,wz,env.field(0x1CE2L,wx,y,wz,3)<.5?P.PACKED_ICE:P.ICE);laid[Kind.FROST.ordinal()]++;continue;
                    }
                }
                // THE WATERLINE: a band of calcite and travertine on the wall in the two blocks over a pool's surface (the ring a still lake leaves), the cell beside the air that stands over the water
                if(!cold&&(v.code(x,y-1,z)==SolverCarve.WATER||v.code(x,y-2,z)==SolverCarve.WATER)&&E.carbonate()>.3
                        &&env.field(0x3A7EL,wx,y,wz,4)<CaveDecorDials.WATERLINE) {
                    var s=h(wx,y,wz,0x3A7FL)<.65?P.TRAVERTINE:P.CALCITE;
                    if(s!=wall) {store.set(wx,y,wz,s);laid[Kind.CRUST.ordinal()]++;}
                    continue;
                }
                if(!cold&&wet>.05) {
                    double n=env.streak(0xF10BL,wx,y,wz,CaveDecorDials.STREAK_ACROSS,CaveDecorDials.STREAK_ALONG);
                    if(n<CaveDecorDials.CRUST_WALL*Math.min(1,wet*1.6)) {
                        var s=crustOver(wall,wx,y,wz,.60,.28);
                        if(s!=wall) {store.set(wx,y,wz,s);laid[Kind.FLOWSTONE.ordinal()]++;}
                        continue;
                    }
                }
                // life on the wall: a vine on a bright damp wall, glow lichen on damp dark rock
                if(reserve.at(x,y,z)||prot(x,y,z)||!store.get(x,y,z).isAir()) continue;
                if(!cold&&L>=CaveDecorDials.LIGHT_TWILIGHT&&E.humidity()>=CaveDecorDials.HUMID_MOSS&&env.patch(0x71E4L,wx+.5,wz+.5,6)<CaveDecorDials.VINE_PATCH&&h(x,y,z,0x71E5L+d)<CaveDecorDials.VINE_P*Math.min(1,L*1.3)) {
                    // the face of the vine is the face that touches the wall: the wall is in direction d from the vine
                    var face=FACES[d];
                    store.set(x,y,z,Blocks.VINE.defaultBlockState().setValue(VineBlock.getPropertyForFace(face),true));laid[Kind.VINE.ordinal()]++;
                } else if(!cold&&L<CaveDecorDials.LIGHT_TWILIGHT&&E.humidity()>=CaveDecorDials.HUMID_LICHEN&&lichenWater(E)
                        &&env.field(0x11C5L,wx,y,wz,4)<CaveDecorDials.LICHEN_SHARE*E.humidity()&&h(x,y,z,0x11C6L+d)<.7) {
                    var face=FACES[d];
                    store.set(x,y,z,Blocks.GLOW_LICHEN.defaultBlockState().setValue(MultifaceBlock.getFaceProperty(face),true));laid[Kind.LICHEN.ordinal()]++;
                }
            }
        }
    }
}
