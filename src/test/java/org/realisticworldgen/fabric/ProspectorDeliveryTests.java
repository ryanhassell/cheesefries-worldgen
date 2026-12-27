package org.realisticworldgen.fabric;

import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.saveddata.maps.MapId;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Deposits.Ore;

import static org.junit.jupiter.api.Assertions.*;

class ProspectorDeliveryTests {
    @BeforeAll static void setup() {ProspectorTests.setup();}

    private static Inventory purse(int price) {
        var inventory=new Inventory(null,new EntityEquipment());
        inventory.setItem(0,new ItemStack(Items.EMERALD,price));
        inventory.setItem(8,new ItemStack(Items.COMPASS));
        return inventory;
    }

    private static ProspectorOrders.Draft surveyed(int index,MineralSurvey.Find target) throws InterruptedException {
        assertNotNull(target);
        var job=new ProspectorOrders.Pending(index,cancelled->
                new ProspectorOrders.Draft(target,new byte[128*128]));
        try {
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
            while(!job.ready()) {
                assertTrue(System.nanoTime()<deadline,"Survey worker stalled");
                Thread.sleep(1);
            }
            return job.result();
        } finally {job.cancel();}
    }

    @Test void lastDiamondMinedBeforeDeliveryCannotConsumePaymentOrAnId() throws InterruptedException {
        var bed=new ProspectorTests.Bed();
        var draft=surveyed(16,bed.find());
        var hit=draft.target();
        assertTrue(hit.surface().getX()<0&&hit.surface().getZ()<0);
        var lead=new SurveyTable.Lead(Ore.DIAMOND,hit.surface().getX(),hit.surface().getZ());
        assertNotNull(SurveyTable.sample(lead,bed,()->List.of(ProspectorTests.PIPE)));
        var bag=purse(26);
        assertNull(ProspectorOrders.preflight(bag,16,()->true));
        bed.mined=true;
        assertNull(SurveyTable.sample(lead,bed,()->List.of(ProspectorTests.PIPE)));
        var ids=new AtomicInteger();
        var denied=ProspectorOrders.complete(bag,16,draft,bed,()->true,map->new MapId(ids.incrementAndGet()));
        assertAll(()->assertTrue(denied.chart().isEmpty()),()->assertEquals(0,ids.get()),
                ()->assertEquals(26,bag.getItem(0).getCount()),()->assertTrue(bag.getItem(8).is(Items.COMPASS)),
                ()->assertEquals(0,bag.getTimesChanged()));
        bed.mined=false;
        var paid=ProspectorOrders.complete(bag,16,draft,bed,()->true,map->new MapId(ids.incrementAndGet()));
        assertEquals(lead,SurveyTable.lead(paid.chart()));
        assertEquals(1,ids.get());
        assertTrue(bag.isEmpty());
    }

    @Test void silkTouchReplacementIsNotStockButNaturalCoalBelowStillCounts() throws InterruptedException {
        var seam=new MasterSurveyTests.WorkedSeam();
        var draft=surveyed(0,seam.find(MineralSurvey.District.WORKINGS));
        var pos=seam.last;
        var lead=new SurveyTable.Lead(Ore.COAL,pos.getX(),pos.getZ());
        assertEquals(pos,draft.target().surface().below(draft.target().depth()));
        var bag=purse(10);
        seam.replaced=true;
        assertNull(SurveyTable.sample(lead,seam,()->List.of(seam.coal)));
        var ids=new AtomicInteger();
        var denied=ProspectorOrders.complete(bag,0,draft,seam,()->true,map->new MapId(ids.incrementAndGet()));
        assertAll(()->assertTrue(denied.chart().isEmpty()),()->assertEquals(0,ids.get()),
                ()->assertEquals(10,bag.getItem(0).getCount()),()->assertEquals(1,bag.getItem(8).getCount()));
        seam.remaining=pos.below();
        assertNotNull(SurveyTable.sample(lead,seam,()->List.of(seam.coal)));
        var paid=ProspectorOrders.complete(bag,0,draft,seam,()->true,map->new MapId(ids.incrementAndGet()));
        assertEquals(lead,SurveyTable.lead(paid.chart()));
        assertTrue(bag.isEmpty());
        assertEquals(1,ids.get());
    }
}
