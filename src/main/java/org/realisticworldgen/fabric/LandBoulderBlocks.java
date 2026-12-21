package org.realisticworldgen.fabric;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.VegetationBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import org.realisticworldgen.fabric.bird.WrenLedge;
import org.realisticworldgen.planet.BoulderBody;
import org.realisticworldgen.planet.Deposits;
import org.realisticworldgen.planet.LandBoulderRock;
import org.realisticworldgen.planet.LandBoulders;
import org.realisticworldgen.planet.LandBoulders.Body;
import org.realisticworldgen.planet.Lithology;
import org.realisticworldgen.planet.PlanetModel;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.function.IntBinaryOperator;

/** LB-4 (BOULDERS.md 3.5, 5.2, 5.3). THE CHUNK STAGE of the land boulders: lays the bodies of the pure site law ({@link LandBoulders}), body law
 *  ({@link BoulderBody}) and rock law ({@link LandBoulderRock}) into one chunk, at the head of {@code applyBiomeDecoration} (before the vanilla
 *  features, so grass, snow and the top-layer freeze see the boulder as ground).
 *
 *  <ul>
 *  <li>PURE and OWNED: every site, body, rock, ore and top is a function of the planet and the canonical cell; the chunk asks the cells round it
 *      and writes ONLY its own 16 x 16 columns, so a body two chunks (or a WRAPPED / CUBE seam) share is laid block for block alike from every chunk.
 *      Where two bodies overlap the voxel belongs to the lower body id.</li>
 *  <li>SEATING: the ground of a column is the frozen {@code OCEAN_FLOOR_WG} height, never a scan through blocks, so a neighbour's earlier trees and
 *      plants cannot change it. A column over an opening the carvers cut is left empty; a gap of {@value #DRAPE} or less under the lowest voxel is
 *      filled with the same rock; a wider gap leaves the column empty. No laid block has air under it.</li>
 *  <li>WRITES: air, leaves, replaceable plants, flowers and snow layers in a voxel are overwritten (never a reason to stop); ground blocks at and
 *      under the ground are replaced; a fluid, a block entity, a log or an ore it did not lay stops the column (above the ground; under it the
 *      blocker is left and the column goes on). Plants standing on the top of a laid column are cleared so the result is the same whether a
 *      neighbour decorated first.</li>
 *  <li>STRUCTURES: {@link #structures} is the shared-set rule of 5.3, built on {@link StructureReach}.</li>
 *  </ul>
 *  The ore block of a body is the one lookup {@link HostOreContent#of} of its rock; the dressing's sets are by key only; the maps in the dressing are {@code Map.copyOf} (iteration order is JVM-randomised) and are
 *  never iterated for anything but a count. */
final class LandBoulderBlocks {
    private LandBoulderBlocks() {}
    static final int DRAPE=2;
    static final AtomicLong SITES=new AtomicLong(),BODIES=new AtomicLong(),BLOCKS=new AtomicLong(),ORE=new AtomicLong(),MOSS_TOPS=new AtomicLong();
    /** Blocks inflated round a structure start's box inside which no body stands. */
    static final int STRUCTURE_MARGIN=4;

    /** The chunk's blocks: its OWN columns only. */
    interface Store {
        BlockState get(int x,int y,int z);
        void set(int x,int y,int z,BlockState state);
        default void ledge(WrenLedge candidate) {}
    }
    /** A rock unit as a block (the lithology tag's block): one call per site. */
    interface Palette {BlockState rock(Lithology.Unit unit,long seed,int x,int y,int z);}
    /** Knobs the guard tests turn to prove they fail when the rule they guard breaks; production is {@link #REAL}. */
    record Knobs(boolean ownRefs,boolean reachFromDecorating,boolean stopAtLeaves,boolean overwriteAll,boolean noDrape,boolean neighbourGround,boolean noSlope,boolean noSecond,boolean chunkPlane) {
        static final Knobs REAL=new Knobs(false,false,false,false,false,false,false,false,false);
        /** LB-6e revert proofs: the stage lays every cell as the primary rock; the second-rock cells are read from a plane that depends on the chunk (a shifted cell). */
        Knobs withNoSecond() {return new Knobs(ownRefs,reachFromDecorating,stopAtLeaves,overwriteAll,noDrape,neighbourGround,noSlope,true,chunkPlane);}
        Knobs withChunkPlane() {return new Knobs(ownRefs,reachFromDecorating,stopAtLeaves,overwriteAll,noDrape,neighbourGround,noSlope,noSecond,true);}
        Knobs withOwnRefs() {return new Knobs(true,reachFromDecorating,stopAtLeaves,overwriteAll,noDrape,neighbourGround,noSlope,noSecond,chunkPlane);}
        Knobs withReachFromDecorating() {return new Knobs(ownRefs,true,stopAtLeaves,overwriteAll,noDrape,neighbourGround,noSlope,noSecond,chunkPlane);}
        Knobs withStopAtLeaves() {return new Knobs(ownRefs,reachFromDecorating,true,overwriteAll,noDrape,neighbourGround,noSlope,noSecond,chunkPlane);}
        Knobs withOverwriteAll() {return new Knobs(ownRefs,reachFromDecorating,stopAtLeaves,true,noDrape,neighbourGround,noSlope,noSecond,chunkPlane);}
        Knobs withNoDrape() {return new Knobs(ownRefs,reachFromDecorating,stopAtLeaves,overwriteAll,true,neighbourGround,noSlope,noSecond,chunkPlane);}
        Knobs withNeighbourGround() {return new Knobs(ownRefs,reachFromDecorating,stopAtLeaves,overwriteAll,noDrape,true,noSlope,noSecond,chunkPlane);}
        /** The site law without the slope refusal of LB-4b (the revert proof of the standing-height clause). */
        Knobs withNoSlope() {return new Knobs(ownRefs,reachFromDecorating,stopAtLeaves,overwriteAll,noDrape,neighbourGround,true,noSecond,chunkPlane);}
    }

    /** The structure rule of 5.3: true if the body must not be laid. The same answer from every chunk of the body. */
    interface Refusals {
        boolean drops(Body body);
        Refusals NONE=b->false;
    }

    // ------------------------------------------------------------------ the shared-set structure rule (BOULDERS.md 5.3)
    /** Builds the refusal of a decorating chunk (decX, decZ) from the references and starts it may read. Per body, T = the chunks its box touches:
     *  the references of EVERY chunk in T are read directly (never {@code startsForStructure} on a neighbour); a start is fetched only if its chunk lies
     *  within {@link StructureReach#START_REACH} of EVERY chunk of T; if any reference of any chunk of T is out of reach of any chunk of T the body is dropped
     *  (blind); otherwise it is dropped if its box meets a valid start's box inflated by {@link #STRUCTURE_MARGIN}. Every chunk of T therefore answers alike.
     *  {@code boxOf} gives a start's box, or null for an invalid one. */
    static <K,T> Refusals structures(int decX,int decZ,StructureReach.References<K> refs,StructureReach.Starts<K,T> starts,Function<T,BoundingBox> boxOf) {
        return structures(decX,decZ,refs,starts,boxOf,Knobs.REAL);
    }
    static <K,T> Refusals structures(int decX,int decZ,StructureReach.References<K> refs,StructureReach.Starts<K,T> starts,Function<T,BoundingBox> boxOf,Knobs knobs) {
        var refMemo=new HashMap<Long,Map<K,it.unimi.dsi.fastutil.longs.LongSet>>();
        var startMemo=new HashMap<String,Optional<BoundingBox>>();
        return body -> {
            int x0=Math.floorDiv(body.minX(),16),x1=Math.floorDiv(body.maxX(),16),z0=Math.floorDiv(body.minZ(),16),z1=Math.floorDiv(body.maxZ(),16);
            if(knobs.ownRefs()) {x0=x1=decX;z0=z1=decZ;}
            final int ax=x0,bx=x1,az=z0,bz=z1;
            var wanted=new ArrayList<Object[]>();
            for(int cz=az;cz<=bz;cz++) for(int cx=ax;cx<=bx;cx++) {
                var at=refMemo.computeIfAbsent(((long)cx<<32)^(cz&0xFFFFFFFFL),k->refs.at(cx0(k),cz0(k)));
                for(var e:at.entrySet()) for(long ref:e.getValue()) {
                    int sx=net.minecraft.world.level.ChunkPos.getX(ref),sz=net.minecraft.world.level.ChunkPos.getZ(ref);
                    if(knobs.reachFromDecorating()) {if(!StructureReach.reachable(decX,decZ,sx,sz)) return true;}
                    else for(int tz=az;tz<=bz;tz++) for(int tx=ax;tx<=bx;tx++) if(!StructureReach.reachable(tx,tz,sx,sz)) return true;   // blind
                    wanted.add(new Object[]{e.getKey(),sx,sz});
                }
            }
            for(var w:wanted) {
                @SuppressWarnings("unchecked") K key=(K)w[0];int sx=(Integer)w[1],sz=(Integer)w[2];
                var box=startMemo.computeIfAbsent(key+"@"+sx+","+sz,k->{
                    T start=starts.at(key,sx,sz);
                    return start==null?Optional.empty():Optional.ofNullable(boxOf.apply(start));
                });
                if(box.isEmpty()) continue;
                var b=box.get();
                if(body.maxX()>=b.minX()-STRUCTURE_MARGIN&&body.minX()<=b.maxX()+STRUCTURE_MARGIN
                        &&body.maxZ()>=b.minZ()-STRUCTURE_MARGIN&&body.minZ()<=b.maxZ()+STRUCTURE_MARGIN) return true;
            }
            return false;
        };
    }
    private static int cx0(long k) {return (int)(k>>32);}
    private static int cz0(long k) {return (int)k;}

    // ------------------------------------------------------------------ the game's chunk
    /** The head of {@code applyBiomeDecoration}: lays the boulders of {@code chunk}. */
    static List<WrenLedge> place(WorldGenLevel level,ChunkAccess chunk,StructureManager structures,PlanetModel model,WorldgenMaterials materials) {
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        LandBoulderRefusals.install();
        var law=LandBoulders.of(model);
        if(law.near(minX,minZ,minX+15,minZ+15).isEmpty()) return List.of();
        int cx=chunk.getPos().x(),cz=chunk.getPos().z();
        var refusals=structures(cx,cz,
                (x,z)->level.getChunk(x,z,ChunkStatus.STRUCTURE_REFERENCES).getAllReferences(),
                (structure,x,z)->structures.getStartForStructure(structure,level.getChunk(x,z,ChunkStatus.STRUCTURE_STARTS)),
                (net.minecraft.world.level.levelgen.structure.StructureStart start)->!start.getPieces().isEmpty()?start.getBoundingBox():null);
        var pos=new BlockPos.MutableBlockPos();
        var ledges=new ArrayList<WrenLedge>();
        build(model,(unit,seed,x,y,z)->materials.lithology(unit,seed,x,y,z),minX,minZ,level.getMinY()+6,level.getMaxY(),
                (x,z)->Heights.top(chunk,Heightmap.Types.OCEAN_FLOOR_WG,x-minX,z-minZ),refusals,new Store() {
                    @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
                    @Override public void set(int x,int y,int z,BlockState state) {chunk.setBlockState(pos.set(x,y,z),state);}
                    @Override public void ledge(WrenLedge candidate) {ledges.add(candidate);}
                });
        return ledges;
    }

    // ------------------------------------------------------------------ the stage
    record Cell(long id,BlockState state) {}

    // Each planned voxel has its own Cell instance. Keep the exact support so a later
    // lower-id winner discards this nomination even if the two rocks look identical.
    static void nominate(Long2ObjectOpenHashMap<Cell> plan,IdentityHashMap<Cell,WrenLedge> ledges,long owner,WrenLedge ledge) {
        var p=ledge.pos();
        var cell=plan.get(key(p.getX()&15,p.getZ()&15,p.getY()-1));
        if(cell!=null&&cell.id()==owner&&cell.state()==ledge.rock()) ledges.put(cell,ledge);
    }
    /** A moss top of the plan (pass 2): laid only where the cell itself reads back as {@code rock}, the rock of its site, and the cell above is air or a plant. */
    record Moss(long id,BlockState rock) {}

    /** Lays the bodies reaching the chunk whose north-west block is (minX, minZ). {@code ground} is the frozen ground (own columns only). */
    static void build(PlanetModel model,Palette palette,int minX,int minZ,int minY,int maxY,IntBinaryOperator ground,Refusals refusals,Store store) {
        build(model,palette,minX,minZ,minY,maxY,ground,refusals,store,Knobs.REAL);
    }
    static void build(PlanetModel model,Palette palette,int minX,int minZ,int minY,int maxY,IntBinaryOperator ground,Refusals refusals,Store store,Knobs knobs) {
        LandBoulderRefusals.install();
        var law=knobs.noSlope()?LandBoulders.withoutSlopeRefusal(model):LandBoulders.of(model);
        var sites=law.near(minX,minZ,minX+15,minZ+15);
        if(sites.isEmpty()) return;
        var rockLaw=LandBoulderRock.of(model);
        int sea=model.config.seaLevel();
        var plan=new Long2ObjectOpenHashMap<Cell>();
        var ledges=new IdentityHashMap<Cell,WrenLedge>(1);
        var mosses=new Long2ObjectOpenHashMap<Moss>();
        for(var site:sites) {
            BlockState rock=null,second=null;
            for(var body:site.bodies()) {
                if(!body.meets(minX,minZ,minX+15,minZ+15)) continue;
                if(refusals.drops(body)) continue;
                if(rock==null) {
                    var first=site.bodies().get(0);
                    var r=rockLaw.rock(site);
                    int foot0=model.column(first.x(),first.z()).top(sea);
                    rock=r.smoothBasalt()?Blocks.SMOOTH_BASALT.defaultBlockState():palette.rock(r.unit(),site.seed(),first.x(),foot0,first.z());
                }
                var dressing=rockLaw.dress(site,body);
                if(second==null&&dressing.second().kept()&&!knobs.noSecond()) {              // the pair is the site's: one call, at the first body's foot, as the primary's
                    var first=site.bodies().get(0);
                    int foot0=model.column(first.x(),first.z()).top(sea);
                    var u=dressing.second().unit();
                    second=u==Lithology.Unit.BASALT?Blocks.SMOOTH_BASALT.defaultBlockState():palette.rock(u,site.seed(),first.x(),foot0,first.z());
                }
                int foot=model.column(body.x(),body.z()).top(sea);
                lay(plan,mosses,body,dressing,rock,second,foot,minX,minZ,minY,maxY,ground,knobs);
                if(WrenLedge.selected(body)) {
                    var ledge=WrenLedge.pick(body,rockLaw.zone(site),dressing.voxels(),foot,rock,minX,minZ);
                    if(ledge!=null) nominate(plan,ledges,body.id(),ledge);
                }
                if(body.x()>=minX&&body.x()<minX+16&&body.z()>=minZ&&body.z()<minZ+16) {
                    BODIES.incrementAndGet();
                    if(body.member()==0) SITES.incrementAndGet();
                    ORE.addAndGet(dressing.ore());
                    if(dressing.mossed()) MOSS_TOPS.incrementAndGet();
                }
            }
        }
        if(!plan.isEmpty()) {
            apply(plan,ledges,minX,minZ,minY,maxY,ground,store,knobs);
            dress(mosses,minX,minZ,store);
        }
    }

    private static final long COLUMN_SHIFT=16;
    static long key(int lx,int lz,int y) {return ((long)(lz*16+lx)<<COLUMN_SHIFT)|(y+2048);}

    /** Puts a body's cells (voxels and the seat under them) into the plan, and its moss tops into the pass-2 plan: the lower id keeps a shared cell. */
    static void lay(Long2ObjectOpenHashMap<Cell> plan,Long2ObjectOpenHashMap<Moss> mosses,Body body,LandBoulderRock.Dressing d,BlockState rock,BlockState second,int foot,int minX,int minZ,int minY,int maxY,IntBinaryOperator ground,Knobs knobs) {
        var vox=d.voxels();
        var oreCells=d.oreCells();
        BlockState ore=oreState(d.oreKind(),rock);
        var secondCells=second!=null&&d.second().kept()?d.second().cells():Set.<Long>of();      // LB-6e: the cells that are the second rock; the seat and every other cell are the primary
        for(int i=vox.minI();i<=vox.maxI();i++) {
            int wx=body.x()+i;
            if(wx<minX||wx>minX+15) continue;
            for(int k=vox.minK();k<=vox.maxK();k++) {
                int wz=body.z()+k;
                if(wz<minZ||wz>minZ+15) continue;
                int lo=vox.lowest(i,k);
                if(lo==BoulderBody.NONE) continue;
                int hi=vox.highest(i,k);
                int g=ground.applyAsInt(knobs.neighbourGround()?wx+1:wx,wz);
                if(g<=minY+4||g>=maxY-8) continue;
                int yLo=foot+lo,yHi=foot+hi;
                int bottom;
                if(yLo<=g+1) bottom=Math.max(yLo,g-2);
                else {
                    if(!knobs.noDrape()&&yLo-g-1>DRAPE) continue;                 // a drop under the body: the column is left empty
                    bottom=g+1;                                   // the seat: the gap is the same rock
                }
                if(yHi<bottom) continue;
                for(int y=bottom;y<=yHi;y++) {
                    if(y<minY||y>maxY-2) continue;
                    int j=y-foot;
                    BlockState state=rock;
                    if(vox.contains(i,j,k)) {
                        if(isSecond(secondCells,knobs,minX,minZ,i,j,k)) state=second;
                        if(ore!=null&&oreCells.contains(BoulderBody.pack(i,j,k))) state=ore;
                    }
                    put(plan,key(wx-minX,wz-minZ,y),new Cell(body.id(),state));
                }
            }
        }
        for(long p:d.mossTops()) {                               // a set of packed top voxels: the order is never read, one cell is one moss top
            int i=(int)(p>>>40)-512,j=(int)((p>>>20)&0xFFFFF)-512,k=(int)(p&0xFFFFF)-512;
            int wx=body.x()+i,wz=body.z()+k,y=foot+j;
            if(wx<minX||wx>minX+15||wz<minZ||wz>minZ+15||y<minY||y>maxY-2) continue;
            long ck=key(wx-minX,wz-minZ,y);
            var old=mosses.get(ck);
            BlockState cellRock=isSecond(secondCells,knobs,minX,minZ,i,j,k)?second:rock;      // the moss block is that cell's own rock's
            if(old==null||body.id()<old.id()) mosses.put(ck,new Moss(body.id(),cellRock));
        }
    }
    /** Whether a voxel is a second-rock cell. The knob {@code chunkPlane} is the revert proof only: it reads the cell shifted by the chunk, a plane seeded by the chunk. */
    private static boolean isSecond(Set<Long> cells,Knobs knobs,int minX,int minZ,int i,int j,int k) {
        if(cells.isEmpty()) return false;
        return cells.contains(BoulderBody.pack(i,j+(knobs.chunkPlane()?((minX>>4)+(minZ>>4))&3:0),k));
    }
    private static void put(Long2ObjectOpenHashMap<Cell> plan,long k,Cell c) {
        var old=plan.get(k);
        if(old==null||c.id()<old.id()) plan.put(k,c);
    }

    /** PASS 2 (BOULDERS.md 3.2, 6.4; LB-6d): the moss tops, sorted by key, one per cell, the lower body id wins. The top voxel BECOMES the moss-topped block of its rock
     *  ({@link MossToppedContent#of}); no block is added. Each reads back in the OWN chunk: it is laid only if the cell itself still holds this site's rock (so never on a
     *  column that a log stopped, a carver opened or DRAPE dropped, nor on a cell another body's different rock won) and the cell above holds nothing but air or a plant
     *  (so never under another body's rock or under ground at a seated or buried top). A rock with no moss-topped block keeps its rock. Nothing here depends on the
     *  order the bodies or the chunks were decorated in. */
    private static void dress(Long2ObjectOpenHashMap<Moss> mosses,int minX,int minZ,Store store) {dress(mosses,minX,minZ,store,true);}
    /** {@code airCheck} false is the revert proof of the tests only (moss under another body's rock); production is true. */
    static void dress(Long2ObjectOpenHashMap<Moss> mosses,int minX,int minZ,Store store,boolean airCheck) {
        if(mosses.isEmpty()) return;
        long[] keys=mosses.keySet().toLongArray();
        Arrays.sort(keys);
        for(long k:keys) {
            int col=(int)(k>>>COLUMN_SHIFT),y=(int)(k&0xFFFF)-2048;
            int wx=minX+(col&15),wz=minZ+(col>>4);
            var rock=mosses.get(k).rock();
            var cell=store.get(wx,y,wz);
            if(cell!=rock) continue;
            var moss=mossState(rock);
            if(moss==null) continue;
            if(airCheck&&!overwritable(store.get(wx,y+1,wz))) continue;
            store.set(wx,y,wz,moss);
        }
    }

    /** The moss-topped block of a rock block, or null when the rock has none (then the cell keeps its rock). */
    static BlockState mossState(BlockState rock) {
        var block=MossToppedContent.of(rock.getBlock());
        return block==null?null:block.defaultBlockState();
    }

    /** Ore cells whose rock has no host ore: counted, and logged once. In production the cell keeps its rock; the tests assert the count is zero. */
    static final AtomicLong ORE_MISSES=new AtomicLong();
    private static final AtomicBoolean ORE_MISS_LOGGED=new AtomicBoolean();
    /** The block of a body's ore in its rock: {@link HostOreContent#of} (stone and deepslate hold vanilla's, a table pair its host ore). Null when the body holds no
     *  ore, or when the lookup has no answer for the rock (counted and logged once; the cells keep the rock, never a substitute). */
    static BlockState oreState(Deposits.Ore ore,BlockState rock) {
        if(ore==null) return null;
        var block=HostOreContent.of(ore,rock.getBlock());
        if(block==null) {
            ORE_MISSES.incrementAndGet();
            if(ORE_MISS_LOGGED.compareAndSet(false,true)) org.slf4j.LoggerFactory.getLogger("realistic_worldgen").warn("land boulder: no {} ore for the rock {}; the ore cells keep the rock",ore,rock.getBlock());
            return null;
        }
        return block.defaultBlockState();
    }
    /** Writes the plan column by column, from the bottom up. */
    static void apply(Long2ObjectOpenHashMap<Cell> plan,IdentityHashMap<Cell,WrenLedge> ledges,int minX,int minZ,int minY,int maxY,IntBinaryOperator ground,Store store,Knobs knobs) {
        long[] keys=plan.keySet().toLongArray();
        Arrays.sort(keys);
        int lastCol=-1,top=Integer.MIN_VALUE,wx=0,wz=0,g=0;
        boolean skip=false,stopped=false;
        for(long k:keys) {
            int col=(int)(k>>>COLUMN_SHIFT),y=(int)(k&0xFFFF)-2048;
            if(col!=lastCol) {
                if(lastCol>=0) finish(plan,store,minX,minZ,lastCol,top,skip||stopped);
                lastCol=col;top=Integer.MIN_VALUE;stopped=false;
                wx=minX+(col&15);wz=minZ+(col>>4);
                g=ground.applyAsInt(wx,wz);
                var at=store.get(wx,g,wz);
                skip=at.isAir()||!at.getFluidState().isEmpty();       // an opening the carvers cut: the column stays empty
            }
            if(skip||stopped) continue;
            var cell=plan.get(k);
            var cur=store.get(wx,y,wz);
            boolean may=knobs.overwriteAll()?true:knobs.stopAtLeaves()&&cur.is(net.minecraft.tags.BlockTags.LEAVES)?false:overwritable(cur)||(y<=g&&ground(cur));
            if(may) {
                clearPartner(store,cur,wx,y,wz,plan,minX,minZ);
                store.set(wx,y,wz,cell.state());
                if(!ledges.isEmpty()&&cur!=cell.state()) {
                    var ledge=ledges.get(cell);
                    if(ledge!=null&&store.get(wx,y,wz)==cell.state()) store.ledge(ledge);
                }
                BLOCKS.incrementAndGet();
                top=y;
            } else if(y>=g) stopped=true;                            // a fluid, a block entity, a log, an ore, another feature's block
            // under the ground a blocker is left in place and the column goes on (it holds the ground up)
        }
        if(lastCol>=0) finish(plan,store,minX,minZ,lastCol,top,skip||stopped);
    }
    /** Doors also have a double-block half, but neither half is vegetation. */
    private static boolean tallPlant(BlockState state) {
        if(!state.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF)) return false;
        var block=state.getBlock();
        return block instanceof VegetationBlock||block instanceof SnowloggedVegetationBlock||block instanceof PuddleloggedVegetationBlock;
    }

    /** A tall plant half standing in an overwritten cell takes its other half with it, unless the plan lays that cell too. */
    private static void clearPartner(Store store,BlockState cur,int x,int y,int z,Long2ObjectOpenHashMap<Cell> plan,int minX,int minZ) {
        if(!tallPlant(cur)) return;
        boolean lower=cur.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF)==DoubleBlockHalf.LOWER;
        int oy=lower?y+1:y-1;
        if(plan!=null&&plan.containsKey(key(x-minX,z-minZ,oy))) return;
        var other=store.get(x,oy,z);
        if(other.is(cur.getBlock())&&other.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF)!=cur.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF))
            store.set(x,oy,z,other.getFluidState().createLegacyBlock());
    }
    /** The end of a column: a plant standing on its top (and the other half of a tall one) is cleared, so the result does not depend on whether a
     *  neighbour decorated first; a plant of the dressing is already in the plan. */
    private static void finish(Long2ObjectOpenHashMap<Cell> plan,Store store,int minX,int minZ,int col,int top,boolean blocked) {
        if(blocked||top==Integer.MIN_VALUE) return;
        int x=minX+(col&15),z=minZ+(col>>4);
        if(plan.containsKey(key(x-minX,z-minZ,top+1))) return;
        var above=store.get(x,top+1,z);
        if(above.isAir()||!above.getFluidState().isEmpty()) return;
        if(!(above.canBeReplaced()||tallPlant(above)||above.is(net.minecraft.tags.BlockTags.FLOWERS)
                ||above.is(net.minecraft.tags.BlockTags.SAPLINGS))||above.hasBlockEntity()) return;
        clearPartner(store,above,x,top+1,z,plan,minX,minZ);
        store.set(x,top+1,z,Blocks.AIR.defaultBlockState());
    }

    // ------------------------------------------------------------------ what a cell may hold
    private enum Kind {PLANT,GROUND,BLOCKER}
    private static final Map<Block,Kind> KINDS=new ConcurrentHashMap<>();
    private static Kind kindOf(Block block) {
        return KINDS.computeIfAbsent(block,b->{
            String path=BuiltInRegistries.BLOCK.getKey(b).getPath();
            if(path.endsWith("_leaves")) return Kind.PLANT;
            if(path.endsWith("_log")||path.endsWith("_wood")||path.endsWith("_stem")||path.endsWith("_hyphae")||path.endsWith("_planks")
                    ||path.endsWith("_ore")||path.equals("ancient_debris")||path.equals("ice")||path.endsWith("_ice")||path.equals("bamboo_block")) return Kind.BLOCKER;
            return Kind.GROUND;
        });
    }
    /** Air, leaves, replaceable plants, flowers, saplings and snow layers: laid over, never a reason to stop. */
    static boolean overwritable(BlockState s) {
        if(s.isAir()) return true;
        if(!s.getFluidState().isEmpty()||s.hasBlockEntity()) return false;
        if(s.is(Blocks.SNOW)||s.canBeReplaced()) return true;
        if(tallPlant(s)) return true;
        if(s.is(net.minecraft.tags.BlockTags.FLOWERS)||s.is(net.minecraft.tags.BlockTags.SAPLINGS)) return true;
        return kindOf(s.getBlock())==Kind.PLANT;
    }
    /** A solid ground block (dirt family, sand, gravel, stone and the lithology blocks, the mod's soils): the rest of the solid world minus logs, ore, ice and planks. */
    static boolean ground(BlockState s) {
        if(s.isAir()||!s.getFluidState().isEmpty()||s.hasBlockEntity()||!s.isSolidRender()) return false;
        return kindOf(s.getBlock())==Kind.GROUND;
    }
}
