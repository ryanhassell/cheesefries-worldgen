package org.realisticworldgen.fabric;

import java.lang.ref.WeakReference;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.Potion;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;

/** One transient witness for a specific manual batch. Never reconstructed from a bottle or a save. */
public final class OpalExperiment {
    static final ResourceKey<Potion> GLOWING = ResourceKey.create(Registries.POTION,
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "glowing"));

    static final ResourceKey<Potion> HEALTH_BOOST = ResourceKey.create(Registries.POTION,
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "health_boost"));

    static final ResourceKey<Potion> ANTIDOTE = ResourceKey.create(Registries.POTION,
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "antidote"));
    private static Holder<MobEffect> antidote;

    public static Holder<MobEffect> antidote() {
        return antidote;
    }

    static void registerJade() {
        antidote = Registry.registerForHolder(BuiltInRegistries.MOB_EFFECT, ANTIDOTE.identifier(),
                new MobEffect(MobEffectCategory.BENEFICIAL, 0x38ac88) {});
        Registry.register(BuiltInRegistries.POTION, ANTIDOTE,
                new Potion(RealisticWorldgen.ID + ".antidote", new MobEffectInstance(antidote, 4 * 60 * 20)));
    }

    static void registerRuby() {
        Registry.register(BuiltInRegistries.POTION, HEALTH_BOOST,
                new Potion(RealisticWorldgen.ID + ".health_boost", new MobEffectInstance(MobEffects.HEALTH_BOOST, 3 * 60 * 20)));
    }

    static void registerFluorite() {
        Registry.register(BuiltInRegistries.POTION, GLOWING,
                new Potion(RealisticWorldgen.ID + ".glowing", new MobEffectInstance(MobEffects.GLOWING, 200)));
    }

    public interface Stand {
        void realisticWorldgen$offer(ServerPlayer supplier);
        void realisticWorldgen$settle(boolean brewed);
    }

    private final WeakReference<ServerPlayer> supplier;
    private final ItemStack gem;
    private final int slot;
    private final ItemStack bottle;
    private final Holder<Potion> expected;
    private final String sample;

    private OpalExperiment(ServerPlayer supplier, ItemStack gem, int slot, ItemStack bottle,
                           Holder<Potion> expected, String sample) {
        this.supplier = new WeakReference<>(supplier);
        this.gem = gem;
        this.slot = slot;
        this.bottle = bottle;
        this.expected = expected;
        this.sample = sample;
    }

    public static OpalExperiment start(ServerPlayer supplier, Container stand) {
        var gem = stand.getItem(3);
        if (gem.getCount() != 1) return null;
        if (gem.is(NewOreItems.JADE))
            return witness(supplier, stand, BuiltInRegistries.POTION.getOrThrow(ANTIDOTE), "jade");
        if (gem.is(NewOreItems.RUBY))
            return witness(supplier, stand, BuiltInRegistries.POTION.getOrThrow(HEALTH_BOOST), "ruby");
        if (gem.is(NewOreItems.FLUORITE))
            return witness(supplier, stand, BuiltInRegistries.POTION.getOrThrow(GLOWING), "fluorite");
        return gem.is(NewOreItems.OPAL) ? witness(supplier, stand) : null;
    }

    static OpalExperiment witness(ServerPlayer supplier, Container stand) {
        return witness(supplier, stand, Potions.LUCK, "opal");
    }

    private static OpalExperiment witness(ServerPlayer supplier, Container stand, Holder<Potion> expected, String sample) {
        for (int i = 0; i < 3; i++) {
            var stack = stand.getItem(i);
            if (stack.getCount() == 1 && (stack.is(Items.POTION) || stack.is(Items.SPLASH_POTION)
                    || stack.is(Items.LINGERING_POTION))
                    && stack.getOrDefault(DataComponents.POTION_CONTENTS, PotionContents.EMPTY).is(Potions.AWKWARD))
                return new OpalExperiment(supplier, stand.getItem(3), i, stack, expected, sample);
        }
        return null;
    }

    // Vanilla shrinks the actual reagent and puts that same (now empty) stack back in slot 3.
    boolean converted(Container stand) {
        var result = stand.getItem(slot);
        return stand.getItem(3) == gem && gem.isEmpty() && result != bottle && result.getCount() == 1
                && result.is(bottle.getItem())
                && result.getOrDefault(DataComponents.POTION_CONTENTS, PotionContents.EMPTY).is(expected);
    }

    public void finish(net.minecraft.world.level.block.entity.BrewingStandBlockEntity stand) {
        var player = supplier.get();
        if (player != null && player.level() == stand.getLevel() && player.isAlive() && !stand.isRemoved()
                && converted(stand)) SampleKnowledge.learn(player, sample);
    }
}
