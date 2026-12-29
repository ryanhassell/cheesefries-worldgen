package org.realisticworldgen.fabric;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.saveddata.maps.MapId;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Deposits.Ore;

import static org.junit.jupiter.api.Assertions.*;

class ProspectorFallbackTests {
    @BeforeAll static void setup() {ProspectorTests.setup();}

    private final Inventory bag=new Inventory(null,new EntityEquipment());
    private final AtomicInteger searches=new AtomicInteger(),ids=new AtomicInteger();
    private final Thread owner=Thread.currentThread();

    private ProspectorOrders.Pending order() {
        // Enough for two purchases. A mistaken second debit must be visible.
        bag.setItem(0,new ItemStack(Items.EMERALD,52));
        bag.setItem(8,new ItemStack(Items.COMPASS,2));
        return new ProspectorOrders.Pending(16,(stop,excluded)->{
            assertNotSame(owner,Thread.currentThread());
            assertEquals(searches.getAndIncrement(),excluded.size());
            var pos=new BlockPos(-112+excluded.size(),112,-104);
            if(!excluded.isEmpty())assertEquals(pos.west(),excluded.getLast());
            return new ProspectorOrders.Draft(new MineralSurvey.Find(Ore.DIAMOND,pos,10),new byte[128*128]);
        },List.of());
    }

    private void await(ProspectorOrders.Pending job) throws InterruptedException {
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
        while(!job.ready()) {
            assertTrue(System.nanoTime()<deadline,"survey worker stalled");
            Thread.sleep(1);
        }
        if(job.failed())throw new AssertionError(job.problem());
    }

    private ProspectorOrders.Result finish(ProspectorOrders.Pending job,MineralSurvey.Loaded chunks)
            throws InterruptedException {
        await(job);
        return ProspectorOrders.finish(bag,job,chunks,()->true,map->new MapId(ids.incrementAndGet()));
    }

    private ProspectorOrders.Pending reject(ProspectorOrders.Pending job) throws InterruptedException {
        var bed=new ProspectorTests.Bed();
        bed.mined=true;
        var result=finish(job,bed);
        assertEquals(1,bed.chunks);
        assertEquals(MineralSurvey.DEPTH+1,bed.reads);
        assertTrue(result.chart().isEmpty());
        assertEquals(0,ids.get());
        assertEquals(52,bag.getItem(0).getCount());
        assertEquals(2,bag.getItem(8).getCount());
        return result.retry();
    }

    @Test void snapshotUsesEffectiveBlockCentresAndIsIndependentOfLaterMovement() {
        var border=new WorldBorder();
        border.setCenter(-1,2);
        border.setSize(9);
        var limits=ProspectorOrders.bounds(border);
        for(int x=-7;x<=6;x++)for(int z=-5;z<=8;z++)
            assertEquals(border.isWithinBounds(x+.5,z+.5),limits.contains(x,z));
        border.setCenter(0,0);
        border.setSize(16384);
        border.setAbsoluteMaxSize(112);
        var capped=ProspectorOrders.bounds(border);
        assertTrue(capped.contains(-112,111));
        assertFalse(capped.contains(-113,111));
        assertFalse(capped.contains(0,112));
        assertFalse(limits.contains(-112,111));
    }

    @Test void closingBorderCannotSellAnUnloadedX() throws InterruptedException {
        var border=new WorldBorder();
        border.setAbsoluteMaxSize(112);
        border.setSize(16384);
        var job=order();
        await(job);
        assertTrue(border.isWithinBounds(-111.5,-103.5));
        border.setAbsoluteMaxSize(111);
        var refused=ProspectorOrders.finish(bag,job,(x,z)->fail("outside lookup"),border,()->true,
                map->fail("allocated an unreachable chart"));
        assertTrue(refused.chart().isEmpty());
        assertTrue(refused.debits().isEmpty());
        assertNull(refused.retry());
        assertEquals(0,bag.getTimesChanged());
        assertEquals(52,bag.getItem(0).getCount());
        assertEquals(2,bag.getItem(8).getCount());
    }

    @Test void onlyReplacementGetsAnIdAndPayment() throws InterruptedException {
        var retry=reject(order());
        assertNotNull(retry);
        assertEquals(1,searches.get());
        var bed=new ProspectorTests.Bed();
        var sale=finish(retry,bed);
        assertNull(sale.retry());
        assertEquals(new SurveyTable.Lead(Ore.DIAMOND,-111,-104),SurveyTable.lead(sale.chart()));
        assertEquals(2,searches.get());
        assertEquals(1,ids.get());
        assertEquals(26,bag.getItem(0).getCount());
        assertEquals(1,bag.getItem(8).getCount());
    }

    @Test void entirelyWorkedGroundStopsAfterThreeAlternatives() throws InterruptedException {
        var job=order();
        for(int i=0;i<4;i++) {
            assertNotNull(job);
            job=reject(job);
        }
        assertNull(job);
        assertEquals(4,searches.get());
    }

    @Test void closingAfterTheReplacementFinishesStillDiscardsIt() throws InterruptedException {
        var retry=reject(order());
        assertNotNull(retry);
        await(retry);
        assertNotNull(retry.result());
        retry.cancel();
        var result=finish(retry,(x,z)->fail("closed menu read terrain"));
        assertNull(result.retry());
        assertTrue(result.chart().isEmpty());
        assertEquals(0,ids.get());
        assertEquals(0,bag.getTimesChanged());
    }

    @Test void leavingDuringSearchCannotChargeOrCancelAnotherPlayersQueuedReplacement() throws InterruptedException {
        // The other player has already ruled out one mined column.
        var retry=reject(order());
        assertNotNull(retry);
        var leaving=new Inventory(null,new EntityEquipment());
        leaving.setItem(0,new ItemStack(Items.EMERALD,26));
        leaving.setItem(8,new ItemStack(Items.COMPASS));
        var started=new CountDownLatch(1);
        var release=new CountDownLatch(1);
        var interruptedOrder=new ProspectorOrders.Pending(16,stop->{
            started.countDown();
            try {
                if(!release.await(10,TimeUnit.SECONDS))throw new AssertionError("release timed out");
            } catch(InterruptedException e) {throw new AssertionError(e);}
            // A final geometry step can still return a valid draft after cancel(false).
            var target=new MineralSurvey.Find(Ore.DIAMOND,new BlockPos(320,112,64),10);
            return new ProspectorOrders.Draft(target,new byte[128*128]);
        });
        try {
            assertFalse(interruptedOrder.ready());
            assertTrue(started.await(5,TimeUnit.SECONDS));
            assertFalse(retry.ready());
            interruptedOrder.cancel();
            release.countDown();

            var paid=finish(retry,new ProspectorTests.Bed());
            assertEquals(new SurveyTable.Lead(Ore.DIAMOND,-111,-104),SurveyTable.lead(paid.chart()));
            assertEquals(26,bag.countItem(Items.EMERALD));
            assertEquals(1,bag.countItem(Items.COMPASS));
            assertEquals(2,searches.get());

            // Poll the old ticket after the other checkout, even with a valid connection and funds.
            assertTrue(interruptedOrder.ready());
            var stale=ProspectorOrders.finish(leaving,interruptedOrder,(x,z)->fail("stale terrain lookup"),
                    ()->true,map->new MapId(ids.incrementAndGet()));
            assertTrue(stale.chart().isEmpty());
            assertNull(stale.retry());
            assertNull(stale.resume());
            assertEquals(26,leaving.countItem(Items.EMERALD));
            assertEquals(1,leaving.countItem(Items.COMPASS));
            assertEquals(1,ids.get());
        } finally {
            release.countDown();
            interruptedOrder.cancel();
            retry.cancel();
        }
    }

    @Test void paymentIsRecheckedBeforeAnyReplacementLookup() throws InterruptedException {
        var retry=reject(order());
        assertNotNull(retry);
        bag.removeItem(8,2);
        var result=finish(retry,(x,z)->fail("unpaid lookup"));
        assertNull(result.retry());
        assertTrue(result.chart().isEmpty());
        assertEquals(0,ids.get());
        assertEquals(52,bag.getItem(0).getCount());
    }
}
