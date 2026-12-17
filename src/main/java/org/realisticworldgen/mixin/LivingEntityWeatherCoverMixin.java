package org.realisticworldgen.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.realisticworldgen.fabric.WeatherLoggedCoverAccess;
import org.realisticworldgen.fabric.WeatherLoggedCoverData;
import org.realisticworldgen.fabric.WeatherLoggedCoverGeometry;
import org.realisticworldgen.fabric.WeatherSurfaceCoatingContact;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Uses ice friction while feet are supported by an attached ice sheet over a native partial block. */
@Mixin(LivingEntity.class)
abstract class LivingEntityWeatherCoverMixin {
    @Redirect(method="travelInAir",at=@At(value="INVOKE",target="Lnet/minecraft/world/level/block/Block;getFriction()F"))
    private float rwg$weatherCoverIceFriction(Block nativeBlock) {
        LivingEntity self=(LivingEntity)(Object)this;BlockPos pos=self.getBlockPosBelowThatAffectsMyMovement();
        var entry=WeatherLoggedCoverAccess.get(self.level(),pos);
        return (entry!=null&&entry.kind()==WeatherLoggedCoverData.Kind.ICE
                &&WeatherLoggedCoverGeometry.supportsFeet(self.level(),pos,entry,self.getBoundingBox()))
                ||WeatherSurfaceCoatingContact.icyFooting(self.level(),pos,self.getBoundingBox())
                ?Blocks.ICE.getFriction():nativeBlock.getFriction();
    }
}
