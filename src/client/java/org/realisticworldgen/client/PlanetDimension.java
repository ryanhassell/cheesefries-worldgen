package org.realisticworldgen.client;

import net.minecraft.client.multiplayer.ClientLevel;

/**
 * Whether a client level is a planet level (LW-2): its dimension TYPE is {@code realistic_worldgen:planet}. Every shipped
 * preset keeps the dimension id {@code minecraft:overworld}, so the type, not the id, tells a planet from a vanilla world.
 * The atmosphere is the only weather on a planet level; any other dimension keeps vanilla weather.
 */
public final class PlanetDimension {
    private PlanetDimension() {}

    /** The dimension type id of every planet level. */
    public static final String PLANET_TYPE = "realistic_worldgen:planet";

    /** Whether this level is a planet level (false for null). */
    public static boolean planet(ClientLevel level) {
        return level != null && level.dimensionTypeRegistration().unwrapKey()
                .map(key -> planetType(key.identifier().toString())).orElse(false);
    }

    /** Whether a dimension type id is the planet type. */
    public static boolean planetType(String typeId) {
        return PLANET_TYPE.equals(typeId);
    }
}
