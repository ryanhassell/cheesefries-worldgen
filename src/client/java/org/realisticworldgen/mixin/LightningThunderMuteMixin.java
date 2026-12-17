package org.realisticworldgen.mixin;

import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.level.Level;
import org.realisticworldgen.client.AtmosphereFacade;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** P2-9. Silences vanilla's own client thunder clap of a {@link LightningBolt}, and only that, in planet levels whose
 *  weather is the atmosphere.
 *
 *  In atmosphere mode the thunder of every flash, real bolt or not, is the mod's own (P2-10: delayed by the distance at the
 *  speed of sound, three cracks and a roll, gained by distance). Vanilla's clap is played the instant a bolt entity is
 *  seen, at full volume and with no delay, so leaving it would double the thunder and lose the delay. The impact sound
 *  (the second {@code playLocalSound} of {@code LightningBolt.tick}: the sharp hiss of a strike close by) is kept, and so
 *  is everything else the bolt does. On any other level the
 *  redirect calls straight through: vanilla is unchanged.
 *
 *  Target (26.3, confirmed with javap): {@code LightningBolt.tick()V} calls
 *  {@code Level.playLocalSound(DDDLnet/minecraft/sounds/SoundEvent;Lnet/minecraft/sounds/SoundSource;FFZ)V} twice on the
 *  client; the first with {@code SoundEvents.LIGHTNING_BOLT_THUNDER} (ordinal 0), the second with
 *  {@code SoundEvents.LIGHTNING_BOLT_IMPACT} (ordinal 1). Only ordinal 0 is redirected. */
@Mixin(LightningBolt.class)
public class LightningThunderMuteMixin {
    @Redirect(method = "tick()V",
            at = @At(value = "INVOKE", ordinal = 0,
                    target = "Lnet/minecraft/world/level/Level;playLocalSound(DDDLnet/minecraft/sounds/SoundEvent;Lnet/minecraft/sounds/SoundSource;FFZ)V"))
    private void realistic_worldgen$thunder(Level level, double x, double y, double z, SoundEvent sound, SoundSource source,
                                            float volume, float pitch, boolean distanceDelay) {
        if (level instanceof net.minecraft.client.multiplayer.ClientLevel client && AtmosphereFacade.active(client)) return;
        level.playLocalSound(x, y, z, sound, source, volume, pitch, distanceDelay);
    }
}
