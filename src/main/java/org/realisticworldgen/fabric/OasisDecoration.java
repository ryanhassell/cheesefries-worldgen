package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.planet.OasisStand;
import org.realisticworldgen.planet.OasisStand.Part;
import org.realisticworldgen.planet.PlanetModel;

/** R386. Lays an oasis's stand -- {@link OasisStand} decides every block of it, this turns the decision into blocks: the
 *  date palms with their fronds and dates, the grass, ferns and bushes under them, and the reeds at the water.
 *
 *  NOT THE WATER. The pond, its bed, its rim and the salt on it are laid with the ground, before any feature, by the chunk
 *  generator ({@code PlanetChunkGenerator.buildOases}), so by the time this runs the water is there and nothing here
 *  places or removes a block of it; a reed standing in the shallows is written into a block that is already water, as a
 *  waterlogged block, and takes none away.
 *
 *  Only blocks inside the chunk are written, a palm's base is read off the MODEL (the column's own top, which is what the
 *  density lays) and never off a neighbouring chunk, and nothing is written over anything but air and loose plants, so
 *  each chunk can lay its own slice in either order. Check the whole trunk where the entire tree is local (R168). */
final class OasisDecoration {
    private OasisDecoration() {}
    /** Counts of what was laid, for the census and a test. */
    record Laid(int trunks,int fronds,int dates,int plants,int reeds) {}

    static Laid place(WorldGenLevel level,ChunkAccess chunk,PlanetModel model) {
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        var oases=model.oases();
        if(!oases.touches(minX+8,minZ+8)) return new Laid(0,0,0,0,0);
        var stand=new OasisStand(oases);
        var pos=new BlockPos.MutableBlockPos();
        int sea=model.config.seaLevel();
        int[] count=new int[5];
        // 1. The ground cover and the reeds, read off the ground the chunk has before any palm stands on it.
        for(int z=minZ;z<minZ+16;z++) for(int x=minX;x<minX+16;x++) {
            var part=stand.ground(x,z);
            if(part==null) continue;
            int top=Heights.top(level,Heightmap.Types.OCEAN_FLOOR_WG,x,z);
            if(top<=level.getMinY()+1||top>=level.getMaxY()-4) continue;
            if(part==Part.REED) {if(reed(level,pos,x,top,z)) count[4]++;continue;}
            var ground=level.getBlockState(pos.set(x,top,z));
            if(!ground.is(net.minecraft.tags.BlockTags.DIRT)&&!ground.is(net.minecraft.tags.BlockTags.GRASS_BLOCKS)) continue;
            if(!level.getBlockState(pos.set(x,top+1,z)).isAir()) continue;
            boolean laid=switch(part) {
                case GRASS->write(level,pos.set(x,top+1,z),Blocks.SHORT_GRASS.defaultBlockState());
                case FERN->write(level,pos.set(x,top+1,z),Blocks.FERN.defaultBlockState());
                case BUSH->write(level,pos.set(x,top+1,z),Blocks.BUSH.defaultBlockState());
                case TALL_GRASS->{
                    var lower=Blocks.TALL_GRASS.defaultBlockState().setValue(DoublePlantBlock.HALF,DoubleBlockHalf.LOWER);
                    yield pair(level,pos,x,top,z,lower,lower.setValue(DoublePlantBlock.HALF,DoubleBlockHalf.UPPER));
                }
                default->false;
            };
            if(laid) count[3]++;
        }
        // 2. The palms, every one whose trunk or crown reaches this chunk, each standing on its own base's ground.
        var fronds=new java.util.ArrayList<BlockPos>();
        var dates=new java.util.ArrayList<int[]>();
        var log=OasisContent.DATE_PALM_LOG.defaultBlockState().setValue(RotatedPillarBlock.AXIS,Direction.Axis.Y);
        palms:for(var palm:stand.palms(minX,minZ,minX+15,minZ+15)) {
            int base=model.column(palm.x(),palm.z()).top(sea);
            var blocks=OasisStand.blocks(palm);
            // A partial veto leaves an isolated crown in the other slice. Only decide for a whole local tree.
            boolean local=true;
            for(var b:blocks) {
                int x=palm.x()+b.dx(),z=palm.z()+b.dz();
                if(x<minX||z<minZ||x>=minX+16||z>=minZ+16) {local=false;break;}
            }
            if(local) {
                if(base<=level.getMinY()||base+palm.height()>=level.getMaxY()-1) continue;
                var ground=level.getBlockState(pos.set(palm.x(),base,palm.z()));
                if(!ground.getFluidState().isEmpty()||SolverBlocks.protectedCell(ground)||!ground.isFaceSturdy(level,pos,Direction.UP))
                    continue;
                for(var b:blocks) if(b.part()==Part.TRUNK) {
                    pos.set(palm.x()+b.dx(),base+1+b.dy(),palm.z()+b.dz());
                    var here=level.getBlockState(pos);
                    if(here!=log&&(!trunkSpace(here)||!level.ensureCanWrite(pos))) continue palms;
                }
            }
            for(var b:blocks) {
                int x=palm.x()+b.dx(),y=base+1+b.dy(),z=palm.z()+b.dz();
                if(x<minX||z<minZ||x>=minX+16||z>=minZ+16) continue;
                if(y<=level.getMinY()+1||y>=level.getMaxY()-1) continue;
                switch(b.part()) {
                    case TRUNK->{
                        var here=level.getBlockState(pos.set(x,y,z));
                        if(here==log) continue;
                        if(trunkSpace(here)&&level.setBlock(pos,log,2)) count[0]++;
                        else if(local) continue palms; // Core emits all logs before the first frond or date.
                    }
                    case FRONDS->fronds.add(new BlockPos(x,y,z));
                    case DATES->dates.add(new int[]{x,y,z});
                    default->{}
                }
            }
        }
        // Let trunks win over this pass's crowns without treating existing persistent leaves as disposable.
        for(var at:fronds) if(write(level,at,crown())) count[1]++;
        // 3. The dates, last, so each hangs only where the palm it hangs from has been laid over it.
        for(int[] d:dates) {
            var state=OasisContent.DATES.defaultBlockState();
            if(!state.canSurvive(level,pos.set(d[0],d[1],d[2]))) continue;
            if(write(level,pos,state)) count[2]++;
        }
        return new Laid(count[0],count[1],count[2],count[3],count[4]);
    }

    private static boolean trunkSpace(BlockState here) {
        if(here.isAir()) return true;
        if(!here.getFluidState().isEmpty()||SolverBlocks.protectedCell(here)) return false;
        return here.is(Blocks.JUNGLE_LEAVES)?!here.getValue(BlockStateProperties.PERSISTENT):here.canBeReplaced();
    }

    static BlockState crown() {
        return Blocks.JUNGLE_LEAVES.defaultBlockState().setValue(BlockStateProperties.PERSISTENT,true);
    }

    /** A reed at a column: in the shallows, a foot waterlogged in the one block of water and a head clear of it; on the wet
     *  ground at the waterline, a two-block plant. The block's own rule decides whether its foot can root there. */
    private static boolean reed(WorldGenLevel level,BlockPos.MutableBlockPos pos,int x,int top,int z) {
        var rush=WorldgenContent.BULRUSH.defaultBlockState();
        var over=level.getBlockState(pos.set(x,top+1,z));
        boolean wet=over.is(Blocks.WATER)&&over.getFluidState().isSource();
        if(!wet&&!over.isAir()) return false;
        var foot=rush.setValue(BulrushBlock.PART,BulrushBlock.Part.BOTTOM).setValue(BulrushBlock.WATERLOGGED,wet);
        return pair(level,pos,x,top,z,foot,rush.setValue(BulrushBlock.PART,BulrushBlock.Part.TOP));
    }

    /** Callers checked the lower cell, which may be source water for a reed. */
    private static boolean pair(WorldGenLevel level,BlockPos.MutableBlockPos pos,int x,int top,int z,BlockState foot,BlockState head) {
        if(!foot.canSurvive(level,pos.set(x,top+1,z))||!level.ensureCanWrite(pos)) return false;
        if(!level.getBlockState(pos.set(x,top+2,z)).isAir()||!level.ensureCanWrite(pos)) return false;
        return level.setBlock(pos.set(x,top+1,z),foot,2)&&level.setBlock(pos.set(x,top+2,z),head,2);
    }
    private static boolean write(WorldGenLevel level,BlockPos pos,BlockState state) {
        var here=level.getBlockState(pos);
        if(!here.isAir()) return false;
        return level.setBlock(pos,state,2);
    }
}
