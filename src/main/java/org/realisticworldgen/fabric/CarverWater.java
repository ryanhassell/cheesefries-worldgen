package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.CarvingMask;
import net.minecraft.world.level.chunk.ChunkAccess;
import java.util.BitSet;
import java.util.HashMap;
import java.util.Map;

/** R245. Carvers that cut into water leave water, and space they open under water floods, as vanilla's aquifer floods
 *  carved space below its fluid level.
 *
 *  A vanilla carver replaces every block it marks but bedrock -- water included -- with
 *  what the aquifer says belongs there, and the aquifer knows only vanilla's sea at fluid level 63, water strictly
 *  below Y 63. The planet's sea and the lakes at its level stand one block higher, to Y 63 inclusive, and its rivers and
 *  lakes above the sea are laid after the noise fill where the aquifer never sees them. So a carver through the sea's
 *  surface wrote air into its top layer, the one-block depressions reported from play, and one through a lake bed or
 *  water the aquifer placed at a different level wrote air pockets into the water.
 *
 *  Skipping water instead would leave a lake standing on nothing over the carver's hole. So what the carvers did is
 *  read afterwards, from the carving mask they mark on every block they visit, and settled the way water settles:
 *  <ol><li>every block the carvers visited that was water before they ran is water again, as it was;</li>
 *  <li>then water spreads through the air the carvers opened, downward and sideways but never up, from the water
 *      beside or above it, so a carved hole under a lake or the sea fills and stays connected to it at its level, and
 *      no water is left over carved air. It spreads only through carved space, so the flood cannot run over dry
 *      ground or down a noise cave as a column of standing water.</li></ol>
 *  Every water block placed is marked for post-processing, so where a flooded passage runs on into a chunk not yet
 *  carved the water flows on when the chunk is finished rather than standing as a wall. Rivers and lakes above the sea
 *  keep the shields PlanetChunkGenerator already lays round them, so a carver seldom reaches them at all: a flooded
 *  cave under them would carry their water off down the passage. */
final class CarverWater {
    private CarverWater() {}
    /** Bounds the spreading per chunk; a chunk's carved space below the water is far smaller in practice. */
    private static final int LIMIT=16*16*192;
    /** What a chunk held before its carvers ran. */
    record Before(BitSet water,Map<Integer,BlockState> flowing) {}
    /** The blocks the planet holds clear of the carvers, indexed as the carved set is. 26.3's carving mask only records what
     *  the carvers mark, so the shields are kept here and handed to the replacement pass as its filter (PlanetChunkGenerator). */
    static final class Shield {
        private final BitSet bits=new BitSet();
        private final int minY;
        Shield(int minY) {this.minY=minY;}
        void set(int x,int y,int z) {if(y>=minY) bits.set(x|z<<4|(y-minY)<<8);}
        boolean get(int x,int y,int z) {return y>=minY&&bits.get(x|z<<4|(y-minY)<<8);}
    }
    /** The blocks the carvers marked that the replacement pass is allowed to replace: what counts as carved. */
    static BitSet carved(ChunkAccess chunk,CarvingMask mask,CarvingMask.Filter filter) {
        var carved=new BitSet();int minY=chunk.getMinY();
        visitRuns(mask,(x,z,bottom,top)->{for(int y=bottom;y<=top;y++) if(y>=minY&&filter.test(x,y,z)) carved.set(x|z<<4|(y-minY)<<8);});
        return carved;
    }
    @FunctionalInterface
    interface Run { void visit(int x,int z,int bottom,int top); }

    /** The mask now exposes columns. Keep separate runs so exposed-grass state never crosses solid gaps. */
    static void visitRuns(CarvingMask mask,Run consumer) {
        for(int x=0;x<16;x++) for(int z=0;z<16;z++) {
            var column=mask.getColumn(x,z);
            for(int y=mask.maxY();y>=mask.minY();y--) {
                if(!column.isCarved(y)) continue;
                int top=y;
                while(y>mask.minY()&&column.isCarved(y-1)) y--;
                consumer.visit(x,z,y,top);
            }
        }
    }
    static Before before(ChunkAccess chunk) {
        var water=new BitSet();var flowing=new HashMap<Integer,BlockState>();
        var sections=chunk.getSections();
        for(int i=0;i<sections.length;i++) {
            var section=sections[i];
            if(section.hasOnlyAir()||!section.maybeHas(state->state.getFluidState().is(FluidTags.WATER))) continue;
            int baseY=chunk.getSectionYFromSectionIndex(i)*16;
            for(int y=0;y<16;y++) for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
                var state=section.getBlockState(x,y,z);
                if(!state.getFluidState().is(FluidTags.WATER)) continue;
                int index=index(chunk,x,baseY+y,z);
                water.set(index);
                if(!state.is(Blocks.WATER)||!state.getFluidState().isSource()) flowing.put(index,state);
            }
        }
        return new Before(water,flowing);
    }
    /** Settles the water after the carvers; returns how many blocks were made water. */
    static int after(ChunkAccess chunk,Before before,BitSet carved) {
        if(carved.isEmpty()) return 0;
        var pos=new BlockPos.MutableBlockPos();
        int minY=chunk.getMinY(),height=chunk.getHeight();
        int[] queue=new int[LIMIT];int head=0,tail=0,placed=0;
        var water=Blocks.WATER.defaultBlockState();
        // 1. Water the carvers cut is water again.
        for(int i=carved.nextSetBit(0);i>=0;i=carved.nextSetBit(i+1)) {
            if(!before.water.get(i)) continue;
            var state=at(chunk,pos,i,minY);
            if(state.getFluidState().is(FluidTags.WATER)) continue;
            chunk.setBlockState(pos,before.flowing.getOrDefault(i,water));chunk.markPosForPostProcessing(pos);placed++;
            if(tail<LIMIT) queue[tail++]=i;
        }
        // Carved air under or beside standing water floods first; those blocks and the water restored above are where the
        // flood spreads from. Carved water is a start too, for water the aquifer itself put in the carve.
        for(int i=carved.nextSetBit(0);i>=0&&tail<LIMIT;i=carved.nextSetBit(i+1)) {
            var state=at(chunk,pos,i,minY);
            if(state.getFluidState().is(FluidTags.WATER)) {queue[tail++]=i;continue;}
            if(!state.isAir()) continue;
            int x=i&15,z=i>>4&15,y=(i>>8)+minY;
            if(source(chunk,pos,x,y+1,z,minY,height)||source(chunk,pos,x-1,y,z,minY,height)||source(chunk,pos,x+1,y,z,minY,height)
                    ||source(chunk,pos,x,y,z-1,minY,height)||source(chunk,pos,x,y,z+1,minY,height)) {
                at(chunk,pos,i,minY);chunk.setBlockState(pos,water);chunk.markPosForPostProcessing(pos);placed++;
                queue[tail++]=i;
            }
        }
        // 2. Spread from source water down and sideways through carved air; never up.
        while(head<tail) {
            int i=queue[head++];
            var from=at(chunk,pos,i,minY);
            if(!from.is(Blocks.WATER)||!from.getFluidState().isSource()) continue;
            int x=i&15,z=i>>4&15,y=(i>>8)+minY;
            for(int n=0;n<5;n++) {
                int nx=x,ny=y,nz=z;
                switch(n) {case 0->ny--;case 1->nx--;case 2->nx++;case 3->nz--;default->nz++;}
                if(nx<0||nx>15||nz<0||nz>15||ny<minY||ny>=minY+height) continue;
                int j=nx|nz<<4|(ny-minY)<<8;
                if(!carved.get(j)) continue;
                if(!chunk.getBlockState(pos.set(chunk.getPos().getMinBlockX()+nx,ny,chunk.getPos().getMinBlockZ()+nz)).isAir()) continue;
                chunk.setBlockState(pos,water);chunk.markPosForPostProcessing(pos);placed++;
                if(tail<LIMIT) queue[tail++]=j;
            }
        }
        return placed;
    }
    /** Whether the block at chunk-local x and z is standing water; false outside the chunk, which this cannot see. */
    private static boolean source(ChunkAccess chunk,BlockPos.MutableBlockPos pos,int x,int y,int z,int minY,int height) {
        if(x<0||x>15||z<0||z>15||y<minY||y>=minY+height) return false;
        var state=chunk.getBlockState(pos.set(chunk.getPos().getMinBlockX()+x,y,chunk.getPos().getMinBlockZ()+z));
        return state.is(Blocks.WATER)&&state.getFluidState().isSource();
    }
    private static int index(ChunkAccess chunk,int x,int y,int z) {return x|z<<4|(y-chunk.getMinY())<<8;}
    private static BlockState at(ChunkAccess chunk,BlockPos.MutableBlockPos pos,int i,int minY) {
        return chunk.getBlockState(pos.set(chunk.getPos().getMinBlockX()+(i&15),(i>>8)+minY,chunk.getPos().getMinBlockZ()+(i>>4&15)));
    }
}
