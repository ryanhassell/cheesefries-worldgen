package org.realisticworldgen.client.clouds;

import org.realisticworldgen.planet.atmosphere.AtmosMath;
import org.realisticworldgen.planet.atmosphere.CellShape;
import org.realisticworldgen.planet.atmosphere.CloudGeometry;

import java.util.function.DoubleBinaryOperator;

/**
 * The rain shaft under a storm (CLOUD-RENDERER.md 1.3, task CR3): a vertical column of rain from the ground up to the rain
 * core. It is drawn by every style and is at true scale.
 *
 * <ul>
 *   <li>Centre: {@link CellShape#shaftOffset} (0.2 r behind the motion), so the shaft trails the updraft.</li>
 *   <li>Radius: 0.3 r.</li>
 *   <li>Span: from the ground to {@code baseCore = baseY − 0.4 (baseY − groundY) · rainIntensity}, so the rain core lowers
 *       toward the ground as it rains harder. {@link #baseCoreY} is never below the ground.</li>
 *   <li>Intensity: {@code rainIntensity = 1 − exp(−rate / P0)} (ATMOSPHERE-DESIGN 4.1), where the rate is the larger of the
 *       storm's core rate and the deck rain rate under the cell. 0 is dry; a mature core at 0.05 mm per tick gives about
 *       0.95, and a rate of P0 gives about 0.63.</li>
 *   <li>Virga: true when the storm base is more than 150 blocks above the ground, so the rain falls from the cloud and
 *       evaporates before it arrives.</li>
 * </ul>
 *
 * <p>Clamped and counted, never thrown on: a NaN ground is sea level, a ground outside the physics range is held inside it,
 * and a NaN or negative deck rate is zero. {@link #clamped} says how many replacements the shaft made.
 * Pure: only JDK and planet atmosphere dependencies.
 */
public final class RainShaft {
    /** Shaft radius as a fraction of the cell radius (0.3 r). */
    public static final double RADIUS_FRACTION = 0.3;

    /** The base must be this many blocks above the ground for the rain to be virga. */
    public static final double VIRGA_HEIGHT = 150;

    /** The rain core lowers by this fraction of the base-to-ground gap at full rain. */
    public static final double CORE_LOWER_FRACTION = 0.4;

    /** Shaft centre X in blocks. */
    public final double centreX;

    /** Shaft centre Z in blocks. */
    public final double centreZ;

    /** Shaft radius in blocks: {@link #RADIUS_FRACTION} times the cell radius. */
    public final double radius;

    /** Ground under the shaft, absolute Y. The shaft's foot, inside the physics range. */
    public final double groundY;

    /** Top of the rain core, absolute Y: never below {@link #groundY}. */
    public final double baseCoreY;

    /** Rain intensity in [0, 1): {@code 1 − exp(−rate / P0)}. 0 is dry; about 0.95 at 0.05 mm per tick. */
    public final double intensity;

    /** True when the base is more than {@link #VIRGA_HEIGHT} blocks above the ground. */
    public final boolean virga;

    /** Number of inputs that were replaced or clamped while building this shaft. */
    public final int clamped;

    private RainShaft(double centreX, double centreZ, double radius, double groundY, double baseCoreY, double intensity,
                      boolean virga, int clamped) {
        this.centreX = centreX;
        this.centreZ = centreZ;
        this.radius = radius;
        this.groundY = groundY;
        this.baseCoreY = baseCoreY;
        this.intensity = intensity;
        this.virga = virga;
        this.clamped = clamped;
    }

    /**
     * The shaft of {@code storm} over the ground at {@code groundY}, with {@code deckRateMmPerTick} as the rain under the
     * cell's deck (0 when there is none). Rates are in mm per tick, as {@link CloudGeometry#P0} is.
     */
    public static RainShaft of(StormVolume storm, double groundY, double deckRateMmPerTick) {
        return of(storm, groundY, deckRateMmPerTick, null);
    }

    /** Sample at the displaced shaft in world space. Keep the old updraft estimate if its trailing chunk is missing. */
    public static RainShaft of(StormVolume storm, double groundY, double deckRateMmPerTick, DoubleBinaryOperator groundAt) {
        double shift = CellShape.shaftOffset(storm.radius());
        double cx = storm.centreX() + storm.motionUnitX() * shift;
        double cz = storm.centreZ() + storm.motionUnitZ() * shift;
        if (groundAt != null) {
            double y = groundAt.applyAsDouble(cx, cz);
            if (!Double.isFinite(y)) y = groundAt.applyAsDouble(storm.centreX(), storm.centreZ());
            if (Double.isFinite(y)) groundY = y;
        }
        int clamps = 0;
        double ground;
        if (Double.isNaN(groundY)) {
            ground = CloudGeometry.SEA_Y;
            clamps++;
        } else {
            ground = Math.max(CloudGeometry.MIN_Y, Math.min(CloudGeometry.Y_MAX, groundY));
            if (ground != groundY) {
                clamps++;
            }
        }
        double deck;
        if (Double.isNaN(deckRateMmPerTick) || deckRateMmPerTick < 0) {
            deck = 0;
            clamps++;
        } else {
            deck = deckRateMmPerTick;
        }
        double rate = Math.max(storm.coreRate(), deck);
        double rain = 1 - StrictMath.exp(-rate / CloudGeometry.P0);
        double gap = Math.max(0, storm.baseY() - ground);
        double baseCore = Math.max(ground, storm.baseY() - CORE_LOWER_FRACTION * gap * rain);
        return new RainShaft(cx, cz, RADIUS_FRACTION * storm.radius(), ground, baseCore, AtmosMath.clamp(rain, 0, 1),
                storm.baseY() - ground > VIRGA_HEIGHT, clamps);
    }

    /** True when the point lies inside the shaft: within its radius horizontally and between the ground and the core. */
    public boolean contains(double x, double y, double z) {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            return false;
        }
        double dx = x - centreX;
        double dz = z - centreZ;
        return dx * dx + dz * dz <= radius * radius && y >= groundY && y <= baseCoreY;
    }
}
