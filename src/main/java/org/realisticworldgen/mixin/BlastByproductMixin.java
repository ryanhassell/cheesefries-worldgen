package org.realisticworldgen.mixin;

import net.minecraft.core.NonNullList;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import org.realisticworldgen.fabric.NewOreItems;
import org.realisticworldgen.planet.BlastByproducts;
import org.realisticworldgen.planet.FluxMixinTargets;
import org.realisticworldgen.planet.FluxSlots;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** NO-20. Flux and by-products of the five-slot blast furnace. One HEAD injection on the private static {@code burn} (called
 *  once, from {@code serverTick}, only when {@code canBurn} already said yes), whose arguments are exactly the data the pure
 *  {@link BlastByproducts#roll} needs: the furnace's items, the input and the result. It acts only when the list is exactly
 *  {@link FluxSlots#SIZE} long (the blast furnace); a furnace, a smoker or another mod's furnace runs vanilla's body
 *  untouched. It never cancels and never touches {@code canBurn}, so a full by-product slot cannot jam the smelt.
 *  Listed in docs/COMPATIBILITY.md. */
@Mixin(AbstractFurnaceBlockEntity.class)
public abstract class BlastByproductMixin {
    private static final RandomSource REALISTIC_WORLDGEN$RANDOM=RandomSource.createThreadSafe();

    @Inject(method=FluxMixinTargets.BURN,at=@At("HEAD"))
    private static void realisticWorldgen$byproduct(NonNullList<ItemStack> items,ItemStack input,ItemStack result,CallbackInfo callback) {
        if(!FluxSlots.isFluxFurnace(items.size())||input.isEmpty()) return;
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
