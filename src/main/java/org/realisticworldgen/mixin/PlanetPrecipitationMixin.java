package org.realisticworldgen.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.fabric.PlanetChunkGenerator;
import org.realisticworldgen.fabric.PlanetBlockPrecipitation;
import org.realisticworldgen.fabric.SeasonalIceService;
import org.realisticworldgen.fabric.WeatherClockService;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** The planet's persisted SWE and owned surface-snow projection place snow from regional weather. Vanilla's
 *  dimension-wide rain flag and annual biome temperature must not add unowned snow on a different schedule. */
@Mixin(ServerLevel.class)
public abstract class PlanetPrecipitationMixin {
    @Redirect(method="tickPrecipitation",at=@At(value="INVOKE",
            target="Lnet/minecraft/world/level/biome/Biome;shouldFreeze(Lnet/minecraft/world/level/LevelReader;Lnet/minecraft/core/BlockPos;)Z"))
    private boolean realisticWorldgen$seasonalFreeze(Biome biome,LevelReader level,BlockPos pos) {
        if(((ServerLevel)(Object)this).getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator)
            return SeasonalIceService.shouldFreeze((ServerLevel)(Object)this,generator.model(),pos);
        return biome.shouldFreeze(level,pos);
    }

    @Redirect(method="tickPrecipitation",at=@At(value="INVOKE",
            target="Lnet/minecraft/server/level/ServerLevel;setBlockAndUpdate(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)Z",
            ordinal=0))
    private boolean realisticWorldgen$placeSeasonalIce(ServerLevel level,BlockPos pos,BlockState vanilla) {
        if(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator)
            return SeasonalIceService.freeze(level,pos,WeatherClockService.observe(level).canonicalProcessedTick());
        return level.setBlockAndUpdate(pos,vanilla);
    }

    @Redirect(method="tickPrecipitation",at=@At(value="INVOKE",
            target="Lnet/minecraft/server/level/ServerLevel;isRaining()Z"))
    private boolean realisticWorldgen$checkRegionalBlockPrecipitation(ServerLevel level) {
        return level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator||level.isRaining();
    }

    @Redirect(method="tickPrecipitation",at=@At(value="INVOKE",
            target="Lnet/minecraft/world/level/biome/Biome;shouldSnow(Lnet/minecraft/world/level/LevelReader;Lnet/minecraft/core/BlockPos;)Z"))
    private boolean realisticWorldgen$regionalSnowOwner(Biome biome,LevelReader level,BlockPos pos) {
        if(((ServerLevel)(Object)this).getChunkSource().getGenerator() instanceof PlanetChunkGenerator)return false;
        return biome.shouldSnow(level,pos);
    }

    @Redirect(method="tickPrecipitation",at=@At(value="INVOKE",
            target="Lnet/minecraft/world/level/biome/Biome;getPrecipitationAt(Lnet/minecraft/core/BlockPos;I)Lnet/minecraft/world/level/biome/Biome$Precipitation;"))
    private Biome.Precipitation realisticWorldgen$regionalBlockPrecipitation(Biome biome,BlockPos pos,int seaLevel) {
        var level=(ServerLevel)(Object)this;
        if(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator)
            return PlanetBlockPrecipitation.at(level,generator.model(),pos);
        return biome.getPrecipitationAt(pos,seaLevel);
    }
}
