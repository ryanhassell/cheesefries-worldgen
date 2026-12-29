package org.realisticworldgen.fabric;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.AtlasSample;
import org.realisticworldgen.atlas.AtlasStore;
import org.realisticworldgen.fabric.AtlasPackets.*;

import static org.junit.jupiter.api.Assertions.*;

class AtlasTrackingTests {
    private static final PlayerMarker A=new PlayerMarker("A",10,1),B=new PlayerMarker("B",20,1),C=new PlayerMarker("C",30,1);

    private static List<AtlasService.Tracked> tracked() {
        var list=new ArrayList<AtlasService.Tracked>();
        for(var pin:List.of(A,B,C)) list.add(new AtlasService.Tracked(new WeakReference<>(null),pin));
        return list;
    }

    private static View survey() {
        var sample=new AtlasSample(0,0,75,70,0,0,"minecraft:plains",0,0,0,0,0,0,0,0,0,0,0);
        return new View(7,"minecraft:overworld",16384,0,63,0,false,false,1024,
                0,0,0,0,false,List.of(A,B,C),0,true,Collections.nCopies(1024,new AtlasStore.Cell(sample,1)));
    }

    @Test void recheckCanOnlyRemovePlayersFromTheAuthorizedConfirmation() {
        var view=survey();
        var stamp=Stamp.of(view);
        var d=new AtlasService.Delivery(null,view,true,stamp);
        d.track(tracked(),false);
        d.retainPlayers(row->row.marker()!=B);
        assertEquals(List.of(A,C),d.confirmation.header().others());
        d.retainPlayers(row->row.marker()!=A);
        assertEquals(List.of(C),d.confirmation.header().others());
        d.retainPlayers(row->row.marker()!=C);
        assertTrue(d.confirmation.header().others().isEmpty());
        assertTrue(d.confirmation.header().points().isEmpty());
        assertEquals(stamp,d.confirmation.stamp());
        assertSame(view.points(),d.view.points());
        assertEquals(List.of(A,B,C),view.others());
    }

    @Test void revocationDropsStaleCompressedBytesWithoutRestartingTheSurvey() {
        var view=survey();
        var d=new AtlasService.Delivery(null,view,true);
        d.track(tracked(),false);
        d.retainPlayers(row->true);
        assertEquals(4,d.takeBatch(true).pages().size());
        d.retainPlayers(row->row.marker()!=A);
        assertNull(d.takeBatch(true));
        for(int i=4;i<8;i++) {
            var page=d.next();
            assertEquals(i,page.page());
            assertEquals(i==7,page.last());
            assertEquals(List.of(B,C),page.others());
            assertEquals(AtlasPackets.PAGE_POINTS,page.points().size());
        }
    }
}
