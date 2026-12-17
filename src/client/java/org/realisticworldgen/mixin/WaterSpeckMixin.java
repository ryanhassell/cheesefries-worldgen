package org.realisticworldgen.mixin;

import com.llamalad7.mixinextras.injector.WrapWithCondition;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.WaterFluid;
import org.realisticworldgen.client.AirSky;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** R370. The specks the game already floats in water answer what the water is carrying.
 *
 *  Still water in the game throws a speck of suspended matter now and then round a player, and those specks already
 *  take their light from their depth. They are the particles of the water, and R399's last rule says a second kind of
 *  particle is not to be laid beside a first that already reads -- so nothing is added. What changes is how many of the
 *  game's own are KEPT: all of them where the water is carrying silt, tannin, rock flour or plankton, and fewer where it
 *  is clear, which is what a player sees swimming out of a muddy river mouth into open sea. The share is
 *  {@code AirWater.specks}, and outside the water it is all of them, unchanged. */
@Mixin(WaterFluid.class)
public class WaterSpeckMixin {
    @WrapWithCondition(method="animateTick",at=@At(value="INVOKE",
            target="Lnet/minecraft/world/level/Level;addParticle(Lnet/minecraft/core/particles/ParticleOptions;DDDDDD)V"))
    private boolean realistic_worldgen$specks(Level level,ParticleOptions particle,double x,double y,double z,
                                              double dx,double dy,double dz) {
        return AirSky.keepSpeck();
    }
}
