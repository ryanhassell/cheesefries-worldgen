package org.realisticworldgen.fabric;

import java.lang.reflect.Proxy;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ShoreWaterlineTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static DecoSite site(double riverWater) {
        return (DecoSite)Proxy.newProxyInstance(DecoSite.class.getClassLoader(),new Class<?>[]{DecoSite.class},
                (proxy,method,args)->switch(method.getName()) {
                    case "sea" -> 63;
                    case "riverWater" -> riverWater;
                    default -> throw new AssertionError(method);
                });
    }

    // A water column across the east edge. Its surface may freeze before this chunk decorates.
    private static DecoGround water(Block above) {
        return water(above,Integer.MIN_VALUE);
    }

    private static DecoGround water(Block above,int gapY) {
        return (DecoGround)Proxy.newProxyInstance(DecoGround.class.getClassLoader(),new Class<?>[]{DecoGround.class},
                (proxy,method,args)->{
                    int y=(int)args[1];
                    var state=(y>63?above:y==gapY?Blocks.AIR:Blocks.WATER).defaultBlockState();
                    return switch(method.getName()) {
                        case "get","anywhere" -> state;
                        case "fluid" -> state.getFluidState();
                        case "wetOrFrozen" -> !state.getFluidState().isEmpty()||state.is(Blocks.ICE);
                        default -> throw new AssertionError(method);
                    };
                });
    }

    @Test void sprayLineLeavesExposedTopsForLichenButKeepsCliffFacesAndShelves() {
        var sea=site(Double.NaN);
        for(var above:List.of(Blocks.AIR,Blocks.CAVE_AIR,Blocks.STONE)) {
            var edge=water(above);
            assertEquals(above==Blocks.STONE,ShoreDeco.musselFace(edge,sea,15,63,0));
            assertTrue(ShoreDeco.musselFace(edge,sea,15,62,0));
            assertFalse(ShoreDeco.musselFace(edge,site(63),15,63,0));
        }
    }

    @Test void raisedLakeNeverSuppliesWrackOrSubmergedMussels() {
        var site=site(Double.NaN);
        for(var cap:List.of(Blocks.WATER,Blocks.ICE)) {
            var lake=water(cap);
            assertFalse(ShoreDeco.seaNear(lake,site,15,0));
            for(int y=61;y<=63;y++) assertFalse(ShoreDeco.seaWaterCell(lake,site,16,y,0));
        }
    }

    @Test void submergedFacesNeedAnUnbrokenColumnToSeaLevel() {
        var sea=site(Double.NaN);
        for(int gap=61;gap<=63;gap++) {
            var edge=water(Blocks.AIR,gap);
            assertFalse(ShoreDeco.seaWaterCell(edge,sea,16,60,0));
            if(gap==63) assertFalse(ShoreDeco.musselFace(edge,sea,15,61,0));
            if(gap<63) assertTrue(ShoreDeco.seaWaterCell(edge,sea,16,gap+1,0));
        }
    }

    @Test void trueSeaLevelStillQualifiesAndRiverStillFails() {
        var sea=water(Blocks.AIR);
        assertTrue(ShoreDeco.seaNear(sea,site(Double.NaN),15,0));
        assertTrue(ShoreDeco.seaWaterCell(sea,site(Double.NaN),16,61,0));
        assertFalse(ShoreDeco.seaNear(sea,site(63),15,0));
        assertFalse(ShoreDeco.seaWaterCell(sea,site(63),16,61,0));
    }
}
