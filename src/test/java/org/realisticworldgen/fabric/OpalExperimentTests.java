package org.realisticworldgen.fabric;

import java.lang.reflect.Modifier;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.BrewingStandMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.level.block.entity.BrewingStandBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class OpalExperimentTests {
    @BeforeAll static void setup() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        for (var item : List.of(Items.POTION, Items.SPLASH_POTION, Items.LINGERING_POTION, Items.AMETHYST_SHARD)) {
            var holder = item.builtInRegistryHolder();
            if (!holder.areComponentsBound()) holder.bindComponents(DataComponents.COMMON_ITEM_COMPONENTS);
        }
    }

    @Test void standAndMenuHooksAreStillNarrow() throws Exception {
        var stand = BrewingStandBlockEntity.class;
        assertTrue(Modifier.isStatic(stand.getDeclaredMethod("doBrew", ServerLevel.class, BlockPos.class, stand).getModifiers()));
        assertTrue(Modifier.isStatic(stand.getDeclaredMethod("serverTick", ServerLevel.class, BlockPos.class,
                BlockState.class, stand).getModifiers()));
        assertEquals(int.class, stand.getDeclaredField("brewTime").getType());
        var dirty = stand.getMethod("setChanged");
        assertNotEquals(stand, dirty.getDeclaringClass());
        assertFalse(Modifier.isFinal(dirty.getModifiers()));
        var click = BrewingStandMenu.class.getMethod("clicked", int.class, int.class, ContainerInput.class, Player.class);
        assertEquals(AbstractContainerMenu.class, click.getDeclaringClass());
        assertFalse(Modifier.isFinal(click.getModifiers()));
    }

    @Test void dirtyNotificationsNeedARealEditToInvalidateTheBatch() {
        var stand = new SimpleContainer(5);
        var bottle = PotionContents.createItemStack(Items.POTION, Potions.AWKWARD);
        var gem = new ItemStack(Items.AMETHYST_SHARD);
        stand.setItem(0, bottle);
        stand.setItem(3, gem);
        var fuel = new ItemStack(Items.AMETHYST_SHARD, 3);
        stand.setItem(4, fuel);
        var proof = OpalExperiment.witness(null, stand);
        assertNotNull(proof);
        assertTrue(proof.unchanged(stand));
        fuel.shrink(1);
        assertFalse(proof.unchanged(stand));
        proof.fuelTick(stand);
        assertTrue(proof.unchanged(stand));
        stand.setItem(0, bottle.copy());
        assertFalse(proof.unchanged(stand), "An identical replacement is a different bottle");
        stand.setItem(0, bottle);
        stand.setItem(3, gem.copy());
        assertFalse(proof.unchanged(stand), "An identical replacement is a different reagent");
        stand.setItem(3, gem);
        gem.grow(1);
        assertFalse(proof.unchanged(stand), "Merging another reagent changes the same stack");
        gem.shrink(1);
        assertTrue(proof.unchanged(stand));
        bottle.set(DataComponents.POTION_CONTENTS, new PotionContents(Potions.WATER));
        assertFalse(proof.unchanged(stand), "A component change matters even at the same count");
    }

    // Vanilla bootstrap has no mod items. This exercises the bottle and consumption proof
    // after the real opal check, covered with the registered item in SampleUseGameTests.
    @Test void spentObjectAndConvertedSlotAreBothRequired() {
        for (var kind : List.of(Items.POTION, Items.SPLASH_POTION, Items.LINGERING_POTION)) {
            var stand = new SimpleContainer(5);
            var gem = new ItemStack(Items.AMETHYST_SHARD);
            stand.setItem(3, gem);
            stand.setItem(0, PotionContents.createItemStack(kind, Potions.LUCK));
            stand.setItem(1, PotionContents.createItemStack(kind, Potions.WATER));
            assertNull(OpalExperiment.witness(null, stand));
            stand.setItem(2, PotionContents.createItemStack(kind, Potions.AWKWARD));
            var proof = OpalExperiment.witness(null, stand);
            assertNotNull(proof);
            var luck = PotionContents.createItemStack(kind, Potions.LUCK);
            stand.setItem(2, luck);
            assertFalse(proof.converted(stand));
            gem.shrink(1);
            assertTrue(proof.converted(stand));
            stand.setItem(2, PotionContents.createItemStack(kind, Potions.NIGHT_VISION));
            assertFalse(proof.converted(stand));
            stand.setItem(2, luck);
            stand.setItem(3, ItemStack.EMPTY);
            assertFalse(proof.converted(stand));
        }
    }
}
