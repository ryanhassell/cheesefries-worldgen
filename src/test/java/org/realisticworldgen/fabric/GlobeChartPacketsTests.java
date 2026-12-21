package org.realisticworldgen.fabric;

import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.GlobeChart;
import org.realisticworldgen.fabric.GlobeChartPackets.Reply;
import org.realisticworldgen.fabric.GlobeChartPackets.Request;

import static org.junit.jupiter.api.Assertions.*;

class GlobeChartPacketsTests {
    private static RegistryFriendlyByteBuf buffer() {
        return new RegistryFriendlyByteBuf(Unpooled.buffer(),RegistryAccess.EMPTY);
    }

    private static GlobeChart chart(int size,List<GlobeChart.River> paths) {
        var land=new byte[size*size];
        var height=new short[land.length];
        for(int i=0;i<land.length;i++) {
            land[i]=(byte)(i%7);
            height[i]=(short)(i%380-64);
        }
        return new GlobeChart(16384,63,true,size,land,height,paths);
    }

    private static GlobeChart.River river(int count,int weight) {
        var x=new int[count];
        var z=new int[count];
        for(int i=0;i<count;i++) {
            x[i]=i%16384-8192;
            z[i]=8191-i/2;
        }
        return new GlobeChart.River(x,z,weight);
    }

    @Test void onlyATokenCanTravelUpstream() {
        var b=buffer();
        try {
            var request=new Request(Integer.MIN_VALUE);
            Request.CODEC.encode(b,request);
            assertEquals(4,b.readableBytes());
            assertEquals(request,Request.CODEC.decode(b));
            b.clear().writeInt(9).writeByte(1);
            assertThrows(IllegalArgumentException.class,()->Request.CODEC.decode(b));
            b.clear().writeShort(9);
            assertThrows(IllegalArgumentException.class,()->Request.CODEC.decode(b));
        } finally {b.release();}
    }

    @Test void fullBudgetFitsOnePayloadAndKeepsEveryPoint() {
        var paths=new ArrayList<GlobeChart.River>();
        paths.add(river(24_000-2047*2,3));
        for(int i=1;i<2048;i++) paths.add(river(2,1+i%3));
        var expected=chart(384,paths);
        var b=buffer();
        try {
            Reply.CODEC.encode(b,new Reply(-907,expected));
            assertEquals(GlobeChartPackets.MAX_BYTES,b.readableBytes());
            assertTrue(b.readableBytes()<1_048_576);
            var reply=Reply.CODEC.decode(b);
            assertEquals(-907,reply.token());
            assertFalse(b.isReadable());
            var actual=reply.chart();
            assertEquals(16384,actual.side());
            assertEquals(63,actual.sea());
            assertTrue(actual.wrapped());
            assertEquals(384,actual.size());
            assertArrayEquals(expected.land(),actual.land());
            assertArrayEquals(expected.height(),actual.height());
            assertEquals(paths.size(),actual.rivers().size());
            for(int i=0;i<paths.size();i++) {
                var a=paths.get(i);
                var r=actual.rivers().get(i);
                assertArrayEquals(a.x(),r.x());
                assertArrayEquals(a.z(),r.z());
                assertEquals(a.weight(),r.weight());
            }
        } finally {b.release();}
    }

    @Test void rejectInvalidCountsCodesTruncationAndExtraBytes() {
        var b=buffer();
        var packet=new Reply(11,chart(64,List.of(river(2,1))));
        int firstPath=17+3*64*64;
        try {
            for(int[] edit:new int[][]{{12,2},{13,2},{15,9},{17,7},{firstPath,4},
                    {firstPath+1,100},{firstPath+3,96}}) {
                b.clear();
                Reply.CODEC.encode(b,packet);
                b.setByte(edit[0],edit[1]);
                assertThrows(IllegalArgumentException.class,()->Reply.CODEC.decode(b));
            }
            b.clear();
            Reply.CODEC.encode(b,packet);
            b.writerIndex(b.writerIndex()-1);
            assertThrows(IllegalArgumentException.class,()->Reply.CODEC.decode(b));
            b.clear();
            Reply.CODEC.encode(b,packet);
            b.writeByte(0);
            assertThrows(IllegalArgumentException.class,()->Reply.CODEC.decode(b));
            b.clear().writeZero(GlobeChartPackets.MAX_BYTES+1);
            assertThrows(IllegalArgumentException.class,()->Reply.CODEC.decode(b));
        } finally {b.release();}
    }

    @Test void totalVertexBudgetAppliesAcrossPaths() {
        var b=buffer();
        try {
            assertThrows(IllegalArgumentException.class,()->Reply.CODEC.encode(b,
                    new Reply(9,chart(64,List.of(river(12000,2),river(12001,1))))));
            assertEquals(0,b.writerIndex());
        } finally {b.release();}
    }

    @Test void firstOpenSharesOneBackgroundBuildAndUnloadRetiresIt() throws Exception {
        var entered=new CountDownLatch(1);
        var release=new CountDownLatch(1);
        var caller=Thread.currentThread();
        var level=new Object();
        try(var cache=new GlobeChartPackets.Charts<Object>()) {
            var first=cache.get(level,()->{
                assertNotSame(caller,Thread.currentThread());
                assertTrue(Thread.currentThread().isDaemon());
                entered.countDown();
                try {assertTrue(release.await(5,TimeUnit.SECONDS));}
                catch(InterruptedException e) {throw new AssertionError(e);}
                return chart(64,List.of());
            });
            assertTrue(entered.await(5,TimeUnit.SECONDS));
            assertSame(first,cache.get(level,()->fail("second build")));
            release.countDown();
            var result=first.get(5,TimeUnit.SECONDS);
            assertSame(result,cache.get(level,()->fail("cache miss")).resultNow());
            cache.remove(level);
            assertNotSame(first,cache.get(level,()->chart(64,List.of())));
        } finally {release.countDown();}
    }

    @Test void stopCancelsRunningAndQueuedWork() throws Exception {
        var entered=new CountDownLatch(1);
        var parked=new CountDownLatch(1);
        var cache=new GlobeChartPackets.Charts<Object>();
        try {
            var first=cache.get(new Object(),()->{
                entered.countDown();
                try {parked.await(5,TimeUnit.SECONDS);}
                catch(InterruptedException e) {Thread.currentThread().interrupt();}
                return chart(64,List.of());
            });
            assertTrue(entered.await(5,TimeUnit.SECONDS));
            var queued=cache.get(new Object(),()->fail("queued task ran after stop"));
            cache.close();
            assertTrue(first.isCancelled());
            assertTrue(queued.isCancelled());
        } finally {
            parked.countDown();
            cache.close();
        }
    }
}
