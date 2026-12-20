package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.planet.LomasStands;
import org.realisticworldgen.planet.LomasStands.Part;
import org.realisticworldgen.planet.PlanetModel;

/** R388. Lays a lomas's stand -- {@link LomasStands} decides every block of it, this turns the decision into blocks.
 *
 *  The tillandsia is this mod's own block and it is the only one here that is laid on BARE ground: it has no roots, so
 *  it is written over sand, gravel, pavement, halite crust or plain rock alike, and refusing it a soil block is the
 *  whole of what R388 is showing. Everything else is vanilla's -- grass, tall grass, fern, two flowers, the dead bush
 *  of the dry edge and the columnar cactus -- because a flush of annual herbs after fog is exactly what vanilla's grass
 *  already is (R225), and it goes only on the thin soil the surface pass laid where the stand is dense.
 *
 *  Plants occupy air in the owning chunk. A cactus may also turn the natural ground at its foot into sand. */
final class LomasDecoration {
    private LomasDecoration() {}
    /** Blocks a cactus is carried down through air to reach ground the model put higher than the chunk did. */
    private static final int STILT=2;

    /** Counts of what was laid, for the in-memory test and the census. */
    record Laid(int tillandsia,int herbs,int ferns,int flowers,int cactus,int deadBushes) {}

    static Laid place(WorldGenLevel level,ChunkAccess chunk,PlanetModel model) {
        return place(level,model,chunk.getPos().getMinBlockX(),chunk.getPos().getMinBlockZ());
    }
    static Laid place(WorldGenLevel level,PlanetModel model,int minX,int minZ) {
        var stands=LomasStands.of(model);
        var pos=new BlockPos.MutableBlockPos();
        int[] count=new int[6];
        stands.chunk(minX,minZ,new LomasStands.Sink() {
            @Override public void at(int x,int y,int z,Part part) {
                if(y<=level.getMinY()+1||y>=level.getMaxY()-1) return;
                if(part!=Part.CACTUS) return;
                if(cactus(level,pos,x,y,z)) count[4]++;
            }
            @Override public void ground(int x,int z,Part part) {
                int top=surface(level,model,x,z);
                if(top==Integer.MIN_VALUE) return;
                if(part==Part.TALL_HERB_LOWER) {
                    var lower=Blocks.TALL_GRASS.defaultBlockState().setValue(DoublePlantBlock.HALF,DoubleBlockHalf.LOWER);
                    if(!lower.canSurvive(level,pos.set(x,top+1,z))||!level.getBlockState(pos.set(x,top+2,z)).isAir()) return;
                    if(!write(level,pos.set(x,top+1,z),lower)) return;
                    write(level,pos.set(x,top+2,z),Blocks.TALL_GRASS.defaultBlockState().setValue(DoublePlantBlock.HALF,DoubleBlockHalf.UPPER));
                    count[1]++;
                    return;
                }
                var state=switch(part) {
                    case TILLANDSIA->AtacamaContent.TILLANDSIA.defaultBlockState();
                    case HERB->Blocks.SHORT_GRASS.defaultBlockState();
                    case FERN->Blocks.FERN.defaultBlockState();
                    case FLOWER->Blocks.OXEYE_DAISY.defaultBlockState();
                    case LATE_FLOWER->Blocks.AZURE_BLUET.defaultBlockState();
                    case DEAD_BUSH->Blocks.DEAD_BUSH.defaultBlockState();
                    default->null;
                };
                if(state==null) return;
                // Every plant is asked whether it can stand on what is there, which for a rooted one on this coast is
                // usually bare rock and usually a refusal -- that is the rule working. The tillandsia passes on anything
                // sturdy, because it asks the ground for nothing but to be there (TillandsiaBlock).
                if(!state.canSurvive(level,pos.set(x,top+1,z))) return;
                if(!write(level,pos.set(x,top+1,z),state)) return;
                switch(part) {
                    case TILLANDSIA->count[0]++;
                    case HERB->count[1]++;
                    case FERN->count[2]++;
                    case FLOWER,LATE_FLOWER->count[3]++;
                    default->count[5]++;
                }
            }
        });
        return new Laid(count[0],count[1],count[2],count[3],count[4],count[5]);
    }

    /** The top of the ground at a column, or MIN_VALUE where there is nothing a plant could stand on. */
    private static int surface(WorldGenLevel level,PlanetModel model,int x,int z) {
        int top=Heights.top(level,Heightmap.Types.OCEAN_FLOOR_WG,x,z);
        if(top<=level.getMinY()) return Integer.MIN_VALUE;
        if(!level.getBlockState(new BlockPos(x,top,z)).getFluidState().isEmpty()) return Integer.MIN_VALUE;
        if(!level.getBlockState(new BlockPos(x,top+1,z)).isAir()) return Integer.MIN_VALUE;
        return top;
    }
    private static boolean write(WorldGenLevel level,BlockPos pos,BlockState state) {
        if(!level.getBlockState(pos).isAir()) return false;
        level.setBlock(pos,state,2);
        return true;
    }
    /** The stand emits each column from the bottom up. Find the real foot before filling a
     *  height mismatch, otherwise the lowest segment can be left standing on bare rock. */
    private static boolean cactus(WorldGenLevel level,BlockPos.MutableBlockPos pos,int x,int y,int z) {
        if(!level.getBlockState(pos.set(x,y,z)).isAir()) return false;
        int floor=y-1;
        var under=level.getBlockState(pos.set(x,floor,z));
        while(under.isAir()) {
            if(y-floor>STILT||floor<=level.getMinY()+1) return false;
            under=level.getBlockState(pos.set(x,--floor,z));
        }
        if(SolverBlocks.protectedCell(under)||!under.getFluidState().isEmpty()) return false;
        boolean convert=!under.is(Blocks.CACTUS)&&!under.is(BlockTags.SUPPORTS_CACTUS);
        if(convert&&(!grit(under)||!under.isFaceSturdy(level,pos,Direction.UP)
                ||!Blocks.SAND.defaultBlockState().is(BlockTags.SUPPORTS_CACTUS))) return false;
        if((convert||under.getBlock() instanceof FallingBlock)
                &&FallingBlock.isFree(level.getBlockState(pos.set(x,floor-1,z)))) return false;

        // Check vanilla cactus clearance for every segment before converting any ground.
        if(level.getBlockState(pos.set(x,y+1,z)).liquid()) return false;
        for(int h=floor+1;h<=y;h++) for(var side:Direction.Plane.HORIZONTAL) {
            int nx=x+side.getStepX(),nz=z+side.getStepZ();
            if(!SubBiomeDecoration.sideAvailable(level,x,z,nx,nz)) return false;
            var beside=level.getBlockState(pos.set(nx,h,nz));
            if(beside.isSolid()||beside.getFluidState().is(FluidTags.LAVA)) return false;
        }
        // An upgrading chunk may only accept part of a vertical column.
        for(int h=convert?floor:floor+1;h<=y;h++) if(!level.ensureCanWrite(pos.set(x,h,z))) return false;
        if(convert&&!level.setBlock(pos.set(x,floor,z),Blocks.SAND.defaultBlockState(),2)) return false;
        var cactus=Blocks.CACTUS.defaultBlockState();
        for(int h=floor+1;h<=y;h++) if(!level.setBlock(pos.set(x,h,z),cactus,2)) return false;
        return true;
    }

    private static boolean grit(BlockState state) {
        return state.is(BlockTags.BASE_STONE_OVERWORLD)||state.is(BlockTags.DIRT)||state.is(BlockTags.GRASS_BLOCKS)
                ||state.is(BlockTags.TERRACOTTA)||state.is(RockContent.GRAVELS_TAG)||state.is(Blocks.GRAVEL)
                ||state.is(Blocks.SANDSTONE)||state.is(Blocks.RED_SANDSTONE)||state.is(Blocks.BASALT)
                ||state.is(Blocks.CALCITE)||state.is(Blocks.CLAY)||state.is(AtacamaContent.DESERT_PAVEMENT)
                ||state.is(WorldgenContent.HALITE)||state.is(WorldgenContent.GYPSUM);
    }
}
