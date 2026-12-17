package org.realisticworldgen.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.LakeFeature;
import org.realisticworldgen.fabric.PlanetChunkGenerator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Vanilla's lakes -- the lava lakes above all -- are refused wherever the rim of the air they open over their fluid is
 *  liquid, because that liquid would pour in. They are not refused under sand or gravel, which falls into that air the
 *  moment the lake marks it for an update, and then whatever the sand was holding pours in instead: on MEDIUM's first
 *  walrus haul-out at seed 847 a lava lake opened under the seabed, the sand of the sea floor fell into it at the first
 *  post-processing, and the sea over it -- one block deep there -- ran down into the cave (75 blocks running and 17 faces
 *  open after the square's forty ticks). In a planet a loose block over a lake's air is taken as the liquid it is about to
 *  let through, so the lake goes elsewhere. */
@Mixin(LakeFeature.class)
public abstract class PlanetLakeMixin {
    @Redirect(method="place",at=@At(value="INVOKE",target="Lnet/minecraft/world/level/block/state/BlockState;liquid()Z"))
    private boolean realisticWorldgen$looseIsLiquid(BlockState state,WorldGenLevel level,ChunkGenerator generator,RandomSource random,BlockPos origin) {
        return state.liquid()||generator instanceof PlanetChunkGenerator&&state.getBlock() instanceof FallingBlock;
    }
}
