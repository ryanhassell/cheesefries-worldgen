package org.realisticworldgen.fabric;

import io.netty.buffer.Unpooled;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.AtlasSample;
import org.realisticworldgen.atlas.AtlasStore;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AtlasDeliveryTests {
    private static AtlasService.Delivery delivery(int count,String biome,List<AtlasPackets.PlayerMarker> others) {
        var cells=new ArrayList<AtlasStore.Cell>();
        for(int i=0;i<count;i++)
            cells.add(new AtlasStore.Cell(new AtlasSample(i%64,i/64,64,63,0,0,biome,0,0,0,0,0,0,0,0,0,0,0),1));
        return new AtlasService.Delivery(null,new AtlasPackets.View(14,"minecraft:overworld",16384,0,63,0,
                false,false,count,0,0,0,0,false,others,0,true,cells));
    }

    // Check the actual v2 codec and reconstruct the whole ordered survey, including the empty reply.
    private static int ticks(AtlasService.Delivery delivery) {
        var buffer=new RegistryFriendlyByteBuf(Unpooled.buffer(),RegistryAccess.EMPTY);
        try {
            int ticks=0,next=0;
            var received=new ArrayList<AtlasStore.Cell>();
            do {
                ticks++;
                int pages=delivery.pagesThisTick();
                assertTrue(pages==1||pages==2);
                buffer.clear();
                for(int i=0;i<pages;i++) AtlasPackets.View.CODEC.encode(buffer,delivery.next());
                assertTrue(buffer.readableBytes()<=AtlasPackets.MAX_PAGE_BYTES);
                for(int i=0;i<pages;i++) {
                    var page=AtlasPackets.View.CODEC.decode(buffer);
                    assertEquals(next++,page.page());
                    assertEquals(delivery.view.token(),page.token());
                    received.addAll(page.points());
                    assertEquals(received.size()==delivery.view.points().size(),page.last());
                    if(page.last()) {
                        assertEquals(0,buffer.readableBytes());
                        assertEquals(delivery.view.points(),received);
                        return ticks;
                    }
                }
            } while(next<32);
            throw new AssertionError("Missing last page");
        } finally {buffer.release();}
    }

    @Test void denseSurveyTakesSixteenTicks() {
        assertEquals(16,ticks(delivery(4096,"minecraft:plains",List.of())));
    }

    @Test void emptyAndOddFinalPagesStillComplete() {
        assertEquals(1,ticks(delivery(0,"minecraft:plains",List.of())));
        assertEquals(1,ticks(delivery(129,"minecraft:plains",List.of())));
        assertEquals(2,ticks(delivery(257,"minecraft:plains",List.of())));
    }

    @Test void longBiomeIdsAndRepeatedMarkerHeadersCountAgainstTheBudget() {
        assertEquals(2,ticks(delivery(256,"m:"+"a".repeat(126),List.of())));
        var markers=Collections.nCopies(32,new AtlasPackets.PlayerMarker("\u754c".repeat(16),0,0));
        String biome="m:"+"a".repeat(42);
        assertEquals(1,ticks(delivery(256,biome,List.of())));
        assertEquals(2,ticks(delivery(256,biome,markers)));
    }
}
