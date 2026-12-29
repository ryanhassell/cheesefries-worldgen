package org.realisticworldgen.fabric;

import java.util.List;
import java.util.function.Function;
import java.util.function.IntUnaryOperator;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.equipment.trim.ArmorTrim;
import net.minecraft.world.item.equipment.trim.TrimMaterial;

/** NO-22. Derive the player's transient bonus from the finished armour alone. */
public final class TrimBonuses {
    private static final List<EquipmentSlot> ARMOUR = List.of(
            EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET);
    private static final ResourceKey<TrimMaterial> CHROMIUM = ResourceKey.create(Registries.TRIM_MATERIAL,
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "chromium"));
    private static final ResourceKey<TrimMaterial> SAPPHIRE = ResourceKey.create(Registries.TRIM_MATERIAL,
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "sapphire"));
    private static final ResourceKey<TrimMaterial> OPAL = ResourceKey.create(Registries.TRIM_MATERIAL,
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "opal"));
    private static final ResourceKey<TrimMaterial> JADE = ResourceKey.create(Registries.TRIM_MATERIAL,
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "jade"));
    private static final ResourceKey<TrimMaterial> RUBY = ResourceKey.create(Registries.TRIM_MATERIAL,
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "ruby"));
    private static final Identifier HEALTH = Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "ruby_trim");
    private static final Identifier WATER = Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "sapphire_trim");
    private static final Identifier LUCK = Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "opal_trim");

    private TrimBonuses() {}

    static void register() {
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> refresh(handler.player));
        ServerPlayerEvents.AFTER_RESPAWN.register((old, player, alive) ->
                refresh(player, alive ? old.getHealth() : player.getHealth()));
        ServerEntityEvents.EQUIPMENT_CHANGE.register((entity, slot, before, after) -> {
            if (entity instanceof ServerPlayer player && ARMOUR.contains(slot)) refresh(player);
        });
    }

    private static void refresh(ServerPlayer player) {
        refresh(player, player.getHealth());
    }

    /** Vanilla loads health before equipment. Only a live transfer or load can recover a clipped amount. */
    public static void refresh(ServerPlayer player, float savedHealth) {
        float before = player.getMaxHealth();
        update(player.getAttribute(Attributes.WATER_MOVEMENT_EFFICIENCY), player.getAttribute(Attributes.LUCK),
                player.getAttribute(Attributes.MAX_HEALTH), player::getItemBySlot);
        float current = player.getHealth();
        float next = boundedHealth(current, before, player.getMaxHealth(), savedHealth);
        if (next != current) player.setHealth(next);
    }

    static float boundedHealth(float current, float before, float after, float saved) {
        if (after < before) return Math.min(current, after);
        if (after > before && current == before && current > 0 && Float.isFinite(saved) && saved > current)
            return Math.min(saved, after);
        return current;
    }

    static void update(AttributeInstance water, AttributeInstance luck, AttributeInstance health,
                       Function<EquipmentSlot, ItemStack> equipment) {
        // A swap can change both totals. Read the same four slots once per notification.
        int sapphires = 0;
        int opals = 0;
        int rubies = 0;
        for (var slot : ARMOUR) {
            var trim = wornTrim(slot, equipment.apply(slot));
            if (trim == null) continue;
            if (trim.material().is(SAPPHIRE)) sapphires++;
            else if (trim.material().is(OPAL)) opals++;
            else if (trim.material().is(RUBY)) rubies++;
        }

        apply(water, WATER, sapphires / 20.0);
        apply(luck, LUCK, opals * 0.25);
        apply(health, HEALTH, rubies * 0.5);
    }

    private static ArmorTrim wornTrim(EquipmentSlot slot, ItemStack stack) {
        var trim = stack.get(DataComponents.TRIM);
        if (trim == null || stack.isBroken()) return null;
        var gear = stack.get(DataComponents.EQUIPPABLE);
        return gear != null && gear.slot() == slot ? trim : null;
    }

    /** CP-5. Save one twentieth per worn chromium piece, rolling only the fractional point. */
    public static int chromiumWear(int wear, EquipmentSlot charged, Function<EquipmentSlot, ItemStack> equipment,
                                   IntUnaryOperator roll) {
        if (wear <= 0 || !ARMOUR.contains(charged)) return wear;
        int pieces = 0;
        for (var slot : ARMOUR) {
            var trim = wornTrim(slot, equipment.apply(slot));
            if (trim != null && trim.material().is(CHROMIUM)) pieces++;
        }
        long twentieths = (long) wear * pieces;
        int saved = (int) (twentieths / 20);
        int remainder = (int) (twentieths % 20);
        if (remainder != 0 && roll.applyAsInt(20) < remainder) saved++;
        return wear - saved;
    }

    /** Shorten fresh Poison before vanilla merges it with the active dose. */
    public static MobEffectInstance jadePoison(MobEffectInstance dose, Function<EquipmentSlot, ItemStack> equipment) {
        if (!dose.is(MobEffects.POISON) || dose.getDuration() <= 1) return dose;
        int pieces = 0;
        for (var slot : ARMOUR) {
            var trim = wornTrim(slot, equipment.apply(slot));
            if (trim != null && trim.material().is(JADE)) pieces++;
        }
        // Round the saving down once so even very short doses never lose more than 40%.
        int saved = (int) ((long) dose.getDuration() * pieces / 10);
        if (saved == 0) return dose;
        return new MobEffectInstance(dose.getEffect(), dose.getDuration() - saved, dose.getAmplifier(),
                dose.isAmbient(), dose.isVisible(), dose.showIcon());
    }

    private static void apply(AttributeInstance attribute, Identifier id, double bonus) {
        if (attribute == null) return;
        var old = attribute.getModifier(id);
        if (bonus == 0) {
            if (old != null) attribute.removeModifier(id);
        } else if (old == null || old.amount() != bonus) {
            attribute.addOrUpdateTransientModifier(new AttributeModifier(id, bonus, AttributeModifier.Operation.ADD_VALUE));
        }
    }
}
