package org.realisticworldgen.mixin;

import net.minecraft.core.Direction;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import org.realisticworldgen.fabric.NewOreItems;
import org.realisticworldgen.planet.FluxMixinTargets;
import org.realisticworldgen.planet.FluxSlots;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** NO-19. Hopper faces and slot rules for the five-slot blast furnace. Three HEAD injections that cancel only when the
 *  container is exactly {@link FluxSlots#SIZE} slots long and the pure rule has an answer; a furnace, a smoker or any other
 *  mod's furnace (3 slots) runs vanilla's body untouched. Listed in docs/COMPATIBILITY.md. */
@Mixin(AbstractFurnaceBlockEntity.class)
public abstract class AbstractFurnaceHopperMixin {
    private boolean realisticWorldgen$flux() {
        return FluxSlots.isFluxFurnace(((AbstractFurnaceBlockEntity)(Object)this).getContainerSize());
    }

    @Inject(method=FluxMixinTargets.SLOTS_FOR_FACE,at=@At("HEAD"),cancellable=true)
    private void realisticWorldgen$faces(Direction face,CallbackInfoReturnable<int[]> callback) {
        if(realisticWorldgen$flux()) callback.setReturnValue(FluxSlots.slotsForFace(face));
    }

    @Inject(method=FluxMixinTargets.CAN_PLACE,at=@At("HEAD"),cancellable=true)
    private void realisticWorldgen$place(int slot,ItemStack stack,CallbackInfoReturnable<Boolean> callback) {
        if(!realisticWorldgen$flux()) return;
        var answer=FluxSlots.placeOverride(slot,stack.is(NewOreItems.FLUORITE));
        if(answer!=null) callback.setReturnValue(answer);
    }

    @Inject(method=FluxMixinTargets.CAN_TAKE,at=@At("HEAD"),cancellable=true)
    private void realisticWorldgen$take(int slot,ItemStack stack,Direction face,CallbackInfoReturnable<Boolean> callback) {
        if(!realisticWorldgen$flux()) return;
        var answer=FluxSlots.takeOverride(slot,face);
        if(answer!=null) callback.setReturnValue(answer);
    }
}
