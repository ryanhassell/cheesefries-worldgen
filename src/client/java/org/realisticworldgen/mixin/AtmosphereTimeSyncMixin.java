package org.realisticworldgen.mixin;

import net.minecraft.client.multiplayer.ClientLevel;
import org.realisticworldgen.client.AtmosphereView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Local tickTime advances the same clock without confirming that the server has advanced. */
@Mixin(ClientLevel.class)
public abstract class AtmosphereTimeSyncMixin {
    @Inject(method = "setTimeFromServer(J)V", at = @At("RETURN"))
    private void realistic_worldgen$confirmWeatherTime(long gameTime, CallbackInfo info) {
        AtmosphereView.serverTime((ClientLevel) (Object) this, gameTime);
    }
}
