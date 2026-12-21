package org.realisticworldgen.client.clouds;

import org.realisticworldgen.planet.atmosphere.AtmosMath;
import org.realisticworldgen.planet.atmosphere.CellShape;
import org.realisticworldgen.planet.atmosphere.CloudGeometry;

public final class StormVolume {
    /** Number of tower tiers (A's five-tier stepped tower). */
    public static final int TIERS = 5;

    /** Tower base half-width as a fraction of the cell radius {@code r} (A: 0.22 r). */
    public static final double TOWER_HALF_WIDTH = 0.22;

    /** Anvil reach upwind, as a fraction of its reach {@code anvilRadius} (A: 0.12 reach). */
    public static final double ANVIL_UPWIND = 0.12;

    /** Anvil reach downshear, as a fraction of its reach (A: 1.02 reach). */
    public static final double ANVIL_DOWNSHEAR = 1.02;

    /** Anvil half-width across the motion, as a fraction of its reach. A chosen value, not a candidate's constant. */
    public static final double ANVIL_HALF_ACROSS = 0.5;

    /** Largest overshooting dome in blocks (the build of {@link CloudGeometry#ABOVE_TROP}). */
    public static final double OVERSHOOT_CAP = CloudGeometry.ABOVE_TROP;

    /** Overshoot per unit of updraft above {@link #OVERSHOOT_FROM_UPDRAFT} (1.5 blocks per m/s). */
    public static final double OVERSHOOT_PER_UPDRAFT = 1.5;

    /** Updraft in m/s below which there is no overshoot. */
    public static final double OVERSHOOT_FROM_UPDRAFT = 15;

    /** Largest updraft in m/s accepted (the same bound as {@link CloudGeometry#cellColumn}). */
    public static final double UPDRAFT_MAX = 100;

    /** Ledges that carry turrets: the tops of tiers 0 to 3. The top tier carries the anvil instead. */
    public static final int LEDGES = TIERS - 1;

    /** Fewest dome turrets on one ledge. */
    public static final int MIN_TURRETS = 3;

    /** Most dome turrets on one ledge. */
    public static final int MAX_TURRETS = 5;

    /** Downshear lean per tier, as a fraction of {@code r}. Each tier leans this much more than the one below. */
    public static final double LEAN_PER_TIER = 0.02;

    /** Random downshear lean per tier, as a fraction of {@code r}, drawn from the cell id. */
    public static final double LEAN_RANDOM = 0.02;

    /** Largest cell radius in blocks accepted; bigger values are clamped and counted. */
    public static final double RADIUS_MAX = 100_000;

    /** Largest finite horizontal coordinate in blocks accepted; bigger values are clamped and counted. */
    public static final double COORDINATE_MAX = 1e8;

    /** Largest motion in m/s accepted for the shaft offset; bigger values are clamped and counted. */
    public static final double SPEED_MAX = 1e4;

    /** Largest core rain rate in mm per tick accepted; bigger values are clamped and counted. */
    public static final double RATE_MAX = 1e3;

    private static final double[] TIER_WIDTH_FACTORS = {1.12, 1.00, 0.86, 0.74, 0.64};
    private static final double[] TIER_TOP_FRACTIONS = {0.24, 0.46, 0.66, 0.84, 1.00};

    /** Anvil ellipse centre along the motion, as a fraction of its reach: the midpoint of the two extents. */
    private static final double ANVIL_CENTRE = (ANVIL_DOWNSHEAR - ANVIL_UPWIND) / 2;

    /** Anvil ellipse semi-axis along the motion, as a fraction of its reach: half the span of the two extents. */
    private static final double ANVIL_SEMI_ALONG = (ANVIL_DOWNSHEAR + ANVIL_UPWIND) / 2;

    private static final long SALT_LEAN = 0x4C45414EL;
    private static final long SALT_TURRET_COUNT = 0x54555243L;
    private static final long SALT_TURRET_ANGLE = 0x54555241L;

    private final long id;
    private final int stage;
    private final double centreX;
    private final double centreZ;
    private final double moveX;
    private final double moveZ;
    private final double radius;
    private final double updraft;
    private final double baseY;
    private final double topY;
    private final double elY;
    private final double anvilBaseY;
    private final double anvilTopY;
    private final double anvilReach;
    private final double anvilDirX;
    private final double anvilDirZ;
    private final double coreRate;
    private final double overshoot;
    private final boolean mammatus;
    /** Unit motion east and south, computed once: (1, 0) for a still cell. */
    private final double unitX;
    private final double unitZ;

    /** How many inputs were replaced or clamped while this volume was built. Zero for a well-formed cell. */
    public final int clamped;

    private StormVolume(Builder b) {
        this.id = b.id;
        this.stage = b.stage;
        this.centreX = b.centreX;
        this.centreZ = b.centreZ;
        this.moveX = b.moveX;
        this.moveZ = b.moveZ;
        this.radius = b.radius;
        this.updraft = b.updraft;
        this.baseY = b.baseY;
        this.topY = b.topY;
        this.elY = b.elY;
        this.anvilBaseY = b.anvilBaseY;
        this.anvilTopY = b.anvilTopY;
        this.anvilReach = b.anvilReach;
        this.anvilDirX = b.anvilDirX;
        this.anvilDirZ = b.anvilDirZ;
        this.coreRate = b.coreRate;
        this.overshoot = Math.min(OVERSHOOT_CAP, OVERSHOOT_PER_UPDRAFT * Math.max(0, updraft - OVERSHOOT_FROM_UPDRAFT));
        this.mammatus = anvilReach > 0 && anvilTopY > anvilBaseY && stage != CloudGeometry.STAGE_TOWERING;
        double len = StrictMath.hypot(moveX, moveZ);
        this.unitX = len > 1e-12 ? moveX / len : 1;
        this.unitZ = len > 1e-12 ? moveZ / len : 0;
        this.clamped = b.clamped;
    }

    /**
     * Builds the storm of one cell at true scale. Every height is kept as given, up to the physics range; a NaN height is
     * sea level, and the ordering base &le; top &le; dome top and base &le; anvil base &le; anvil top is enforced.
     */
    public static StormVolume of(CloudCell cell) {
        return ofAt(cell, cell.x(), cell.z());
    }

    /** Build the same volume in the caller's horizontal frame, retaining world heights. */
    public static StormVolume ofAt(CloudCell cell, double x, double z) {
        Builder b = new Builder();
        b.id = cell.id();
        b.centreX = b.finite(x, 0, -COORDINATE_MAX, COORDINATE_MAX);
        b.centreZ = b.finite(z, 0, -COORDINATE_MAX, COORDINATE_MAX);
        b.moveX = b.finite(cell.vx(), 0, -SPEED_MAX, SPEED_MAX);
        b.moveZ = b.finite(cell.vz(), 0, -SPEED_MAX, SPEED_MAX);
        b.radius = b.finite(cell.r(), 0, 0, RADIUS_MAX);
        b.updraft = b.finite(cell.w(), 0, 0, UPDRAFT_MAX);
        b.coreRate = b.finite(cell.coreRate(), 0, 0, RATE_MAX);
        b.stage = cell.stage();
        if (b.stage < CloudGeometry.STAGE_TOWERING || b.stage > CloudGeometry.STAGE_MERGED) {
            b.stage = CloudGeometry.STAGE_MATURE;
            b.clamped++;
        }
        b.baseY = b.height(cell.baseY());
        b.topY = b.height(cell.topY());
        b.elY = b.height(cell.elY());
        b.anvilBaseY = b.height(cell.anvilBaseY());
        b.anvilTopY = b.height(cell.anvilTopY());
        if (b.topY < b.baseY) {
            b.topY = b.baseY;
            b.clamped++;
        }
        if (b.elY < b.topY) {
            b.elY = b.topY;
            b.clamped++;
        }
        if (b.anvilBaseY < b.baseY) {
            b.anvilBaseY = b.baseY;
            b.clamped++;
        }
        if (b.anvilTopY < b.anvilBaseY) {
            b.anvilTopY = b.anvilBaseY;
            b.clamped++;
        }
        b.anvilReach = b.finite(cell.anvilRadius(), 0, 0, RADIUS_MAX);
        b.setAnvilDirection(cell.anvilDirX(), cell.anvilDirZ());
        return new StormVolume(b);
    }

    /** The cell id this storm was built from. Every hashed shape choice uses it, never the position. */
    public long id() {
        return id;
    }

    /** The life stage, one of {@link CloudGeometry}'s STAGE constants. */
    public int stage() {
        return stage;
    }

    /** Centre X in blocks. */
    public double centreX() {
        return centreX;
    }

    /** Centre Z in blocks. */
    public double centreZ() {
        return centreZ;
    }

    /** Motion east in m/s, as given (clamped to {@link #SPEED_MAX}). */
    public double moveX() {
        return moveX;
    }

    /** Motion south in m/s, as given (clamped to {@link #SPEED_MAX}). */
    public double moveZ() {
        return moveZ;
    }

    /** Cell radius {@code r} in blocks. */
    public double radius() {
        return radius;
    }

    /** Updraft in m/s, clamped to [0, {@link #UPDRAFT_MAX}]. */
    public double updraft() {
        return updraft;
    }

    /** Base height in absolute Y (true scale). */
    public double baseY() {
        return baseY;
    }

    /** Top of the cell's core column, absolute Y (true scale). Below or equal to {@link #elY}. */
    public double topY() {
        return topY;
    }

    /** Dome top of the cell, absolute Y (true scale): the equilibrium level plus the overshoot. */
    public double elY() {
        return elY;
    }

    /** Base of the anvil, absolute Y (true scale). */
    public double anvilBaseY() {
        return anvilBaseY;
    }

    /** Top of the anvil, absolute Y (true scale). Equal to {@link #elY} for a cell built by {@link CloudGeometry}. */
    public double anvilTopY() {
        return anvilTopY;
    }

    /** Anvil reach in blocks: the spread in cell radii times {@code r}. Zero for no anvil. */
    public double anvilReach() {
        return anvilReach;
    }

    /** Unit direction of the downshear anvil, east component. (1, 0) when the cell has no direction. */
    public double anvilDirX() {
        return anvilDirX;
    }

    /** Unit direction of the downshear anvil, south component. (1, 0) when the cell has no direction. */
    public double anvilDirZ() {
        return anvilDirZ;
    }

    /** Core precipitation rate in mm per tick, clamped to [0, {@link #RATE_MAX}]. */
    public double coreRate() {
        return coreRate;
    }

    /** The overshooting dome in blocks: {@code min(30, 1.5 max(0, w - 15))}. */
    public double overshoot() {
        return overshoot;
    }

    /**
     * Mammatus: the anvil underside hangs in lumps. True when the anvil has reach and thickness and the cell is past its
     * towering stage. A chosen rule; the design's 1.3 names the flag but not its test.
     */
    public boolean mammatus() {
        return mammatus;
    }

    /**
     * The flat top of the anvil in absolute Y: {@code anvilTopY − overshoot}, never below the anvil base. The dome rises
     * {@link #overshoot} blocks above it to {@link #elY}. Style A draws the anvil to this level, so the anvil meshers share
     * this number rather than re-deriving it.
     */
    public double anvilFlatTopY() {
        return Math.max(anvilBaseY, anvilTopY - overshoot);
    }

    /** The top of the stepped tower in absolute Y: the lower of the cell's top and its anvil base. */
    public double towerTopY() {
        return Math.min(topY, anvilBaseY);
    }

    /** Height of the stepped tower, base to {@link #towerTopY}. Never negative. */
    public double towerHeight() {
        return towerTopY() - baseY;
    }

    /** Width factor of tier {@code i} (0 is the foot), from 1.12 narrowing to 0.64. */
    public static double tierWidthFactor(int i) {
        return TIER_WIDTH_FACTORS[clampIndex(i, TIERS)];
    }

    /** Top of tier {@code i} as a fraction of the tower height: 0.24, 0.46, 0.66, 0.84 and 1.0. */
    public static double tierTopFraction(int i) {
        return TIER_TOP_FRACTIONS[clampIndex(i, TIERS)];
    }

    /** Top of tier {@code i} in absolute Y. Tier {@code TIERS - 1} tops the tower at {@link #towerTopY}. */
    public double tierTopY(int i) {
        return baseY + tierTopFraction(i) * towerHeight();
    }

    /** Half-width of tier {@code i} in blocks: {@code 0.22 r} times its width factor. */
    public double tierHalfWidth(int i) {
        return TOWER_HALF_WIDTH * radius * tierWidthFactor(i);
    }

    /** Downshear lean of tier {@code i} in blocks: a little more for each tier up, with a random part from the id. */
    public double tierLean(int i) {
        int k = clampIndex(i, TIERS);
        double u = CloudHash.unit(CloudHash.hash(id, SALT_LEAN, k));
        return radius * (LEAN_PER_TIER * k + LEAN_RANDOM * u);
    }

    /** Centre X of tier {@code i}: the cell centre moved downshear by the tier's lean. */
    public double tierCentreX(int i) {
        return centreX + anvilDirX * tierLean(i);
    }

    /** Centre Z of tier {@code i}: the cell centre moved downshear by the tier's lean. */
    public double tierCentreZ(int i) {
        return centreZ + anvilDirZ * tierLean(i);
    }

    /** Number of ledges with turrets, {@link #LEDGES}. */
    public int ledgeCount() {
        return LEDGES;
    }

    /** Turrets on ledge {@code ledge}: an id-hashed count from {@link #MIN_TURRETS} to {@link #MAX_TURRETS}. */
    public int turretCount(int ledge) {
        int k = clampIndex(ledge, LEDGES);
        double u = CloudHash.unit(CloudHash.hash(id, SALT_TURRET_COUNT, k));
        return MIN_TURRETS + (int) (u * (MAX_TURRETS - MIN_TURRETS + 1));
    }

    /** Height of the turret base on ledge {@code ledge}: the top of that tier. */
    public double turretY(int ledge) {
        return tierTopY(clampIndex(ledge, LEDGES));
    }

    /** Radius of every turret dome on ledge {@code ledge}: half the step between its two tiers. */
    public double turretRadius(int ledge) {
        int k = clampIndex(ledge, LEDGES);
        return 0.5 * (tierHalfWidth(k) - tierHalfWidth(k + 1));
    }

    /** X of turret {@code k} on ledge {@code ledge}: placed on the ledge's midline ring, at an id-hashed angle. */
    public double turretX(int ledge, int k) {
        int l = clampIndex(ledge, LEDGES);
        return tierCentreX(l) + turretRing(l) * StrictMath.cos(turretAngle(l, k));
    }

    /** Z of turret {@code k} on ledge {@code ledge}. */
    public double turretZ(int ledge, int k) {
        int l = clampIndex(ledge, LEDGES);
        return tierCentreZ(l) + turretRing(l) * StrictMath.sin(turretAngle(l, k));
    }

    /** Radius of the ring the turrets stand on: the midline of the ledge. */
    private double turretRing(int ledge) {
        return 0.5 * (tierHalfWidth(ledge) + tierHalfWidth(ledge + 1));
    }

    private double turretAngle(int ledge, int k) {
        int turret = clampIndex(k, MAX_TURRETS);
        double u = CloudHash.unit(CloudHash.hash(id, SALT_TURRET_ANGLE, ledge * MAX_TURRETS + turret));
        return 2 * Math.PI * u;
    }

    /**
     * True when (x, z) lies inside the anvil ellipse at true scale. The ellipse runs from {@link #ANVIL_UPWIND} times the
     * reach upwind to {@link #ANVIL_DOWNSHEAR} times downshear along the anvil direction, and {@link #ANVIL_HALF_ACROSS}
     * times the reach across it. A storm with no reach has no anvil.
     */
    public boolean inAnvil(double x, double z) {
        if (!(anvilReach > 0) || !Double.isFinite(x) || !Double.isFinite(z)) {
            return false;
        }
        AtmosMath.Vec2 p = CellShape.alongAcross(x - centreX, z - centreZ, anvilDirX, anvilDirZ);
        double u = (p.x() - ANVIL_CENTRE * anvilReach) / (ANVIL_SEMI_ALONG * anvilReach);
        double v = p.z() / (ANVIL_HALF_ACROSS * anvilReach);
        return u * u + v * v <= 1.0;
    }

    /**
     * The far-storm display factor {@code E(d)} (1.5) for a camera at (camX, camZ): 1 within 2.5 km, rising to 4 at
     * about 20.4 km. It depends only on the horizontal distance to the centre.
     */
    public double displayFactor(double camX, double camZ) {
        return FarStormScale.factor(StrictMath.hypot(centreX - camX, centreZ - camZ));
    }

    /** The drawn dome top for a camera at (camX, camZ): the true top stretched about the base by the display factor. */
    public double drawnTopY(double camX, double camZ) {
        return FarStormScale.stretchY(elY, baseY, displayFactor(camX, camZ));
    }

    /** The rain shaft of this storm over the ground at {@code groundY}, with no deck rain (see {@link RainShaft#of}). */
    public RainShaft rainShaft(double groundY) {
        return RainShaft.of(this, groundY, 0);
    }

    /** Unit motion direction in the horizontal plane, east and south. (1, 0) when the cell is still. */
    double motionUnitX() {
        return unitX;
    }

    /** Unit motion direction in the horizontal plane, south component. (1, 0) when the cell is still. */
    double motionUnitZ() {
        return unitZ;
    }

    private static int clampIndex(int i, int count) {
        return Math.max(0, Math.min(count - 1, i));
    }

    /** The inputs and counter of {@link #of}. Built once, then turned into the immutable volume. */
    private static final class Builder {
        long id;
        int stage;
        double centreX, centreZ, moveX, moveZ, radius, updraft, coreRate;
        double baseY, topY, elY, anvilBaseY, anvilTopY, anvilReach;
        double anvilDirX = 1, anvilDirZ;
        int clamped;

        /** Replaces a NaN with {@code neutral} and clamps to [lo, hi]; each replacement is counted. */
        double finite(double v, double neutral, double lo, double hi) {
            if (Double.isNaN(v)) {
                clamped++;
                return neutral;
            }
            if (v < lo) {
                clamped++;
                return lo;
            }
            if (v > hi) {
                clamped++;
                return hi;
            }
            return v;
        }

        /** A height: NaN is sea level, and the value is held inside the physics range. */
        double height(double y) {
            return finite(y, CloudGeometry.SEA_Y, CloudGeometry.MIN_Y, CloudGeometry.Y_MAX);
        }

        /** Normalises the anvil direction. A non-finite component counts; a zero vector is the default (1, 0), uncounted. */
        void setAnvilDirection(double dx, double dz) {
            if (!Double.isFinite(dx) || !Double.isFinite(dz)) {
                clamped++;
                return;
            }
            double len = StrictMath.hypot(dx, dz);
            if (len > 1e-12) {
                anvilDirX = dx / len;
                anvilDirZ = dz / len;
            }
        }
    }
}
