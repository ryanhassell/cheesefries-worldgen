package org.realisticworldgen.client;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.AtlasProspects.History;
import org.realisticworldgen.fabric.AtlasProspects.Mark;
import org.realisticworldgen.fabric.ProspectingLog;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.client.ProspectingSites.chartHistory;

class ChartHistoryVisibilityTests {
    private static final String WORLD="minecraft:overworld";
    private static final Mark TIN=new Mark("tin",-104,-99);

    @Test void identificationAndConnectionChangesTakeEffectOnTheSameOffer() {
        var session=new ProspectingSites.Session<Object>();
        var a=new Object();
        var b=new Object();
        var log=new ProspectingLog(List.of(new ProspectingLog.Site("tin",WORLD,-104,-99)));
        session.join(a);
        session.receive(a,log);
        var book=session.current();
        assertEquals(History.NONE,chartHistory(TIN,book.visible(Set.of())));
        assertEquals(History.EXACT,chartHistory(TIN,book.visible(Set.of("tin"))));
        assertEquals(History.NONE,chartHistory(TIN,book.visible(Set.of("lead"))));
        session.join(b);
        session.receive(a,log);
        assertNull(session.current());
        session.receive(b,new ProspectingLog(List.of()));
        assertEquals(History.NONE,chartHistory(TIN,session.current().visible(Set.of("tin"))));
    }

    @Test void onlyVisibleSameMineralOverworldPinsInTheLogCircleCount() {
        var sites=new ProspectingSites(new ProspectingLog(List.of(
                new ProspectingLog.Site("iron",WORLD,-104,-99),
                new ProspectingLog.Site("tin","minecraft:the_nether",-104,-99),
                new ProspectingLog.Site("tin",WORLD,-40,-98))));
        var visible=sites.visible(Set.of("tin"));
        assertEquals(History.NONE,chartHistory(TIN,visible));
        assertEquals(History.EXACT,chartHistory(new Mark("iron",-104,-99),visible));
        assertEquals(History.NEARBY,chartHistory(new Mark("tin",-104,-98),visible));
        assertEquals(History.NEARBY,chartHistory(new Mark("tin",-80,-70),visible));
        assertEquals(History.NONE,chartHistory(new Mark("tin",8,-50),visible));
    }
}
