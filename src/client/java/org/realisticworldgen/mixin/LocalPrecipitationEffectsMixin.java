package org.realisticworldgen.mixin;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.biome.Biome;
import org.realisticworldgen.client.PrecipitationPass;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Lets vanilla's own rain splashes, rain sound and muffled roof rain run on the local sample.
 *
 *  Vanilla's {@code tickWeatherEffects} plays all of that from the global rain level and the biome's precipitation. Here
 *  the rain level is the eased local RAIN alone, never snow, and the precipitation at a column is rain wherever the
 *  local sample is raining, so a dry or snow-only sample is silent and a storm over a desert is not. */
@Mixin(ClientLevel.class)
public class LocalPrecipitationEffectsMixin {
    @Unique private final PrecipitationPass realistic_worldgen$splashesPass=new PrecipitationPass();

    @Redirect(method="tickWeatherEffects()V",
        at=@At(value="INVOKE",target="Lnet/minecraft/client/multiplayer/ClientLevel;getRainLevel(F)F"))
    private float realistic_worldgen$rainSound(ClientLevel level,float partialTick) {
        return realistic_worldgen$splashesPass.splashes(level,partialTick);
    }

    @Redirect(method="tickWeatherEffects()V",
        at=@At(value="INVOKE",target="Lnet/minecraft/client/multiplayer/ClientLevel;getPrecipitationAt(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/biome/Biome$Precipitation;"))
    private Biome.Precipitation realistic_worldgen$splashes(ClientLevel level,BlockPos pos) {
        return realistic_worldgen$splashesPass.at(level,pos);
    }
}
