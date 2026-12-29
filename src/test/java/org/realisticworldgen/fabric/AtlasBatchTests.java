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
                boolean supported=ticks++<supportedTicks;
                var batch=delivery.takeBatch(supported);
                var pages=new ArrayList<AtlasPackets.View>();
                if(batch!=null) {
                    AtlasPackets.Batch.CODEC.encode(b,batch);
                    int remaining=AtlasPackets.MAX_PAGE_BYTES-batch.budgetBytes();
                    var second=delivery.takeBatch(supported,remaining);
                    if(second!=null) {
                        assertFalse(batch.pages().getLast().last());
                        assertTrue(second.budgetBytes()<=remaining);
                        AtlasPackets.Batch.CODEC.encode(b,second);
                    }
                    assertTrue(b.readableBytes()<=AtlasPackets.MAX_PAGE_BYTES);
                    pages.addAll(AtlasPackets.Batch.CODEC.decode(b).pages());
                    assertEquals(batch.pages(),pages);
                    if(second!=null) {
                        var tail=AtlasPackets.Batch.CODEC.decode(b).pages();
                        assertEquals(second.pages(),tail);
                        pages.addAll(tail);
                    }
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

    @Test void pairsFullSurveyBatchesWithoutChangingAnyLocalOrRemotePage() {
        for(boolean debug:new boolean[]{true,false}) {
            var view=view(4096,debug,0);
            assertEquals(16,transmit(view,false,32));
            assertEquals(4,transmit(view,true,32));
            assertEquals(13,transmit(view,true,1));
        }
    }

    @Test void shortTailAndOversizeGroupUseOrdinaryPagesInOrder() {
        for(int count:new int[]{0,1,129,256,257,384,512,769,1024})
            assertEquals(1,transmit(view(count,false,0),true,32));
        // Never add plain v2 pages to a partial tick.
        for(int count:new int[]{513,640,1025,1280,1536,1793,2048})
            assertEquals(2,transmit(view(count,false,0),true,32));
        assertEquals(2,transmit(view(1792,false,0),true,32));
        // Four maximum-ID pages exceed the inflated limit even though their data compress well.
        assertEquals(5,transmit(view(1024,false,512),true,32));
    }

    @Test void sixRemainingPagesCanUseTwoTriplesButNeverExceedTheTickBudget() {
        for(int count:new int[]{641,695,735,749,750,768,1665,1792,2689,2816,3713,3840}) {
            var v=view(count,false,0);
            assertEquals(Math.ceilDiv(count,1024),transmit(v,true,32));
        }
        // Force a raw overflow only on the second triple. The old four-page group still fits.
        var small=view(768,false,0);
        var mixed=new ArrayList<>(small.points());
        var big=view(768,false,768);
        for(int i=384;i<mixed.size();i++) mixed.set(i,big.points().get(i));
        var unbalanced=small.withPoints(mixed);
        assertEquals(4,new AtlasService.Delivery(null,unbalanced,true).takeBatch(true).pages().size());
        assertEquals(3,transmit(unbalanced,true,32));

        // Individual packets can fit while the pair does not. Preserve the old fallback here too.
        var noisy=scientific(768,3);
        var pages=new AtlasService.Delivery(null,noisy);
        var left=AtlasPackets.Batch.prepare(3,i->pages.next())[0];
        var right=AtlasPackets.Batch.prepare(3,i->pages.next())[0];
        assertNotNull(left);
        assertNotNull(right);
        assertTrue(left.budgetBytes()+right.budgetBytes()>AtlasPackets.MAX_PAGE_BYTES);
        var fallback=new AtlasService.Delivery(null,noisy,true).takeBatch(true);
        assertNotNull(fallback);
        assertEquals(4,fallback.pages().size());
        assertEquals(2,transmit(noisy,true,32));
        var large=scientific(768,11);
        assertEquals(transmit(large,false,32),transmit(large,true,32));
    }

    @Test void sixPageSplitResumesAtItsExactBoundaryAndForgetsWithdrawnMarkers() {
        var v=view(735,false,0);
        var d=new AtlasService.Delivery(null,v,true);
        var marker=v.others().getFirst();
        d.track(new ArrayList<>(List.of(new AtlasService.Tracked(new java.lang.ref.WeakReference<>(null),marker))),false);
        var first=d.takeBatch(true);
        assertEquals(3,first.pages().size());
        assertNull(d.takeBatch(false));
        assertNull(d.takeBatch(true,0));
        assertEquals(3,d.page);
        d.retainPlayers(row->false);
        assertNull(d.takeBatch(true));
        for(int page=3;page<6;page++) {
            var next=d.next();
            assertEquals(page,next.page());
            assertTrue(next.others().isEmpty());
            assertEquals(v.points().subList(page*128,Math.min((page+1)*128,735)),next.points());
        }

        var partial=new AtlasService.Delivery(null,v,true);
        for(int i=0;i<3;i++) {
            assertNull(partial.takeBatch(false));
            assertEquals(i,partial.next().page());
            if(i!=2)assertNull(partial.takeBatch(true)); // must not jump ahead to page three
        }
        assertEquals(3,partial.takeBatch(true).pages().getFirst().page());
    }

    @Test void exactBudgetAndCapabilityLossLeaveNoGap() {
        var view=view(1024,false,0);
        var reference=new AtlasService.Delivery(null,view,true);
        reference.takeBatch(true);
        var second=reference.takeBatch(true);
        var b=new RegistryFriendlyByteBuf(Unpooled.buffer(),RegistryAccess.EMPTY);
        try {
            AtlasPackets.Batch.CODEC.encode(b,second);
            assertEquals(b.readByteArray().length+3,second.budgetBytes());
        } finally {b.release();}
        var delivery=new AtlasService.Delivery(null,view,true);
        var first=delivery.takeBatch(true);
        assertNull(delivery.takeBatch(false,AtlasPackets.MAX_PAGE_BYTES-first.budgetBytes()));
        assertNull(delivery.takeBatch(true,second.budgetBytes()-1));
        assertEquals(4,delivery.page);
        assertEquals(second.pages(),delivery.takeBatch(true,second.budgetBytes()).pages());
        assertEquals(8,delivery.page);
    }

    private static AtlasPackets.View scientific(int count,int suffix) {
        var rng=new SplittableRandom(847);
        var cells=new ArrayList<AtlasStore.Cell>();
        for(int i=0;i<count;i++) {
            var biome=new StringBuilder("m:");
            for(int k=0;k<suffix;k++) biome.append((char)('a'+rng.nextInt(26)));
            var a=new AtlasSample(i%64,i/64,rng.nextInt(1600),rng.nextInt(1600),rng.nextInt(),
                    rng.nextInt(),biome.toString(),rng.nextFloat(),rng.nextFloat(),rng.nextFloat(),
                    rng.nextFloat(),rng.nextFloat(),rng.nextInt(),rng.nextInt(),rng.nextInt(),
                    rng.nextFloat(),rng.nextFloat(),AtlasSample.DEPTH_KNOWN);
            cells.add(new AtlasStore.Cell(a,1));
        }
        return view(count,true,0).withPoints(cells);
    }

    @Test void largeBatchesThatFitIndividuallyWaitForSeparateTicks() {
        var survey=scientific(1024,3);
        var delivery=new AtlasService.Delivery(null,survey,true);
        var first=delivery.takeBatch(true);
        assertNotNull(first);
        assertNull(delivery.takeBatch(true,AtlasPackets.MAX_PAGE_BYTES-first.budgetBytes()));
        assertEquals(4,delivery.page);
        var second=delivery.takeBatch(true);
        assertNotNull(second);
        assertTrue(first.budgetBytes()+second.budgetBytes()>AtlasPackets.MAX_PAGE_BYTES);
        assertEquals(2,transmit(survey,true,32));
    }

    @Test void incompressibleScientificPagesStayInsideTheWireLimit() {
        var survey=scientific(512,45);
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
