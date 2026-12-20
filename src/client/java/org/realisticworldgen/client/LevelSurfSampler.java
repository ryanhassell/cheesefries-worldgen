package org.realisticworldgen.client;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.surf.SurfSampler;

/** R379. What the surf can see of a loaded world, and nothing more.
 *
 *  Two heightmaps the client already keeps do almost all of it. MOTION_BLOCKING ends at the top of the water, so the
 *  water surface is one lookup; WORLD_SURFACE ends at the top of anything at all, so water with something standing
 *  over it -- ice, a lily pad, a slab, a cave roof -- is the two of them disagreeing, and that water is roofed and
 *  gets no surf. Only the walk down to the sea bed reads blocks, it stops at forty, and it is only ever done for a
 *  column that actually holds water.
 *
 *  The three questions {@link SurfSampler} asks always arrive together for the same column, so the answer to all
 *  three is worked out once and kept until the column changes. Without that the field would scan every column three
 *  times over.
 *
 *  Read off the render thread. That is what the chunk mesher does with the same chunks; nothing here writes, and a
 *  chunk that goes away mid-scan reads as unloaded, which is a state the field already has to handle. */
final class LevelSurfSampler implements SurfSampler {
    private final ClientLevel level;
    private final SurfHeights.Scan heights;
    private final BlockPos.MutableBlockPos pos=new BlockPos.MutableBlockPos();
    private LevelChunk chunk;
    private int chunkX=Integer.MAX_VALUE,chunkZ=Integer.MAX_VALUE;
    private int atX=Integer.MAX_VALUE,atZ=Integer.MAX_VALUE,water,floor,bits;
    /** How far below the surface the sea bed is looked for. Past this the water is deep, and deep is all the surf
     *  needs to know: no wave the size of a beach's feels a bottom forty blocks down. */
    private static final int SOUNDING=40;

    LevelSurfSampler(ClientLevel level,SurfHeights.Scan heights) {this.level=level;this.heights=heights;}

    /** FluidRenderer samples the original block's Y even when the adjacent column has a different top. */
    float neighbourHeight(int x,int y,int z) {
        var c=chunk(x>>4,z>>4);
        if(c==null) return -1;
        var state=c.getBlockState(pos.set(x,y,z));
        var fluid=state.getFluidState();
        if(!fluid.is(FluidTags.WATER)) return state.isSolid()?-1:0;
        var above=c.getBlockState(pos.set(x,y+1,z)).getFluidState();
        return fluid.getType().isSame(above.getType())?1:fluid.getOwnHeight();
    }

    @Override public int waterTop(int x,int z) {read(x,z,true);return water;}
    @Override public int floorTop(int x,int z) {read(x,z,true);return floor;}
    @Override public int flags(int x,int z) {read(x,z,true);return bits;}
    /** The open sea's read: the water and whether it is roofed, and no walk down to the bed, which on deep water is
     *  forty block reads a column and is most of what a column costs. */
    @Override public long skim(int x,int z) {read(x,z,false);return (long)water<<32|(bits&0xFFFFFFFFL);}
    /** The light in the air over the water, or over the ground: the block the game lights that surface's top face
     *  from. Off the render thread, like everything else here; a light section that goes away mid-read reads as
     *  nothing, and the sheet over it is lit from its neighbours. */
    @Override public int light(int x,int z) {
        read(x,z,false);
        int y=water!=NONE?water+1:floor!=NONE?floor+1:NONE;
        if(y==NONE||(bits&UNLOADED)!=0) return -1;
        try {
            pos.set(x,y,z);
            int sky=level.getBrightness(net.minecraft.world.level.LightLayer.SKY,pos);
            int block=level.getBrightness(net.minecraft.world.level.LightLayer.BLOCK,pos);
            return (sky&15)<<4|(block&15);
        } catch(RuntimeException e) {return -1;}
    }

    /** How far over the water a block has to be looked for before the column counts as roofed. */
    private static final int ROOF=12;
    /** Whether the column last read was sounded to its bed. */
    private boolean sounded;

    private void read(int x,int z,boolean sound) {
        if(x==atX&&z==atZ&&(sounded||!sound)) return;
        atX=x;atZ=z;water=NONE;floor=NONE;bits=0;sounded=sound;
        var c=chunk(x>>4,z>>4);
        if(c==null) {bits=UNLOADED;return;}
        int lx=x&15,lz=z&15;
        // R399. MOTION_BLOCKING_NO_LEAVES, not MOTION_BLOCKING: above a wooded shore MOTION_BLOCKING returns the
        // CANOPY, so the search below started four blocks under the leaves, never reached the water, and reported the
        // column as land at tree-top height -- which is both why surf was missing from wooded shores and why it was
        // seen drawn on leaves.
        //
        // And asked of the CHUNK, which answers differently from the level. ChunkAccess.getHeight returns the topmost
        // counted block itself (getFirstAvailable minus one); Level.getHeight adds the one back and returns the first
        // free block above it. This used to read the chunk's answer as if it were the level's, so every search here
        // began a block under the top of the column: on open water it found the block BELOW the surface and the whole
        // sea of surf and rapids was drawn a block under the water, and wherever a block stood on the water the
        // offset cancelled for that one column, which then stood a block higher than its neighbours -- a ramp running
        // up out of the water with the surf laid on the block. Both reported from play. top is the topmost block.
        int top=org.realisticworldgen.fabric.Heights.top(c,Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,lx,lz);
        int bottom=c.getMinY();
        // The topmost water, allowing for a few blocks of something sitting on it.
        for(int y=top;y>=Math.max(bottom,top-4);y--) {
            var state=c.getBlockState(pos.set(x,y,z));
            var fluid=state.getFluidState();
            if(fluid.is(FluidTags.WATER)) {
                water=y;
                heights.water(x,y,z,fluid.getOwnHeight());
                break;
            }
            if(state.isAir()) break;
        }
        if(water==NONE) {floor=top;if(sound) bits|=material(c,top,x,z);return;}
        // R399. COVERED means ROOFED, and a roof is something that stops motion. It used to be read from WORLD_SURFACE,
        // which counts every block that is not air -- so one blade of seagrass, one lily pad, one kelp or one snow layer
        // on the water marked the column covered and the mesh skipped it. On this mod's coasts, which are planted, that
        // took the waves off the shallows next to almost every beach. A cave roof still covers; a plant does not. The
        // search runs up to the column's top block and no further: nothing over that stops motion, by the heightmap's
        // own definition.
        for(int above=water+1;above<=Math.min(water+ROOF,top);above++) {
            if(!org.realisticworldgen.fabric.WorldgenContent.blocksMotion(c.getBlockState(pos.set(x,above,z)))) continue;
            bits|=COVERED;break;
        }
        if(!sound) return;
        int y=water;
        int limit=Math.max(bottom+1,water-SOUNDING);
        while(y>limit&&!org.realisticworldgen.fabric.WorldgenContent.blocksMotion(c.getBlockState(pos.set(x,y-1,z)))) y--;
        floor=y-1;
        bits|=material(c,floor,x,z);
    }
    /** Loose grain the swash can wet, or rock it breaks against. Read off the sound the block makes rather than off a
     *  list of blocks: every sand, gravel, mud and snow this mod adds already declares itself that way, and a list
     *  would have to be added to for each new one and would quietly be forgotten. */
    private int material(LevelChunk c,int y,int x,int z) {
        if(y<c.getMinY()) return ROCKY;
        var sound=c.getBlockState(pos.set(x,y,z)).getSoundType();
        return sound==SoundType.SAND||sound==SoundType.GRAVEL||sound==SoundType.MUD||sound==SoundType.SNOW
                ||sound==SoundType.GRASS||sound==SoundType.ROOTED_DIRT?SANDY:ROCKY;
    }
    private LevelChunk chunk(int cx,int cz) {
        if(cx!=chunkX||cz!=chunkZ) {chunkX=cx;chunkZ=cz;chunk=level.getChunkSource().getChunk(cx,cz,net.minecraft.world.level.chunk.status.ChunkStatus.FULL,false);}
        return chunk;
    }
}
