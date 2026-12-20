package org.realisticworldgen.fabric.bird;

import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.Prediction;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static net.minecraft.world.InteractionHand.*;
import static org.junit.jupiter.api.Assertions.*;

class NestEggInteractionTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    // Stand in for the registered bird egg without modifying global registries.
    private static ItemStack egg(BirdEggs.Species species) {
        var stack=new ItemStack(Holder.direct(Items.EGG));
        stack.set(DataComponents.MAX_STACK_SIZE,16);
        stack.set(BirdEggs.SPECIES,species);
        return stack;
    }

    @Test void emptyMainHandYieldsToOffhandEggBeforeWithdrawal() {
        var offhand=egg(BirdEggs.Species.KINGFISHER);
        assertSame(InteractionResult.PASS,NestEggInteraction.fallback(MAIN_HAND,ItemStack.EMPTY,offhand,Items.EGG));
        assertEquals(1,offhand.getCount());
    }

    @Test void rejectedEggDoesNotTriggerTheEmptyHandAction() {
        var refused=egg(BirdEggs.Species.HERON);
        var other=egg(BirdEggs.Species.CAVE_SWIFTLET);
        assertSame(InteractionResult.FAIL,NestEggInteraction.fallback(MAIN_HAND,refused,other,Items.EGG));
        assertSame(InteractionResult.FAIL,NestEggInteraction.fallback(OFF_HAND,other,other,Items.EGG));
        assertEquals(1,refused.getCount());
        assertEquals(1,other.getCount());
    }

    @Test void ordinaryCollectionStillUsesTheDefaultBlockAction() {
        for(var offhand:new ItemStack[]{ItemStack.EMPTY,new ItemStack(Holder.direct(Items.STICK))})
            assertSame(InteractionResult.TRY_WITH_EMPTY_HAND,
                    NestEggInteraction.fallback(MAIN_HAND,ItemStack.EMPTY,offhand,Items.EGG));
    }

    @Test void wholeClutchMergesOnlyWithItsOwnSpecies() {
        var inventory=new Inventory(null,new EntityEquipment());
        var swiftlet=egg(BirdEggs.Species.CAVE_SWIFTLET);
        var kingfisher=egg(BirdEggs.Species.KINGFISHER);
        inventory.setItem(0,swiftlet);
        inventory.setItem(1,kingfisher);
        NestEggInteraction.give(inventory,egg(BirdEggs.Species.KINGFISHER),BirdBurrowBlock.CLUTCH);
        assertEquals(1,swiftlet.getCount());
        assertEquals(1+BirdBurrowBlock.CLUTCH,kingfisher.getCount());
        assertTrue(inventory.getItem(2).isEmpty());
    }

    @Test void fullInventoryUsesVanillaServerOverflow() {
        var inventory=new Inventory(null,new EntityEquipment()) {
            int received;
            @Override public void placeItemBackInInventory(ItemStack stack,boolean send,Prediction prediction) {
                assertTrue(send);
                assertEquals(Prediction.SERVER_ONLY,prediction);
                assertEquals(BirdEggs.Species.CAVE_SWIFTLET,BirdEggs.speciesOf(stack));
                received+=stack.getCount();
            }
        };
        for(int i=0;i<Inventory.INVENTORY_SIZE;i++) inventory.setItem(i,new ItemStack(Holder.direct(Items.STONE),64));
        NestEggInteraction.give(inventory,egg(BirdEggs.Species.CAVE_SWIFTLET),WallNestBlock.CLUTCH);
        assertEquals(WallNestBlock.CLUTCH,inventory.received);
    }
}
