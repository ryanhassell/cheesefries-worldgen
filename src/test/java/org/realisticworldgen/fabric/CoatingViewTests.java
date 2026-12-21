package org.realisticworldgen.fabric;

import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.Test;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CoatingViewTests {
    @Test void stableViewDoesNotReadEveryChunkOnEveryTick() {
        var inventory=new LoadedSnowChunks.Inventory();
        for(int z=-24;z<=24;z++)for(int x=-24;x<=24;x++)inventory.add(ChunkPos.pack(x,z));
        var players=List.of(new ChunkPos(0,0));
        var keys=inventory.snapshot(1,24,players);
        assertEquals(2401,keys.size());
        inventory.add(ChunkPos.pack(25,0));
        assertSame(keys,inventory.snapshot(2,24,players));
        var counted=new AbstractList<Long>() {
            int reads;
            @Override public int size(){return keys.size();}
            @Override public Long get(int i){reads++;return keys.get(i);}
        };
        var view=new WeatherSurfaceCoatingService.CursorView();
        assertEquals(2401,view.sync(counted,null).size());
        counted.reads=0;
        for(int i=0;i<40;i++)assertEquals(2401,view.sync(counted,null).size());
        assertEquals(0,counted.reads);
    }

    @Test void unloadAndReloadBeforePublicationResetsOnlyTheMissingCursor() {
        var view=new WeatherSurfaceCoatingService.CursorView();
        var keys=List.of(-8L,1L,12L);
        var cursors=view.sync(keys,null);
        Object gone=cursors.get(1L),retained=cursors.get(12L);
        view.forget(1L,null);
        view.sync(keys,null);
        assertEquals(List.of(-8L,12L,1L),new ArrayList<>(cursors.keySet()));
        assertNotSame(gone,cursors.get(1L));
        assertSame(retained,cursors.get(12L));
    }

    @Test void viewChangeDropsOnlyDepartingCheckpoints() {
        var view=new WeatherSurfaceCoatingService.CursorView();
        var pending=new WeatherSurfaceCoatingService.PendingState();
        var old=List.of(-5L,0L,7L,9L);
        view.sync(old,pending);
        // Only bucket sizes matter here. No world or block registry is needed.
        for(long key:old)pending.put(key,1,null);
        view.sync(List.of(-7L,0L,8L,9L),pending);
        assertEquals(2,pending.size());
        view.forget(0L,pending);
        assertEquals(1,pending.size());
        view.sync(List.of(),pending);
        assertEquals(0,pending.size());
    }

    private static <T> void rotate(LinkedHashMap<Long,T> queue) {
        var head=queue.pollFirstEntry();
        queue.putLast(head.getKey(),head.getValue());
    }

    @Test void rotatingOrderMatchesFullRebuildAcrossOverlappingViews() {
        var inventory=new LoadedSnowChunks.Inventory();
        for(int z=-8;z<=8;z++)for(int x=-12;x<=12;x++)inventory.add(ChunkPos.pack(x,z));
        var view=new WeatherSurfaceCoatingService.CursorView();
        var reference=new LinkedHashMap<Long,Object>();
        for(int tick=0;tick<48;tick++) {
            int x=tick%17-8;
            var players=List.of(new ChunkPos(x,0),new ChunkPos(-x,1));
            var active=inventory.snapshot(tick,3+tick%5,players);
            if(tick%3==0) {
                long key=ChunkPos.pack(x,0);
                view.forget(key,null);
                reference.remove(key);
            }
            var actual=view.sync(active,null);
            reference.keySet().retainAll(new java.util.HashSet<>(active));
            for(Long key:active)reference.putIfAbsent(key,actual.get(key));
            assertEquals(reference,actual);
            assertIterableEquals(reference.keySet(),actual.keySet());
            for(int i=0;i<4;i++) {
                rotate(reference);
                rotate(actual);
            }
        }
    }
}
