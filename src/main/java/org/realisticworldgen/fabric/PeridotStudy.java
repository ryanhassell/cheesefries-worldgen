package org.realisticworldgen.fabric;

import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.fabric.LensCue.Tier;

/** Compare visible contacts on the face of a flow. A specimen wall works too.
 * No provenance, survey credit or inference about the rock behind the face. */
final class PeridotStudy {
    private PeridotStudy() {}

    // Both call sites have already sent concealed samples down the ordinary observation path.
    static boolean equipped(InteractionHand hand, boolean sneaking, ItemStack reference, BlockState face) {
        return hand == InteractionHand.MAIN_HAND && !sneaking && reference.is(NewOreItems.PERIDOT)
                && VolcanicOres.noduleHost(face);
    }

    static Tier inspect(ServerPlayer player, BlockHitResult hit) {
        var level = player.level();
        var source = level.getChunkSource();
        return contact(hit.getBlockPos(), hit.getDirection(), player.getEyePosition(), player.getLookAngle(),
                player.blockInteractionRange(), OphioliteContent.PERIDOTITE, PeridotContent.PERIDOT_ORE, p -> {
                    if (level.isOutsideBuildHeight(p) || !level.getWorldBorder().isWithinBounds(p)) return null;
                    var chunk = source.getChunkNow(p.getX() >> 4, p.getZ() >> 4);
                    return chunk == null ? null : chunk.getBlockState(p);
                });
    }

    static Tier contact(BlockPos pos, Direction face, Vec3 eye, Vec3 look, double reach,
                        Block stone, Block gem, Function<BlockPos, BlockState> loaded) {
        var result = Tier.NEUTRAL;
        for (var side : Direction.values()) {
            if (side.getAxis() == face.getAxis()) continue;
            var p = pos.relative(side);
            if (eye.distanceToSqr(Vec3.atCenterOf(p)) > reach * reach) continue;
            var state = loaded.apply(p);
            if (state == null || !(state.is(stone) || state.is(gem))) continue;
            var front = loaded.apply(p.relative(face));
            if (front == null || !front.isAir() || !RibBearing.visible(eye, look, p, state.getBlock(), loaded)) continue;
            if (state.is(gem)) return Tier.CLEAR;
            result = Tier.TRACE;
        }
        return result;
    }
}
