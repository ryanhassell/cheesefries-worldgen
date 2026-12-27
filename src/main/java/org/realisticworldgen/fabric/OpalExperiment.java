package org.realisticworldgen.fabric;

import java.lang.ref.WeakReference;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;

/** One transient witness for a specific manual batch. Never reconstructed from a bottle or a save. */
public final class OpalExperiment {
    public interface Stand {
        void realisticWorldgen$offer(ServerPlayer supplier);
        void realisticWorldgen$settle(boolean brewed);
    }

    private final WeakReference<ServerPlayer> supplier;
    private final ItemStack gem;
    private final int slot;
    private final ItemStack bottle;

    private OpalExperiment(ServerPlayer supplier, ItemStack gem, int slot, ItemStack bottle) {
        this.supplier = new WeakReference<>(supplier);
        this.gem = gem;
        this.slot = slot;
        this.bottle = bottle;
    }

    public static OpalExperiment start(ServerPlayer supplier, Container stand) {
        var gem = stand.getItem(3);
        if (gem.getCount() != 1 || !gem.is(NewOreItems.OPAL)) return null;
        return witness(supplier, stand);
    }

    static OpalExperiment witness(ServerPlayer supplier, Container stand) {
        for (int i = 0; i < 3; i++) {
            var stack = stand.getItem(i);
            if (stack.getCount() == 1 && (stack.is(Items.POTION) || stack.is(Items.SPLASH_POTION)
                    || stack.is(Items.LINGERING_POTION))
                    && stack.getOrDefault(DataComponents.POTION_CONTENTS, PotionContents.EMPTY).is(Potions.AWKWARD))
                return new OpalExperiment(supplier, stand.getItem(3), i, stack);
        }
        return null;
    }

    // Vanilla shrinks the actual reagent and puts that same (now empty) stack back in slot 3.
    boolean converted(Container stand) {
        var result = stand.getItem(slot);
        return stand.getItem(3) == gem && gem.isEmpty() && result != bottle && result.getCount() == 1
                && result.is(bottle.getItem())
                && result.getOrDefault(DataComponents.POTION_CONTENTS, PotionContents.EMPTY).is(Potions.LUCK);
    }

    public void finish(net.minecraft.world.level.block.entity.BrewingStandBlockEntity stand) {
        var player = supplier.get();
        if (player != null && player.level() == stand.getLevel() && player.isAlive() && !stand.isRemoved()
                && converted(stand)) SampleKnowledge.learn(player, "opal");
    }
}
