package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.SolverCarve;

/** PLAN-subsurface L5: lays {@link SolverCarve.Volume}'s codes into a chunk. Nothing is decided here: every cell's code, and which cells are water and which
 *  are rim, is the rule's ({@link SolverCarve}), a pure function of the planet; this only turns codes into block states and holds water in.
 *
 *  <h3>What it reads</h3>
 *  Only the chunk's own blocks, through the {@link Store}: the old state of the cell it is about to change and of the cells beside a cell of water or air,
 *  which are in the chunk because the pass only ever looks at neighbours that lie inside it (the neighbours across the border are the next chunk's, and it
 *  makes the same decision from the same codes). It never reads or writes a column outside the chunk's own sixteen.
 *
 *  <h3>The seals: rock laid to hold water in</h3>
 *  The cave carve runs on the terrain the noise fill left, and that is not solid: vanilla's own noise caves and its aquifer pockets are in it. Where the
 *  rule has a cell of water beside, or over a cell the fill left as air (or as running water), the old cell becomes the host rock; where it has air
 *  and the fill left water beside or over the air, the same. So no cave water stands against air or hangs over it whatever the fill held there. */
public final class SolverBlocks {
    private SolverBlocks() {}

    /** The post-feature pass can revisit a neighboring chunk with structures already in place.
     *  Check the state before even a waterlogging change so no block entity has to be recreated. */
    static boolean protectedCell(BlockState state) {
        return state.hasBlockEntity()||state.is(BlockTags.FEATURES_CANNOT_REPLACE)
                ||state.is(EruptionWritesLevel.PLAYER_BUILT)||state.is(Blocks.STRUCTURE_VOID)
                ||state.getDestroySpeed(EmptyBlockGetter.INSTANCE,BlockPos.ZERO)<0;
    }

    /** A container or crafted block between air cells is not a thin rock roof or floor. */
    static boolean thinRock(BlockState state) {
        return !state.isAir()&&state.getFluidState().isEmpty()&&!protectedCell(state);
    }

    interface Read {BlockState get(int x,int y,int z);}

    /** A retained waterlogged feature can still feed water sideways or down. Keep a solid barrier
     *  already in place on the dry side. Never build a new obstruction or read outside this slice. */
    static boolean holdsBackWater(Read read,int x,int y,int z,int minX,int minZ,int maxY) {
        return x>minX&&wetFeature(read.get(x-1,y,z))
                ||x<minX+15&&wetFeature(read.get(x+1,y,z))
                ||z>minZ&&wetFeature(read.get(x,y,z-1))
                ||z<minZ+15&&wetFeature(read.get(x,y,z+1))
                ||y<maxY&&wetFeature(read.get(x,y+1,z));
    }

    private static boolean wetFeature(BlockState state) {
        return state.getFluidState().isSourceOfType(net.minecraft.world.level.material.Fluids.WATER)&&protectedCell(state);
    }

    /** Where the wall's own rock comes from: the region's stratigraphy at a block. */
    public interface Rock {BlockState at(int x,int y,int z);}
    public interface Store {BlockState get(int x,int y,int z);void set(int x,int y,int z,BlockState state);}
    /** A later system's final cells, including its solid shell. */
    public interface Skip {boolean at(int x,int y,int z);}
    private static final Skip NO_SKIP=(x,y,z)->false;

    /** What a chunk's carve laid, for the smoke's log. */
    public record Laid(int air,int water,int rim,int seals) {}
    private static final Laid NOTHING=new Laid(0,0,0,0);

    private static boolean sourceWater(BlockState s) {return s.is(Blocks.WATER)&&s.getFluidState().isSource();}

    /** Carves the chunk whose north-west block is (minX, minZ): its air, its water, its rims and the seals round them. */
    public static Laid carve(SolverCarve carve,int minX,int minZ,int minY,int maxY,Rock rock,Store store) {
        var v=carve.volume(minX,minZ);
        if(v==null) return NOTHING;
        var air=Blocks.AIR.defaultBlockState();var water=Blocks.WATER.defaultBlockState();var calcite=Blocks.CALCITE.defaultBlockState();
        int nAir=0,nWater=0,nRim=0;
        int lo=Math.max(minY,v.yLo),hi=Math.min(maxY,v.yHi);
        for(int x=minX;x<minX+16;x++) for(int z=minZ;z<minZ+16;z++) for(int y=lo;y<=hi;y++) {
            byte code=v.code(x,y,z);
            if(code==SolverCarve.KEEP) continue;
            var old=store.get(x,y,z);
            if(protectedCell(old)) continue;
            switch(code) {
                case SolverCarve.AIR -> {if(!old.isAir()) store.set(x,y,z,air);nAir++;}
                case SolverCarve.WATER -> {if(!sourceWater(old)) store.set(x,y,z,water);nWater++;}
                case SolverCarve.RIM -> {if(old!=calcite) store.set(x,y,z,calcite);nRim++;}
                case SolverCarve.ROCK -> {var state=rock.at(x,y,z);if(old!=state) store.set(x,y,z,state);}
                default -> {}
            }
        }
        int nSeal=seal(v,minX,minZ,minY,maxY,rock,store);
        return new Laid(nAir,nWater,nRim,nSeal);
    }

    /** THE SETTLE, run after the features (and every structure, which is placed with them): what vanilla's features and structures did to the cells the carve laid, put
     *  right, in this chunk only. A feature replaces a cell of water with air or with running water (a spring, a lush pool, a structure's corridor cut through the
     *  wall), puts a spring of water into the rock beside the air, or cuts the wall of a pool open, and the world smoke counted water against air where the carve alone
     *  had none. So: a water cell that is air or running water is source water again; an air cell that holds fluid is air; a rim that was cut is rock again; and the
     *  seals of {@link #carve} are laid again on the blocks that are there now. Reads and writes the chunk's own cells only (the neighbours across the border are their
     *  own chunk's settle, which the generator runs for every chunk a feature could have touched). Returns how many blocks it changed. */
    public static int settle(SolverCarve carve,int minX,int minZ,int minY,int maxY,Rock rock,Store store) {
        return settle(carve,minX,minZ,minY,maxY,rock,store,NO_SKIP);
    }

    public static int settle(SolverCarve carve,int minX,int minZ,int minY,int maxY,Rock rock,Store store,Skip skip) {
        var v=carve.volume(minX,minZ);
        if(v==null) return 0;
        var air=Blocks.AIR.defaultBlockState();var water=Blocks.WATER.defaultBlockState();var calcite=Blocks.CALCITE.defaultBlockState();
        int fixed=0;
        int lo=Math.max(minY,v.yLo),hi=Math.min(maxY,v.yHi);
        for(int x=minX;x<minX+16;x++) for(int z=minZ;z<minZ+16;z++) for(int y=lo;y<=hi;y++) {
            byte code=v.code(x,y,z);
            if(code==SolverCarve.KEEP||skip.at(x,y,z)) continue;
            var old=store.get(x,y,z);
            if(protectedCell(old)) continue;
            switch(code) {
                case SolverCarve.WATER -> {
                    // a solid block (a speleothem, a structure's plank) or a plant holding its own water is a feature's and stays; air and running water are not
                    if(old.isAir()||old.getBlock() instanceof net.minecraft.world.level.block.LiquidBlock&&!sourceWater(old)) {store.set(x,y,z,water);fixed++;}
                }
                case SolverCarve.AIR -> {
                    // a solid block of a feature with air above and below it is a floater (a dripstone blob, a ledge): taken out again
                    if(WorldgenContent.blocksMotion(old)&&old.getFluidState().isEmpty()&&y>minY&&y<maxY
                            &&store.get(x,y+1,z).isAir()&&store.get(x,y-1,z).isAir()) {
                        if(holdsBackWater(store::get,x,y,z,minX,minZ,maxY)) continue;
                        store.set(x,y,z,air);fixed++;continue;
                    }
                    if(old.getBlock() instanceof net.minecraft.world.level.block.LiquidBlock) {store.set(x,y,z,air);fixed++;}
                    else if(old.hasProperty(net.minecraft.world.level.block.state.properties.BlockStateProperties.WATERLOGGED)&&old.getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.WATERLOGGED)) {
                        store.set(x,y,z,old.setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.WATERLOGGED,false));fixed++;
                    }
                }
                case SolverCarve.RIM -> {if(old.isAir()||!old.getFluidState().isEmpty()) {store.set(x,y,z,calcite);fixed++;}}
                case SolverCarve.ROCK -> {if(old.isAir()||!old.getFluidState().isEmpty()) {store.set(x,y,z,rock.at(x,y,z));fixed++;}}
                default -> {}
            }
        }
        return fixed+seal(v,minX,minZ,minY,maxY,rock,store,skip);
    }

    /** The seals of the chunk's own cells round the carve's cells (the window's raw codes, a ring of one cell round the chunk included). */
    private static int seal(SolverCarve.Volume v,int minX,int minZ,int minY,int maxY,Rock rock,Store store) {
        return seal(v,minX,minZ,minY,maxY,rock,store,NO_SKIP);
    }

    private static int seal(SolverCarve.Volume v,int minX,int minZ,int minY,int maxY,Rock rock,Store store,Skip skip) {
        int nSeal=0;
        int lo=Math.max(minY,v.yLo),hi=Math.min(maxY,v.yHi);
        int[][] around={{1,0,0},{-1,0,0},{0,0,1},{0,0,-1},{0,-1,0},{0,1,0}};
        for(int x=minX-1;x<=minX+16;x++) for(int z=minZ-1;z<=minZ+16;z++) for(int y=lo;y<=hi;y++) {
            byte c=v.raw(x,y,z);
            if(c==SolverCarve.KEEP||skip.at(x,y,z)) continue;
            if(c==SolverCarve.ROCK) continue;
            for(int[] d:around) {
                int nx=x+d[0],ny=y+d[1],nz=z+d[2];
                if(nx<minX||nx>=minX+16||nz<minZ||nz>=minZ+16||ny<minY||ny>maxY) continue;
                if(v.raw(nx,ny,nz)!=SolverCarve.KEEP||skip.at(nx,ny,nz)) continue;
                var old=store.get(nx,ny,nz);
                boolean seal;
                if(c==SolverCarve.WATER) {
                    // water: not beside or over air, nor beside or over running water or another fluid (above it, air is the surface)
                    if(d[1]==1) continue;
                    seal=old.isAir()||!old.getFluidState().isEmpty()&&!sourceWater(old);
                } else {
                    // air: not beside or under fluid (water under air is a surface; water over air hangs)
                    if(d[1]==-1) continue;
                    seal=!old.getFluidState().isEmpty();
                }
                if(seal&&!protectedCell(old)) {store.set(nx,ny,nz,rock.at(nx,ny,nz));nSeal++;}
            }
        }
        // THIN ROOFS AND FLOORS: a block between a carved air cell and the air of one of vanilla's own caves (the fill's noise caves) is a floater, a roof or a floor of
        // one block; the cave's air beyond it becomes rock too, so the roof or the floor is two blocks thick.
        for(int x=minX;x<minX+16;x++) for(int z=minZ;z<minZ+16;z++) for(int y=lo;y<=hi;y++) {
            if(v.raw(x,y,z)!=SolverCarve.AIR||skip.at(x,y,z)) continue;
            // never above the ground: the cell two over an air cell may be the sky over a one-block roof (a throat's lid): the roof is only thickened where the cell is two or more blocks under the model's ground
            if(y+2<=maxY&&y+2<=v.ground(x,z)-2&&!skip.at(x,y+2,z)&&v.raw(x,y+1,z)==SolverCarve.KEEP&&v.raw(x,y+2,z)==SolverCarve.KEEP) {
                var u=store.get(x,y+1,z);
                if(thinRock(u)&&store.get(x,y+2,z).isAir()) {store.set(x,y+2,z,rock.at(x,y+2,z));nSeal++;}
            }
            if(y-2>=minY&&!skip.at(x,y-2,z)&&v.raw(x,y-1,z)==SolverCarve.KEEP&&v.raw(x,y-2,z)==SolverCarve.KEEP) {
                var d=store.get(x,y-1,z);
                if(thinRock(d)&&store.get(x,y-2,z).isAir()) {store.set(x,y-2,z,rock.at(x,y-2,z));nSeal++;}
            }
        }
        return nSeal;
    }
}
