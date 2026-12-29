package org.realisticworldgen.fabric;

import java.util.List;
import java.util.Optional;
import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemUseAnimation;
import net.minecraft.world.item.component.Consumable;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.consume_effects.ApplyStatusEffectsConsumeEffect;
import net.minecraft.world.item.consume_effects.RemoveStatusEffectsConsumeEffect;

/** MU-19. Clear existing poison once. Let vanilla shorten subsequent ignitions. */
final class Calamine {
    private Calamine() {}

    static final Identifier ID = Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "calamine_salve");
    static final ResourceKey<Recipe<?>> RECIPE = ResourceKey.create(Registries.RECIPE, ID);

    /** Also called on join for discoveries made before this recipe existed. */
    static void unlock(ServerPlayer player) {
        if (SampleKnowledge.knows(player, "zinc")) player.awardRecipesByKey(List.of(RECIPE));
    }

    static MobEffect coating() {
        return new MobEffect(MobEffectCategory.BENEFICIAL, 0xe79784) {}
                .addAttributeModifier(Attributes.BURNING_TIME, ID, -0.5, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
    }

    static Consumable application(Holder<MobEffect> effect) {
        return new Consumable(1.6F, ItemUseAnimation.BRUSH, Optional.empty(), false, List.of(
                new RemoveStatusEffectsConsumeEffect(MobEffects.POISON),
                new ApplyStatusEffectsConsumeEffect(new MobEffectInstance(effect, 2400, 0, false, false, true))));
    }

    static void register() {
        var effect = Registry.registerForHolder(BuiltInRegistries.MOB_EFFECT, ID, coating());
        var salve = Registry.register(BuiltInRegistries.ITEM, ID, new Item(new Item.Properties()
                .setId(ResourceKey.create(Registries.ITEM, ID)).stacksTo(16)
                .component(DataComponents.CONSUMABLE, application(effect))));
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.TOOLS_AND_UTILITIES)
                .register(items -> items.accept(salve));
    }
}
