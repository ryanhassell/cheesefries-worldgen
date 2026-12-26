package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.surf.SurfFar;
import org.realisticworldgen.surf.SurfField;
import org.realisticworldgen.surf.SurfMesh;
import org.realisticworldgen.surf.SurfSampler;
import org.realisticworldgen.surf.SurfView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SurfHeightTests {
    private static final float FULL = 8f/9f;
    private static final float Y = 63 + SurfField.WATER_TOP + SurfField.LIFT;
    private static final float GAP = SurfField.WATER_TOP + SurfField.LIFT - FULL + .001f;
    private static final float EPS = .00001f;

    private record Vertex(float x, float y, float z, int colour, int turn, int variant, float u, float v, int light) {}

    private static final class Sheet extends SurfHeights.Sheet {
        final List<Vertex> points = new ArrayList<>();
        Sheet(SurfHeights heights) { super(heights); }
        @Override void point(float x, float y, float z, int colour, int turn, int variant, float u, float v, int light) {
            points.add(new Vertex(x, y, z, colour, turn, variant, u, v, light));
        }
        @Override public void wall(float x, float z, float u, float v, float low, float high, int a, int b, int c, int d) {
            fail("unexpected wall");
        }
    }

    @Test void sourceFlowAndRaisedNeighbourFollowTheFluidRenderer() {
        assertEquals((10*FULL + 3/9f) / 13, SurfHeights.corner(FULL, 1/9f, 1/9f, 1/9f), EPS);
        assertEquals(1, SurfHeights.corner(FULL, 1, 0, 0));
        assertEquals(1, SurfHeights.corner(FULL, FULL, 0, 1));
        assertEquals(FULL, SurfHeights.corner(FULL, -1, -1, 1), EPS);
        assertEquals((1/9f)/3, SurfHeights.corner(1/9f, 0, 0, 1), EPS);
        var scan = new SurfHeights.Scan(0, 0, 16);
        scan.water(7, 63, 4, 1/9f);
        scan.water(8, 64, 4, FULL);
        var heights = scan.finish((x,y,z) -> x == 8 && z == 4 && y == 63 ? 1 : -1);
        var sink = new Sheet(heights);
        sink.quad(7, 4, 8, 5, Y, -1, -1, -1, -1);
        for (var p : sink.points) {
            float height = p.x == 8 ? 1 : 1/9f;
            assertEquals(GAP, p.y - (63 + height - .001f), EPS);
        }
        sink.points.clear();
        sink.quad(6, 4, 7, 5, 64.035f, -1, -1, -1, -1);
        for (var p : sink.points) assertEquals(64.035f, p.y, "dry swash must stay on the bank");
    }

    @Test void flatFlowPreservesTheSourceWaterClearanceAndQuadBudget() {
        for (int amount = 1; amount <= 8; amount++) {
            float h = amount / 9f;
            var scan = new SurfHeights.Scan(-16, -16, 32);
            for (int x=-16;x<16;x++) for (int z=-16;z<16;z++) scan.water(x,63,z,h);
            var sink = new Sheet(scan.finish((x,y,z)->h));
            for (int step : new int[]{1,2,4,8}) {
                sink.points.clear();
                sink.quad(-8, -8, -8+step, -8+step, Y, 1, 2, 3, 4);
                assertEquals(4, sink.points.size());
                for (var p : sink.points) assertEquals(GAP, p.y - (63 + h - .001f), EPS);
            }
        }
    }

    @Test void coarseFlowSplitsOnlyOverASlopeAndRetainsTheOriginalTextureAndLight() {
        for (int origin : new int[]{-32, 0}) {
            int edge = origin + 16;
            var scan = new SurfHeights.Scan(origin, 0, 32);
            for (int x=origin;x<origin+32;x++) for (int z=0;z<32;z++) scan.water(x,63,z,x<edge?FULL:1/9f);
            var heights = scan.finish((x,y,z)->x<edge?FULL:1/9f);
            for (int step : new int[]{1,2,4,8}) {
                int shared = 0;
                for (int start : new int[]{edge-step,edge}) {
                    var sink = new Sheet(heights);
                    sink.quad(start,8,start+step,8+step,Y,0x40404040,0xc0c0c0c0,0xc0c0c0c0,0x40404040,
                            0x1010,0x9090,0x9090,0x1010);
                    assertTrue(sink.points.size() <= 4*step*step);
                    if (step==8) assertTrue(sink.points.size() < 4*step*step);
                    for (var p : sink.points) {
                        float h = p.x == edge ? (10*FULL + 1/9f)/11 : p.x < edge ? FULL : 1/9f;
                        if (p.x == edge) shared++;
                        assertEquals(GAP,p.y - (63 + h - .001f),EPS);
                        assertEquals((p.x-start)/step,p.u);
                        assertEquals((p.z-8)/step,p.v);
                        assertEquals(SurfMesh.turn(start,8),p.turn);
                        assertEquals(SurfMesh.variant(start,8),p.variant);
                        assertEquals(64+128*p.u,p.colour>>>24);
                        assertEquals(16+128*p.u,p.light&255);
                    }
                }
                assertEquals(step*4,shared);
            }
        }
    }

    private static SurfField field(boolean rapid) {
        var sampler = new SurfSampler() {
            public int waterTop(int x,int z) {return 63;}
            public int floorTop(int x,int z) {return 23;}
            public int flags(int x,int z) {return 0;}
        };
        var f = SurfField.build(sampler,0,0,96,63,new SurfField.Sea(6,0,1,1,0));
        if (rapid) {
            Arrays.fill(f.broken,1);
            Arrays.fill(f.speed,6);
            Arrays.fill(f.flowX,1);
        }
        return f;
    }

    @Test void subdivisionInterpolatesAllFourColourBytesAndBothLightBytesOnTheOriginalTriangles() {
        var scan = new SurfHeights.Scan(0,0,8);
        for (int x=0;x<8;x++) for (int z=0;z<8;z++) scan.water(x,63,z,(x+1)/9f);
        var sink = new Sheet(scan.finish((x,y,z)->-1));
        int[] colours = {0xd702ff55,0x011008ff,0xfffe1e00,0x7fc042ff};
        int[] lights = {0x00f0,0xc030,0x8090,0xf000};
        sink.quad(0,0,8,8,Y,colours[0],colours[1],colours[2],colours[3],lights[0],lights[1],lights[2],lights[3]);
        assertEquals(8*8*4,sink.points.size());
        for (var p : sink.points) {
            for (int[] channels : new int[][]{colours,lights}) {
                int actual = channels == colours ? p.colour : p.light;
                int side = p.u>p.v ? 1 : 3;
                for (int i=0;i<32;i+=8) {
                    float expected = (channels[0]>>>i & 255)*(1-Math.max(p.u,p.v))
                            + (channels[side]>>>i & 255)*Math.abs(p.u-p.v)
                            + (channels[2]>>>i & 255)*Math.min(p.u,p.v);
                    assertEquals(Math.round(expected),actual>>>i & 255);
                }
            }
        }
    }

    private static List<Vertex> draw(SurfField f, SurfHeights heights, double seconds, int step) {
        var sink = new Sheet(heights);
        var view = new SurfView().at(seconds).eye(48,66,48).distance(128).sun(0,1,0,0);
        SurfMesh.water(f,null,view,step,(x,z,u,v)->x==48 && z==48,sink);
        return sink.points;
    }

    @Test void coastRequestsStayInsideTheNearFieldUntilASheetIsRequested() {
        assertEquals(0,Surf.sheetSide(null,false));
        assertTrue(Surf.needsScan(null,0,0,0));
        var water = new SurfSampler() {
            public int waterTop(int x,int z) {return 63;}
            public int floorTop(int x,int z) {return 59;}
            public int flags(int x,int z) {return 0;}
        };
        int half = Surf.SIZE/2;
        var near = SurfField.build(water,-half,-half,Surf.SIZE,63,1,0,4);
        var coast = new Surf.Sea(near,null,0,org.realisticworldgen.surf.RapidSprayModel.Plan.EMPTY);
        int side = Surf.sheetSide(coast,false);
        assertEquals(0,side);
        assertFalse(Surf.needsScan(coast,0,0,side));
        assertFalse(Surf.needsScan(coast,16,-16,side));
        assertFalse(Surf.needsScan(coast,Surf.DRIFT,-Surf.DRIFT,side));
        assertTrue(Surf.needsScan(coast,Surf.DRIFT+.01,0,side));
        assertTrue(Surf.needsScan(coast,0,-Surf.DRIFT-.01,side));

        int full = Surf.sheetSide(coast,true);
        assertEquals(Surf.farSize(WaveDistance.blocks()),full);
        assertEquals(full,Surf.sheetSide(null,true));
        assertTrue(Surf.needsScan(coast,0,0,full));
        var far = SurfFar.build(water,-full/2,-full/2,full,near);
        var sheet = new Surf.Sea(near,far,0,coast.plan());
        assertEquals(full,Surf.sheetSide(sheet,false));
        assertFalse(Surf.needsScan(sheet,0,0,full));
        assertTrue(Surf.needsScan(sheet,0,0,full+16));
    }

    @Test void lateSurveyMustNotReplaceAStillUsableCoastAfterATurn() {
        var water = new SurfSampler() {
            public int waterTop(int x,int z) {return 63;}
            public int floorTop(int x,int z) {return 59;}
            public int flags(int x,int z) {return 0;}
        };
        var plan = org.realisticworldgen.surf.RapidSprayModel.Plan.EMPTY;
        int corner = -Surf.SIZE/2;
        var here = new Surf.Sea(SurfField.build(water,corner,corner,Surf.SIZE,63,1,0,17),null,0,plan);
        var west = new Surf.Sea(SurfField.build(water,corner-48,corner,Surf.SIZE,63,1,0,17),null,0,plan);
        var reversed = new Surf.Sea(SurfField.build(water,corner,corner,Surf.SIZE,63,-1,0,17),null,0,plan);
        var eastWind = new LocalWeatherView.Wind(.85,0);
        assertTrue(Surf.superseded(here,west,-9,0,eastWind));
        assertFalse(Surf.superseded(here,west,-16,0,eastWind)); // exact drift limit
        assertFalse(Surf.superseded(here,west,-88,0,eastWind)); // both outside, retain progress
        assertTrue(Surf.superseded(here,reversed,0,0,eastWind));
        assertFalse(Surf.superseded(here,reversed,0,0,new LocalWeatherView.Wind(-.85,0)));
        assertFalse(Surf.superseded(null,here,0,0,eastWind));
    }

    @Test void nearAndFarScansUseTheSameGeometryAcrossTheFieldBoundary() {
        var f = field(true);
        var scan = new SurfHeights.Scan(-32,-32,160);
        for (int z=0;z<96;z++) for (int x=0;x<96;x++) scan.water(x,63,z,4/9f);
        var far = SurfFar.build(new SurfSampler() {
            public int waterTop(int x,int z) {scan.water(x,63,z,4/9f); return 63;}
            public int floorTop(int x,int z) {return 23;}
            public int flags(int x,int z) {return 0;}
        },-32,-32,160,f);
        var sink = new Sheet(scan.finish((x,y,z)->4/9f));
        var view = new SurfView().at(1.5).eye(48,66,48).distance(128).sun(0,1,0,0);
        SurfMesh.water(f,far,view,4,(x,z,u,v)->z==48 && (x==80 || x==96),sink);
        assertTrue(sink.points.stream().anyMatch(p->p.x<96));
        assertTrue(sink.points.stream().anyMatch(p->p.x>96));
        for (var p : sink.points) assertEquals(GAP,p.y-(63+4/9f-.001f),EPS);
    }

    @Test void realMeshKeepsWaveMotionAndFoamAlphaWhileShallowGeometryLandsOnWater() {
        var scan = new SurfHeights.Scan(0,0,96);
        for (int x=0;x<96;x++) for (int z=0;z<96;z++) scan.water(x,63,z,1/9f);
        var shallow = scan.finish((x,y,z)->1/9f);
        for (boolean rapid : new boolean[]{false,true}) {
            var f = field(rapid);
            for (int step : new int[]{1,2,4,8}) {
                var before = draw(f,null,0,step);
                var after = draw(f,shallow,0,step);
                assertFalse(before.isEmpty());
                assertEquals(before.size(),after.size());
                for (int i=0;i<before.size();i++) {
                    var p = before.get(i);
                    var q = after.get(i);
                    assertEquals(.799889,p.y-(63+1/9f-.001f),EPS);
                    assertEquals(GAP,q.y-(63+1/9f-.001f),EPS);
                    assertEquals(new Vertex(p.x,q.y,p.z,p.colour,p.turn,p.variant,p.u,p.v,p.light),q);
                }
                if (step==1) assertNotEquals(after,draw(f,shallow,2.5,step));
            }
        }
    }
}
