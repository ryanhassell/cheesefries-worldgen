package org.realisticworldgen.fabric;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import java.io.IOException;
import net.minecraft.commands.CommandPermissionLevels;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;

/** Under /planet. Operators can inspect. Only a direct console or the local host can change the next start. */
final class PocketCommands {
    private PocketCommands() {}

    static LiteralArgumentBuilder<CommandSourceStack> tree() {
        return Commands.literal("pockets").executes(c -> show(c.getSource()))
                .then(Commands.literal("status").executes(c -> show(c.getSource())))
                .then(choice(true)).then(choice(false));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> choice(boolean enable) {
        // Fabric serializes command requirements. Check the actual sender in change(), including on confirm.
        return Commands.literal(enable ? "enable" : "disable")
                .requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_GAMEMASTERS))
                .executes(c -> change(c.getSource(), enable, false))
                .then(Commands.literal("confirm").executes(c -> change(c.getSource(), enable, true)));
    }

    private static boolean owner(CommandSourceStack source) {
        if (source.isSilent()) return false;
        var server = source.getServer();
        // withSource returns the same stack only for the original command sender.
        // An entity selected with execute as is insufficient.
        if (server.isDedicatedServer())
            return source.getEntity() == null && source.withSource(server) == source
                    && Commands.hasPermission(CommandPermissionLevels.LEVEL_OWNERS).test(source);
        var player = source.getPlayer();
        var host = server.getSingleplayerProfile();
        return player != null && host != null && player.getUUID().equals(host.id())
                && source.withSource(player.commandSource()) == source;
    }

    static String status(PocketAccess access) {
        return switch (access.mode) {
            case PRESET_ON -> "Brushable pockets are on in the saved preset. No upgrade needed.";
            case PRESET_OFF -> "Brushable pockets are locked off by the saved preset.";
            case UNAVAILABLE -> "Pocket upgrade unavailable. Check the planet records and restart.";
            case LEGACY, ENABLED -> "Brushable pockets in new terrain are "
                    + (access.mode == PocketAccess.Mode.ENABLED ? "on" : "off") + " now, "
                    + (access.next() ? "on" : "off") + " after restart. Existing terrain stays unchanged.";
        };
    }

    private static PocketAccess access(CommandSourceStack source) {
        if (source.getLevel().getChunkSource().getGenerator() instanceof PlanetChunkGenerator planet)
            return planet.pocketAccess();
        source.sendFailure(Component.literal("This dimension does not use a planet generator."));
        return null;
    }

    private static int show(CommandSourceStack source) {
        var access = access(source);
        if (access == null) return 0;
        source.sendSuccess(() -> Component.literal(status(access)), false);
        return 1;
    }

    private static int change(CommandSourceStack source, boolean enable, boolean confirm) {
        if (!owner(source)) return 0;
        var access = access(source);
        if (access == null) return 0;
        if (!access.editable() || access.next() == enable) {
            source.sendFailure(Component.literal(status(access)));
            return 0;
        }
        if (!confirm) {
            String action = enable ? "enable" : "disable";
            source.sendSuccess(() -> Component.literal(status(access) + " Back up the world. To " + action
                    + " pockets for this dimension on next restart, use /planet pockets " + action + " confirm."), false);
            return 1;
        }
        try {
            if (!access.schedule(enable)) return 0;
        } catch (IOException e) {
            RealisticWorldgen.LOGGER.warn("Could not update the brushable pocket permission", e);
            source.sendFailure(Component.literal("No change confirmed. Check the server log and the planet records."));
            return 0;
        }
        source.sendSuccess(() -> Component.literal(status(access)), true);
        return 1;
    }
}
