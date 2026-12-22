package org.realisticworldgen.client;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.particle.v1.ParticleProviderRegistry;
import org.realisticworldgen.fabric.RiverFlowRules;
import org.realisticworldgen.fabric.RiverLifeContent;

/**
 * RIVER-LIFE client hub (RL-4 scaffold). register() holds the receivers, client ticks and unload and level-change
 * hooks; particles() holds the particle providers. PlanetClient calls each once.
 */
public final class RiverLifeClient {
    private RiverLifeClient() {
    }

    public static void register() {
        // RL-43: the server's river game rules (strength, danger); the next world must not inherit them.
        ClientPlayNetworking.registerGlobalReceiver(RiverFlowRules.Payload.TYPE,(packet,context)->RiverFlowRules.acceptClient(packet));
        ClientPlayConnectionEvents.DISCONNECT.register((handler,client)->RiverFlowRules.forgetClient());
        // Other receivers, client ticks and unload hooks are added by the tasks that own them.
    }

    public static void particles(ParticleProviderRegistry particles) {
        particles.register(RiverLifeContent.RAPID_SPRAY,RapidSprayParticle::provider);
        particles.register(RiverLifeContent.RIVER_LEAF,RiverLeafParticle::provider);
    }
}
