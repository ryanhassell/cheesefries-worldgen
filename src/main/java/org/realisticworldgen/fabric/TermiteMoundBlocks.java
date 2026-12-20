package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.TermiteMounds;

import java.util.function.IntBinaryOperator;

/** R274. The blocks of a termite mound field, laid after the surface pass: a translation of {@link TermiteMounds}'
 *  answers into block states over any block store, so the generator builds them in a chunk and a test builds them in
 *  memory by the same code.
 *
 *  In order, per chunk: every mound reaching it is built first, from the finished ground up to its own crest -- the
 *  hard cemented clay of the wall over the fragile comb of the nursery -- and then the ground round them is dressed,
 *  the richer soil of the apron laid over the plain's and the grass on it grown taller.
 *
 *  THE CREST IS LEVEL AND THE SKIRT FILLS DOWN. Each column of a mound is filled from ITS OWN finished surface up to
 *  the crest the mound's datum puts there, rather than by its own rise added to wherever the ground happens to be. A
 *  mound built the second way rides over a slope as a tilted copy of itself and stands on one leg at the bottom; built
 *  this way it sits IN the ground, which is what a heap of cemented soil does. A column more than {@link #STEP} blocks
 *  off the datum is left alone altogether, so a mound that has been drawn at the lip of a cut does not grow a pillar
 *  down it.
 *
 *  Nothing here is placed over water, into a plant a player put there, or where the surface pass has already built
 *  something solid: a mound gives way to whatever was there first. */
final class TermiteMoundBlocks {
    private TermiteMoundBlocks() {}
    interface Store {
        BlockState get(int x,int y,int z);
        void set(int x,int y,int z,BlockState state);
        /** TM-5. Lays the nest block of a mound at a cell the builder has chosen, its mouth on {@code facing} (TM-Z3). The generator
         *  overrides it to make the block entity as well, with its starting count; a test store keeps the block alone. Called
         *  once per nest by {@link #lay}, after the whole chunk is laid, on the side that opens to air (the hashed side when none does). */
        default void nest(int x,int y,int z,net.minecraft.core.Direction facing) {
            set(x,y,z,WorldgenContent.TERMITE_NEST.defaultBlockState().setValue(TermiteNestBlock.FACING,facing));
        }
    }
    /** TM-5. How far from the nest column the ground is worn bare, in blocks (about 3 off the face): no grass and no plant. */
    static final double WORN=4;
    /** How far off a mound's datum a column may stand and still carry part of it, in blocks. */
    static final int STEP=3;
    /** How much of the apron is laid as the deeper, darker soil rather than merely being grassier ground. */
    static final double RICH_BAR=.36;
    /** How much of the apron's grass stands tall: R274's richer ground, made something a player can see from a
     *  distance rather than a block they would have to dig to find. */
    static final double TALL_BAR=.52;

    static void build(TermiteMounds tm,long seed,int minX,int minZ,int minY,int maxY,IntBinaryOperator ground,Store store) {
        if(!tm.touches(minX,minZ)) return;
        lay(tm.near(minX,minZ,minX+15,minZ+15),seed,minX,minZ,minY,maxY,ground,store);
    }

    /** {@link #build} for a list of mounds already found, so a test lays chosen mounds over a flat store by the same code
     *  the generator runs. Every cell written is in the 16 x 16 chunk at {@code minX,minZ}, and what a cell becomes
     *  depends on the mound and the cell alone ({@link TermiteMounds#code}), so a hole that crosses a chunk edge is laid
     *  the same from both sides. */
    static void lay(java.util.List<TermiteMounds.Mound> mounds,long seed,int minX,int minZ,int minY,int maxY,IntBinaryOperator ground,Store store) {
        var air=Blocks.AIR.defaultBlockState();
        var wall=WorldgenContent.TERMITE_MOUND.defaultBlockState();
        var comb=WorldgenContent.TERMITE_COMB.defaultBlockState();
        var scar=WorldgenContent.TERMITE_SCAR.defaultBlockState();
        var rich=WorldgenContent.RICH_EARTH.defaultBlockState();
        int[] surfaces=new int[256];
        boolean[] built=new boolean[256];
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) surfaces[z*16+x]=ground.applyAsInt(minX+x,minZ+z);
        mounds=new java.util.ArrayList<>(mounds);
        // top() is already an absolute Y. Exclude a crest too close to the ceiling
        // before either pass so it leaves no worn ground or apron without a mound.
        mounds.removeIf(m->m.top()+4>=maxY);
        if(mounds.isEmpty()) return;
        // The mounds first, tallest first, so where two aprons overlap the bigger colony's body is never cut into by
        // the smaller one's skirt.
        mounds.sort(java.util.Comparator.comparingDouble(TermiteMounds.Mound::height).reversed());
        java.util.List<int[]> nests=new java.util.ArrayList<>();
        java.util.List<TermiteMounds.Mound> nestMounds=new java.util.ArrayList<>();
        int[][] columns=new int[mounds.size()][];
        for(int i=0;i<columns.length;i++) columns[i]=mounds.get(i).nestColumn();
        for(int mi=0;mi<columns.length;mi++) {
            var m=mounds.get(mi);
            // TM-5. The one column of the mound that holds its nest, and the one height: base + 1, the first body block over
            // the mound's own datum, never read off this column's ground (the skirt fills down, so the datum is what keeps
            // the nest's face open on a slope).
            int[] nest=columns[mi];
            for(int bz=Math.max(minZ,m.minZ());bz<=Math.min(minZ+15,m.maxZ());bz++)
                for(int bx=Math.max(minX,m.minX());bx<=Math.min(minX+15,m.maxX());bx++) {
                    int slot=(bz-minZ)*16+bx-minX,surface=surfaces[slot];
                    if(surface<=minY+4||surface>=maxY-4) continue;
                    if(!store.get(bx,surface+1,bz).getFluidState().isEmpty()) continue;
                    double r=TermiteMounds.rise(m,bx+.5,bz+.5);
                    if(r<=0) continue;
                    int drop=m.base()-surface;
                    if(Math.abs(drop)>STEP) continue;
                    int blocks=(int)Math.round(r+drop);
                    if(blocks<=0) continue;
                    if(!standable(store.get(bx,surface,bz))) continue;
                    // Reserve even a blocked footprint so the apron cannot clear it on the second pass.
                    built[slot]=true;
                    int crest=Math.min(maxY-2,surface+blocks);
                    if(!prepareSpace(store,bx,bz,surface+1,crest)) continue;
                    for(int y=surface+1;y<=crest;y++) {
                        // Only the skirt follows the terrain. The comb, tunnel, scar and nest all use world Y.
                        var code=TermiteMounds.code(m,bx+.5,y,bz+.5);
                        // TM-5. The nest takes a cell this builder would have laid as plain wall, and nothing else: TM-2's HOLE
                        // and SCAR cells and the comb are refused, and that mound has no nest (no retry, no search). A NONE
                        // answer is wall here too: the edge column of a body (rise .5 to 1) lays its one block as wall, and the
                        // nest column is by definition that edge column.
                        if(nest!=null&&bx==nest[0]&&bz==nest[1]&&y==m.base()+1&&code!=TermiteMounds.Block.COMB
                                &&code!=TermiteMounds.Block.HOLE&&code!=TermiteMounds.Block.SCAR) {
                            // Held as a plain block on the hashed side until the chunk is laid; nest() is called once, below, with its final side.
                            store.set(bx,y,bz,WorldgenContent.TERMITE_NEST.defaultBlockState().setValue(TermiteNestBlock.FACING,TermiteNestBlockEntity.hashedSide(new BlockPos(bx,y,bz))));
                            nests.add(new int[]{bx,y,bz});nestMounds.add(m);
                            continue;
                        }
                        store.set(bx,y,bz,switch(code) {
                            case COMB->comb;
                            case HOLE->air;
                            case SCAR->scar.setValue(TermiteScarBlock.REPAIR,TermiteMounds.scarStage(m));
                            default->wall;
                        });
                    }
                    // The block the mound stands on is the mound's too: a clay chimney is cemented into its own
                    // ground, and leaving grass under the foot drew a green ring round every one of them.
                    if(standable(store.get(bx,surface,bz))&&!store.get(bx,surface,bz).is(Blocks.BEDROCK))
                        store.set(bx,surface,bz,wall);
                }
        }
        // TM-Z3. The mouth opens to air, on the side the nest's door search chose: asked once every mound of the chunk is laid, so the
        // neighbours are final. A neighbour in another chunk is never read (a chunk being generated answers for its own cells only):
        // it is open where the same mound's body rounds to no block there, a function of the mound and the cell alone. A nest with
        // no open side keeps its hashed side, a valid block with its mouth on a wall.
        for(int i=0;i<nests.size();i++) {
            var at=nests.get(i);var m=nestMounds.get(i);
            if(!store.get(at[0],at[1],at[2]).is(WorldgenContent.TERMITE_NEST)) continue;
            var pos=new BlockPos(at[0],at[1],at[2]);
            // Two passes: the cells of this chunk, known; then, only if none is open, the cells of the next chunk, guessed from the rise.
            Direction face=TermiteNestBlockEntity.door(pos,p->inChunk(p,minX,minZ)
                    &&TermiteNestBlockEntity.doorway(store.get(p.getX(),p.getY(),p.getZ())));
            if(face==null) face=TermiteNestBlockEntity.door(pos,p->!inChunk(p,minX,minZ)
                    &&Math.round(TermiteMounds.rise(m,p.getX()+.5,p.getZ()+.5))<=0);
            store.nest(at[0],at[1],at[2],face!=null?face:TermiteNestBlockEntity.hashedSide(pos));
        }
        // The apron: the ground a colony's foragers work, its spoil and its spent nest all end up round its foot, and
        // R274 asks for that ground to be richer than the plain.
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int bx=minX+x,bz=minZ+z,slot=z*16+x,surface=surfaces[slot];
            if(built[slot]||surface<=minY+4||surface>=maxY-4) continue;
            if(!store.get(bx,surface+1,bz).getFluidState().isEmpty()) continue;
            double apron=0;
            boolean worn=false;
            for(int mi=0;mi<columns.length;mi++) {
                apron=Math.max(apron,TermiteMounds.apron(mounds.get(mi),bx+.5,bz+.5));
                worn|=wornBy(columns[mi],bx,bz);
            }
            // TM-5. The foot of a nest is worn ground: a 4-pixel body is hidden in the grass the apron grows exactly there.
            if(worn) {
                for(int y=surface+1;y<=surface+2;y++) {
                    var over=store.get(bx,y,bz);
                    if(!over.isAir()&&over.canBeReplaced()&&over.getFluidState().isEmpty()) store.set(bx,y,bz,air);
                }
            }
            if(apron<RICH_BAR) continue;
            var face=store.get(bx,surface,bz);
            if(!dressable(face)) continue;
            store.set(bx,surface,bz,rich);
            // One block deeper where the apron is strongest, so a player who digs finds soil and not a skin of it.
            if(apron>.62&&dressable(store.get(bx,surface-1,bz))) store.set(bx,surface-1,bz,rich);
            var over=store.get(bx,surface+1,bz);
            if(!over.isAir()&&!over.canBeReplaced()) continue;
            if(worn) continue;
            double u=Noise.unit(Noise.mix(seed^0x7A11L^((long)bx*0x9E3779B97F4A7C15L)^((long)bz*0x632BE59BD9B4E019L)));
            if(u>=apron*.9) continue;
            // Both replacements are one block tall. Retire the matching upper half
            // only once the apron has actually chosen to replace this plant.
            if(over.getBlock() instanceof DoublePlantBlock&&over.getValue(DoublePlantBlock.HALF)==DoubleBlockHalf.LOWER) {
                var upper=store.get(bx,surface+2,bz);
                if(upper.is(over.getBlock())&&upper.getValue(DoublePlantBlock.HALF)==DoubleBlockHalf.UPPER)
                    store.set(bx,surface+2,bz,upper.getFluidState().createLegacyBlock());
            }
            // Tall dry grass is ONE block on 26.3, with no upper and lower half -- it is not a double plant, and asking it
            // for a half threw from inside chunk generation and took the client down beside every strong apron.
            if(u<apron*TALL_BAR) store.set(bx,surface+1,bz,Blocks.TALL_DRY_GRASS.defaultBlockState());
            else store.set(bx,surface+1,bz,Blocks.SHORT_GRASS.defaultBlockState());
        }
    }

    /** Check the whole column before writing any part of it. A two-block plant can extend one
     *  cell past the crest. Remove that half only for a matched, dry, replaceable pair. */
    private static boolean prepareSpace(Store store,int x,int z,int first,int last) {
        for(int y=first;y<=last;y++) {
            var state=store.get(x,y,z);
            if(state.isAir()) continue;
            if(!state.canBeReplaced()||!state.getFluidState().isEmpty()) return false;
            if(state.getBlock() instanceof DoublePlantBlock) {
                if(state.getValue(DoublePlantBlock.HALF)!=DoubleBlockHalf.LOWER) return false;
                var upper=store.get(x,++y,z);
                if(!upper.is(state.getBlock())||upper.getValue(DoublePlantBlock.HALF)!=DoubleBlockHalf.UPPER
                        ||!upper.canBeReplaced()||!upper.getFluidState().isEmpty()) return false;
                if(y>last) store.set(x,y,z,Blocks.AIR.defaultBlockState());
            }
        }
        return true;
    }

    private static boolean inChunk(BlockPos p,int minX,int minZ) {
        return p.getX()>=minX&&p.getX()<=minX+15&&p.getZ()>=minZ&&p.getZ()<=minZ+15;
    }

    /** Whether a cell is worn ground of a mound's nest ({@code column} is {@link TermiteMounds.Mound#nestColumn}, or null):
     *  within {@link #WORN} of its nest column. A pure function of the mound and the cell. */
    static boolean wornBy(int[] column,int bx,int bz) {
        return column!=null&&Math.hypot(bx-column[0],bz-column[1])<=WORN;
    }

    /** Ground a mound can be built on: the soil, sand and gravel of a plain, and the rock under a thin one. Never
     *  another mound's wall, and never a block a player might have placed in a loaded chunk. */
    static boolean standable(BlockState state) {
        return soil(state)||state.is(BlockTags.SAND)||state.is(Blocks.GRAVEL)||state.is(Blocks.CLAY)
                ||state.is(BlockTags.BASE_STONE_OVERWORLD)||state.is(Blocks.TERRACOTTA);
    }
    /** Ground the apron may turn into the deeper soil: the plain's own soil, and nothing that is a surface in its own
     *  right -- not sand, not rock, not another block this mod laid. */
    static boolean dressable(BlockState state) {
        return soil(state)||state.is(Blocks.CLAY);
    }
    static boolean soil(BlockState state) {
        return state.is(BlockTags.DIRT)||state.is(Blocks.GRASS_BLOCK)||state.is(Blocks.COARSE_DIRT)
                ||state.is(Blocks.ROOTED_DIRT)||state.is(Blocks.PODZOL)||state.is(Blocks.DIRT);
    }
}
