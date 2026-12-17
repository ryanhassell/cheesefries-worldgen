package org.realisticworldgen.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.AbstractCookingRecipe;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BlastFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.fabric.FluxBlastFurnaceMenu;
import org.realisticworldgen.planet.FluxMixinTargets;
import org.realisticworldgen.planet.FluxSlots;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** NO-19. The blast furnace holds five slots (vanilla's three, then the flux and the by-product) and opens the mod's own
 *  menu. It extends {@link AbstractFurnaceBlockEntity} (the target's own superclass) only to reach the protected
 *  {@code items} and {@code dataAccess}; the constructor below is never run. The furnace and the smoker are untouched.
 *  The five-slot list survives a reload because vanilla's {@code loadAdditional} sizes the list from
 *  {@code getContainerSize()}, which reads {@code items.size()}. Listed in docs/COMPATIBILITY.md. */
@Mixin(BlastFurnaceBlockEntity.class)
public abstract class BlastFurnaceBlockEntityMixin extends AbstractFurnaceBlockEntity {
    protected BlastFurnaceBlockEntityMixin(BlockEntityType<?> type,BlockPos pos,BlockState state,RecipeType<? extends AbstractCookingRecipe> recipe) {
        super(type,pos,state,recipe);
    }

    @Inject(method=FluxMixinTargets.CTOR,at=@At("RETURN"))
    private void realisticWorldgen$fiveSlots(BlockPos pos,BlockState state,CallbackInfo callback) {
        this.items=NonNullList.withSize(FluxSlots.SIZE,ItemStack.EMPTY);
    }

    @Inject(method=FluxMixinTargets.CREATE_MENU,at=@At("HEAD"),cancellable=true)
    private void realisticWorldgen$ownMenu(int containerId,Inventory inventory,CallbackInfoReturnable<AbstractContainerMenu> callback) {
        callback.setReturnValue(new FluxBlastFurnaceMenu(containerId,inventory,this,this.dataAccess));
    }
}
