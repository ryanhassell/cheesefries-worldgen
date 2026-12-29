package org.realisticworldgen.fabric;

import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.level.Level;
import org.realisticworldgen.planet.Radiation;

/** M2-13. Sample the user's last dose step on demand. Never write a dose or band to the item. */
final class FeverThermometerItem extends Item {
    private static final String MARK = "realistic_worldgen:thermometer_mark";

    FeverThermometerItem(Properties properties) {
        super(properties);
    }

    // Reserve zero for an unread instrument. Weakness and damage share the highest band.
    static int band(double dose) {
        return switch (Radiation.tier(dose)) {
            case 0 -> dose > 0 ? 2 : 1;
            case 1 -> 3;
            default -> 4;
        };
    }

    // One private reading per player. A fresh opaque mark follows slot moves and stack copies.
    // Reusing a borrowed instrument breaks the link to any previous reader's snapshot.
    static final class Reading {
        static final StreamCodec<FriendlyByteBuf, Reading> STREAM = StreamCodec.of(
                (buf, value) -> buf.writeLong(value.mark).writeByte(value.band),
                buf -> new Reading(buf.readLong(), buf.readUnsignedByte()));

        private final long mark;
        private final int band;
        private final CompoundTag match = new CompoundTag();

        Reading(long mark, int band) {
            this.mark = mark;
            this.band = band;
            match.putLong(MARK, mark);
        }

        void stamp(ItemStack stack) {
            CustomData.update(DataComponents.CUSTOM_DATA, stack, data -> data.putLong(MARK, mark));
        }

        int value(ItemStack stack) {
            var data = stack.get(DataComponents.CUSTOM_DATA);
            return band >= 1 && band <= 4 && data != null && data.matchedBy(match) ? band : 0;
        }
    }

    static int indicated(Player player, ItemStack stack) {
        if (player == null || stack.isEmpty() || !(stack.getItem() instanceof FeverThermometerItem)) return 0;
        var reading = ((AttachmentTarget) player).getAttached(RadiationDose.READING);
        return reading == null ? 0 : reading.value(stack);
    }

    @Override public InteractionResult use(Level level, Player player, InteractionHand hand) {
        var stack = player.getItemInHand(hand);
        if (!player.isAlive() || player.isSpectator() || player.getCooldowns().isOnCooldown(stack))
            return InteractionResult.PASS;
        if (player instanceof ServerPlayer reader) {
            var target = (AttachmentTarget) reader;
            double dose = target.getAttachedOrElse(RadiationDose.TYPE, 0.0);
            var reading = new Reading(ThreadLocalRandom.current().nextLong(), band(dose));
            reading.stamp(stack);
            target.setAttached(RadiationDose.READING, reading);
            reader.getCooldowns().addCooldown(stack, 20);
        }
        return InteractionResult.SUCCESS;
    }

    @Override public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display,
                                           Consumer<Component> lines, TooltipFlag flag) {
        super.appendHoverText(stack, context, display, lines, flag);
        lines.accept(Component.translatable("tooltip.realistic_worldgen.fever_thermometer"));
    }
}
