package org.realisticworldgen.client;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.ai.attributes.Attributes;
import org.realisticworldgen.fabric.WeatherWindPackets;
import org.realisticworldgen.planet.WeatherWindPolicy;

/** Applies authoritative exceptional wind additively to the local player's current predicted velocity each tick. */
final class LocalWeatherWind {
    private static final LocalWeatherWindState STATE = new LocalWeatherWindState();
    private static Object playerIdentity;
    private static Object worldIdentity;
    private static String dimensionIdentity;
    private static long clientTick;

    private LocalWeatherWind() {}

    static void receive(WeatherWindPackets.State packet, Minecraft client) {
        resetForWorldChange(client);
        String dimension = dimension(client);
        STATE.receive(packet, dimension == null ? "" : dimension, clientTick);
    }

    static void tick(Minecraft client) {
        if (client.isPaused()) return;
        resetForWorldChange(client);
        clientTick++;
        var player = client.player;
        String dimension = dimension(client);
        boolean eligible = player != null && client.level != null && player.isAlive() && !player.isRemoved()
                && !player.noPhysics && !player.isCreative() && !player.isSpectator()
                && !player.isSleeping() && !player.isPassenger() && !player.isVehicle() && !player.isFallFlying();
        var force = STATE.tick(dimension == null ? "" : dimension, clientTick, eligible);
        if (!force.active() || player == null) return;
        var before = player.getDeltaMovement();
        var motion = WeatherWindPolicy.step(new WeatherWindPolicy.Input(
                force.windX(), force.windZ(), force.exposure(), 1,
                !player.onGround() && !player.isInWater(), player.isCrouching(),
                Math.clamp(player.getAttributeValue(Attributes.KNOCKBACK_RESISTANCE), 0, 1), before.x, before.z));
        if (motion.changed()) player.setDeltaMovement(motion.velocityX(), before.y, motion.velocityZ());
    }

    static void forget() {
        STATE.forget();
        playerIdentity = null;
        worldIdentity = null;
        dimensionIdentity = null;
        clientTick = 0;
    }

    private static void resetForWorldChange(Minecraft client) {
        String dimension = dimension(client);
        if (client.player == playerIdentity && client.level == worldIdentity
                && java.util.Objects.equals(dimension, dimensionIdentity)) return;
        STATE.forget();
        playerIdentity = client.player;
        worldIdentity = client.level;
        dimensionIdentity = dimension;
    }

    private static String dimension(Minecraft client) {
        return client.level == null ? null : client.level.dimension().identifier().toString();
    }
}
