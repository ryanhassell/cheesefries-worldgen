package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.WhaleFalls;

/** R319, R202. Lays the whale falls the model has sited ({@link WhaleFalls}) onto the deep floor as the chunks are made,
 *  so that a player who dives on a road's deep water finds one that was there before they arrived.
 *
 *  <h2>Chunk order does not matter</h2>
 *  A fall is up to fifteen blocks long and will therefore usually straddle a chunk boundary. Writing it from the chunk
 *  its centre is in would lay half of it into a neighbour that may not exist yet, and writing it from every chunk it
 *  touches would lay it several times. So each chunk asks for every fall whose CENTRE lies within a fall's own reach of
 *  it, lays the whole of that fall, and writes only the blocks that land inside its own sixteen columns -- which is the
 *  same discipline the kelp forest uses and means any chunk order gives the same sea floor.
 *
 *  The cost is one hash per {@link WhaleFalls#CELL}-block cell touched, which for a sixteen-block chunk is almost always
 *  the same one cell and almost always answers no. */
final class WhaleFallDecoration {
    private WhaleFallDecoration() {}

    /** What was laid, for the in-memory test. */
    record Laid(int falls,int flesh,int enriched,int bones,int clams) {}

    static Laid place(WorldGenLevel level,ChunkAccess chunk,PlanetModel model) {
        return place(level,model,chunk.getPos().getMinBlockX(),chunk.getPos().getMinBlockZ());
    }
    static Laid place(WorldGenLevel level,PlanetModel model,int minX,int minZ) {
        int reach=WhaleFalls.LENGTH_MAX;
        var falls=WhaleFalls.near(model,minX-reach,minZ-reach,minX+15+reach,minZ+15+reach);
        if(falls.isEmpty()) return new Laid(0,0,0,0,0);
        int flesh=0,enriched=0,bones=0,clams=0;
        for(var fall:falls) {
            // The fall's own seed, so the ribs it grows are the same ribs whichever chunk lays them.
            var random=RandomSource.create(model.seed^((long)fall.x()<<32)^fall.z());
            int floor=floorAt(level,fall.x(),fall.z());
            if(floor==Integer.MIN_VALUE) continue;
            var within=new net.minecraft.world.level.levelgen.structure.BoundingBox(
                    minX,level.getMinY(),minZ,minX+15,level.getMaxY(),minZ+15);
            var at=new BlockPos(fall.x(),floor,fall.z());
            WhaleFallBlocks.lay(level,at,fall.bearing(),fall.length(),fall.stage(),random,within);
            // The clams round it, after the bones, from the fall's own seed and each column's own position.
            clams+=WhaleFallBlocks.clams(level,at,fall.bearing(),fall.length(),fall.stage(),
                    model.seed^((long)fall.x()<<32)^fall.z(),within);
            switch(fall.stage()) {case FLESH->flesh++;case ENRICHED->enriched++;case BONES->bones++;}
        }
        return new Laid(falls.size(),flesh,enriched,bones,clams);
    }

    /** The top of the sea floor at a column, read from the chunk's own blocks rather than from the model, so a fall
     *  rests on the ground that was actually built. */
    private static int floorAt(WorldGenLevel level,int x,int z) {
        var pos=new BlockPos.MutableBlockPos();
        int top=Heights.top(level,net.minecraft.world.level.levelgen.Heightmap.Types.OCEAN_FLOOR_WG,x,z);
        // The centre chunk may already have laid the spine. At the centre (never the skull)
        // there is one body block. The terrain heightmap can still point to the bed below it.
        var ground=level.getBlockState(pos.set(x,top,z));
        if(body(ground)) {
            if(top<=level.getMinY()) return Integer.MIN_VALUE;
            top--;
            ground=level.getBlockState(pos.set(x,top,z));
        }
        if(ground.isAir()||body(ground)) return Integer.MIN_VALUE;
        pos.set(x,top+1,z);
        return level.getFluidState(pos).is(net.minecraft.tags.FluidTags.WATER)||body(level.getBlockState(pos))
                ?top:Integer.MIN_VALUE;
    }

    private static boolean body(BlockState state) {
        return state.is(WhaleFallBlocks.WHALE_BONE)||state.is(WhaleFallBlocks.WHALE_FALL);
    }
}
