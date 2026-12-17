package org.realisticworldgen.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.fabric.WeatherLoggedCoverAccess;
import org.realisticworldgen.fabric.WeatherLoggedCoverData;
import org.realisticworldgen.fabric.WeatherLoggedCoverGeometry;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Gives a pass-through powder cover vanilla's soft landing instead of the untouched host's fall damage. */
@Mixin(Block.class)
abstract class BlockWeatherCoverContactMixin {
    @Inject(method="fallOn",at=@At("HEAD"),cancellable=true)
    private void rwg$weatherCoverPowderFall(Level level,BlockState state,BlockPos pos,Entity entity,
                                            double fallDistance,CallbackInfo ci) {
        var entry=WeatherLoggedCoverAccess.get(level,pos);
        if(entry==null||entry.kind()!=WeatherLoggedCoverData.Kind.POWDER
                ||!WeatherLoggedCoverGeometry.supportsFeet(level,pos,entry,entity.getBoundingBox()))return;
        Blocks.POWDER_SNOW.fallOn(level,Blocks.POWDER_SNOW.defaultBlockState(),pos,entity,fallDistance);
        ci.cancel();
    }
}
