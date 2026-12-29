package org.realisticworldgen.fabric;

import com.mojang.serialization.Lifecycle;
import java.util.EnumMap;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.SmithingTrimRecipe;
import net.minecraft.world.item.equipment.Equippable;
import net.minecraft.world.item.equipment.trim.TrimMaterial;
import net.minecraft.world.item.equipment.trim.TrimPattern;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TrimBonusesTests {
    private static MappedRegistry<TrimMaterial> materials;
    private final EnumMap<EquipmentSlot, ItemStack> gear = new EnumMap<>(EquipmentSlot.class);
    private final AttributeInstance health = new AttributeInstance(Attributes.MAX_HEALTH, a -> {});
    private final AttributeInstance luck = new AttributeInstance(Attributes.LUCK, a -> {});
    private final AttributeInstance water = new AttributeInstance(Attributes.WATER_MOVEMENT_EFFICIENCY, a -> {});

    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        materials = new MappedRegistry<>(Registries.TRIM_MATERIAL, Lifecycle.stable());
        for (String name : List.of("realistic_worldgen:chromium", "other:chromium",
                "realistic_worldgen:sapphire", "realistic_worldgen:jade", "other:sapphire",
                "realistic_worldgen:opal", "other:opal", "other:jade", "realistic_worldgen:ruby", "other:ruby")) {
            var id = Identifier.parse(name);
            Registry.register(materials, id, new TrimMaterial(id.withPrefix("trim/"), Component.literal(name)));
        }
        materials.freeze();
    }

    private static ItemStack trimmed(EquipmentSlot slot, String name) {
        var armour = new ItemStack(Holder.direct(Items.IRON_HELMET));
        armour.set(DataComponents.EQUIPPABLE, Equippable.builder(slot).build());
        var gem = new ItemStack(Holder.direct(Items.AMETHYST_SHARD));
        var key = ResourceKey.create(Registries.TRIM_MATERIAL, Identifier.parse(name));
        gem.set(DataComponents.PROVIDES_TRIM_MATERIAL, materials.getOrThrow(key));
        var pattern = new TrimPattern(Identifier.parse("coast"), Component.literal("Coast"), false);
        return SmithingTrimRecipe.applyTrim(armour, gem, Holder.direct(pattern));
    }

    private int charged(int wear, int draw) {
        return TrimBonuses.chromiumWear(wear, EquipmentSlot.CHEST, slot -> gear.getOrDefault(slot, ItemStack.EMPTY),
                bound -> {
                    assertEquals(20, bound);
                    assertTrue(draw >= 0 && draw < bound, "Unexpected random draw");
                    return draw;
                });
    }

    @Test void chromiumSavesOneTwentiethPerPieceAcrossSmallAndLargeHits() {
        var slots = List.of(EquipmentSlot.HEAD, EquipmentSlot.LEGS, EquipmentSlot.FEET, EquipmentSlot.CHEST);
        gear.put(EquipmentSlot.CHEST, new ItemStack(Holder.direct(Items.IRON_CHESTPLATE)));
        for (int pieces = 0; pieces <= 4; pieces++) {
            if (pieces > 0) {
                var slot = slots.get(pieces - 1);
                gear.put(slot, trimmed(slot, "realistic_worldgen:chromium"));
            }
            assertEquals(20 - pieces, charged(20, -1));
            for (int hit : new int[]{1, 2, 5, 19, 21, Integer.MAX_VALUE}) {
                long total = 0;
                for (int draw = 0; draw < 20; draw++) {
                    int cost = charged(hit, draw);
                    assertTrue(cost >= 0 && cost <= hit);
                    total += cost;
                }
                assertEquals((long) hit * (20 - pieces), total);
            }
        }
        assertEquals(0, charged(1, 3));
        assertEquals(1, charged(1, 4));
    }

    @Test void chromiumRequiresCurrentIntactMatchingArmorAndIgnoresOtherGear() {
        var boots = trimmed(EquipmentSlot.FEET, "realistic_worldgen:chromium");
        gear.put(EquipmentSlot.HEAD, boots.copy());
        gear.put(EquipmentSlot.OFFHAND, boots.copy());
        gear.put(EquipmentSlot.LEGS, trimmed(EquipmentSlot.LEGS, "other:chromium"));
        gear.put(EquipmentSlot.CHEST, trimmed(EquipmentSlot.CHEST, "realistic_worldgen:jade"));
        assertEquals(1, charged(1, -1));
        gear.put(EquipmentSlot.FEET, boots);
        assertEquals(0, charged(1, 0));
        assertEquals(1, charged(1, 1));
        assertEquals(0, charged(0, -1));
        assertEquals(-1, charged(-1, -1));
        assertEquals(20, TrimBonuses.chromiumWear(20, EquipmentSlot.MAINHAND,
                slot -> fail("Read armor for a hand charge"), bound -> fail("Rolled for tool wear")));
        boots.set(DataComponents.MAX_DAMAGE, 10);
        boots.set(DataComponents.DAMAGE, 10);
        assertEquals(1, charged(1, -1));
        gear.remove(EquipmentSlot.FEET);
        assertEquals(1, charged(1, -1));
    }

    private void check(double value, int modifiers) {
        check(value, modifiers, 0, 0);
    }

    private void check(double value, int modifiers, double luckValue, int luckModifiers) {
        for (int repeat = 0; repeat < 2; repeat++) {
            TrimBonuses.update(water, luck, health, slot -> gear.getOrDefault(slot, ItemStack.EMPTY));
            assertEquals(value, water.getValue(), 1e-9);
            assertEquals(modifiers, water.getModifiers().size());
            assertTrue(water.getPermanentModifiers().isEmpty());
            assertEquals(luckValue, luck.getValue(), 1e-9);
            assertEquals(luckModifiers, luck.getModifiers().size());
            assertTrue(luck.getPermanentModifiers().isEmpty());
        }
    }

    @Test void fourSlotsUseOneTransientBonusAndRecountAfterRemoval() {
        check(0, 0);
        for (var slot : List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)) {
            gear.put(slot, trimmed(slot, "realistic_worldgen:sapphire"));
            check(0.05 * gear.size(), 1);
        }
        gear.remove(EquipmentSlot.LEGS);
        gear.put(EquipmentSlot.FEET, trimmed(EquipmentSlot.FEET, "realistic_worldgen:jade"));
        check(0.10, 1);
        gear.clear();
        check(0, 0);
    }

    @Test void ignoreHandsMismatchedSlotsBrokenGearAndForeignSapphire() {
        var helmet = trimmed(EquipmentSlot.HEAD, "realistic_worldgen:sapphire");
        gear.put(EquipmentSlot.MAINHAND, helmet);
        gear.put(EquipmentSlot.OFFHAND, helmet.copy());
        gear.put(EquipmentSlot.FEET, helmet.copy());
        gear.put(EquipmentSlot.HEAD, trimmed(EquipmentSlot.HEAD, "other:sapphire"));
        check(0, 0);
        gear.put(EquipmentSlot.HEAD, helmet);
        check(0.05, 1);
        helmet.set(DataComponents.MAX_DAMAGE, 10);
        helmet.set(DataComponents.DAMAGE, 10);
        check(0, 0);
    }

    @Test void opalAndSapphireRecountTogetherWithoutStackingOrTouchingOtherLuck() {
        var other = new AttributeModifier(Identifier.parse("test:luck"), 1, AttributeModifier.Operation.ADD_VALUE);
        luck.addTransientModifier(other);
        for (var slot : List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)) {
            gear.put(slot, trimmed(slot, "realistic_worldgen:opal"));
            check(0, 0, 1 + 0.25 * gear.size(), 2);
        }
        gear.put(EquipmentSlot.HEAD, trimmed(EquipmentSlot.HEAD, "realistic_worldgen:sapphire"));
        gear.put(EquipmentSlot.CHEST, trimmed(EquipmentSlot.CHEST, "realistic_worldgen:sapphire"));
        check(0.10, 1, 1.50, 2);
        gear.put(EquipmentSlot.LEGS, trimmed(EquipmentSlot.LEGS, "realistic_worldgen:jade"));
        gear.remove(EquipmentSlot.FEET);
        check(0.10, 1, 1, 1);
        gear.clear();
        check(0, 0, 1, 1);
        assertEquals(other, luck.getModifier(other.id()));
    }

    @Test void opalNeedsAnIntactMatchingWornPiece() {
        var helmet = trimmed(EquipmentSlot.HEAD, "realistic_worldgen:opal");
        gear.put(EquipmentSlot.OFFHAND, helmet.copy());
        gear.put(EquipmentSlot.LEGS, helmet.copy());
        gear.put(EquipmentSlot.HEAD, trimmed(EquipmentSlot.HEAD, "other:opal"));
        check(0, 0);
        gear.put(EquipmentSlot.HEAD, helmet);
        check(0, 0, 0.25, 1);
        helmet.set(DataComponents.MAX_DAMAGE, 10);
        helmet.set(DataComponents.DAMAGE, 10);
        check(0, 0);
    }

    private MobEffectInstance receive(MobEffectInstance dose) {
        return TrimBonuses.jadePoison(dose, slot -> gear.getOrDefault(slot, ItemStack.EMPTY));
    }

    @Test void jadeShortensEachNewMercuryDoseOnceWithoutChangingItsStrength() {
        var mercury = MercuryFluid.poisonEffect();
        assertSame(mercury, receive(mercury));
        for (var slot : List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)) {
            gear.put(slot, trimmed(slot, "realistic_worldgen:jade"));
            var active = receive(mercury);
            assertTrue(active.is(MobEffects.POISON));
            assertEquals(600 - 60 * gear.size(), active.getDuration());
            assertEquals(1, active.getAmplifier());
            assertFalse(active.update(receive(mercury)));
            assertEquals(600 - 60 * gear.size(), active.getDuration());
            assertEquals(600, mercury.getDuration());
        }
        var shortDose = new MobEffectInstance(MobEffects.POISON, 60, 0, true, false, true);
        var result = receive(shortDose);
        assertEquals(36, result.getDuration());
        assertTrue(result.isAmbient());
        assertFalse(result.isVisible());
        assertTrue(result.showIcon());
        assertEquals(2, receive(new MobEffectInstance(MobEffects.POISON, 3)).getDuration());
        assertEquals(1288490189, receive(new MobEffectInstance(MobEffects.POISON, Integer.MAX_VALUE)).getDuration());
    }

    @Test void jadeUsesCurrentSlotsAndLeavesOtherEffectsAndLongerPoisonAlone() {
        for (var other : List.of(new MobEffectInstance(MobEffects.HUNGER, 60),
                new MobEffectInstance(MobEffects.WITHER, 60), new MobEffectInstance(MobEffects.POISON, 1),
                new MobEffectInstance(MobEffects.POISON, 0), new MobEffectInstance(MobEffects.POISON, -1))) {
            assertSame(other, TrimBonuses.jadePoison(other, slot -> fail("Unexpected equipment read")));
        }
        var dose = new MobEffectInstance(MobEffects.POISON, 60);
        var helmet = trimmed(EquipmentSlot.HEAD, "realistic_worldgen:jade");
        gear.put(EquipmentSlot.MAINHAND, helmet.copy());
        gear.put(EquipmentSlot.HEAD, trimmed(EquipmentSlot.HEAD, "other:jade"));
        gear.put(EquipmentSlot.LEGS, helmet.copy());
        gear.put(EquipmentSlot.FEET, trimmed(EquipmentSlot.FEET, "realistic_worldgen:sapphire"));
        gear.put(EquipmentSlot.CHEST, trimmed(EquipmentSlot.CHEST, "realistic_worldgen:opal"));
        assertSame(dose, receive(dose));
        gear.put(EquipmentSlot.HEAD, helmet);
        check(0.05, 1, 0.25, 1);
        assertEquals(54, receive(dose).getDuration());
        assertFalse(dose.update(receive(dose)));
        assertEquals(60, dose.getDuration());
        helmet.set(DataComponents.MAX_DAMAGE, 10);
        helmet.set(DataComponents.DAMAGE, 10);
        assertSame(dose, receive(dose));
    }

    @Test void rubyAddsAtMostOneHeartAndPreservesOtherCapacity() {
        health.setBaseValue(20);
        var boost = new AttributeModifier(Identifier.parse("test:boost"), 4, AttributeModifier.Operation.ADD_VALUE);
        health.addTransientModifier(boost);
        for (var slot : List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)) {
            gear.put(slot, trimmed(slot, "realistic_worldgen:ruby"));
            check(0, 0);
            assertEquals(24 + 0.5 * gear.size(), health.getValue());
            assertEquals(2, health.getModifiers().size());
            assertTrue(health.getPermanentModifiers().isEmpty());
        }
        gear.put(EquipmentSlot.HEAD, trimmed(EquipmentSlot.HEAD, "realistic_worldgen:sapphire"));
        gear.put(EquipmentSlot.CHEST, trimmed(EquipmentSlot.CHEST, "realistic_worldgen:opal"));
        check(0.05, 1, 0.25, 1);
        assertEquals(25, health.getValue());
        gear.clear();
        check(0, 0);
        assertEquals(24, health.getValue());
        assertEquals(1, health.getModifiers().size());
        assertEquals(boost, health.getModifier(boost.id()));
    }

    @Test void rubyRequiresIntactArmourInItsOwnSlotAndNamespace() {
        health.setBaseValue(20);
        var boots = trimmed(EquipmentSlot.FEET, "realistic_worldgen:ruby");
        gear.put(EquipmentSlot.OFFHAND, boots.copy());
        gear.put(EquipmentSlot.HEAD, boots.copy());
        gear.put(EquipmentSlot.FEET, trimmed(EquipmentSlot.FEET, "other:ruby"));
        check(0, 0);
        assertEquals(20, health.getValue());
        gear.put(EquipmentSlot.FEET, boots);
        check(0, 0);
        assertEquals(20.5, health.getValue());
        boots.set(DataComponents.MAX_DAMAGE, 10);
        boots.set(DataComponents.DAMAGE, 10);
        check(0, 0);
        assertEquals(20, health.getValue());
        assertTrue(health.getModifiers().isEmpty());
    }

    @Test void rubyNeverHealsOnEquipAndRestoresOnlySavedHealthLostToTheOldCap() {
        assertEquals(20, TrimBonuses.boundedHealth(20, 20, 22, 20));
        assertEquals(9, TrimBonuses.boundedHealth(9, 20, 22, 9));
        assertEquals(21.5f, TrimBonuses.boundedHealth(22, 22, 21.5f, 22));
        assertEquals(9, TrimBonuses.boundedHealth(9, 22, 20, 9));
        assertEquals(21.5f, TrimBonuses.boundedHealth(20, 20, 22, 21.5f));
        assertEquals(22, TrimBonuses.boundedHealth(20, 20, 22, 30));
        assertEquals(20, TrimBonuses.boundedHealth(20, 20, 22, Float.NaN));
        assertEquals(0, TrimBonuses.boundedHealth(0, 20, 22, 22));
        assertEquals(18, TrimBonuses.boundedHealth(18, 20, 22, 22));
        assertEquals(20, TrimBonuses.boundedHealth(20, 20, 20, 22));
    }


    @Test void vanillaCapAndOtherModifiersSurviveEquipmentChanges() {
        var other = new AttributeModifier(Identifier.parse("test:water"), 0.98, AttributeModifier.Operation.ADD_VALUE);
        water.addTransientModifier(other);
        gear.put(EquipmentSlot.FEET, trimmed(EquipmentSlot.FEET, "realistic_worldgen:sapphire"));
        check(1, 2);
        gear.clear();
        check(0.98, 1);
        assertEquals(other, water.getModifier(other.id()));
    }
}
