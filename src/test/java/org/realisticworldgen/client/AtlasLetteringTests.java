package org.realisticworldgen.client;

import java.util.List;
import java.util.function.ToIntFunction;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.MapLabels;
import org.realisticworldgen.atlas.Waypoints;

import static org.junit.jupiter.api.Assertions.*;

class AtlasLetteringTests {
    @Test void openingAndPanningShareMeasurementsButNeverLayoutOrHitPositions() {
        var widths=new AtlasLettering.Widths();
        Object font=new Object();
        int[] calls={0};
        ToIntFunction<String> measure=name->{calls[0]++;return 20+6*name.length();};
        var page=new MapLabels.Bounds(0,0,230,110);
        String ferry="Ferry";
        for(int x:new int[]{25,25,125,213,25}) {
            var scroll=widths.forFont(font,false,false,measure);
            var requests=List.of(new MapLabels.Request(x,38,x==25?ferry:new String(ferry),5,55,13),
                    new MapLabels.Request(174,40,"",0,0,14));
            var placed=MapLabels.place(requests,page,scroll);
            assertEquals(MapLabels.place(requests,page,s->50),placed);
            assertEquals(1,placed.size());
            assertEquals(50,scroll.applyAsInt(placed.getFirst().text()));
        }
        java.lang.ref.Reference.reachabilityFence(ferry);
        assertEquals(1,calls[0]);
        assertEquals(56,widths.forFont(font,false,false,measure).applyAsInt("Ferry2"));
        assertEquals(2,calls[0]);
    }

    @Test void reloadFontAndProviderOptionsInvalidateEvenForIdenticalNames() {
        var widths=new AtlasLettering.Widths();
        Object first=new Object(),second=new Object();
        assertEquals(41,widths.forFont(first,false,false,n->41).applyAsInt("山"));
        assertEquals(42,widths.forFont(second,false,false,n->42).applyAsInt("山"));
        assertEquals(43,widths.forFont(second,true,false,n->43).applyAsInt("山"));
        assertEquals(44,widths.forFont(second,true,true,n->44).applyAsInt("山"));
        widths.clear();
        assertEquals(45,widths.forFont(second,true,true,n->45).applyAsInt("山"));
    }

    @Test void resourceApplyAndDisconnectBothDiscardWarmMeasurements() {
        var widths=AtlasLettering.WIDTHS;
        Object font=new Object();
        try {
            assertEquals(53,widths.forFont(font,false,false,n->53).applyAsInt("Cove"));
            new AtlasInk.Library().apply(null,null,null);
            assertEquals(58,widths.forFont(font,false,false,n->58).applyAsInt("Cove"));
            PlanetClient.clearMapSession();
            assertEquals(62,widths.forFont(font,false,false,n->62).applyAsInt("Cove"));
        } finally {
            widths.clear();
        }
    }

    @Test void manyLiveNamesStayBoundedAndHashCollisionsRemainDistinct() {
        var widths=new AtlasLettering.Widths();
        int[] calls={0};
        var scroll=widths.forFont(new Object(),false,false,name->++calls[0]);
        assertEquals("Aa".hashCode(),"BB".hashCode());
        assertEquals(1,scroll.applyAsInt("Aa"));
        assertEquals(2,scroll.applyAsInt("BB"));
        var kept=new java.util.ArrayList<String>();
        for(int i=0;i<2*Waypoints.MAX;i++) {
            kept.add("Lake "+i);
            scroll.applyAsInt(kept.getLast());
        }
        assertTrue(scroll.applyAsInt("Aa")>2);
        java.lang.ref.Reference.reachabilityFence(kept);
    }
}
