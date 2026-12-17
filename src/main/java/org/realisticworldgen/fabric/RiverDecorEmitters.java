package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import org.realisticworldgen.planet.PlanetModel;

/**
 * RIVER-TYPES-V2 RT-8: the particles of the decor types, sent by the SERVER with the vanilla particle packet, so no client class, no new
 * packet and no change to the flow-chunk wire format is involved (the flow chunk is RT-6b's file in the next level, W2-A5). Two emitters, both
 * lazy and bounded round each player:
 * <ul>
 * <li>bubbles over the vents of a spring-head pool ({@link RiverDecorPainters#ventsNear}), a few per second per vent within 40 blocks;</li>
 * <li>steam off the water of a GEOTHERMAL reach: a handful of random river columns within 32 blocks of the player are asked whether they
 *     are geothermal water, and the ones that are send a wisp of white smoke from the surface.</li>
 * </ul>
 */
final class RiverDecorEmitters {
    private RiverDecorEmitters() {}

    static final int EVERY = 10, VENT_RADIUS = 40, STEAM_RADIUS = 32, STEAM_TRIES = 6;

    static void register() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (server.getTickCount() % EVERY != 0) return;
            for (var player : server.getPlayerList().getPlayers()) {
                if (!player.isAlive() || player.isSpectator()) continue;
                if (player.level() instanceof ServerLevel level) emit(level, player.getBlockX(), player.getBlockZ());
            }
        });
    }

    static void emit(ServerLevel level, int px, int pz) {
        PlanetModel model = PlanetWater.model(level);
        if (model == null) return;
        var ix = RiverDecorPainters.index(model);
        if (!ix.heads.isEmpty()) {
            for (int[] v : RiverDecorPainters.ventsNear(model, px, pz, VENT_RADIUS)) {
                if (!level.hasChunkAt(v[0], v[1])) continue;
                if (level.getRandom().nextFloat() < .7f)
                    level.sendParticles(ParticleTypes.BUBBLE, v[0] + .5, v[2] + 1.1, v[1] + .5, 3, .12, .05, .12, .02);
            }
        }
        if (ix.anyGeo) {
            var random = level.getRandom();
            for (int t = 0; t < STEAM_TRIES; t++) {
                int x = px + random.nextInt(2 * STEAM_RADIUS + 1) - STEAM_RADIUS, z = pz + random.nextInt(2 * STEAM_RADIUS + 1) - STEAM_RADIUS;
                if (!level.hasChunkAt(x, z) || !RiverDecorPainters.geothermalWater(model, x, z)) continue;
                double water = model.column(x, z).water();
                level.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE, x + random.nextDouble(), Math.floor(water) + 1.05, z + random.nextDouble(), 1, .2, 0, .2, .01);
            }
        }
    }
}
