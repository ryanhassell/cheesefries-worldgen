package org.realisticworldgen.fabric;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.material.MapColor;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Freezing;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;

import static org.junit.jupiter.api.Assertions.*;

class SurveySketchTests {
    private static final int SIDE=4096;
    private static final PlanetModel MODEL=new PlanetModel(847L,
            new PlanetConfig(SIDE,32,8,.55,1,.45,63,PlanetConfig.Topology.WRAPPED,true));
    // A coastal sheet crossing the western seam. Its first block is (-2112,-320).
    private static final BlockPos COAST=new BlockPos(-1984,84,-192);

    @Test void sheetCornersFollowTheScaleOneGridOnBothSidesOfZero() {
        assertEquals(-576,SurveySketch.origin(-321));
        assertEquals(-320,SurveySketch.origin(-320));
        assertEquals(-320,SurveySketch.origin(-65));
        assertEquals(-64,SurveySketch.origin(-64));
        assertEquals(-64,SurveySketch.origin(191));
        assertEquals(192,SurveySketch.origin(192));
    }

    @Test void packedPixelsCoverTheSheetAndMatchThePlanetAtSampledColumns() {
        var pixels=SurveySketch.draw(MODEL,COAST,()->false);
        assertEquals(128*128,pixels.length);
        int wet=0,dry=0;
        boolean[] shades=new boolean[4];
        for(int v=0;v<128;v++) for(int u=0;u<128;u++) {
            int packed=Byte.toUnsignedInt(pixels[v*128+u]);
            var colour=MapColor.byId(packed>>2);
            assertNotSame(MapColor.NONE,colour);
            if(u%4!=0||v%4!=0) continue;
            var s=MODEL.column(-2112+u*2+1,-320+v*2+1);
            if(Math.floor(s.water())>s.top(MODEL.config.seaLevel())) {
                assertSame(Freezing.freezesMovingWater(s.temperature())?MapColor.ICE:MapColor.WATER,colour);
                wet++;
            } else {
                assertNotSame(MapColor.WATER,colour);
                assertNotSame(MapColor.ICE,colour);
                shades[packed&3]=true;
                dry++;
            }
        }
        assertTrue(wet>0&&dry>0);
        assertTrue(shades[MapColor.Brightness.HIGH.id]&&shades[MapColor.Brightness.LOW.id]);
    }

    @Test void aNarrowRiverIsDrawnBetweenTheMainSamples() {
        var pixels=SurveySketch.draw(MODEL,new BlockPos(-1984,94,832),()->false);
        // The channel centre is midway between four grid readings at pixel (62,66).
        var stream=MODEL.column(-2112+2*62+1,704+2*66+1);
        assertTrue(stream.riverWater()>MODEL.config.seaLevel()&&stream.channelDistance()<1);
        assertSame(MapColor.WATER,MapColor.byId(Byte.toUnsignedInt(pixels[66*128+62])>>2));
    }

    @Test void targetHeightAndWrappedCopyDoNotChangeTheSheet() {
        var original=SurveySketch.draw(MODEL,COAST,()->false);
        var far=SurveySketch.draw(MODEL,COAST.offset(SIDE*2800,-91,-SIDE*311),()->false);
        assertArrayEquals(original,far);
        Arrays.fill(far,(byte)0);
        assertNotEquals(0,original[0]);
        // The last safe marker on this sheet stays on the ordinary grid.
        assertArrayEquals(original,SurveySketch.draw(MODEL,new BlockPos(-1864,0,-72),()->false));
    }

    @Test void onlyUnsafeAxesShiftAndTheNewOriginAlwaysStartsAChunk() {
        for(int x=-320;x<192;x++) {
            int center=SurveySketch.center(x);
            assertEquals(0,(center-128)&15);
            if(MineralSurvey.onPaper(x)) assertEquals(SurveySketch.origin(x)+128,center);
            else assertTrue(Math.abs(center-x)<=7);
        }
    }

    @Test void offGridTargetGetsItsOwnAlignedAndRepeatableSheet() {
        var edge=new BlockPos(-1857,0,-65);
        assertEquals(-1856,SurveySketch.center(edge.getX()));
        assertEquals(-64,SurveySketch.center(edge.getZ()));
        var adjusted=SurveySketch.draw(MODEL,edge,()->false);
        assertFalse(Arrays.equals(SurveySketch.draw(MODEL,COAST,()->false),adjusted));
        assertArrayEquals(adjusted,SurveySketch.draw(MODEL,edge.offset(SIDE,104,-SIDE),()->false));
    }

    @Test void cancelledWorkNeverReturnsAPartialSheet() {
        assertNull(SurveySketch.draw(MODEL,COAST,()->true));
        var polls=new AtomicInteger();
        assertNull(SurveySketch.draw(MODEL,COAST,()->polls.incrementAndGet()>=10));
        assertEquals(10,polls.get());
    }
}
