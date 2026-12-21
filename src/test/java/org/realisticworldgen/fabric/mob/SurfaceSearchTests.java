package org.realisticworldgen.fabric.mob;

import java.util.HashSet;
import java.util.Set;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SurfaceSearchTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    // At the first non-water layer the animal needs a gap in the ice and headroom above it.
    private static final class Ice implements BlockGetter {
        final Set<BlockPos> gaps=new HashSet<>();
        int east,reads;
        public int getMinY() {return -64;}
        public int getHeight() {return 384;}
        public BlockEntity getBlockEntity(BlockPos p) {throw new AssertionError();}
        public FluidState getFluidState(BlockPos p) {throw new AssertionError();}
        public BlockState getBlockState(BlockPos p) {
            assertTrue((p.getX()>>4)<=east,"Read unloaded ice");
            reads++;
            return (gaps.contains(p)?Blocks.AIR:Blocks.ICE).defaultBlockState();
        }
        void open(BlockPos p) {gaps.add(p);gaps.add(p.above());}
        Vec3 search(BlockPos from,int reach) {
            var seen=new HashSet<Long>();
            return Safety.air(this,from,reach,(x,z)->{
                if(reach<=10) assertTrue(seen.add(ChunkPos.pack(x,z)),"Repeated chunk probe");
                return x<=east?this:null;
            });
        }
    }

    @Test void loadedEscapeWinsUntilCloserHoleIsReady() {
        var ice=new Ice();
        var from=new BlockPos(15,63,8);
        ice.open(from.east());
        ice.open(from.west(3));
        assertEquals(new Vec3(12.5,63,8.5),ice.search(from,10));
        ice.east=1;
        assertEquals(new Vec3(16.5,63,8.5),ice.search(from,10));
        ice.east=0;
        assertEquals(new Vec3(12.5,63,8.5),ice.search(from,10));
    }

    @Test void noExitAcrossNegativeChunkBoundary() {
        var ice=new Ice();
        ice.east=-1;
        var from=new BlockPos(-1,63,-1);
        ice.open(from.east());
        assertNull(ice.search(from,8));
        assertEquals(9*17,ice.reads);
    }

    @Test void blockedHeadroomAndClearColumn() {
        var ice=new Ice();
        var from=new BlockPos(8,63,8);
        ice.gaps.add(from);
        assertNull(ice.search(from,10));
        ice.open(from);
        ice.reads=0;
        assertEquals(new Vec3(8.5,63,8.5),ice.search(from,10));
        assertEquals(2,ice.reads);
    }

    @Test void widerSearchDoesNotAliasDistantChunks() {
        var ice=new Ice();
        var from=new BlockPos(0,63,8);
        ice.open(from.west(17));
        assertEquals(new Vec3(-16.5,63,8.5),ice.search(from,17));
    }
}
