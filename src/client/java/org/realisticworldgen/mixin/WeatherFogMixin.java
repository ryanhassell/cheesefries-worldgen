package org.realisticworldgen.mixin;

import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.fog.FogData;
import net.minecraft.client.renderer.fog.FogRenderer;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import org.realisticworldgen.client.AirSky;
import org.realisticworldgen.client.CloudFog;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** R367, R377. The one place the mod says anything about the air itself.
 *
 *  The game works out the fog for a frame in exactly one method and hands back a {@link FogData}: a colour and four
 *  distances. Joining at the END of it, with everything the game decided already decided, is what makes this safe --
 *  the water fog, the lava fog, the powder snow, the blindness, the boss fog and the weather darkening have all had
 *  their say first, and {@link AirSky#apply} may only pull the result FURTHER IN, never push it out. Nothing is
 *  cancelled, nothing is replaced, and on a frame with no storm coming and no sea fog it returns after one comparison.
 *
 *  Two of R367's and R377's four asks are here rather than in a particle: a sky gone flat and green before a heavy
 *  storm, and the inside of a fog bank. Both are properties of the air over a kilometre, and R399's fourth fault was
 *  what happens when this lane tries to pay for that in particles. */
@Mixin(FogRenderer.class)
public class WeatherFogMixin {
    @Inject(method="setupFog",at=@At("RETURN"))
    private void realistic_worldgen$weather(Camera camera,int renderDistanceInChunks,DeltaTracker deltaTracker,
                                            float darkenWorldAmount,ClientLevel level,boolean shouldCreateBossFog,
                                            CallbackInfoReturnable<FogData> info) {
        var fog=info.getReturnValue();
        boolean blinded=camera.entity() instanceof LivingEntity living
                &&(living.hasEffect(MobEffects.BLINDNESS)||living.hasEffect(MobEffects.DARKNESS));
        if(fog!=null&&!blinded) AirSky.apply(fog,camera.getFogType());
        // The voxel clouds haze toward whatever fog this frame ends with, including the vanilla fog kept under blindness.
        CloudFog.capture(fog);
    }
}
