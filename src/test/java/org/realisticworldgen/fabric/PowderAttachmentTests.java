package org.realisticworldgen.fabric;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.NbtOps;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.SurfaceWeatherThawService.orphanPowderCover;
import static org.realisticworldgen.fabric.WeatherLoggedCoverData.*;

class PowderAttachmentTests {
    private static final long MODEL=847;
    private static final ChunkPos WEST=new ChunkPos(-1,0);

    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void partialRoofReloadWithAndWithoutPowderOwnership() {
        var ledger=new PowderSnowLayerSavedData();
        var slab=new Entry(new BlockPos(-1,70,0).asLong(),Blocks.OAK_SLAB.defaultBlockState(),Kind.POWDER,4,true,Timing.NONE);
        var stair=new Entry(new BlockPos(-1,70,1).asLong(),Blocks.OAK_STAIRS.defaultBlockState(),Kind.POWDER,4,true,Timing.NONE);
        assertTrue(ledger.put(MODEL,stair.position(),new PowderSnowLayerSavedData.Column(13,9,1,4,List.of(4,2))));
        var saved=CODEC.encodeStart(NbtOps.INSTANCE,new State(SCHEMA,7,List.of(slab,stair))).getOrThrow();
        var covers=CODEC.parse(NbtOps.INSTANCE,saved).getOrThrow();
        var codec=PowderSnowLayerSavedData.CODEC;
        var owners=codec.parse(NbtOps.INSTANCE,codec.encodeStart(NbtOps.INSTANCE,ledger).getOrThrow()).getOrThrow();
        for(var cover:covers.entries()) {
            var pos=BlockPos.of(cover.position());
            assertEquals(4,WeatherLoggedCoverGeometry.capacityLayers(EmptyBlockGetter.INSTANCE,pos,cover));
            assertFalse(WeatherLoggedCoverGeometry.visualShape(EmptyBlockGetter.INSTANCE,pos,cover).isEmpty());
        }
        assertTrue(orphanPowderCover(covers.get(slab.position()),WEST,MODEL,owners));
        assertFalse(orphanPowderCover(covers.get(stair.position()),WEST,MODEL,owners));
        assertFalse(orphanPowderCover(slab,new ChunkPos(0,0),MODEL,owners));
        assertFalse(orphanPowderCover(stair,new ChunkPos(-1,-1),MODEL,owners));
        assertTrue(owners.remove(stair.position()));
        assertTrue(orphanPowderCover(stair,WEST,MODEL,owners));
    }

    @Test void playerCoverOtherWeatherAndWetHostsAreNotCandidatesForNewPowder() {
        var owners=new PowderSnowLayerSavedData();
        var pos=new BlockPos(-16,64,15);
        var host=Blocks.STONE_SLAB.defaultBlockState();
        var cover=new Entry(pos.asLong(),host,Kind.POWDER,1,true,Timing.NONE);
        assertTrue(orphanPowderCover(cover,WEST,MODEL,owners));
        assertFalse(orphanPowderCover(cover.withNatural(false),WEST,MODEL,owners));
        for(var kind:List.of(Kind.SNOW,Kind.ICE,Kind.PUDDLE))
            assertFalse(orphanPowderCover(cover.withKind(kind,1),WEST,MODEL,owners));
        assertEquals(0,WeatherLoggedCoverGeometry.capacityLayers(EmptyBlockGetter.INSTANCE,pos,
                host.setValue(BlockStateProperties.WATERLOGGED,true),Kind.POWDER));
    }
}
