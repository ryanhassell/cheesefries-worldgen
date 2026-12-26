package org.realisticworldgen.client.clouds;

import com.mojang.brigadier.CommandDispatcher;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.CloudStatus;
import net.minecraft.network.chat.Component;
import org.realisticworldgen.client.CloudSources;
import org.realisticworldgen.client.clouds.gpu.CloudProbeScene;
import org.realisticworldgen.client.clouds.source.DebugSkySource;

/**
 * The client-only debug command of the spike probe (CLOUD-RENDERER.md 2.7): {@code /planetclouds probe on|off}.
 *
 * <p>The design names it {@code /planet clouds probe}. It has its own root because a client command whose root is
 * {@code planet} would shadow the server's {@code /planet} command: Fabric runs a typed command on the client whenever
 * the client tree knows its first word, and reports "incorrect argument" for every server-only {@code /planet ...}
 * subcommand instead of sending it on (fabric-command-api-v2 3.1.2, {@code ClientCommandInternals.isIgnoredException}
 * ignores only unknown commands and parse errors).
 *
 * <p>"on" places the probe from where the player stands and looks: face the hill or water you want the cubes behind or
 * in front of first. The probe needs Clouds Fast or Fancy (vanilla calls no cloud hook when Clouds is OFF).
 *
 * <p>The CR12 stop-gap {@code /planetclouds stylea on|off} is gone: the style router (CR20) now draws the Cloud Style
 * option's backend on every planet level.
 */
public final class CloudProbeCommand {
    public static final String ROOT = "planetclouds";

    private CloudProbeCommand() {}

    public static void register() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, context) -> register(dispatcher));
    }

    static void register(CommandDispatcher<FabricClientCommandSource> dispatcher) {
        dispatcher.register(ClientCommands.literal(ROOT)
                .then(ClientCommands.literal("probe")
                        .then(ClientCommands.literal("on").executes(c -> on(c.getSource())))
                        .then(ClientCommands.literal("off").executes(c -> off(c.getSource()))))
                .then(ClientCommands.literal("debugsky")
                        .then(ClientCommands.literal("frozen").executes(c -> debugSky(c.getSource(), DebugSkySource.Mode.FROZEN)))
                        .then(ClientCommands.literal("rigid").executes(c -> debugSky(c.getSource(), DebugSkySource.Mode.RIGID)))
                        .then(ClientCommands.literal("evolving").executes(c -> debugSky(c.getSource(), DebugSkySource.Mode.EVOLVING)))
                        .then(ClientCommands.literal("off").executes(c -> debugSky(c.getSource(), null))))
                .then(ClientCommands.literal("stats")
                        .then(ClientCommands.literal("on").executes(c -> stats(c.getSource(), true)))
                        .then(ClientCommands.literal("off").executes(c -> stats(c.getSource(), false)))));
    }

    private static int on(FabricClientCommandSource source) {
        var player = source.getPlayer();
        if (player == null) {
            source.sendError(Component.literal("The cloud probe needs a player in a world."));
            return 0;
        }
        var eye = player.getEyePosition();
        CloudProbeScene scene = CloudProbeScene.build(eye.x, eye.y, eye.z, player.getYRot());
        CloudStyleRouter.requestProbe(scene);
        StringBuilder where = new StringBuilder();
        for (CloudProbeScene.ProbeObject o : scene.objects()) {
            where.append(String.format("%s at %.0f %.0f %.0f; ", o.name(), o.centreX(), o.centreY(), o.centreZ()));
        }
        where.append(String.format("C sphere 300 m at %.0f %.0f %.0f.", scene.sphereX(), scene.sphereY(), scene.sphereZ()));
        source.sendFeedback(Component.literal("Cloud probe on: " + where
                + " The report is written to latest.log after " + org.realisticworldgen.client.clouds.gpu.CloudProbe.REPORT_FRAME
                + " frames and once the shaders have compiled."));
        if (source.getClient().options.getCloudStatus() == CloudStatus.OFF) {
            source.sendError(Component.literal("Clouds are OFF in Video Settings, so the game calls no cloud hook: set Fast or Fancy."));
        }
        return 1;
    }

    /** CL-17: {@code /planetclouds stats on|off}: every 5 s one [cloudstats] line per cloud style in latest.log (see {@link CloudFadeStats}). */
    private static int stats(FabricClientCommandSource source, boolean on) {
        CloudFadeStats.enabled(on);
        source.sendFeedback(Component.literal(on
                ? "Cloud stats on: one [cloudstats] line per cloud style every 5 s in latest.log. /planetclouds stats off stops it."
                : "Cloud stats off."));
        return 1;
    }

    /**
     * CM-1 (CLOUD-MAP 2.12): {@code /planetclouds debugsky frozen|rigid|evolving|off}. The synthetic GATE sky replaces the
     * atmosphere: one broken low deck 200 blocks above the player, in a frozen, a rigid (10 m/s +X, the cover frozen in its own
     * frame) or an evolving (the cover also moves 5 m/s +Z against the drift) pattern.
     */
    private static int debugSky(FabricClientCommandSource source, DebugSkySource.Mode mode) {
        var player = source.getPlayer();
        if (mode != null && player == null) {
            source.sendError(Component.literal("The debug sky needs a player in a world."));
            return 0;
        }
        if (mode == null) {
            CloudSources.debugSky(null, 0, 0, 0);
            source.sendFeedback(Component.literal("Debug sky off: the atmosphere is back."));
            return 1;
        }
        CloudSources.debugSky(mode, player.getEyeY() + 200, player.getX(), player.getZ());
        source.sendFeedback(Component.literal("Debug sky " + mode.name().toLowerCase(java.util.Locale.ROOT)
                + ": one low deck 200 blocks above you. /planetclouds debugsky off restores the atmosphere."));
        return 1;
    }

    private static int off(FabricClientCommandSource source) {
        CloudStyleRouter.requestProbeOff();
        source.sendFeedback(Component.literal("Cloud probe off."));
        return 1;
    }
}
