package org.realisticworldgen.fabric;

import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import org.realisticworldgen.planet.StoneForests;

/** R208. The blocks of a stone forest, laid after the surface pass: a translation of {@link StoneForests.Column}'s codes into
 *  block states over any block store, so the generator builds them in a chunk and a test builds them in memory by the same
 *  code. */
final class StoneForestBlocks {
    private StoneForestBlocks() {}
    /** Where the blocks are read and written. */
    interface Store {
        BlockState get(int x,int y,int z);
        void set(int x,int y,int z,BlockState state);
    }
    /** The rock of a pinnacle at a block, chosen by the caller from the region's own beds. */
    interface Palette {
        BlockState rock(int x,int y,int z);
    }
    /** The grey weathered rind on a pinnacle: vanilla stone, the plain grey rock, which is what weathered limestone looks like
     *  once rain, lichen and algae have darkened its pale body. Honest and vanilla, so no new block (R225). */
    static final BlockState GREY=Blocks.STONE.defaultBlockState();

    /** Builds the stone forest in the sixteen columns at (minX, minZ). {@code ground} is each column's top solid block after the
     *  surface pass. Rock is laid only into air or a plant; soil is taken out of a slot and rooted under a pinnacle only where it
     *  is soil or the region's rock; a column under water or holding anything else (a structure, a log) is left alone. */
    static void build(StoneForests forests,int minX,int minZ,int minY,int maxY,java.util.function.IntBinaryOperator ground,Palette palette,Store store) {
        if(!forests.touches(minX,minZ)) return;
        var air=Blocks.AIR.defaultBlockState();
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int bx=minX+x,bz=minZ+z;
            var column=forests.column(bx,bz);
            if(column==null||!column.pinnacle&&!column.slot) continue;
            int surface=ground.applyAsInt(bx,bz);
            if(surface<=minY+4||column.top>=maxY-2) continue;
            var over=store.get(bx,surface+1,bz);
            if(!over.getFluidState().isEmpty()) continue;
            if(column.pinnacle) {
                for(int y=surface-3;y<=column.top;y++) {
                    var code=column.at(y,surface);
                    if(code==StoneForests.Block.KEEP) continue;
                    var old=store.get(bx,y,bz);
                    if(code==StoneForests.Block.ROOT) {
                        if(soil(old)) store.set(bx,y,bz,palette.rock(bx,y,bz));
                        continue;
                    }
                    if(!old.isAir()&&!(old.canBeReplaced()&&old.getFluidState().isEmpty())) break;
                    store.set(bx,y,bz,code==StoneForests.Block.GREY?GREY:palette.rock(bx,y,bz));
                }
                continue;
            }
            // A slot: cut down to its floor through the ground only (after the surface pass that is soil, sediment and rock; never
            // a fluid an aquifer left or a block entity), lay the floor, then the plant and the vines.
            int floor=Math.min(column.floor,surface);
            boolean cut=true;
            for(int y=floor+1;y<=surface;y++) {
                var old=store.get(bx,y,bz);
                if(!old.getFluidState().isEmpty()||old.hasBlockEntity()) cut=false;
            }
            if(!cut) continue;
            for(int y=surface+1;y<=surface+2;y++) {
                var old=store.get(bx,y,bz);
                if(!old.isAir()&&old.canBeReplaced()&&old.getFluidState().isEmpty()) store.set(bx,y,bz,air);
            }
            for(int y=floor+1;y<=surface;y++) store.set(bx,y,bz,air);
            var laid=switch(column.floorBlock) {
                case MOSS -> Blocks.MOSS_BLOCK.defaultBlockState();
                case COARSE -> Blocks.COARSE_DIRT.defaultBlockState();
                default -> Blocks.GRASS_BLOCK.defaultBlockState();
            };
            store.set(bx,floor,bz,laid);
            // Soil under a floor cut into rock: the soil collected in the slot is more than a skin.
            var under=store.get(bx,floor-1,bz);
            if(!soil(under)&&under.isSolidRender()) store.set(bx,floor-1,bz,Blocks.DIRT.defaultBlockState());
            int up=floor+1;
            switch(column.plant) {
                case FERN -> store.set(bx,up,bz,Blocks.FERN.defaultBlockState());
                case GRASS -> store.set(bx,up,bz,Blocks.SHORT_GRASS.defaultBlockState());
                case MOSS_CARPET -> store.set(bx,up,bz,Blocks.MOSS_CARPET.defaultBlockState());
                case BUSH -> store.set(bx,up,bz,Blocks.BUSH.defaultBlockState());
                case LARGE_FERN -> {
                    store.set(bx,up,bz,Blocks.LARGE_FERN.defaultBlockState().setValue(DoublePlantBlock.HALF,DoubleBlockHalf.LOWER));
                    store.set(bx,up+1,bz,Blocks.LARGE_FERN.defaultBlockState().setValue(DoublePlantBlock.HALF,DoubleBlockHalf.UPPER));
                }
                default -> {}
            }
            for(int y=floor+2;y<=Math.min(maxY-1,floor+StoneForests.MAX_HEIGHT+1);y++) {
                int mask=column.vines(y);
                if(mask==0) continue;
                var old=store.get(bx,y,bz);
                if(!old.isAir()) continue;
                store.set(bx,y,bz,vine(mask));
            }
        }
    }
    /** A vine on the faces of a mask from {@link StoneForests.Column#vines}: 1 north, 2 east, 4 south, 8 west. */
    static BlockState vine(int mask) {
        var state=Blocks.VINE.defaultBlockState();
        if((mask&1)!=0) state=state.setValue(VineBlock.getPropertyForFace(Direction.NORTH),true);
        if((mask&2)!=0) state=state.setValue(VineBlock.getPropertyForFace(Direction.EAST),true);
        if((mask&4)!=0) state=state.setValue(VineBlock.getPropertyForFace(Direction.SOUTH),true);
        if((mask&8)!=0) state=state.setValue(VineBlock.getPropertyForFace(Direction.WEST),true);
        return state;
    }
    /** The soil family the surface pass lays: both dirt tags, since 26.x moved grass and podzol to #grass_blocks, moss and mud,
     *  with the blocks named as well, so the answer holds before tags are bound (the in-memory test). */
    static boolean soil(BlockState state) {
        return state.is(BlockTags.DIRT)||state.is(BlockTags.GRASS_BLOCKS)||state.is(Blocks.DIRT)||state.is(Blocks.GRASS_BLOCK)
                ||state.is(Blocks.COARSE_DIRT)||state.is(Blocks.PODZOL)||state.is(Blocks.ROOTED_DIRT)||state.is(Blocks.MYCELIUM)
                ||state.is(Blocks.MOSS_BLOCK)||state.is(Blocks.MUD);
    }
}
