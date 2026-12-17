package org.realisticworldgen.fabric;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.SpeleothemBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SpeleothemThickness;
import org.realisticworldgen.planet.BlueHoles;

/** R207. The blocks of a blue hole: the carve after the fill and the dressing after the surface pass, each a translation of
 *  {@link BlueHoles.Column}'s codes into block states over any block store, so the generator lays them in a chunk and a test
 *  lays them in memory by the same code. */
final class BlueHoleBlocks {
    private BlueHoleBlocks() {}
    /** Where the blocks are read and written. */
    interface Store {
        BlockState get(int x,int y,int z);
        void set(int x,int y,int z,BlockState state);
    }
    /** The rock of the wall and the sediment of the floor at a block, chosen by the caller from its own palettes. */
    interface Palette {
        BlockState wall(int x,int y,int z);
        BlockState floor(int x,int y,int z);
    }

    /** Cuts the holes into the sixteen columns at (minX, minZ): water in the hole; round it, air, fluid or a replaceable block
     *  left by the fill (a noise cave, an aquifer's pocket) becomes {@code rock}, as does loose sediment standing over the
     *  water. A column's own ground is read from its blocks, the first solid block at or under the sea, since the fill's
     *  interpolation can leave it a block from the model's height. */
    static void carve(BlueHoles holes,int minX,int minZ,int minY,int maxY,int sea,BlockState rock,Store store) {
        if(!holes.touches(minX,minZ)) return;
        var water=Blocks.WATER.defaultBlockState();
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int bx=minX+x,bz=minZ+z;
            var column=holes.column(bx,bz);
            if(column==null) continue;
            int low=Math.max(minY,column.minY),high=Math.min(maxY,column.maxY),top=low-1;
            for(int y=Math.min(sea,high);y>=low;y--) {
                var state=store.get(bx,y,bz);
                if(!state.isAir()&&state.getFluidState().isEmpty()) {top=y;break;}
            }
            for(int y=low;y<=high;y++) {
                var code=column.carve(y,top);
                if(code==BlueHoles.Block.KEEP) continue;
                var old=store.get(bx,y,bz);
                if(code==BlueHoles.Block.WATER) {
                    if(!old.is(Blocks.WATER)||!old.getFluidState().isSource()) store.set(bx,y,bz,water);
                } else if(old.isAir()||!old.getFluidState().isEmpty()||old.canBeReplaced()
                        ||old.getBlock() instanceof FallingBlock&&column.hole(y-1)) store.set(bx,y,bz,rock);
            }
        }
    }

    /** Dresses the holes in the sixteen columns at (minX, minZ): bedded platform rock in the wall, flowstone where speleothems
     *  grow, waterlogged pointed dripstone hanging under the roofs and standing on recess floors, the floor and ledges in the
     *  bank's sediment, and a broken lip of reef rock on the bank at the rim, live coral where the water is warm.
     *  {@code ground} is each column's top solid block after the surface pass. */
    static void dress(BlueHoles holes,long seed,int minX,int minZ,int minY,int maxY,java.util.function.IntBinaryOperator ground,Palette palette,Store store) {
        if(!holes.touches(minX,minZ)) return;
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int bx=minX+x,bz=minZ+z;
            var column=holes.column(bx,bz);
            if(column==null) continue;
            int top=ground.applyAsInt(bx,bz);
            for(int y=Math.max(minY,column.minY),high=Math.min(maxY,column.maxY);y<=high;y++) {
                var code=column.dress(y,top);
                if(code==BlueHoles.Block.KEEP||code==BlueHoles.Block.WATER) continue;
                var old=store.get(bx,y,bz);
                boolean wet=old.is(Blocks.WATER),open=old.isAir()||wet;
                BlockState laid=switch(code) {
                    case WALL -> open?null:palette.wall(bx,y,bz);
                    case FLOW -> open?null:WorldgenContent.TRAVERTINE.defaultBlockState();
                    case FLOOR -> open?null:palette.floor(bx,y,bz);
                    case LIP -> wet?Blocks.CALCITE.defaultBlockState():null;
                    case CORAL -> wet?coral(seed,bx,y,bz):null;
                    default -> wet?speleothem(code):null;
                };
                if(laid!=null&&laid!=old) store.set(bx,y,bz,laid);
            }
        }
    }
    /** A rim block of a warm hole: reef rock, or a head of one of the four reef-building corals. */
    static BlockState coral(long seed,int x,int y,int z) {
        return switch(BlueHoles.rimCoral(seed,x,y,z)) {
            case 0 -> Blocks.BRAIN_CORAL_BLOCK.defaultBlockState();
            case 1 -> Blocks.TUBE_CORAL_BLOCK.defaultBlockState();
            case 2 -> Blocks.FIRE_CORAL_BLOCK.defaultBlockState();
            case 3 -> Blocks.HORN_CORAL_BLOCK.defaultBlockState();
            default -> Blocks.CALCITE.defaultBlockState();
        };
    }
    /** Waterlogged calcite speleothem for one of the speleothem codes. */
    static BlockState speleothem(BlueHoles.Block code) {
        int part=code.ordinal()-BlueHoles.Block.DRIP_DOWN_TIP.ordinal();
        var thickness=switch(part%4) {
            case 0 -> SpeleothemThickness.TIP;
            case 1 -> SpeleothemThickness.FRUSTUM;
            case 2 -> SpeleothemThickness.MIDDLE;
            default -> SpeleothemThickness.BASE;
        };
        return SpeleoContent.speleothem(org.realisticworldgen.planet.Speleothems.Family.CALCITE).defaultBlockState()
                .setValue(SpeleothemBlock.TIP_DIRECTION,part<4?Direction.DOWN:Direction.UP)
                .setValue(SpeleothemBlock.THICKNESS,thickness)
                .setValue(SpeleothemBlock.WATERLOGGED,true);
    }
}
