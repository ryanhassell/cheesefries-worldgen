package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SpeleothemBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.realisticworldgen.planet.Freezing;
import org.realisticworldgen.planet.Glaciers;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.PlanetModel;

/** Hanging vanilla icicles under cold ledges and glacier roofs. The climate is the
 * column's long-term climate so a chunk is the same whichever season it first loads in. */
final class IcicleDecoration {
    private static final long PATCH=0x96d5b72ff853de19L,DRIP=0x514b4526L,LENGTH=0x14b7af5cL;
    private static final int HEADROOM=2,MAX_LENGTH=4;

    private IcicleDecoration() {}
    @FunctionalInterface interface Climate {double temperature(int x,int z);}

    static void place(DecoGround ground,PlanetModel model,int minX,int minZ) {
        place(ground,model.seed,minX,minZ,(x,z)->model.column(x,z).temperature());
    }

    static void place(DecoGround g,long seed,int minX,int minZ,Climate climate) {
        for(int z=minZ;z<minZ+16;z++) for(int x=minX;x<minX+16;x++) {
            // Adjacent chunks share the patch field. Each pendant only reads its own column.
            double patch=Noise.value(seed^PATCH,x/5.5,0,z/5.5);
            if(patch<=.12||DecoDecoration.roll(seed,DRIP,x,0,z)>.18+.60*patch) continue;
            double temperature=climate.temperature(x,z);
            if(!(temperature<=Glaciers.ELA)) continue;
            int top=Math.min(g.maxY(),g.floor(x,z));
            int bottom=Math.max(g.minY()+HEADROOM+1,top-64);
            if(top<bottom) continue;
            var roof=g.get(x,top,z);
            for(int y=top;y>=bottom;y--) {
                var below=g.get(x,y-1,z);
                if(below.isAir()&&!roof.isAir()&&eligible(roof,temperature,top-y)&&!g.boxed(x,y,z)) {
                    double length=1.7*patch+.55*Freezing.hardness(temperature)+1.35*DecoDecoration.roll(seed,LENGTH,x,y,z);
                    hang(g,x,y,z,Math.min(MAX_LENGTH,1+(int)length));
                    break;
                }
                roof=below;
            }
        }
    }

    private static boolean eligible(BlockState roof,double temperature,int depth) {
        // A stone ledge needs a sustained freeze close to the surface. Deeper
        // pendants require a natural ice roof. Never attach to trees or a building.
        boolean ice=roof.is(Blocks.PACKED_ICE)||roof.is(Blocks.BLUE_ICE)||roof.is(Blocks.ICE)||roof.is(Blocks.SNOW_BLOCK);
        if(!ice&&(depth>24||!Freezing.freezesMovingWater(temperature)
                ||!(roof.is(BlockTags.BASE_STONE_OVERWORLD)||roof.is(Blocks.CALCITE)))) return false;
        return !roof.hasBlockEntity()&&roof.getFluidState().isEmpty()
                &&roof.isFaceSturdy(EmptyBlockGetter.INSTANCE,BlockPos.ZERO,Direction.DOWN);
    }

    private static void hang(DecoGround g,int x,int y,int z,int wanted) {
        // Shorten before the first obstruction so a short cluster still ends
        // in a real tip. Leave room to walk, and keep water and structure cells intact.
        int clear=0;
        while(clear<wanted+HEADROOM) {
            int at=y-clear-1;
            if(at<g.minY()||g.boxed(x,at,z)||!g.get(x,at,z).isAir()) break;
            clear++;
        }
        int length=clear-HEADROOM;
        for(int i=0;i<length;i++) {
            var icicle=Blocks.ICICLE.defaultBlockState()
                    .setValue(SpeleothemBlock.TIP_DIRECTION,Direction.DOWN)
                    .setValue(SpeleothemBlock.THICKNESS,CaveDressing.thickness(i,length))
                    .setValue(BlockStateProperties.ATTACHED,i==0);
            g.set(x,y-1-i,z,icicle);
        }
    }
}
