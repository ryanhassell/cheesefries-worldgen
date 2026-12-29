package org.realisticworldgen.mixin;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.BrewingStandMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BrewingStandBlockEntity;
import org.realisticworldgen.fabric.NewOreItems;
import org.realisticworldgen.fabric.OpalExperiment;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/** The stand's own menu only. Observe one real transfer after vanilla has handled the click. */
@Mixin(BrewingStandMenu.class)
abstract class OpalMenuMixin extends AbstractContainerMenu {
    protected OpalMenuMixin(MenuType<?> type, int id) { super(type, id); }

    @Unique
    private ItemStack realisticWorldgen$source(int index, int button, ContainerInput action, Player player) {
        if (index == 3 && action == ContainerInput.PICKUP) return getCarried();
        if (index == 3 && action == ContainerInput.SWAP
                && (Inventory.isHotbarSlot(button) || button == Inventory.SLOT_OFFHAND))
            return player.getInventory().getItem(button);
        if (action == ContainerInput.QUICK_MOVE && index >= 5 && index < slots.size()
                && getSlot(index).container == player.getInventory()) return getSlot(index).getItem();
        return ItemStack.EMPTY;
    }

    @Override public void clicked(int index, int button, ContainerInput action, Player player) {
        if (player instanceof ServerPlayer server && !(player instanceof FakePlayer)
                && player.containerMenu == this && getSlot(3).container instanceof BrewingStandBlockEntity stand
                && stand.getItem(3).isEmpty() && stand.getLevel() == player.level() && stillValid(player)) {
            var source = realisticWorldgen$source(index, button, action, player);
            if (source.is(NewOreItems.OPAL) || source.is(NewOreItems.FLUORITE) || source.is(NewOreItems.RUBY)
                    || source.is(NewOreItems.JADE)) {
                int before = source.getCount();
                super.clicked(index, button, action, player);
                if (player.containerMenu == this && stand instanceof OpalExperiment.Stand proof
                        && realisticWorldgen$source(index, button, action, player).getCount() == before - 1)
                    proof.realisticWorldgen$offer(server);
                return;
            }
        }
        super.clicked(index, button, action, player);
    }
}
