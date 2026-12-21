package org.realisticworldgen.fabric.bird;

import java.util.*;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.Strategy;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NestSearchTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private final Map<Long,LevelChunkSection[]> ready=new HashMap<>();
    private final Set<Long> visited=new HashSet<>();

    private LevelChunkSection empty() {
        return new LevelChunkSection(new PalettedContainer<>(Blocks.AIR.defaultBlockState(),
                Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY)),null);
    }

    private BlockPos put(int x,int y,int z) {
        var layers=ready.computeIfAbsent(ChunkPos.pack(x>>4,z>>4),key->new LevelChunkSection[]{empty(),empty()});
        layers[(y>>4)+1].setBlockState(x&15,y&15,z&15,Blocks.OAK_LOG.defaultBlockState());
        return new BlockPos(x,y,z);
    }

    private List<BlockPos> search(BlockPos from,int reach,int most) {
        visited.clear();
        return Nests.nearLoaded(from,reach,most,-1,s->s.is(Blocks.OAK_LOG),key->{
            assertTrue(visited.add(key),"Each chunk should be requested only once");
            return ready.get(key);
        });
    }

    @Test void ringOrderIncludingNegativeCoordinatesAndBothVerticalLimits() {
        var first=put(-2,-8,-2);
        var second=put(-2,8,-2);
        var third=put(-2,0,2);
        var fourth=put(0,1,-2);
        put(-1,-9,0);
        put(0,9,1);
        put(-3,0,-3);
        assertEquals(List.of(first,second,third,fourth),search(BlockPos.ZERO,2,8));
        assertEquals(List.of(first,second),search(BlockPos.ZERO,2,2));
    }

    @Test void noReadyChunkIsRequestedTwiceAndNewlyLoadedNestsAreFound() {
        var from=new BlockPos(-16,0,15);
        assertTrue(search(from,64,1).isEmpty());
        assertEquals(81,visited.size());
        put(-16,0,15);
        assertEquals(List.of(from),search(from,64,1));
        assertEquals(1,visited.size());
        ready.clear();
        assertTrue(search(from,64,1).isEmpty());
    }

    @Test void paletteIsOnlyAFilterAndBuildHeightIsClipped() {
        var position=put(0,-16,0);
        put(5,14,0);
        assertEquals(List.of(position),search(position,0,1));
        assertTrue(search(new BlockPos(0,15,0),2,1).isEmpty());
    }
}
