package org.realisticworldgen.client;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.GlobeChart;
import org.realisticworldgen.fabric.GlobeChartPackets.Reply;

import static org.junit.jupiter.api.Assertions.*;

class MapChartRetryTests {
    private final PlanetMapScreen.ChartRequests charts=new PlanetMapScreen.ChartRequests();
    private final GlobeChart chart=new GlobeChart(16384,63,true,1,new byte[1],new short[1],List.of());
    private static final long WAIT=15_000_000_000L;

    @Test void rejectedFirstBuildRecoversAndLateOriginalReplyStillWins() {
        var first=charts.request("a",0,false,()->true);
        assertNotNull(first);
        assertNull(charts.request("a",WAIT-1,true,()->fail("early retry")));
        var retry=charts.request("a",WAIT,true,()->true);
        assertEquals(first,retry);
        assertNull(charts.request("a",WAIT+1,true,()->fail("retried every tick")));
        charts.receive(new Reply(first.token(),chart));
        assertSame(chart,charts.get("a"));
        assertNull(charts.request("a",3*WAIT,true,()->fail("completed chart requested again")));
    }

    @Test void unsupportedLevelsAndClosedChannelsDoNotStartRetryLoops() {
        assertNull(charts.request("a",0,false,()->false));
        var first=charts.request("a",1,false,()->true);
        assertNull(charts.request("a",2*WAIT,false,()->fail("no planet survey")));
        assertNull(charts.request("a",2*WAIT,true,()->false));
        assertEquals(first,charts.request("a",2*WAIT+1,true,()->true));
    }

    @Test void retriesCannotEvictOtherDimensionsOrReviveAPreviousSession() {
        var a=charts.request("a",0,false,()->true);
        var b=charts.request("b",0,false,()->true);
        charts.receive(new Reply(b.token(),chart));
        charts.request("c",0,false,()->true);
        charts.request("d",0,false,()->true);
        assertEquals(a,charts.request("a",WAIT,true,()->true));
        assertSame(chart,charts.get("b"));
        charts.cancelPending();
        assertSame(chart,charts.get("b"));
        var resumed=charts.request("a",WAIT+1,false,()->true);
        assertNotEquals(a,resumed);
        charts.receive(new Reply(a.token(),chart));
        assertNull(charts.get("a"));
        charts.clear();
        assertNull(charts.get("b"));
        var rejoined=charts.request("a",0,false,()->true);
        assertNotEquals(resumed,rejoined);
        charts.receive(new Reply(resumed.token(),chart));
        assertNull(charts.get("a"));
        charts.receive(new Reply(rejoined.token(),chart));
        assertSame(chart,charts.get("a"));
    }
}
