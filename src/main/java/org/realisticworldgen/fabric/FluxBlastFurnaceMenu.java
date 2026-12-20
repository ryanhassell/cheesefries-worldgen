package org.realisticworldgen.fabric;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.inventory.AbstractFurnaceMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.RecipeBookType;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipePropertySet;
import org.realisticworldgen.planet.FluxSlots;

/** NO-19. The blast furnace's own menu: vanilla's three slots and the inventory, then the flux slot (menu index 39) and the
 *  by-product slot (40), appended AFTER vanilla's so the 3, 30 and 39 constants of {@code quickMoveStack} still hold. Vanilla's
 *  {@code BlastFurnaceMenu} cannot be given a fifth slot: on the client it builds a three-slot container, and index 3 would
 *  crash, so the mod has its own {@link MenuType} (registered by {@link #register}, screen by the client's hub).
 *  What each slot takes is {@link FluxSlots}'s, the same rule the hopper mixin asks. */
public class FluxBlastFurnaceMenu extends AbstractFurnaceMenu {
    public static final Identifier ID=Identifier.fromNamespaceAndPath("realistic_worldgen","flux_blast_furnace");
    public static final MenuType<FluxBlastFurnaceMenu> TYPE=new MenuType<>(FluxBlastFurnaceMenu::new,FeatureFlags.VANILLA_SET);
    /** Hint sprites drawn in an empty slot, vanilla's way ({@code Slot.getNoItemIcon}). */
    public static final Identifier FLUX_HINT=Identifier.fromNamespaceAndPath("realistic_worldgen","container/slot/flux");
    public static final Identifier SLAG_HINT=Identifier.fromNamespaceAndPath("realistic_worldgen","container/slot/slag");
    /** The slot frames sit beside the input slot and under the result slot, at these item positions in the 176 x 166 screen. */
    public static final int FLUX_X=74,FLUX_Y=17,BYPRODUCT_X=116,BYPRODUCT_Y=59;

    public static void register() { Registry.register(BuiltInRegistries.MENU,ID,TYPE); }

    /** The client's constructor: five slots of its own. */
    public FluxBlastFurnaceMenu(int containerId,Inventory inventory) {
        this(containerId,inventory,new SimpleContainer(FluxSlots.SIZE),new SimpleContainerData(4));
    }

    public FluxBlastFurnaceMenu(int containerId,Inventory inventory,Container container,ContainerData data) {
        super(TYPE,RecipePropertySet.BLAST_FURNACE_INPUT,RecipeBookType.BLAST_FURNACE,containerId,inventory,container,data);
        checkContainerSize(container,FluxSlots.SIZE);
        this.addSlot(new Slot(container,FluxSlots.FLUX,FLUX_X,FLUX_Y,Slot.Section.SECOND_INPUT) {
            @Override public boolean mayPlace(ItemStack stack) { return Boolean.TRUE.equals(FluxSlots.placeOverride(FluxSlots.FLUX,isFlux(stack))); }
            @Override public Identifier getNoItemIcon() { return FLUX_HINT; }
        });
        this.addSlot(new Slot(container,FluxSlots.BYPRODUCT,BYPRODUCT_X,BYPRODUCT_Y,Slot.Section.RESULT) {
            @Override public boolean mayPlace(ItemStack stack) { return false; }
            @Override public Identifier getNoItemIcon() { return SLAG_HINT; }
        });
    }

    static boolean isFlux(ItemStack stack) { return stack.is(NewOreItems.FLUORITE); }

    /** Both ways: fluorite from the inventory goes to the flux slot, and the two new slots empty into the inventory.
     *  Everything else is vanilla's. A full flux slot hands fluorite back to vanilla's rule, which leaves it where it is. */
    @Override public ItemStack quickMoveStack(Player player,int index) {
        var stack=this.slots.get(index).getItem();
        int[] route=FluxSlots.route(index,isFlux(stack));
        if(route==null) return super.quickMoveStack(player,index);
        var slot=this.slots.get(index);
        if(!slot.hasItem()) return ItemStack.EMPTY;
        var item=slot.getItem();
        var before=item.copy();
        if(!this.moveItemStackTo(item,route[0],route[1],route[2]==1)) {
            return index>=FluxSlots.MENU_FLUX?ItemStack.EMPTY:super.quickMoveStack(player,index);
        }
        if(item.isEmpty()) slot.setByPlayer(ItemStack.EMPTY); else slot.setChanged();
        if(item.getCount()==before.getCount()) return ItemStack.EMPTY;
        slot.onTake(player,item);
        return before;
    }
}
