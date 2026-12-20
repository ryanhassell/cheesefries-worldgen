package org.realisticworldgen.fabric;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

public final class LeadLinedChestMenu extends ChestMenu {
    /** NO-12c. The chest's own menu type, as the blast furnace has ({@link FluxBlastFurnaceMenu#TYPE}): the server names it in the open-screen
     *  packet, so the client builds a LeadLinedChestMenu too (with its own 27 empty slots, filled by the server's sync) instead of a plain
     *  GENERIC_9x3 ChestMenu whose slots take anything. A refused item is then refused on both sides, with no flicker. The screen is vanilla's
     *  container screen, registered by the client's hub. */
    public static final MenuType<LeadLinedChestMenu> TYPE=new MenuType<>(LeadLinedChestMenu::new,FeatureFlags.VANILLA_SET);
    public static void register() {Registry.register(BuiltInRegistries.MENU,LeadContent.CHEST_ID,TYPE);}

    /** The client's constructor. */
    public LeadLinedChestMenu(int id,Inventory inventory) {this(id,inventory,new SimpleContainer(LeadLinedChestBlockEntity.SIZE));}

    public LeadLinedChestMenu(int id,Inventory inventory,Container container) {
        super(TYPE,id,inventory,container,3);
        for(int i=0;i<LeadLinedChestBlockEntity.SIZE;i++) {
            Slot old=slots.get(i);
            Slot slot=new Slot(container,i,old.x,old.y,old.getSection()) {
                @Override public boolean mayPlace(ItemStack stack) {return LeadLinedChestBlockEntity.accepts(stack);}
            };
            slot.index=i;
            slots.set(i,slot);
        }
    }
}
