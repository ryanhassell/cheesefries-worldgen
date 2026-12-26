package org.realisticworldgen.fabric;

import io.netty.buffer.Unpooled;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.AtlasSample;
import org.realisticworldgen.atlas.AtlasStore;

import java.util.*;
import java.util.zip.Deflater;

import static org.junit.jupiter.api.Assertions.*;

class AtlasBatchTests {
    private static AtlasPackets.View view(int count,boolean debug,int longIds) {
        var cells=new ArrayList<AtlasStore.Cell>();
        for(int i=0;i<count;i++) {
            var name=i<longIds?"m:"+"q".repeat(126):"minecraft:river";
            var sample=new AtlasSample((i%64)-32,i/64-32,74,43,1,2,name,
                    .3f,.7f,1,2,3,4,5,6,7,8,3,4,AtlasSample.WATER|AtlasSample.RIVER|(i%11==0?AtlasSample.WATERFALL:0));
            cells.add(new AtlasStore.Cell(debug?sample:sample.publicView(),1));
        }
        return new AtlasPackets.View(77,"minecraft:overworld",16384,1,63,0,debug,false,9216,
                8,8,0,0,false,List.of(new AtlasPackets.PlayerMarker("Lee",-40,30)),0,true,cells);
    }

    private static int transmit(AtlasPackets.View view,boolean compact,int supportedTicks) {
        var delivery=new AtlasService.Delivery(null,view,compact);
        var expected=new AtlasService.Delivery(null,view);
        var b=new RegistryFriendlyByteBuf(Unpooled.buffer(),RegistryAccess.EMPTY);
        int ticks=0;
        try {
            while(ticks<32) {
                b.clear();
                var batch=delivery.takeBatch(ticks++<supportedTicks);
                var pages=new ArrayList<AtlasPackets.View>();
                if(batch!=null) {
                    AtlasPackets.Batch.CODEC.encode(b,batch);
                    assertTrue(b.readableBytes()<=AtlasPackets.MAX_PAGE_BYTES);
                    pages.addAll(AtlasPackets.Batch.CODEC.decode(b).pages());
                    assertEquals(batch.pages(),pages);
                } else {
                    int count=delivery.pagesThisTick();
                    for(int i=0;i<count;i++) AtlasPackets.View.CODEC.encode(b,delivery.next());
                    assertTrue(b.readableBytes()<=AtlasPackets.MAX_PAGE_BYTES);
                    for(int i=0;i<count;i++) pages.add(AtlasPackets.View.CODEC.decode(b));
                }
                assertFalse(b.isReadable());
                for(var page:pages) assertEquals(expected.next(),page);
                if(pages.getLast().last()) return ticks;
            }
            throw new AssertionError("No complete survey");
        } finally {b.release();}
    }

    @Test void halvesFullSurveyTicksWithoutChangingAnyLocalOrRemotePage() {
        for(boolean debug:new boolean[]{true,false}) {
            var view=view(4096,debug,0);
            assertEquals(16,transmit(view,false,32));
            assertEquals(8,transmit(view,true,32));
            assertEquals(15,transmit(view,true,1));
        }
    }

    @Test void shortTailAndOversizeGroupUseOrdinaryPagesInOrder() {
        for(int count:new int[]{0,1,129,256,257,384,512,513,768,769,1024})
            assertEquals(Math.max(1,Math.ceilDiv(count,512)),transmit(view(count,false,0),true,32));
        // Four maximum-ID pages exceed the inflated limit even though their data compress well.
        assertEquals(5,transmit(view(1024,false,512),true,32));
    }

    @Test void incompressibleScientificPagesStayInsideTheWireLimit() {
        var rng=new SplittableRandom(847);
        var cells=new ArrayList<AtlasStore.Cell>();
        for(int i=0;i<512;i++) {
            var biome=new StringBuilder("m:");
            for(int k=0;k<45;k++) biome.append((char)('a'+rng.nextInt(26)));
            var a=new AtlasSample(i%64,i/64,rng.nextInt(1600),rng.nextInt(1600),rng.nextInt(),
                    rng.nextInt(),biome.toString(),rng.nextFloat(),rng.nextFloat(),rng.nextFloat(),
                    rng.nextFloat(),rng.nextFloat(),rng.nextInt(),rng.nextInt(),rng.nextInt(),
                    rng.nextFloat(),rng.nextFloat(),AtlasSample.DEPTH_KNOWN);
            cells.add(new AtlasStore.Cell(a,1));
        }
        var survey=view(512,true,0).withPoints(cells);
        assertNull(new AtlasService.Delivery(null,survey,true).takeBatch(true));
        assertEquals(transmit(survey,false,32),transmit(survey,true,32));
    }

    private static void reject(byte[] data) {
        var b=new RegistryFriendlyByteBuf(Unpooled.buffer(),RegistryAccess.EMPTY);
        try {
            b.writeByteArray(data);
            assertThrows(RuntimeException.class,()->AtlasPackets.Batch.CODEC.decode(b));
        } finally {b.release();}
    }

    @Test void rejectCorruptionExcessInflationAndMixedHeadersBeforeDelivery() {
        var view=view(512,false,0);
        var batch=new AtlasService.Delivery(null,view,true).takeBatch(true);
        var b=new RegistryFriendlyByteBuf(Unpooled.buffer(),RegistryAccess.EMPTY);
        try {
            AtlasPackets.Batch.CODEC.encode(b,batch);
            byte[] wire=b.readByteArray();
            reject(Arrays.copyOf(wire,wire.length-1));
            reject(Arrays.copyOf(wire,wire.length+1));
            wire[6]^=1;
            reject(wire);
            var bad=new ArrayList<>(batch.pages());
            bad.set(1,new AtlasService.Delivery(null,view(512,true,0)).next().withPage(1,false,bad.get(1).points()));
            b.clear();
            AtlasPackets.Batch.CODEC.encode(b,AtlasPackets.Batch.prepare(bad.size(),bad::get)[0]);
            reject(b.readByteArray());
            reject(new byte[AtlasPackets.MAX_PAGE_BYTES]);
            try(var zip=new Deflater()) {
                zip.setInput(new byte[2*AtlasPackets.MAX_PAGE_BYTES+1]);
                zip.finish();
                byte[] data=new byte[1024];
                reject(Arrays.copyOf(data,zip.deflate(data)));
            }
        } finally {b.release();}
    }
}
