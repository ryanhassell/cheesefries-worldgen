package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CavePearlTargetTests {
    @BeforeAll static void setup() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void submergedOutlineFollowsThePlacedModelsIncludingQuarterTurns() throws Exception {
        for(int count=1;count<=4;count++) {
            var shape=CavePearlsBlock.submergedOutline(count);
            var bounds=shape.bounds();
            String path="/assets/realistic_worldgen/models/block/cave_pearls_"+count+".json";
            try(var in=getClass().getResourceAsStream(path)) {
                assertNotNull(in,path);
                var elements=JsonParser.parseReader(new InputStreamReader(in,StandardCharsets.UTF_8))
                        .getAsJsonObject().getAsJsonArray("elements");
                assertEquals(count,elements.size());
                int top=0;
                for(var element:elements) {
                    var lo=element.getAsJsonObject().getAsJsonArray("from");
                    var hi=element.getAsJsonObject().getAsJsonArray("to");
                    top=Math.max(top,hi.get(1).getAsInt());
                    for(int x:new int[]{lo.get(0).getAsInt(),hi.get(0).getAsInt()})
                        for(int z:new int[]{lo.get(2).getAsInt(),hi.get(2).getAsInt()}) {
                            int u=x,v=z;
                            for(int i=0;i<4;i++) {
                                assertTrue(u>=bounds.minX*16+1 && u<=bounds.maxX*16-1);
                                assertTrue(v>=bounds.minZ*16+1 && v<=bounds.maxZ*16-1);
                                int temp=u;
                                u=16-v;
                                v=temp;
                            }
                        }
                }
                assertEquals(top/16.0,bounds.maxY);
                assertEquals(0.0,bounds.minY);
                assertTrue(bounds.getXsize()<=10/16.0 && bounds.getZsize()<=10/16.0);
            }
        }
    }

    @Test void shallowPoolAimFromTheBankAndFromWater() {
        // Small 852, looking east along the shallows at the three-texel top of a pair.
        var pos=new BlockPos(5804,113,2072);
        var shape=CavePearlsBlock.submergedOutline(2);
        var origin=Vec3.atLowerCornerOf(pos);
        var low=origin.add(-1.5,.4,.5);
        var bank=origin.add(.5,2.62,-.5);
        var crown=origin.add(9.5/16,3.0/16,8.5/16);
        assertNotNull(shape.clip(low,low.add(crown.subtract(low).normalize().scale(4.5)),pos));
        assertNotNull(shape.clip(bank,origin.add(.47,-.01,.47),pos));
        assertNull(shape.clip(bank,origin.add(.105,0,.53),pos));
    }
}
