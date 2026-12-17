package org.realisticworldgen.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.color.block.BlockTintSources;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.season.LeafParticleColor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * The colour of every tinted falling or wind-blown leaf particle: vanilla's falling leaves, the wind gales, the river leaves.
 * {@code getClientLeafTintColor} is only ever asked for a particle, and vanilla answers the tint source's
 * {@code colorInWorld}, which for the mod's seasonal source is a tint meant for another texture and for a block without a tint
 * source is white (-1); the particle sprite is grey, so that drew grey leaves. This asks for the terrain-particle colour (the
 * colour the leaf shows) and falls back to the biome foliage colour (the map colour for an untinted leaf) when the answer has no colour ({@link LeafParticleColor}).
 * Sampled once, at spawn, by the caller.
 */
@Mixin(ClientLevel.class)
public abstract class ClientLevelLeafTintMixin {
    @Inject(method = "getClientLeafTintColor", at = @At("HEAD"), cancellable = true)
    private void realistic_worldgen$leafParticleColor(BlockPos pos, CallbackInfoReturnable<Integer> info) {
        ClientLevel self = (ClientLevel) (Object) this;
        BlockState state = self.getBlockState(pos);
        boolean leaf = state.is(BlockTags.LEAVES);
        if (!leaf) {
            // The river leaves ask at the water block (or air): not a leaf, so take the biome foliage at that spot.
            info.setReturnValue(LeafParticleColor.forBlock(false, -1, BlockTintSources.foliage().colorInWorld(state, self, pos)));
            return;
        }
        var source = Minecraft.getInstance().getBlockColors().getTintSource(state, 0);
        int particle = source == null ? -1 : source.colorAsTerrainParticle(state, self, pos);
        // A leaf with no tint source (azalea, flowering azalea) is drawn untinted; its map colour stands for its texture.
        int foliage = source == null ? state.getMapColor(self, pos).col : BlockTintSources.foliage().colorInWorld(state, self, pos);
        info.setReturnValue(LeafParticleColor.forBlock(true, particle, foliage));
    }
}
