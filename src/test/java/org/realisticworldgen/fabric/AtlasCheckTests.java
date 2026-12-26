package org.realisticworldgen.fabric;

import io.netty.buffer.Unpooled;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.AtlasSample;
import org.realisticworldgen.atlas.AtlasStore;
import org.realisticworldgen.fabric.AtlasPackets.*;

import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class AtlasCheckTests {
    private static View survey() {
        var cells=new ArrayList<AtlasStore.Cell>();
        for(int i=0;i<4096;i++) {
            var sample=new AtlasSample((i%64)-32,i/64-32,74,43,1,2,"minecraft:river",
                    .3f,.7f,1,2,3,4,5,6,7,8,3,4,AtlasSample.WATER|AtlasSample.RIVER);
            cells.add(new AtlasStore.Cell(sample,1));
        }
        return new View(4,"minecraft:overworld",16384,1,63,1,false,false,4096,
                8,8,0,0,false,List.of(),0,true,cells);
    }

    @Test void exactTerrainUsesOneFreshHeaderAndBothCodecsAreBounded() {
        var old=survey();
        var fresh=new View(5,old.dimension(),16384,1,63,1,false,false,4100,
                9,10,43,21,true,List.of(new PlayerMarker("Lee",-17,23)),0,true,old.points());
        var b=new RegistryFriendlyByteBuf(Unpooled.buffer(),RegistryAccess.EMPTY);
        try {
            var check=new Check(new Request(5,0,0,1,true,AtlasPackets.VIEW),Stamp.of(old));
            Check.CODEC.encode(b,check);
            assertEquals(47,b.readableBytes());
            var received=Check.CODEC.decode(b);
            assertEquals(check,received);
            var delivery=new AtlasService.Delivery(null,fresh,true,received.stamp());
            assertNull(delivery.takeBatch(true));
            Unchanged.CODEC.encode(b,delivery.confirmation);
            assertTrue(b.readableBytes()<160);
            var hit=Unchanged.CODEC.decode(b);
            assertEquals(fresh.withPoints(List.of()),hit.header());
            assertEquals(check.stamp(),hit.stamp());
            assertFalse(b.isReadable());
            // Losing the confirmation channel before publication still permits v2 from page zero.
            assertEquals(fresh.withPage(0,false,fresh.points().subList(0,128)),delivery.next());
            assertThrows(IllegalArgumentException.class,()->new Unchanged(fresh,check.stamp()));
            assertThrows(IllegalArgumentException.class,()->new Check(new Request(6,0,0,1,false,true),check.stamp()));
        } finally {b.release();}
    }

    @Test void revalidateAfterFilteringEvenForSameCountAndSameWindow() {
        var v=survey();
        var stamp=Stamp.of(v);
        var changed=new ArrayList<>(v.points());
        var last=changed.getLast();
        changed.set(4095,new AtlasStore.Cell(last.sample(),2));
        var miss=new AtlasService.Delivery(null,v.withPoints(changed),true,stamp);
        assertNull(miss.confirmation);
        assertNotNull(miss.takeBatch(true));
        changed.set(4095,new AtlasStore.Cell(last.sample().withBiomeColor(123),1));
        assertNull(Unchanged.confirm(v.withPoints(changed),stamp));
        assertNull(Unchanged.confirm(v.withPoints(v.points().reversed()),stamp));
        assertNull(Unchanged.confirm(v.withPoints(v.points().subList(1,4096)),stamp));
        for(int change=0;change<6;change++) {
            var other=new View(9,change==0?"test:other":v.dimension(),change==1?32768:16384,change==2?2:1,
                    change==3?64:63,change==4?2:1,change==5,false,4096,8,8,0,0,false,List.of(),0,true,v.points());
            assertNull(Unchanged.confirm(other,stamp));
        }
        assertNull(Unchanged.confirm(new View(4,v.dimension(),16384,1,63,1,false,true,4096,
                8,8,0,0,false,List.of(),0,true,v.points()),stamp));
        assertNull(Unchanged.confirm(v,null));
        var small=v.withPoints(v.points().subList(0,512));
        assertNull(Unchanged.confirm(small,Stamp.of(small)));
    }

    @Test void sameTickPublicationAndPacedSendsShareOneBudgetPerViewer() {
        var ticks=new HashMap<UUID,Integer>();
        var a=new UUID(1,2);var b=new UUID(1,3);
        for(int tick=0;tick<40;tick++) {
            assertTrue(AtlasService.claimSend(ticks,a,tick));
            assertTrue(AtlasService.claimSend(ticks,b,tick));
            assertFalse(AtlasService.claimSend(ticks,b,tick));
            assertFalse(AtlasService.claimSend(ticks,a,tick));
        }
        assertEquals(2,ticks.size());
    }
}
