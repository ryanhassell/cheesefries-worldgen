package org.realisticworldgen.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.NonNullList;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BlastFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.realisticworldgen.fabric.NewOreItems;
import org.realisticworldgen.fabric.SampleBatch;
import org.realisticworldgen.fabric.SampleCatalog;
import org.spongepowered.asm.mixin.Unique;
import org.realisticworldgen.fabric.Chromite;
import org.realisticworldgen.planet.FluxMixinTargets;
import org.realisticworldgen.planet.FluxSlots;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** NO-20. The static burn method only has the slot list. Hook its call in serverTick instead,
 *  where the owning block entity is available and vanilla has already accepted the smelt. */
@Mixin(AbstractFurnaceBlockEntity.class)
public abstract class BlastByproductMixin implements SampleBatch.Source {
    // The game can create a furnace through multiple constructor paths. Allocate only
    // on use, on the game thread, and never as a side effect of saving a new furnace.
    @Unique private SampleBatch realisticWorldgen$batch;

    @Override public SampleBatch realisticWorldgen$batch() {
        if (realisticWorldgen$batch == null) realisticWorldgen$batch = new SampleBatch();
        return realisticWorldgen$batch;
    }
    private static final RandomSource REALISTIC_WORLDGEN$RANDOM=RandomSource.createThreadSafe();

    @Inject(method="saveAdditional(Lnet/minecraft/world/level/storage/ValueOutput;)V",
            at=@At("RETURN"),require=1,allow=1)
    private void realisticWorldgen$saveBatch(ValueOutput data,CallbackInfo ci) {
        var furnace=(AbstractFurnaceBlockEntity)(Object)this;
        if(realisticWorldgen$batch != null && furnace.getLevel() instanceof ServerLevel
                &&(furnace instanceof FurnaceBlockEntity || furnace instanceof BlastFurnaceBlockEntity))
            realisticWorldgen$batch.save(data,furnace.getItem(2),furnace instanceof BlastFurnaceBlockEntity);
    }

    @Inject(method="loadAdditional(Lnet/minecraft/world/level/storage/ValueInput;)V",
            at=@At("RETURN"),require=1,allow=1)
    private void realisticWorldgen$loadBatch(ValueInput data,CallbackInfo ci) {
        var furnace=(AbstractFurnaceBlockEntity)(Object)this;
        // Chunk load builds the final slot list before attaching the level. Live NBT replacements start clean.
        if(furnace instanceof FurnaceBlockEntity || furnace instanceof BlastFurnaceBlockEntity)
            realisticWorldgen$batch().load(data,furnace.getLevel()==null?furnace.getItem(2):ItemStack.EMPTY,
                    furnace instanceof BlastFurnaceBlockEntity);
    }

    @WrapOperation(method="serverTick",at=@At(value="INVOKE",
            target="Lnet/minecraft/world/level/block/entity/AbstractFurnaceBlockEntity;"+FluxMixinTargets.BURN))
    private static void realisticWorldgen$byproduct(NonNullList<ItemStack> items,ItemStack input,ItemStack result,
            Operation<Void> original,@Local(argsOnly=true) AbstractFurnaceBlockEntity furnace) {
        if (!(furnace instanceof FurnaceBlockEntity || furnace instanceof BlastFurnaceBlockEntity)) {
            original.call(items,input,result);
            return;
        }
        boolean extended = furnace instanceof BlastFurnaceBlockEntity && FluxSlots.isFluxFurnace(items.size());
        ItemStack flux = extended ? items.get(FluxSlots.FLUX) : ItemStack.EMPTY;
        int before = items.get(2).getCount(), feed = input.getCount(), reagent = flux.getCount();
        String sample = SampleCatalog.key(input);
        String additive = SampleCatalog.key(flux);
        // Vanilla shrinks the live input to air on the last item. Keep its identity
        // for the roll, but do not pay or spend anything until the burn commits.
        ItemStack ore = extended && feed == 1 ? input.copy() : input;
        original.call(items,input,result);
        if (feed > 0 && input.getCount() == feed - 1) {
            ItemStack output = items.get(2);
            if (extended) {
                if (items.get(0).getCount() != feed - 1 || result.isEmpty()
                        || output.getCount() - before != result.getCount()
                        || !ItemStack.isSameItemSameComponents(output, result)) return;
                realisticWorldgen$roll(items,ore,result);
            }
            ((SampleBatch.Source)furnace).realisticWorldgen$batch().finished(output, before, sample,
                    flux.getCount() < reagent ? additive : null);
        }
    }

    private static void realisticWorldgen$roll(NonNullList<ItemStack> items,ItemStack input,ItemStack result) {
        var flux=items.get(FluxSlots.FLUX);
        var slot=items.get(FluxSlots.BYPRODUCT);
        var slotId=slot.isEmpty()?null:BuiltInRegistries.ITEM.getKey(slot.getItem()).toString();
        var outcome=Chromite.blast(input,result,flux.is(NewOreItems.FLUORITE),
                slotId,slot.getCount(),slot.getMaxStackSize(),REALISTIC_WORLDGEN$RANDOM);
        if(outcome.byproduct()!=null) {
            if(slot.isEmpty()) items.set(FluxSlots.BYPRODUCT,new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.parse(outcome.byproduct()))));
            else slot.grow(1);
        }
        if(outcome.spendFlux()) flux.shrink(1);
    }
}
