package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.AtlasSample;
import org.realisticworldgen.atlas.AtlasStore;
import org.realisticworldgen.fabric.AtlasPackets;
import org.realisticworldgen.fabric.AtlasPackets.View;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MapAtlasPagesTests {
    private final MapAtlasPages pages=new MapAtlasPages();

    private static AtlasStore.Cell cell(int index) {
        return new AtlasStore.Cell(new AtlasSample(index%64-32,index/64-32,70,68,0xff659643,0xff578734,
                "minecraft:plains",.5f,.4f,0,0,0,1,2,0,0,0,0),1);
    }

    private static View view(List<AtlasStore.Cell> cells) {
        int page=Math.max(0,(cells.size()-1)/AtlasPackets.PAGE_POINTS);
        return new View(12,"minecraft:overworld",16384,0,63,0,false,false,4096,
                10,5,5,8,true,List.of(),page,true,cells);
    }

    private View refresh(View old,View next) {
        pages.begin(old);
        for(var c:next.points()) pages.add(c.sample(),c.explored());
        int start=next.page()*AtlasPackets.PAGE_POINTS;
        return pages.finish(old,next.withPoints(next.points().subList(start,next.points().size())));
    }

    @Test void identicalHeartbeatPreservesEvenTheLastCellOfAFullAtlasAndAnyInFlightSource() {
        List<AtlasStore.Cell> a=new ArrayList<>(),b=new ArrayList<>();
        for(int i=0;i<AtlasStore.MAX_POINTS;i++) {a.add(cell(i));b.add(cell(i));}
        var original=view(a);
        assertSame(original,refresh(original,view(b)));
        assertEquals(AtlasStore.MAX_POINTS,original.points().size());
        var tail=b.getLast();
        b.set(b.size()-1,new AtlasStore.Cell(tail.sample().withBiomeColor(0xff123456),1));
        assertEquals(view(b),refresh(original,view(b)));
        assertEquals(tail,original.points().getLast());
        assertSame(original,refresh(original,view(a)));
    }

    @Test void orderLengthAndExplorationAlwaysMatter() {
        var old=view(List.of(cell(0),cell(1)));
        for(var cells:List.of(List.of(cell(1),cell(0)),List.of(cell(0)),List.of(cell(0),cell(1),cell(2)),
                List.of(cell(0),new AtlasStore.Cell(cell(1).sample(),2)))) {
            assertEquals(view(cells),refresh(old,view(cells)));
        }
        var empty=view(List.of());
        assertSame(empty,refresh(empty,empty));
        assertEquals(empty,refresh(old,empty));
        assertEquals(old,refresh(empty,old));
    }

    @Test void markerAccessAndRequestChangesStayVisibleEvenWhenTheGroundIsUnchanged() {
        var old=view(List.of(cell(0)));
        for(int change=0;change<6;change++) {
            var next=new View(change==0?13:12,"minecraft:overworld",16384,0,63,0,change==1,change==2,4096,
                    change==3?11:10,5,5,8,change!=4,
                    change==5?List.of(new AtlasPackets.PlayerMarker("Alex",9,8)):List.of(),0,true,old.points());
            assertNotEquals(old,next);
            assertEquals(next,refresh(old,next));
        }
    }

    @Test void restartingOrChangingViewsCannotCommitThePreviousCandidate() {
        var old=view(List.of(cell(1)));
        pages.begin(old);
        pages.add(cell(2).sample(),1);
        pages.begin(old);
        assertEquals(0,pages.size());
        pages.add(cell(1).sample(),1);
        var complete=pages.finish(view(List.of(cell(3))),old);
        assertNotSame(old,complete);
        assertEquals(old,complete);
    }
}
