package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.VolcanoStatesPayload.Entry;
import org.realisticworldgen.fabric.VolcanoStatesPayload.States;
import org.realisticworldgen.planet.VolcanoClock.State;
import org.realisticworldgen.planet.VolcanoClock.Style;
import org.realisticworldgen.planet.Volcanoes.Kind;

import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class LavaVentRefreshTests {
    private static Entry summit(int id,int x,int z,State state) {
        return new Entry(id,x,240,z,500,Kind.STRATO,state,Style.STROMBOLIAN,20);
    }

    private static VolcanoStates.Snapshot snapshot(Entry... entries) {
        return new VolcanoStates.Snapshot("minecraft:overworld",List.of(entries));
    }

    @Test void noAppearanceChangeMeansNoMeshWork() {
        var asleep=summit(1,0,0,State.SLEEPING);
        var restless=summit(1,0,0,State.RESTLESS);
        var erupting=summit(1,0,0,State.ERUPTING);
        assertTrue(LavaLook.changedVents(snapshot(),snapshot(asleep)).isEmpty());
        assertTrue(LavaLook.changedVents(snapshot(asleep),snapshot(restless)).isEmpty());
        assertTrue(LavaLook.changedVents(snapshot(restless),snapshot()).isEmpty());
        var samePlace=summit(99,0,0,State.ERUPTING);
        assertTrue(LavaLook.changedVents(snapshot(erupting),snapshot(samePlace)).isEmpty());
        var moved=summit(1,-16384,0,State.ERUPTING);
        assertEquals(List.of(moved,erupting),LavaLook.changedVents(snapshot(erupting),snapshot(moved)));
        assertEquals(List.of(erupting),LavaLook.changedVents(snapshot(erupting),snapshot(restless)));
        assertEquals(List.of(erupting),LavaLook.changedVents(snapshot(restless),snapshot(erupting)));
        var nether=new VolcanoStates.Snapshot("minecraft:the_nether",List.of(samePlace));
        assertTrue(LavaLook.changedVents(snapshot(erupting),nether).contains(samePlace));
    }

    @Test void everyChangedBlockCentreIsInsideTheMarkedChunks() {
        int changed=0;
        for(int offset=0;offset<16;offset++) {
            int cx=offset-32,cz=15-offset;
            var main=summit(1,cx,cz,State.ERUPTING);
            var nearby=summit(2,cx+24,cz+9,State.ERUPTING);
            var a=snapshot(nearby);
            var b=snapshot(main,nearby);
            assertEquals(List.of(main),LavaLook.changedVents(a,b));
            int r=LavaLook.dirtyReach(main);
            assertTrue(r<=24);
            for(int x=cx-40;x<=cx+40;x++)for(int z=cz-40;z<=cz+40;z++) {
                double d0=LavaLook.ventDistance(a,x+.5,z+.5),d1=LavaLook.ventDistance(b,x+.5,z+.5);
                if(LavaLook.cooling(true,d0,true,0)==LavaLook.cooling(true,d1,true,0))continue;
                changed++;
                assertTrue((x>>4)>=((cx-r)>>4)&&(x>>4)<=((cx+r)>>4));
                assertTrue((z>>4)>=((cz-r)>>4)&&(z>>4)<=((cz+r)>>4));
            }
        }
        assertTrue(changed>0);
    }

    @Test void generalObserversStillSeeEveryOrdinaryTransition() {
        var all=new ArrayList<Entry>();var vents=new ArrayList<Entry>();
        var before=VolcanoStates.current();
        var asleep=summit(8,37,60,State.SLEEPING);
        var active=summit(8,37,60,State.ERUPTING);
        var cooling=summit(8,37,60,State.COOLING);
        try {
            VolcanoStates.forget();
            VolcanoStates.setChangeListener(all::addAll);
            VolcanoStates.setVentListener(vents::addAll);
            for(var e:List.of(asleep,active,active,cooling)) {
                VolcanoStates.receive(new States("minecraft:overworld",List.of(e)));
                assertEquals(e,VolcanoStates.current().byId(8));
            }
            assertEquals(List.of(asleep,active,cooling),all);
            assertEquals(List.of(active,active),vents);
        } finally {
            VolcanoStates.setVentListener(null);
            VolcanoStates.setChangeListener(null);
            VolcanoStates.receive(new States(before.dimension(),before.entries()));
        }
    }
}
