package org.realisticworldgen.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import java.util.List;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.npc.villager.AbstractVillager;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.level.Level;
import org.realisticworldgen.fabric.MasterCharts;
import org.realisticworldgen.fabric.ProspectorRestock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Villager.class)
abstract class ProspectorRestockMixin extends AbstractVillager implements MasterCharts.Stock {
    protected ProspectorRestockMixin(EntityType<? extends AbstractVillager> type,Level level) {
        super(type,level);
    }

    // Calling getOffers() would roll fresh trades on a villager without a saved list.
    @Override public List<MerchantOffer> realisticWorldgen$listedOffers() {
        return offers==null?null:List.copyOf(offers);
    }

    @WrapMethod(method="catchUpDemand")
    private void realisticWorldgen$surveyAfterCatchUp(Operation<Void> original) {
        ProspectorRestock.catchUp((Villager)(Object)this,()->original.call());
    }

    @Inject(method="restock",at=@At("TAIL"))
    private void realisticWorldgen$checkSurvey(CallbackInfo ci) {
        ProspectorRestock.check((Villager)(Object)this);
    }
}
