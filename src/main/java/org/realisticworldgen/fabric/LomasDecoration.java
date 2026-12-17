package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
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
 *  Only blocks inside the chunk are written, everything written is decided by the rule at its own column, and nothing
 *  is written over anything but air, so any chunk order lays the same hillside and no plant stands on air (R168). */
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
                // The cactus always stands on its own site's ground, but the chunk's ground can be a block under the
                // model's; carry it down to meet that, or lay nothing, rather than leave it hanging.
                if(!stilt(level,pos,x,y,z)) return;
                // A cactus's foot is a pocket of grit, and vanilla's cactus is only honest -- and only stays put on the
                // next block update -- on sand. The stand sites it on the bare ground between the soil patches, so the
                // block under its foot is the band's own rock or grit, which is turned to the sand it weathers to.
                var under=level.getBlockState(pos.set(x,y-1,z));
                // Any sturdy ground that is not already sand: the painter lays the band's rock from the whole lithology,
                // most of which is not in vanilla's base-stone tag.
                if(!under.is(Blocks.CACTUS)&&!under.is(net.minecraft.tags.BlockTags.SAND)
                        &&under.isFaceSturdy(level,pos,net.minecraft.core.Direction.UP))
                    level.setBlock(pos,Blocks.SAND.defaultBlockState(),2);
                var cactus=Blocks.CACTUS.defaultBlockState();
                if(!cactus.canSurvive(level,pos.set(x,y,z))) return;
                if(!write(level,pos.set(x,y,z),cactus)) return;
                count[4]++;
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
    /** True where the block under (x, y, z) is something a cactus can stand on, after carrying it down up to
     *  {@link #STILT} blocks and filling the gap behind it. */
    private static boolean stilt(WorldGenLevel level,BlockPos.MutableBlockPos pos,int x,int y,int z) {
        if(!level.getBlockState(pos.set(x,y-1,z)).isAir()) return true;
        for(int drop=1;drop<=STILT;drop++) {
            if(!level.getBlockState(pos.set(x,y-drop,z)).isAir()) return false;
            if(!level.getBlockState(pos.set(x,y-drop-1,z)).isAir()) {
                for(int fill=1;fill<=drop;fill++) write(level,pos.set(x,y-fill,z),Blocks.CACTUS.defaultBlockState());
                return true;
            }
        }
        return false;
    }
}
