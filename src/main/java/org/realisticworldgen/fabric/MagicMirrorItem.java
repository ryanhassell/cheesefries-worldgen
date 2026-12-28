package org.realisticworldgen.fabric;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.stats.Stats;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUseAnimation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.portal.TeleportTransition;

/** A reusable return trip to the holder's current respawn point. */
final class MagicMirrorItem extends Item {
    private static final int CHANNEL_TICKS = 20;
    private static final int COOLDOWN_TICKS = 30 * 20;

    MagicMirrorItem(Properties settings) { super(settings); }

    @Override public InteractionResult use(Level level, Player player, InteractionHand hand) {
        if (player.getCooldowns().isOnCooldown(player.getItemInHand(hand))) return InteractionResult.FAIL;
        player.startUsingItem(hand);
        return InteractionResult.CONSUME;
    }

    @Override public ItemUseAnimation getUseAnimation(ItemStack stack) { return ItemUseAnimation.BLOCK; }
    @Override public int getUseDuration(ItemStack stack, LivingEntity entity) { return CHANNEL_TICKS; }

    @Override public void onUseTick(Level level, LivingEntity entity, ItemStack stack, int remaining) {
        if (level.isClientSide() && remaining % 2 == 0) {
            level.addParticle(ParticleTypes.REVERSE_PORTAL, entity.getRandomX(.8), entity.getRandomY(),
                    entity.getRandomZ(.8), 0, .03, 0);
        }
    }

    @Override public ItemStack finishUsingItem(ItemStack stack, Level level, LivingEntity entity) {
        if (!(entity instanceof ServerPlayer player) || !player.isAlive()
                || player.getCooldowns().isOnCooldown(stack)) return stack;

        // Resolve on completion so a broken bed falls back to world spawn. Passing false
        // checks that an anchor is charged without spending a charge on the return trip.
        var home = player.findRespawnPositionAndUseSpawnBlock(false, TeleportTransition.PLACE_PORTAL_TICKET);
        if (player.teleport(home) == null) return stack;

        player.resetFallDistance();
        player.getCooldowns().addCooldown(stack, COOLDOWN_TICKS);
        player.awardStat(Stats.ITEM_USED.get(this));
        var destination = player.level();
        destination.sendParticles(ParticleTypes.PORTAL, player.getX(), player.getY()+.8, player.getZ(),
                18, .28, .45, .28, .12);
        destination.playSound(null, player.blockPosition(), SoundEvents.AMETHYST_BLOCK_CHIME,
                SoundSource.PLAYERS, .45f, 1.15f);
        return stack;
    }
}
