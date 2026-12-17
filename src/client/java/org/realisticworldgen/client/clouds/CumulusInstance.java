package org.realisticworldgen.client.clouds;

/**
 * One placed cumulus cloud (CLOUD-RENDERER design 1.3), as {@link CumulusField} hands it to the scene.
 *
 * <p>{@code id} is the 64-bit hash of the cloud-space grid cell, so it does not change while the field drifts.
 * {@code x} and {@code z} are the world centre (the cloud-space centre plus the drift), {@code radius} and {@code depth}
 * are the full footprint radius and depth in blocks, {@code baseY} is the flat base from the column's low slab. The
 * {@code growth} weight is 0 to 1 at the requested tick; {@code lifePhase} is 0 to 1 within the current life, so a
 * caller can tell a cloud that is near its re-draw from one that is not.
 *
 * <p>Pure: no Minecraft imports.
 */
public record CumulusInstance(long id, double x, double z, double radius, double depth, double baseY, double growth,
                              double lifePhase) {
}
