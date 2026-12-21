package org.realisticworldgen.fabric;

import net.minecraft.SharedConstants;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.trading.ItemCost;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.item.trading.MerchantOffers;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ProspectorCatchUpTests {
    @BeforeAll static void setup() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        for(var item:new net.minecraft.world.item.Item[]{Items.EMERALD,Items.COMPASS}) {
            var ref=item.builtInRegistryHolder();
            if(!ref.areComponentsBound()) ref.bindComponents(DataComponents.COMMON_ITEM_COMPONENTS);
        }
    }

    private static MerchantOffer supplies() {
        return new MerchantOffer(new ItemCost(Items.EMERALD,1),new ItemStack(Items.COMPASS),12,1,.05f);
    }

    @Test void idleDailyResetDoesNotSurvey() {
        var offers=new MerchantOffers();
        offers.add(supplies());
        int[] calls={0};
        assertFalse(ProspectorRestock.refilled(offers,()->{
            calls[0]++;
            offers.forEach(MerchantOffer::resetUses);
        }));
        assertEquals(1,calls[0]);
    }

    @Test void aSinglePurchaseCanRefreshEvenBeforeSellingOut() {
        var offers=new MerchantOffers();
        offers.add(supplies());offers.add(supplies());
        offers.getLast().increaseUses();
        assertFalse(offers.getLast().isOutOfStock());
        assertTrue(ProspectorRestock.refilled(offers,()->{
            offers.forEach(MerchantOffer::resetUses);
            offers.forEach(MerchantOffer::updateDemand);
        }));
        assertFalse(offers.getLast().needsRestock());
        assertFalse(ProspectorRestock.refilled(offers,()->offers.forEach(MerchantOffer::resetUses)));
    }

    @Test void afterTwoPriorRestocksVanillaLeavesUsesForTheRegularHook() {
        var offers=new MerchantOffers();
        offers.add(supplies());
        offers.getFirst().increaseUses();
        int[] calls={0};
        assertFalse(ProspectorRestock.refilled(offers,()->calls[0]++));
        assertEquals(1,calls[0]);
        assertEquals(1,offers.getFirst().getUses());
    }

    @Test void severalUsedListingsStillGrantOneRefreshAfterDemand() {
        var offers=new MerchantOffers();
        offers.add(supplies());offers.add(supplies());
        offers.forEach(MerchantOffer::increaseUses);
        int[] passes={0};
        boolean refill=ProspectorRestock.refilled(offers,()->{
            offers.forEach(MerchantOffer::resetUses);
            for(int i=0;i<2;i++) {
                offers.forEach(MerchantOffer::updateDemand);
                passes[0]++;
            }
        });
        assertTrue(refill);
        assertEquals(2,passes[0]);
        assertTrue(offers.stream().noneMatch(MerchantOffer::needsRestock));
    }
}
