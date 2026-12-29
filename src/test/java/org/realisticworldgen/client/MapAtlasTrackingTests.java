package org.realisticworldgen.client;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.AtlasPackets.*;

import static org.junit.jupiter.api.Assertions.*;

class MapAtlasTrackingTests {
    @Test void partialRefreshWithdrawsOnlyMissingPlayersAndDoesNotReplaceTerrain() {
        var old=new PlayerMarker("Alex",12,18);
        var moving=new PlayerMarker("Jo",24,2);
        var shown=new View(10,"minecraft:overworld",16384,0,63,0,false,false,550,
                8,7,30,80,true,List.of(old,moving),4,true,List.of());
        var update=new View(11,shown.dimension(),16384,0,63,0,false,false,700,
                20,21,0,0,false,List.of(new PlayerMarker("Jo",50,3),new PlayerMarker("Pat",12,18)),0,false,List.of());
        var filtered=MapAtlasPages.retainPlayers(shown,update);
        assertEquals(shown.withOthers(List.of(moving)),filtered);
        assertSame(shown.points(),filtered.points());
        assertSame(filtered,MapAtlasPages.retainPlayers(filtered,update));
        assertSame(filtered,MapAtlasPages.retainPlayers(filtered,shown));
        assertEquals(List.of(moving),MapAtlasPages.withHeader(shown,filtered).others());
        assertNull(MapAtlasPages.retainPlayers(null,update));
    }
}
