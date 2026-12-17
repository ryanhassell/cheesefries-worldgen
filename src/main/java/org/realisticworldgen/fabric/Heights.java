package org.realisticworldgen.fabric;

import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;

/** R403. Every heightmap read in the mod, named for the answer it wants.
 *
 *  The game answers the same question two ways. {@code ChunkAccess.getHeight} returns the topmost counted block itself
 *  ({@code getFirstAvailable} minus one); {@code Level.getHeight} -- and so a WorldGenRegion's, a ServerLevel's and a
 *  ClientLevel's -- adds the one back and returns the first free block OVER it. Both are called getHeight, both take
 *  the same arguments, and nothing at a call site says which one it is holding. Three passes read one as the other
 *  (commit 55ce3ce7: the gas ground and the river lily pads laid a block down and so nowhere, a footfall slide a block
 *  too steep) and bc71fd08 found a fourth drawing the surf a block under the water.
 *
 *  So a caller asks for the answer it wants, and the overload on the receiver's static type supplies the offset:
 *  {@link #top} is always the topmost counted block and {@link #free} always the first free block over it, whichever
 *  kind of receiver it is given. A receiver that is neither a chunk nor a level does not compile, which is the point.
 *  HeightmapReadTests fails on a raw heightmap getHeight anywhere else in src/main or src/client. */
public final class Heights {
    private Heights() {}

    /** The topmost block the heightmap counts in the column, read off a chunk (which answers with exactly that). The
     *  coordinates may be the chunk's local ones or world ones: the chunk masks them to the column itself. */
    public static int top(ChunkAccess chunk,Heightmap.Types type,int x,int z) {return chunk.getHeight(type,x,z);}
    /** The topmost block the heightmap counts in the column, read off a level or a generation region (whose answer is
     *  the free block over it, so one less). World coordinates. */
    public static int top(LevelReader level,Heightmap.Types type,int x,int z) {return level.getHeight(type,x,z)-1;}
    /** The first free block over the column's topmost counted block, read off a chunk. */
    public static int free(ChunkAccess chunk,Heightmap.Types type,int x,int z) {return chunk.getHeight(type,x,z)+1;}
    /** The first free block over the column's topmost counted block, read off a level or a generation region (which
     *  answers with exactly that). World coordinates. */
    public static int free(LevelReader level,Heightmap.Types type,int x,int z) {return level.getHeight(type,x,z);}
}
