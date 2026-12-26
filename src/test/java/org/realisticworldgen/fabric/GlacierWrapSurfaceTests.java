package org.realisticworldgen.fabric;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Glaciers;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;

import static org.junit.jupiter.api.Assertions.*;

class GlacierWrapSurfaceTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void crossingTheNorthEdgeDoesNotExchangeHardIceForPowder() {
        var model=planet(1);
        var north=new Chunk(model,1472,-2064);
        var south=new Chunk(model,1472,2032);
        assertEquals(2039.5,PlanetWrapping.wrap(-2056.5,4096));
        assertTrue(north.get(1475,136,-2057).is(Blocks.BLUE_ICE));
        assertSame(north.get(1475,136,-2057),south.get(1475,136,2039));
        assertArrayEquals(north.blocks,south.blocks);
        assertArrayEquals(new Chunk(model,1472,-2048).blocks,new Chunk(model,1472,2048).blocks);
    }

    @Test void aDoubleWrapUsesBothTraceCoordinatesForTheDrifts() {
        var model=planet(8);
        var corner=new Chunk(model,2048,-2064);
        var opposite=new Chunk(model,-2048,2032);
        assertTrue(corner.get(2056,134,-2064).is(Blocks.POWDER_SNOW));
        assertArrayEquals(corner.blocks,opposite.blocks);
    }

    private static PlanetModel planet(long seed) {
        return new PlanetModel(seed,new PlanetConfig(4096,64,16,.5,1.4,.35,63,PlanetConfig.Topology.WRAPPED,true));
    }

    /** Supply the actual bed and water heights and reject any store access outside the chunk. */
    private static final class Chunk implements GlacierBlocks.Store {
        final int x0,z0;
        final BlockState[] blocks=new BlockState[256*768];

        Chunk(PlanetModel model,int x0,int z0) {
            this.x0=x0;this.z0=z0;
            for(int z=z0;z<z0+16;z++) for(int x=x0;x<x0+16;x++) {
                var s=model.column(x,z);
                for(int y=-64;y<704;y++) set(x,y,z,(y<=s.top(63)?Blocks.STONE:
                        y<=s.water()?Blocks.WATER:Blocks.AIR).defaultBlockState());
            }
            GlacierBlocks.build(Glaciers.of(model),model.seed,x0,z0,-58,703,
                    (x,z)->model.column(x,z).top(63),
                    (x,z)->{
                        var s=model.column(x,z);
                        return Double.isFinite(s.water())&&s.water()>s.height()?(int)Math.floor(s.water()):Integer.MIN_VALUE;
                    },(unit,x,y,z)->Blocks.STONE.defaultBlockState(),this);
        }

        private int index(int x,int y,int z) {
            if(x<x0||x>=x0+16||z<z0||z>=z0+16) fail("Glacier write or read in a neighbouring chunk");
            return (y+64)*256+(z-z0)*16+x-x0;
        }
        @Override public BlockState get(int x,int y,int z) {return blocks[index(x,y,z)];}
        @Override public void set(int x,int y,int z,BlockState state) {blocks[index(x,y,z)]=state;}
    }
}
