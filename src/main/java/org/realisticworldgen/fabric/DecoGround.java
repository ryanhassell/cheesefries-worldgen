package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;

/** DECO-BLOCKS 2.0. The blocks one decoration pass reads and writes: ONE chunk's. The game adapter (in
 *  {@link DecoDecoration}) wraps the generation region and the chunk being decorated; a test hands the placers an
 *  array-backed fake (the {@code CaveDressing.Store} pattern), so a placer is a pure function of this view and of
 *  {@link DecoSite}, with no Minecraft world.
 *
 *  <p>THE CONTRACT. Every write is inside the chunk being decorated ({@link #inside}); a placer that writes outside it is
 *  a bug (the fake throws, the game adapter drops the write). A placer reads blocks of its own chunk only, with ONE
 *  exception: {@link #fluid} may be asked of a neighbour chunk's cell (the wash law in {@link DecoDecoration#lay} needs
 *  the water beside an edge column), and the neighbour's fluid is the terrain's, which no decoration pass changes, so the
 *  answer does not depend on which chunk was decorated first, EXCEPT at the sea surface: vanilla {@code freeze_top_layer}
 *  runs inside each chunk's own decoration and turns a sea-level water cell into ice (no fluid), so a neighbour's cell
 *  reads as water before that chunk is decorated and as ice after. Those reads use {@link #seaCell}/{@link #wetOrFrozen},
 *  which count ice as the water it was. */
interface DecoGround {
    /** The block at a cell of THIS chunk. */
    BlockState get(int x,int y,int z);
    /** The fluid at any cell the region holds, this chunk's or a neighbour's. */
    default FluidState fluid(int x,int y,int z) {return get(x,y,z).getFluidState();}
    /** The block at any cell the region holds, this chunk's or a neighbour's: ONLY for {@link #wetOrFrozen}, the ice-or-water question. */
    default BlockState anywhere(int x,int y,int z) {return get(x,y,z);}
    /** Ice a cold coast's freeze pass made from sea water: {@code #minecraft:ice} and the mod's seasonal ice. */
    static boolean frozenWater(BlockState state) {
        return state.is(net.minecraft.tags.BlockTags.ICE)||state.is(WorldgenContent.SEASONAL_ICE);
    }
    /** Whether the cell holds water OR the ice that water froze into, whichever the neighbour chunk's freeze pass has made of it:
     *  the same answer before and after that chunk is decorated, so a placer reading it does not depend on chunk order. */
    default boolean wetOrFrozen(int x,int y,int z) {
        return !fluid(x,y,z).isEmpty()||frozenWater(anywhere(x,y,z));
    }
    /** Replaces a cell of this chunk (flag 2, no neighbour updates). */
    void set(int x,int y,int z,BlockState state);
    /** The topmost block the LIVE {@code WORLD_SURFACE} counts in the column (water, leaves, trees and earlier writes included; never the frozen {@code _WG} map). */
    int top(int x,int z);
    /** The topmost block the LIVE {@code OCEAN_FLOOR} counts in the column: the ground under water (a trunk or a crown on the ground counts). */
    int floor(int x,int z);
    /** Whether leaves roof the column: {@code WORLD_SURFACE > MOTION_BLOCKING_NO_LEAVES}, both live. */
    boolean canopied(int x,int z);
    /** Whether the cell is inside the bounding box of a structure start that touches this chunk. */
    boolean boxed(int x,int y,int z);
    /** Whether the column is one of this chunk's 256. */
    boolean inside(int x,int z);
    /** The lowest and the highest block of the world. */
    int minY();
    int maxY();

    /** The ground a surface decoration may lie on: the SAME list the subbiome accents repaint ({@code SubBiomeDecoration.natural}), not a copy. */
    static boolean natural(BlockState state) {return SubBiomeDecoration.natural(state);}
}
