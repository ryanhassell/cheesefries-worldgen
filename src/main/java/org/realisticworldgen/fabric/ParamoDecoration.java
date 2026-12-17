package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.planet.ParamoStands;
import org.realisticworldgen.planet.ParamoStands.Part;
import org.realisticworldgen.planet.PlanetModel;

/** R254. Lays a páramo's stand — {@link ParamoStands} decides every block of it, this turns the decision into blocks.
 *  The frailejones are this mod's own two blocks; the tussock grass and the ferns are vanilla's; the mire is this mod's
 *  own peat, sphagnum and cotton grass from R232's bogs, because a cushion bog is a peat mire and nothing about it needs
 *  a second set of blocks.
 *
 *  Only blocks inside the chunk are written, and everything written is decided by the rule at its own column, so any
 *  chunk order lays the same hillside. Nothing is written over anything but air and the plants the pass itself lays, and
 *  a frailejón whose ground came out a block or two lower than the model said is carried down to it, so no plant stands
 *  on air (R168). */
final class ParamoDecoration {
    private ParamoDecoration() {}
    /** Blocks a frailejón is carried down through air to reach ground the model put higher than the chunk did. */
    private static final int STILT=3;

    /** Counts of what was laid, for the in-memory test. */
    record Laid(int frailejones,int trunks,int tussocks,int cushion,int peat,int cottonGrass) {}

    static Laid place(WorldGenLevel level,ChunkAccess chunk,PlanetModel model) {
        return place(level,model,chunk.getPos().getMinBlockX(),chunk.getPos().getMinBlockZ());
    }
    /** The chunk whose least block corner is (minX, minZ). */
    static Laid place(WorldGenLevel level,PlanetModel model,int minX,int minZ) {
        var stands=ParamoStands.of(model);
        var pos=new BlockPos.MutableBlockPos();
        int[] count=new int[6];
        stands.chunk(minX,minZ,new ParamoStands.Sink() {
            @Override public void at(int x,int y,int z,Part part) {
                if(y<=level.getMinY()+1||y>=level.getMaxY()-1) return;
                var state=part==Part.FRAILEJON_TRUNK?ParamoContent.FRAILEJON_TRUNK.defaultBlockState()
                        :ParamoContent.FRAILEJON.defaultBlockState();
                // A trunk block is only laid where something can hold it up. The plant always stands on its own site's
                // ground, but the chunk's ground can be a block or two under the model's: carry it down to meet it, or
                // lay nothing at all, because a frailejón floating over a hollow is the machine showing through.
                if(part==Part.FRAILEJON_TRUNK&&!stilt(level,pos,x,y,z,state)) return;
                if(part==Part.FRAILEJON_CROWN&&!state.canSurvive(level,pos.set(x,y,z))) return;
                if(!write(level,pos.set(x,y,z),state)) return;
                if(part==Part.FRAILEJON_TRUNK) count[1]++;else count[0]++;
            }
            @Override public void ground(int x,int z,Part part) {
                int top=surface(level,model,x,z);
                if(top==Integer.MIN_VALUE) return;
                if(part==Part.CUSHION||part==Part.RED_CUSHION||part==Part.PEAT_GROUND) {
                    var under=level.getBlockState(pos.set(x,top,z));
                    if(!floor(under)) return;
                    var laid=switch(part) {
                        case CUSHION->WorldgenContent.SPHAGNUM_MOSS.defaultBlockState();
                        case RED_CUSHION->WorldgenContent.RED_SPHAGNUM.defaultBlockState();
                        default->WorldgenContent.PEAT.defaultBlockState();
                    };
                    if(laid==under) return;
                    level.setBlock(pos,laid,2);
                    if(part==Part.PEAT_GROUND) count[4]++;else count[3]++;
                    return;
                }
                if(part==Part.TALL_TUSSOCK_LOWER) {
                    if(!write(level,pos.set(x,top+1,z),Blocks.TALL_GRASS.defaultBlockState().setValue(DoublePlantBlock.HALF,DoubleBlockHalf.LOWER))) return;
                    write(level,pos.set(x,top+2,z),Blocks.TALL_GRASS.defaultBlockState().setValue(DoublePlantBlock.HALF,DoubleBlockHalf.UPPER));
                    count[2]++;
                    return;
                }
                var state=switch(part) {
                    case TUSSOCK->Blocks.SHORT_GRASS.defaultBlockState();
                    case FERN->Blocks.FERN.defaultBlockState();
                    case COTTON_GRASS->WorldgenContent.COTTON_GRASS.defaultBlockState();
                    case MOSS_CARPET->Blocks.MOSS_CARPET.defaultBlockState();
                    case DEAD_BUSH->Blocks.DEAD_BUSH.defaultBlockState();
                    default->null;
                };
                if(state==null||!write(level,pos.set(x,top+1,z),state)) return;
                if(part==Part.COTTON_GRASS) count[5]++;else count[2]++;
            }
        });
        return new Laid(count[0],count[1],count[2],count[3],count[4],count[5]);
    }

    /** The top of the ground at a column, or MIN_VALUE where there is nothing a plant could stand on: water, a leaf, or
     *  a block outside this chunk's reach. */
    private static int surface(WorldGenLevel level,PlanetModel model,int x,int z) {
        int top=Heights.top(level,Heightmap.Types.OCEAN_FLOOR_WG,x,z);
        if(top<=level.getMinY()) return Integer.MIN_VALUE;
        if(!level.getBlockState(new BlockPos(x,top,z)).getFluidState().isEmpty()) return Integer.MIN_VALUE;
        if(!level.getBlockState(new BlockPos(x,top+1,z)).isAir()) return Integer.MIN_VALUE;
        return top;
    }
    /** Ground a mire's peat and cushion can be laid over: soil the surface pass left, or the bare rock of a bench, which
     *  is what a cushion bog grows on where the grit is thin. Never sand, gravel or another mire block. */
    private static boolean floor(BlockState state) {
        return state.is(BlockTags.DIRT)||state.is(BlockTags.GRASS_BLOCKS)||state.is(BlockTags.BASE_STONE_OVERWORLD);
    }
    private static boolean write(WorldGenLevel level,BlockPos pos,BlockState state) {
        if(!level.getBlockState(pos).isAir()) return false;
        level.setBlock(pos,state,2);
        return true;
    }
    /** Carries a trunk block down to the ground the chunk actually has, up to {@link #STILT} blocks, and fills the gap
     *  behind it so nothing is left hanging. False where there is no ground within reach. */
    private static boolean stilt(WorldGenLevel level,BlockPos.MutableBlockPos pos,int x,int y,int z,BlockState state) {
        if(FrailejonTrunkBlock.roots(level.getBlockState(pos.set(x,y-1,z)))) return true;
        for(int drop=1;drop<=STILT;drop++) {
            if(!level.getBlockState(pos.set(x,y-drop,z)).isAir()) return false;
            if(FrailejonTrunkBlock.roots(level.getBlockState(pos.set(x,y-drop-1,z)))) {
                for(int fill=1;fill<=drop;fill++) write(level,pos.set(x,y-fill,z),state);
                return true;
            }
        }
        return false;
    }
}
