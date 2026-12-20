package org.realisticworldgen.fabric;

import net.minecraft.commands.Commands;
import net.minecraft.commands.CommandPermissionLevels;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/** Production output for {@link WeatherTickGuard}: the server log, and one chat line to online operators on a pause. */
final class WeatherTickGuardReports implements WeatherTickGuard.Reporter {
    @Override
    public void failed(String service, Object levelKey, long skipped, Throwable error) {
        RealisticWorldgen.LOGGER.error("Weather service {} failed on a world tick and the tick continued; {} earlier failure(s) since the last log were not logged",
            service, skipped, error);
    }

    @Override
    public void paused(String service, Object levelKey, long resumeTick) {
        RealisticWorldgen.LOGGER.warn("Weather service {} is paused for 5 minutes after repeated failures (resumes at game tick {})", service, resumeTick);
        if (!(levelKey instanceof ServerLevel level)) return;
        try {
            var line = Component.literal("Realistic weather: " + service + " failed repeatedly and is paused for 5 minutes.");
            var operator = Commands.hasPermission(CommandPermissionLevels.LEVEL_GAMEMASTERS);
            for (ServerPlayer player : level.getServer().getPlayerList().getPlayers()) {
                if (operator.test(player.createCommandSourceStack())) player.sendSystemMessage(line);
            }
        } catch (RuntimeException error) {
            RealisticWorldgen.LOGGER.error("Could not tell operators that weather service {} is paused", service, error);
        }
    }
}
