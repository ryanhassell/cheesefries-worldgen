package org.realisticworldgen.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.inventory.CartographyTableMenu;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.ResultContainer;
import net.minecraft.world.item.ItemStack;
import org.realisticworldgen.fabric.AtlasProspects;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(CartographyTableMenu.class)
abstract class AtlasCartographyMixin {
    @Shadow @Final private ContainerLevelAccess access;
    @Shadow @Final private ResultContainer resultContainer;

    // The first ingredient test routes paper to slot 1. Use the same shift-click route for an Atlas.
    @WrapOperation(method="quickMoveStack",at=@At(value="INVOKE",ordinal=0,
            target="Lnet/minecraft/world/item/ItemStack;is(Ljava/lang/Object;)Z"))
    private boolean cheesefries$routeAtlas(ItemStack stack,Object item,Operation<Boolean> test) {
        return test.call(stack,item)||AtlasProspects.isAtlas(stack);
    }

    @Inject(method="setupResultSlot",at=@At("HEAD"),cancellable=true)
    private void cheesefries$copyProspect(ItemStack map,ItemStack extra,ItemStack previous,CallbackInfo ci) {
        if(!AtlasProspects.isAtlas(extra))return;
        ci.cancel();
        // The client has NULL access. Let the server supply the result just as for a normal map.
        access.execute((level,pos)->{
            var result=AtlasProspects.transcribe(map,extra,level);
            if(!ItemStack.matches(previous,result)) {
                resultContainer.setItem(CartographyTableMenu.RESULT_SLOT,result);
                ((CartographyTableMenu)(Object)this).broadcastChanges();
            }
        });
    }
}
