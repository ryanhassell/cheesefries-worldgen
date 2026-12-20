package org.realisticworldgen.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.NonNullList;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BlastFurnaceBlockEntity;
import org.realisticworldgen.fabric.NewOreItems;
import org.realisticworldgen.planet.BlastByproducts;
import org.realisticworldgen.planet.FluxMixinTargets;
import org.realisticworldgen.planet.FluxSlots;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** NO-20. The static burn method only has the slot list. Hook its call in serverTick instead,
 *  where the owning block entity is available and vanilla has already accepted the smelt. */
@Mixin(AbstractFurnaceBlockEntity.class)
public abstract class BlastByproductMixin {
    private static final RandomSource REALISTIC_WORLDGEN$RANDOM=RandomSource.createThreadSafe();

    @WrapOperation(method="serverTick",at=@At(value="INVOKE",
            target="Lnet/minecraft/world/level/block/entity/AbstractFurnaceBlockEntity;"+FluxMixinTargets.BURN))
    private static void realisticWorldgen$byproduct(NonNullList<ItemStack> items,ItemStack input,ItemStack result,
            Operation<Void> original,@Local(argsOnly=true) AbstractFurnaceBlockEntity furnace) {
        if(furnace instanceof BlastFurnaceBlockEntity&&FluxSlots.isFluxFurnace(items.size())&&!input.isEmpty())
            realisticWorldgen$roll(items,input,result);
        original.call(items,input,result);
    }

    private static void realisticWorldgen$roll(NonNullList<ItemStack> items,ItemStack input,ItemStack result) {
        var flux=items.get(FluxSlots.FLUX);
        var slot=items.get(FluxSlots.BYPRODUCT);
        var slotId=slot.isEmpty()?null:BuiltInRegistries.ITEM.getKey(slot.getItem()).toString();
        var outcome=BlastByproducts.roll(BuiltInRegistries.ITEM.getKey(input.getItem()).toString(),
                BuiltInRegistries.ITEM.getKey(result.getItem()).toString(),flux.is(NewOreItems.FLUORITE),
                slotId,slot.getCount(),slot.getMaxStackSize(),REALISTIC_WORLDGEN$RANDOM);
        if(outcome.byproduct()!=null) {
            if(slot.isEmpty()) items.set(FluxSlots.BYPRODUCT,new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.parse(outcome.byproduct()))));
            else slot.grow(1);
        }
        if(outcome.spendFlux()) flux.shrink(1);
    }
}
