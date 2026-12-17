package org.realisticworldgen.fabric;

import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.blending.Blender;
import org.realisticworldgen.planet.PlanetModel;

/** Runs the engine's noise fill only as high as a chunk can contain anything but air.
 *
 *  The planet's column is 768 blocks, twice vanilla's, so that the highest ranges have headroom — but most
 *  chunks are ocean, coast and lowland whose ground stops below Y 150, and the engine visits every one of the
 *  768 levels of every column regardless, sampling the density, consulting the aquifer and writing nothing.
 *  Profiling put that fill at twice vanilla's cost. Here each chunk's fill stops at the lowest 16-block boundary
 *  that is provably above every non-air block the full column would place.
 *
 *  PROVABLY, because this must not change a single block. Above the chunk's ceiling:
 *  <ul><li>SOLID is negative: its surface term is (height + 0.5 - y) / 12 and every other term only lowers it
 *      (see {@link PlanetDensity#SOLID_CEILING_ABOVE_SURFACE});</li>
 *  <li>so the aquifer decides, and above its own skip height it returns the global fluid, which is air at and
 *      above sea level. That skip height is recomputed below with the same box and the same formula the
 *      engine's aquifer uses, from the same surface-level values, and the ceiling is kept above it;</li>
 *  <li>structure beards and old-chunk blending can ADD density above the ground, so a chunk with any structure
 *      reference, or any blending, is filled at full height exactly as before.</li></ul>
 *  Air is never written by the fill (the engine skips it), so the blocks, heightmaps and post-processing marks
 *  it leaves are identical. On 26.3 (R267) only the fill's density request is shortened: the chunk's noise state, its
 *  aquifer, the surface rules and the carvers all keep the full column, and below the ceiling the two agree. The
 *  terrain fingerprint in GenerationCostFixture is the check that this stayed true. */
final class NoiseExtent {
    /** {@code -Drealistic_worldgen.noiseExtent=false} fills every chunk at full height, as before this existed.
     *  It cannot change the terrain either way; it is there to measure the saving and as an escape hatch. */
    static final boolean ENABLED=!"false".equalsIgnoreCase(System.getProperty("realistic_worldgen.noiseExtent"));
    private static final int STEP=16;
    /** Kept between the proven ceiling and the top of the shortened column, so rounding in either bound can
     *  never bring the fill to within one aquifer cell of what it must contain. */
    private static final int MARGIN=16;
    private final PlanetModel model;
    private final int seaLevel;
    NoiseExtent(PlanetModel model,int seaLevel) {this.model=model;this.seaLevel=seaLevel;}
    /** How many levels above the planet's floor this chunk's fill must visit; the whole column whenever the proof above
     *  does not hold. */
    int fillHeight(ChunkAccess chunk,Blender blender) {
        if(!ENABLED||!blender.isEmpty()||!chunk.getAllReferences().isEmpty()) return PlanetChunkGenerator.WORLD_HEIGHT;
        return Math.min(PlanetChunkGenerator.WORLD_HEIGHT,
                Math.ceilDiv(ceiling(chunk.getPos().getMinBlockX(),chunk.getPos().getMinBlockZ())+MARGIN-PlanetChunkGenerator.WORLD_MIN_Y,STEP)*STEP);
    }
    /** The lowest Y at and above which the full fill of this chunk places only air. */
    int ceiling(int minX,int minZ) {
        double top=seaLevel;
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) top=Math.max(top,model.column(minX+x,minZ+z).height()+PlanetDensity.SOLID_CEILING_ABOVE_SURFACE);
        // Aquifer.NoiseBasedAquifer's constructor, step for step: the grid box around the chunk, the maximum
        // surface level over it at quart spacing, then the skip height. Those are the columns the engine is about
        // to read for the same chunk, so this costs cache hits rather than new samples. The surface level is read
        // as the engine reads it, through the float the density sampler returns, so the floor is taken of the same
        // number.
        int minGridX=(minX-5)>>4,maxGridX=((minX+15-5)>>4)+1,minGridZ=(minZ-5)>>4,maxGridZ=((minZ+15-5)>>4)+1;
        int surface=Integer.MIN_VALUE;
        for(int z=minGridZ<<4;z<=(maxGridZ<<4)+9;z+=4) for(int x=minGridX<<4;x<=(maxGridX<<4)+9;x+=4)
            surface=Math.max(surface,(int)Math.floor((float)(model.column(x,z).height()+1)));
        int skipSamplingAboveY=(Math.floorDiv(surface+8+12,12)+1)*12+11-1;
        return (int)Math.ceil(Math.max(top,skipSamplingAboveY+1));
    }
}
