package org.realisticworldgen.client;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.ProspectingLog;

import static org.junit.jupiter.api.Assertions.*;

class ProspectingSessionTests {
    // Equal destinations need not be the same play connection.
    private record Link(String server) {}
    private static final String WORLD="minecraft:overworld",NETHER="minecraft:the_nether";

    private static ProspectingLog log(int x) {
        return new ProspectingLog(List.of(
                new ProspectingLog.Site("silver",WORLD,x,12),
                new ProspectingLog.Site("iron",NETHER,x,13)));
    }

    @Test void reconnectRejectsLateSnapshotsEvenFromTheSameDestination() {
        var session=new ProspectingSites.Session<Link>();
        var old=new Link("same");
        var next=new Link("same");
        session.join(old);
        session.receive(old,log(-37));
        assertEquals(-37,session.current().visible(Set.of()).getFirst().x());
        session.join(next);
        session.receive(old,log(-42));
        assertNull(session.current());
        session.receive(next,log(55));
        var current=session.current();
        session.receive(old,new ProspectingLog(List.of()));
        session.receive(old,log(77));
        assertSame(current,session.current());
        assertEquals(55,current.visible(Set.of("silver")).getFirst().x());
        session.clear();
        session.receive(next,log(80));
        assertNull(session.current());
    }

    @Test void firstSnapshotSurvivesAttachmentChangesUntilARealReplacement() {
        var session=new ProspectingSites.Session<Link>();
        var link=new Link("local");
        session.join(link);
        session.receive(link,log(-8));
        session.join(link);
        var book=session.current();
        assertEquals(List.of(new ProspectingSites.Site("",WORLD,-8,12),
                new ProspectingSites.Site("iron",NETHER,-8,13)),book.visible(Set.of()));
        var known=Set.of("silver");
        assertEquals("silver",book.visible(known).getFirst().ore());
        assertEquals("",book.visible(Set.of()).getFirst().ore());
        session.receive(link,log(19));
        assertEquals(new ProspectingSites.Site("silver",WORLD,19,12),
                session.current().visible(known).getFirst());
        session.receive(link,new ProspectingLog(List.of()));
        assertTrue(session.current().visible(known).isEmpty());
    }
}
