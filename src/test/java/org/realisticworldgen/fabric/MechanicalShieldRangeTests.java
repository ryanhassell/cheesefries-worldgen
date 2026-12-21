package org.realisticworldgen.fabric;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.CaveRegistry;

import static org.junit.jupiter.api.Assertions.*;

class MechanicalShieldRangeTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static class Index implements CaveRegistry.System {
        final int hitX,hitZ;
        int queries;
        Index(int x,int z) {hitX=x;hitZ=z;}
        public CaveRegistry.Type type() {return CaveRegistry.Type.CREVICE_CAVE;}
        public boolean touches(int x,int z) {
            assertEquals(0,(x|z)&15);
            queries++;
            return x==hitX&&z==hitZ;
        }
        public boolean claims(int x,int y,int z) {throw new AssertionError("global cave query");}
        public int[] hollowSpans(int x,int z) {throw new AssertionError("global cave query");}
    }

    @Test void onlyAChunkOrItsFaceNeighboursCanShieldItsBlocks() {
        for(int origin:new int[]{-16,0,2304}) {
            for(int dx=-2;dx<=2;dx++) for(int dz=-2;dz<=2;dz++) {
                var index=new Index(origin+dx*16,origin+dz*16);
                assertEquals(Math.abs(dx)+Math.abs(dz)<=1,
                        PlanetChunkGenerator.mechanicalShieldReaches(index,origin,origin));
                assertTrue(index.queries<=5);
                if(dx==0&&dz==0) assertEquals(1,index.queries);
            }
        }
    }
}
