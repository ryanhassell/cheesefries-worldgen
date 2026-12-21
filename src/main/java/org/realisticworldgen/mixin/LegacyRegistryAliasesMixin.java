package org.realisticworldgen.mixin;

import net.fabricmc.fabric.api.event.registry.FabricRegistry;
import net.minecraft.core.WritableRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.BuiltinRegistryBuilder;
import org.realisticworldgen.fabric.RealisticWorldgen;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(BuiltinRegistryBuilder.class)
abstract class LegacyRegistryAliasesMixin {
    @Shadow @Final private WritableRegistry<WritableRegistry<?>> registry;

    // Fabric rejects later registrations under an alias. Give all mod initializers first claim.
    @Inject(method = "freeze", at = @At("HEAD"))
    private void worldgen$legacyAliases(CallbackInfo ci) {
        if (registry == BuiltInRegistries.REGISTRY) {
            RealisticWorldgen.registerLegacyAliases((FabricRegistry) BuiltInRegistries.BLOCK,
                    (FabricRegistry) BuiltInRegistries.ITEM);
        }
    }
}
