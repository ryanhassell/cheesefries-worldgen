package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.KelpBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.material.Fluids;
import org.realisticworldgen.planet.KelpForests;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.Shores;

/** R215. Lays a kelp forest's plants on the reef the surface pass bared ({@link KelpForests#column}): vanilla kelp from its
 *  holdfast on the rock to the surface for the canopy, short kelp and red seaweed for the understory, urchins on the barrens.
 *  And takes vanilla's own kelp out of water warm enough for reefs, where no kelp grows.
 *
 *  Vanilla kelp is honest here and is used as it is: giant kelp is a brown alga that climbs from a holdfast to the light, which
 *  is what the block is, and the only change is its length, from the ten blocks vanilla's feature grows it to the whole water
 *  column. Its tip is laid at its full age, so it never grows out of the water or on past the height the rule gave it.
 *
 *  Each column is decided by the rule at that column and written only inside the chunk, from the column's own blocks (its bed
 *  and water, found by reading down from the surface), so any chunk order lays the same forest. A plant is laid only in
 *  source water over a bed it can stand on, and the canopy only where the water runs unbroken from the bed to the surface. */
final class KelpForestDecoration {
    private KelpForestDecoration() {}
    /** Blocks of open water a canopy plant needs over its bed at the least: under that the rule's column is a short kelp. */
    static final int CANOPY_MIN=3;

    /** Counts of what was laid, for the in-memory test. */
    record Laid(int canopy,int canopyBlocks,int shortKelp,int seaweed,int urchins,int stripped) {}

    static Laid place(WorldGenLevel level,ChunkAccess chunk,PlanetModel model) {
        return place(level,model,chunk.getPos().getMinBlockX(),chunk.getPos().getMinBlockZ());
    }
    /** The chunk whose least block corner is (minX, minZ). */
    static Laid place(WorldGenLevel level,PlanetModel model,int minX,int minZ) {
        var kelp=KelpForests.of(model);
        int sea=model.config.seaLevel();
        int canopy=0,canopyBlocks=0,shortKelp=0,seaweed=0,urchins=0,stripped=0;
        var pos=new BlockPos.MutableBlockPos();
        for(int z=minZ;z<minZ+16;z++) for(int x=minX;x<minX+16;x++) {
            var s=model.column(x,z);
            if(!Shores.sea(s,sea)) continue;
            if(s.temperature()>KelpForests.REEF_LINE) {stripped+=strip(level,pos,x,z,sea,(int)Math.floor(s.height())-4);continue;}
            // R395. Nothing grows under an ice shelf: no light reaches the sea under the plain, and a tidal crack's water is
            // the only way down to it, which a kelp stalk would otherwise climb.
            if(org.realisticworldgen.planet.IceShelves.of(model).at(x,z)!=null) continue;
            if(!kelp.candidate(s)) continue;
            var column=kelp.column(s,x,z);
            if(column.growth()==KelpForests.Growth.NONE) continue;
            // The surface, and the bed under the water, from the column's own blocks.
            int surface=sea+1;
            while(surface>sea-4&&!water(level.getBlockState(pos.set(x,surface,z)))) surface--;
            if(!water(level.getBlockState(pos.set(x,surface,z)))) continue;
            int bed=surface;
            while(bed>level.getMinY()&&water(level.getBlockState(pos.set(x,bed,z)))) bed--;
            var ground=level.getBlockState(pos.set(x,bed,z));
            if(!ground.isFaceSturdy(level,pos,Direction.UP)||ground.is(Blocks.MAGMA_BLOCK)) continue;
            int room=surface-bed;
            int height;
            switch(column.growth()) {
                case CANOPY,SHORT_KELP -> {
                    if(room<2) continue;
                    if(column.growth()==KelpForests.Growth.CANOPY&&room>=CANOPY_MIN) {
                        canopy++;
                        canopyBlocks+=stalk(level,pos,x,z,bed,room);
                        continue; // The canopy already replaces every plant up to the surface.
                    }
                    height=column.growth()==KelpForests.Growth.CANOPY?room-1:Math.min(column.kelp(),room-1);
                    shortKelp++;
                    stalk(level,pos,x,z,bed,height);
                }
                case RED_SEAWEED -> {
                    height=1;
                    level.setBlock(pos.set(x,bed+1,z),KelpForestContent.RED_SEAWEED.defaultBlockState(),2);
                    seaweed++;
                }
                case URCHIN -> {
                    height=1;
                    level.setBlock(pos.set(x,bed+1,z),KelpForestContent.SEA_URCHIN.defaultBlockState().setValue(SeaUrchinBlock.WATERLOGGED,true),2);
                    urchins++;
                }
                default -> {continue;}
            }
            clearDisplacedPlant(level,pos,x,z,bed+height,surface);
        }
        return new Laid(canopy,canopyBlocks,shortKelp,seaweed,urchins,stripped);
    }
    /** Vanilla vegetation counts as water above the bed. A shorter replacement removes its base,
     *  so restore source water through the old stalk's tip or the other half of tall seagrass. */
    static void clearDisplacedPlant(WorldGenLevel level,BlockPos.MutableBlockPos pos,int x,int z,int top,int surface) {
        for(int y=top+1;y<=surface;y++) {
            var state=level.getBlockState(pos.set(x,y,z));
            boolean stem=state.is(Blocks.KELP_PLANT);
            boolean upper=y==top+1&&state.is(Blocks.TALL_SEAGRASS)
                    &&state.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF)==DoubleBlockHalf.UPPER;
            if(!stem&&!state.is(Blocks.KELP)&&!upper) break;
            level.setBlock(pos,Blocks.WATER.defaultBlockState(),2);
            if(!stem) break;
        }
    }

    /** A kelp plant of {@code height} blocks standing on the bed: stem blocks under a tip at its full age. */
    private static int stalk(WorldGenLevel level,BlockPos.MutableBlockPos pos,int x,int z,int bed,int height) {
        for(int k=1;k<=height;k++) {
            BlockState state=k==height?Blocks.KELP.defaultBlockState().setValue(KelpBlock.AGE,KelpBlock.MAX_AGE):Blocks.KELP_PLANT.defaultBlockState();
            level.setBlock(pos.set(x,bed+k,z),state,2);
        }
        return height;
    }
    /** Whether a block is the water a plant may be laid in: a source block, or vanilla's own sea plants standing in one, which the
     *  forest's own take the place of. */
    private static boolean water(BlockState state) {
        return state.is(Blocks.WATER)&&state.getFluidState().isSourceOfType(Fluids.WATER)
                ||state.is(Blocks.KELP)||state.is(Blocks.KELP_PLANT)||state.is(Blocks.SEAGRASS)||state.is(Blocks.TALL_SEAGRASS);
    }
    /** Vanilla's kelp taken out of a warm column: no kelp grows in water warm enough for reefs. Read from the surface down to a
     *  little under the model's bed. */
    private static int strip(WorldGenLevel level,BlockPos.MutableBlockPos pos,int x,int z,int sea,int floor) {
        int removed=0;
        for(int y=sea;y>=Math.max(floor,level.getMinY());y--) {
            var state=level.getBlockState(pos.set(x,y,z));
            if(state.is(Blocks.KELP)||state.is(Blocks.KELP_PLANT)) {level.setBlock(pos,Blocks.WATER.defaultBlockState(),2);removed++;}
        }
        return removed;
    }
}
