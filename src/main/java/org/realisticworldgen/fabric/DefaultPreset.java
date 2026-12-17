package org.realisticworldgen.fabric;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.levelgen.WorldDimensions;
import net.minecraft.world.level.levelgen.presets.WorldPreset;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** MB-167 item 4. The create-world screen opens on the realistic MEDIUM planet instead of vanilla Default. Vanilla's
 *  {@code CreateWorldScreen.openFresh} passes {@code WorldPresets.NORMAL} twice over: as the key the picker shows, and (through
 *  {@code createNormalWorldDimensions}) as the dimensions the new world starts with. The client mixin swaps both, so the picker's label
 *  and the world it would make agree. The vanilla presets stay in the picker's list. If the preset is missing from the registry the
 *  dimensions fall back to vanilla's and the reason is logged once. */
public final class DefaultPreset {
    private static final Logger LOG=LoggerFactory.getLogger("realistic_worldgen/default_preset");
    private static final AtomicBoolean LOGGED=new AtomicBoolean();

    /** The preset a fresh create-world screen opens on: {@code realistic_worldgen:medium}. */
    public static final ResourceKey<WorldPreset> KEY=ResourceKey.create(Registries.WORLD_PRESET,Identifier.fromNamespaceAndPath("realistic_worldgen","medium"));

    private DefaultPreset() {}

    /** The dimensions of {@link #KEY}, or vanilla's normal dimensions (logged once) when it is not registered. */
    public static WorldDimensions dimensions(HolderLookup.Provider registries) {
        return presetDimensions(registries).orElseGet(()->WorldPresets.createNormalWorldDimensions(registries));
    }

    /** The dimensions of {@link #KEY} when it is registered and its overworld is the planet generator; empty (logged once) otherwise. */
    static Optional<WorldDimensions> presetDimensions(HolderLookup.Provider registries) {
        try {
            var preset=registries.lookupOrThrow(Registries.WORLD_PRESET).getOrThrow(KEY).value();
            if(preset.overworld().isPresent()&&preset.overworld().get().generator() instanceof PlanetChunkGenerator) return Optional.of(preset.createWorldDimensions());
            fallback("the preset's overworld is not the planet generator");
        } catch(RuntimeException e) {
            fallback(e.toString());
        }
        return Optional.empty();
    }

    private static void fallback(String reason) {
        if(LOGGED.compareAndSet(false,true)) LOG.warn("Default world preset {} unavailable ({}); the create-world screen starts on vanilla Default dimensions",KEY.identifier(),reason);
    }
}
