package org.realisticworldgen.fabric;

import java.util.HashSet;
import java.util.List;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ThawViewChangeTests {
    @Test void aChangingFringeCannotRepeatOneWarmChunkAndSkipItsNeighbour() {
        for(int fringe:new int[]{0,5}) {
            var view=new LoadedSnowChunks.Inventory();
            var visits=new SurfaceWeatherThawService.Visits();
            var players=List.of(new ChunkPos(2,7));
            var turns=new int[4];
            for(int i=1;i<=4;i++) view.add(ChunkPos.pack(i,7));
            long extra=ChunkPos.pack(fringe,7);
            for(int tick=0;tick<16;tick++) {
                if(tick%4==1) {view.add(extra);visits.request(extra,true);}
                if(tick%4==2) {view.remove(extra);visits.forget(extra);}
                var active=view.snapshot(tick,4,players);
                var seen=new HashSet<Long>();
                visits.tick(active,(x,z,generated)->{
                    long key=ChunkPos.pack(x,z);
                    assertTrue(active.contains(key));
                    assertTrue(seen.add(key));
                    if(generated&&x!=fringe) turns[x-1]++;
                    return false;
                });
                if(tick%4==3) {
                    int sweep=(tick+1)/4;
                    assertArrayEquals(new int[]{sweep,sweep,sweep,sweep},turns);
                }
            }
        }
    }

    @Test void removalOfTheCursorItselfResumesAtItsSuccessorEvenAcrossZero() {
        var visits=new SurfaceWeatherThawService.Visits();
        long first=ChunkPos.pack(-1,-1),second=ChunkPos.pack(0,0),third=ChunkPos.pack(1,0);
        var seen=new java.util.ArrayList<Long>();
        SurfaceWeatherThawService.Visit visit=(x,z,generated)->{
            if(generated) seen.add(ChunkPos.pack(x,z));
            return false;
        };
        visits.tick(List.of(first,second,third),visit);
        visits.forget(first);
        visits.tick(List.of(second,third),visit);
        visits.tick(List.of(third),visit);
        assertEquals(List.of(first,second,third),seen);
        visits.tick(List.of(),visit);
        visits.tick(List.of(second),visit);
        assertEquals(List.of(first,second,third,second),seen);
    }
}
