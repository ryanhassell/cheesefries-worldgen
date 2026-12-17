package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.BearDens;
import org.realisticworldgen.planet.CaveRegistry;
import org.realisticworldgen.planet.Noise;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * BD-11 (BEAR-DENS 3.4). THE BLOCK ADAPTER OF A BEAR'S DEN: it turns {@link BearDens.Den#code} into blocks for the cells of ONE chunk, and writes
 * nothing outside it. The planet owns the geometry (pure, so every chunk carves its own slice of a den and seams are safe by construction); this
 * class owns safe world mutation, in the {@link MercuryCaveDecoration} pattern.
 *
 * <p>The generator hook is thin: it builds a chunk {@link Store} and calls {@link #carve}; the tests and the picture tool drive the same static.
 * BD-12 adds {@code dress(store, dens, chunkX, chunkZ)} on the same store.</p>
 *
 * <p>The rules, per cell, from the blocks present when the den runs (it runs LAST, so it sees everything every other system laid):
 * <ul>
 * <li>never write a cell that another cave system owns ({@link Store#owned});</li>
 * <li>never carve a cell face-adjacent to a liquid inside the chunk: it stays host rock, the SEAL (counted as {@code sealed});</li>
 * <li>never touch a cell with a block entity, an unbreakable block or a liquid (counted as {@code refused});</li>
 * <li>a pool is laid by its ANCHOR chunk only, and only whole: if any of its cells lies outside that chunk or fails these rules, the pool is
 * left as host rock ({@code poolsRefused});</li>
 * <li>the mouth: only cells at or below the model surface are carved; above it only logs and leaves in the mouth and vestibule cells are cleared,
 * read from the BLOCKS (never a {@code _WG} heightmap, which stays frozen at the terrain step while features run).</li>
 * </ul>
 * The bed is plain {@code den_bedding}: bears are real entities, there is no den block and no block entity (user, 2026-10-19).</p>
 */
public final class BearDenBlocks {
    private BearDenBlocks() {}

    /** The chunk the den is carved into. {@code get}/{@code set} must be confined to the chunk being carved. */
    public interface Store {
        BlockState get(int x,int y,int z);
        void set(int x,int y,int z,BlockState state);
        /** The model's top solid y of the column (PlanetModel.Column#top(sea)): the ground a den is dug under. Only own-chunk columns are asked. */
        int surface(int x,int z);
        /** The host rock at a cell, for the rim and the rubble where the world holds no solid there. */
        BlockState host(int x,int y,int z);
        /** Whether another cave system owns the cell; the den defers to every one of them. */
        default boolean owned(int x,int y,int z) {return false;}
        /** BD-12. Gives the brushable block just written at the cell its loot table and seed (the {@code Brushables.seed} step: a chunk still being generated
         *  makes no block entity by itself). A store with no entities (the unit-test world) records or ignores it. */
        default void brushable(int x,int y,int z,long seed,net.minecraft.resources.ResourceKey<net.minecraft.world.level.storage.loot.LootTable> table) {}
    }

    /** The loot tables of the two brushables (BEAR-DENS 4.4): the stash in the midden and the old find at the collapse or the pool rim. */
    public static final net.minecraft.resources.ResourceKey<net.minecraft.world.level.storage.loot.LootTable> STASH=lootTable("archaeology/bear_den_stash"),
            OLD_FIND=lootTable("archaeology/bear_den_old_find");
    private static net.minecraft.resources.ResourceKey<net.minecraft.world.level.storage.loot.LootTable> lootTable(String path) {
        return net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.LOOT_TABLE,
                net.minecraft.resources.Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path));
    }

    /** The kinds of dressing (BEAR-DENS 4.2, 3.3), for the counts the tests and the report read. */
    public enum Deco {
        CLAW_TREE,CLAW_MARK,GNAWED_LOG,SCRATCH,LITTER,FUR,BONES,BONE_BLOCK,ANTLER,FISH_BONES,BERRY,SPOIL,ROOTS,MOSS,STASH,OLD_FIND,FROST,STILL,ROOT_HALL,DRIPSTONE,SNOW
    }
    /** What one chunk's dressing did: blocks written per kind, and cells refused (owned, a block entity or a liquid). */
    public record Dressed(java.util.Map<Deco,Integer> by,long refused) {
        public static final Dressed NONE=new Dressed(java.util.Map.of(),0);
        public int get(Deco d) {return by.getOrDefault(d,0);}
        public int total() {int n=0;for(int v:by.values()) n+=v;return n;}
        public Dressed plus(Dressed o) {
            var m=new java.util.EnumMap<Deco,Integer>(Deco.class);m.putAll(by);o.by.forEach((k,v)->m.merge(k,v,Integer::sum));
            return new Dressed(java.util.Collections.unmodifiableMap(m),refused+o.refused);
        }
    }

    /**
     * BD-12 (BEAR-DENS 4.2, 3.3). Dresses the slice of every den that reaches the chunk, AFTER {@link #carve} on the same store: scratches, claw-marked trunks,
     * the gnawed log, litter, fur, bones, antlers, fish bones, berry stains, the spoil heap, roots, moss, the stash and the old find, and the frost reach, still
     * hall, root hall and dripstone gallery. Reads and writes only cells of this chunk; every choice is a pure hash of the position, so the chunks agree at the
     * seams. The bed head, the nook and the two cells above each are never touched. Surface-relative cells (the claw-marked trunks) are found from the BLOCKS
     * around the model ground, never from a {@code _WG} heightmap, which stays frozen while features run.
     */
    public static Dressed dress(Store store,BearDens dens,int chunkX,int chunkZ) {
        if(store==null||dens==null) throw new IllegalArgumentException("bear den dress inputs required");
        Dressed total=Dressed.NONE;
        for(var den:dens.in(chunkX*16,chunkZ*16)) total=total.plus(new BearDenDressing(store,den,chunkX,chunkZ).run());
        return total;
    }

    /** Whether another cave system owns a cell. */
    @FunctionalInterface public interface Owner {boolean owns(int x,int y,int z);}

    /** What one chunk's carve did. {@code sealed}: open cells left as rock beside a liquid. {@code refused}: cells left because another system owns them,
     *  they hold a block entity, an unbreakable block or a liquid. {@code cleared}: mouth logs and leaves removed. */
    public record Counts(long written,long sealed,long refused,long cleared,int poolsLaid,int poolsRefused,int dens) {
        public static final Counts NONE=new Counts(0,0,0,0,0,0,0);
        public Counts plus(Counts o) {
            return new Counts(written+o.written,sealed+o.sealed,refused+o.refused,cleared+o.cleared,poolsLaid+o.poolsLaid,poolsRefused+o.poolsRefused,dens+o.dens);
        }
    }

    private static final AtomicLong TOTAL_WRITTEN=new AtomicLong(),TOTAL_SEALED=new AtomicLong(),TOTAL_REFUSED=new AtomicLong();
    /** Totals since the JVM started, for the log line and the report: {written, sealed, refused}. */
    public static long[] totals() {return new long[]{TOTAL_WRITTEN.get(),TOTAL_SEALED.get(),TOTAL_REFUSED.get()};}

    /** One planned write, held until every cell has been judged against the UNMODIFIED chunk (so the order of the cells never changes a verdict). */
    private record Write(int x,int y,int z,BlockState state) {}

    /**
     * Carves the slice of every den that reaches the chunk (chunk coordinates). Reads and writes only cells of this chunk.
     */
    public static Counts carve(Store store,BearDens dens,int chunkX,int chunkZ) {
        if(store==null||dens==null) throw new IllegalArgumentException("bear den carve inputs required");
        int minX=chunkX*16,minZ=chunkZ*16;
        Counts total=Counts.NONE;
        for(var den:dens.in(minX,minZ)) total=total.plus(carveDen(store,den,chunkX,chunkZ));
        TOTAL_WRITTEN.addAndGet(total.written);TOTAL_SEALED.addAndGet(total.sealed);TOTAL_REFUSED.addAndGet(total.refused);
        return total;
    }

    private static Counts carveDen(Store store,BearDens.Den den,int chunkX,int chunkZ) {
        int minX=chunkX*16,minZ=chunkZ*16;
        int x0=Math.max(minX,den.minX),x1=Math.min(minX+15,den.maxX),z0=Math.max(minZ,den.minZ),z1=Math.min(minZ+15,den.maxZ);
        long sealed=0,refused=0,cleared=0;
        var writes=new ArrayList<Write>();
        int[] ground=new int[256];
        java.util.Arrays.fill(ground,Integer.MIN_VALUE);
        for(int z=z0;z<=z1;z++) for(int x=x0;x<=x1;x++) {
            for(int y=den.minY;y<=den.maxY;y++) {
                var code=den.code(x,y,z);
                if(code==BearDens.Code.KEEP||code==BearDens.Code.WATER||code==BearDens.Code.RIM) continue; // pools below
                var old=store.get(x,y,z);
                switch(code) {
                    case AIR,VENT -> {
                        int gi=(z-minZ)*16+(x-minX);
                        if(ground[gi]==Integer.MIN_VALUE) ground[gi]=store.surface(x,z);
                        if(y>ground[gi]) {
                            // Above the model surface nothing is carved; only the trees that grew in front of the mouth are cleared.
                            var part=den.part(x,y,z);
                            if((part==BearDens.Part.MOUTH||part==BearDens.Part.VESTIBULE)&&(old.is(BlockTags.LOGS)||old.is(BlockTags.LEAVES))&&!old.hasBlockEntity()
                                    &&!store.owned(x,y,z)) {writes.add(new Write(x,y,z,Blocks.AIR.defaultBlockState()));cleared++;}
                            continue;
                        }
                        if(old.isAir()) continue;
                        if(!diggable(old)||store.owned(x,y,z)) {refused++;continue;}
                        if(besideLiquid(store,x,y,z,minX,minZ)) {sealed++;continue;}
                        writes.add(new Write(x,y,z,Blocks.AIR.defaultBlockState()));
                    }
                    case TRAIL -> {
                        if(!diggable(old)||old.isAir()||store.owned(x,y,z)) {refused++;continue;}
                        var worn=worn(old);
                        if(worn!=null&&!worn.equals(old)) writes.add(new Write(x,y,z,worn));
                    }
                    case BEDDING,BED_HEAD,NOOK -> {
                        if(!diggable(old)||store.owned(x,y,z)) {refused++;continue;}
                        var bed=BearDenContent.DEN_BEDDING.defaultBlockState();
                        if(!bed.equals(old)) writes.add(new Write(x,y,z,bed));
                    }
                    case RUBBLE -> {
                        if(!diggable(old)||store.owned(x,y,z)) {refused++;continue;}
                        var rubble=rubble(store,old,x,y,z);
                        if(rubble!=null&&!rubble.equals(old)) writes.add(new Write(x,y,z,rubble));
                    }
                    default -> {}
                }
            }
        }
        int laid=0,refusedPools=0;
        long key=CaveRegistry.chunk(chunkX,chunkZ);
        for(var pool:den.pools) {
            if(pool.anchor!=key) continue;
            var cells=poolCells(store,den,pool,minX,minZ);
            if(cells==null) {refusedPools++;continue;}
            writes.addAll(cells);laid++;
        }
        for(var w:writes) store.set(w.x,w.y,w.z,w.state);
        return new Counts(writes.size(),sealed,refused,cleared,laid,refusedPools,1);
    }

    /** The cells of a whole pool (water and rim) or null when the pool must stay host rock: a cell outside the anchor chunk, owned, holding a block entity,
     *  an unbreakable block or a liquid, or a liquid directly over the water. Pure from the unmodified chunk. */
    private static List<Write> poolCells(Store store,BearDens.Den den,BearDens.Pool pool,int minX,int minZ) {
        int reach=(int)Math.ceil(pool.radius*1.2+1.4)+1;
        var out=new ArrayList<Write>();
        for(int z=pool.z-reach;z<=pool.z+reach;z++) for(int x=pool.x-reach;x<=pool.x+reach;x++) {
            for(int y=pool.surface-pool.depth;y<=pool.surface;y++) {
                var code=den.code(x,y,z);
                if(code!=BearDens.Code.WATER&&code!=BearDens.Code.RIM) continue;
                if(x<minX||x>minX+15||z<minZ||z>minZ+15) return null;
                var old=store.get(x,y,z);
                if(store.owned(x,y,z)||old.hasBlockEntity()||!old.getFluidState().isEmpty()||!unbreakableFree(old)) return null;
                if(code==BearDens.Code.WATER) {
                    if(y==pool.surface&&!store.get(x,y+1,z).getFluidState().isEmpty()) return null;
                    out.add(new Write(x,y,z,Blocks.WATER.defaultBlockState()));
                } else if(old.isAir()||!old.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE,BlockPos.ZERO)) {
                    out.add(new Write(x,y,z,store.host(x,y,z)));
                }
            }
        }
        return out;
    }

    /** A block the den may dig through or lay over: not a block entity, not unbreakable, no liquid. Air counts (a floor may be laid over a hollow). */
    static boolean diggable(BlockState state) {
        return !state.hasBlockEntity()&&state.getFluidState().isEmpty()&&unbreakableFree(state);
    }
    private static boolean unbreakableFree(BlockState state) {return state.isAir()||state.getDestroySpeed(EmptyBlockGetter.INSTANCE,BlockPos.ZERO)>=0;}

    private static final int[][] FACES={{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}};
    /** Whether a face neighbour INSIDE the chunk holds a liquid (the seal). A neighbour in another chunk cannot be read and is not asked. */
    static boolean besideLiquid(Store store,int x,int y,int z,int minX,int minZ) {
        for(var f:FACES) {
            int nx=x+f[0],nz=z+f[2];
            if(nx<minX||nx>minX+15||nz<minZ||nz>minZ+15) continue;
            if(!store.get(nx,y+f[1],nz).getFluidState().isEmpty()) return true;
        }
        return false;
    }

    /** The worn trail: polished stone by the host (smooth stone for plain stone), coarse dirt where the floor is soil, otherwise the floor as it is. */
    static BlockState worn(BlockState floor) {
        if(floor.is(Blocks.ANDESITE)) return Blocks.POLISHED_ANDESITE.defaultBlockState();
        if(floor.is(Blocks.GRANITE)) return Blocks.POLISHED_GRANITE.defaultBlockState();
        if(floor.is(Blocks.DIORITE)) return Blocks.POLISHED_DIORITE.defaultBlockState();
        if(floor.is(Blocks.DEEPSLATE)) return Blocks.POLISHED_DEEPSLATE.defaultBlockState();
        if(floor.is(Blocks.BASALT)||floor.is(Blocks.SMOOTH_BASALT)) return Blocks.SMOOTH_BASALT.defaultBlockState();
        if(floor.is(Blocks.SANDSTONE)) return Blocks.SMOOTH_SANDSTONE.defaultBlockState();
        if(floor.is(Blocks.RED_SANDSTONE)) return Blocks.SMOOTH_RED_SANDSTONE.defaultBlockState();
        if(floor.is(Blocks.STONE)) return Blocks.SMOOTH_STONE.defaultBlockState();
        if(floor.is(Blocks.TUFF)) return Blocks.POLISHED_TUFF.defaultBlockState();
        if(floor.is(Blocks.BLACKSTONE)) return Blocks.POLISHED_BLACKSTONE.defaultBlockState();
        if(floor.is(BlockTags.DIRT)) return Blocks.COARSE_DIRT.defaultBlockState();
        return null;
    }

    /** The rubble of the collapse mound by a pure position hash: host rock 40 %, cobblestone 25 %, mossy cobblestone 15 %, gravel 20 %. */
    static BlockState rubble(Store store,BlockState old,int x,int y,int z) {
        long h=Noise.mix(0x42445255_42424cL^(long)x*0x9E3779B97F4A7C15L^(long)z*0xC2B2AE3D27D4EB4FL^(long)y*0x165667B19E3779F9L);
        int r=(int)Math.floorMod(h,100L);
        if(r<40) return old.isAir()||!old.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE,BlockPos.ZERO)?store.host(x,y,z):null;
        if(r<65) return Blocks.COBBLESTONE.defaultBlockState();
        if(r<80) return Blocks.MOSSY_COBBLESTONE.defaultBlockState();
        return Blocks.GRAVEL.defaultBlockState();
    }

    /** The cells another cave system owns in one chunk, for the generator and the tests: every system but the background and the den itself that
     *  touches the chunk is asked, so a chunk no other cave reaches costs nothing per cell. */
    public static Owner ownersIn(CaveRegistry registry,int minX,int minZ) {
        List<CaveRegistry.System> reaching=null;
        for(var s:registry.systems()) {
            if(s.type()==CaveRegistry.Type.BACKGROUND_POROSITY||s.type()==CaveRegistry.Type.BEAR_DEN) continue;
            if(s.touches(minX,minZ)) {if(reaching==null) reaching=new ArrayList<>();reaching.add(s);}
        }
        if(reaching==null) return (x,y,z)->false;
        final var systems=List.copyOf(reaching);
        return (x,y,z)->{for(var s:systems) if(s.owns(x,y,z)) return true;return false;};
    }
}
