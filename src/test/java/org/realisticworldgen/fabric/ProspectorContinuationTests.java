package org.realisticworldgen.fabric;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerListener;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.saveddata.maps.MapId;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Deposits.Ore;

import static org.junit.jupiter.api.Assertions.*;

class ProspectorContinuationTests {
    private static final int DIAMOND=16;
    private static final String KEY="menu.realistic_worldgen.prospector.";

    @BeforeAll static void setup() {
        ProspectorMenuTests.setup();
        for(var item:List.of(Items.IRON_NUGGET,Items.GOLD_NUGGET,Items.FLINT)) {
            var holder=item.builtInRegistryHolder();
            if(!holder.areComponentsBound())holder.bindComponents(DataComponents.COMMON_ITEM_COMPONENTS);
        }
    }

    private static Inventory purse() {
        var bag=new Inventory(null,new EntityEquipment());
        bag.setItem(0,new ItemStack(Items.EMERALD,26));
        bag.setItem(8,new ItemStack(Items.COMPASS));
        return bag;
    }

    @Test void changingSamplesAndBrowsingWhileBusyKeepsTheOriginalOrderVisible() {
        var desk=new ProspectorMenu(7,purse());
        var other=new ProspectorMenu(7,purse());
        var updates=new ArrayList<Integer>();
        desk.addSlotListener(new ContainerListener() {
            public void slotChanged(AbstractContainerMenu menu,int slot,ItemStack stack) {}
            public void dataChanged(AbstractContainerMenu menu,int slot,int value) {
                assertEquals(0,slot);
                updates.add(value);
            }
        });
        desk.setData(0,DIAMOND+1);
        var expected=ProspectorOrders.searching(DIAMOND);
        for(var item:List.of(Items.IRON_NUGGET,Items.GOLD_NUGGET)) {
            var sample=new ItemStack(item);
            assertTrue(SampleKnowledge.unknown(null,sample));
            desk.getSlot(0).set(sample);
            desk.getSlot(1).set(new ItemStack(Items.FLINT));
            for(int i=0;i<desk.count();i++) {
                assertFalse(desk.canBuy(i));
                assertFalse(desk.canStudy());
                assertEquals(expected,desk.hint(i));
                assertEquals(Component.translatable(KEY+"act.assay"),desk.action());
                desk.broadcastChanges();
            }
            assertTrue(ItemStack.matches(sample,desk.getSlot(0).getItem()));
        }
        assertTrue(other.canBuy(DIAMOND));
        assertFalse(other.ordering());
        desk.setData(0,0);
        desk.broadcastChanges();
        assertEquals(List.of(DIAMOND+1,0),updates);
        assertEquals(Component.empty(),desk.hint(DIAMOND));
        assertTrue(desk.canStudy());
        assertTrue(desk.canBuy(DIAMOND));
    }

    private final Inventory bag=purse();
    private final AtomicInteger ids=new AtomicInteger();

    private ProspectorOrders.Result batch(List<BlockPos> previous,boolean mined) throws InterruptedException {
        var bed=new ProspectorTests.Bed();
        var witness=bed.find();
        bed.mined=mined;
        var job=new ProspectorOrders.Pending(DIAMOND,(stop,skipped)->{
            var column=new BlockPos(-112+skipped.size(),112,-104);
            var target=mined?new MineralSurvey.Find(Ore.DIAMOND,column,10):witness;
            return new ProspectorOrders.Draft(target,new byte[128*128]);
        },previous);
        for(int i=0;i<4;i++) {
            long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
            while(!job.ready()) {
                assertTrue(System.nanoTime()<end,"survey worker stalled");
                Thread.sleep(1);
            }
            if(job.failed())throw new AssertionError(job.problem());
            var reply=ProspectorOrders.finish(bag,job,bed,()->true,map->new MapId(ids.incrementAndGet()));
            if(!mined) {
                assertNotNull(SurveyTable.lead(reply.chart()));
                assertNull(reply.retry());
                assertNull(reply.resume());
                return reply;
            }
            assertTrue(reply.chart().isEmpty());
            assertEquals(0,ids.get());
            assertEquals(0,bag.getTimesChanged());
            assertTrue(ProspectorOrders.afford(bag,DIAMOND));
            if(i==3) {
                assertNull(reply.retry());
                return reply;
            }
            assertNull(reply.resume());
            assertNotNull(reply.retry());
            job=reply.retry();
        }
        throw new AssertionError();
    }

    @Test void anotherExplicitOrderMayContinueOnlyTheSameMineral() throws InterruptedException {
        var end=batch(List.of(),true);
        assertEquals(Component.translatable(KEY+"order.continue",ProspectorOrders.name(DIAMOND)),end.line());
        assertNotNull(end.resume());
        assertTrue(end.resume().forMineral(0).isEmpty());
        var skipped=end.resume().forMineral(DIAMOND);
        assertEquals(4,skipped.size());
        assertThrows(UnsupportedOperationException.class,skipped::clear);
        batch(skipped,false);
        assertEquals(1,ids.get());
        assertTrue(bag.isEmpty());
    }

    @Test void noEndlessRetryPromptOrUnboundedMemoryOnFullyWorkedGround() throws InterruptedException {
        List<BlockPos> skipped=List.of();
        for(int click=1;click<=3;click++) {
            var end=batch(skipped,true);
            skipped=end.resume().forMineral(DIAMOND);
            assertEquals(click*4,skipped.stream().distinct().count());
        }
        var last=batch(skipped,true);
        assertNull(last.resume());
        assertEquals(Component.translatable(KEY+"order.worked",ProspectorOrders.name(DIAMOND)),last.line());
    }
}
