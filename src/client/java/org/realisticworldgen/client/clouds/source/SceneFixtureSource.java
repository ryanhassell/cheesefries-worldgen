package org.realisticworldgen.client.clouds.source;

import org.realisticworldgen.client.clouds.CloudCell;
import org.realisticworldgen.client.clouds.CloudSource;
import org.realisticworldgen.client.clouds.LayerStack;
import org.realisticworldgen.planet.atmosphere.AtmosMath;
import org.realisticworldgen.planet.atmosphere.CloudGeometry;

import java.util.ArrayList;
import java.util.List;

/**
 * The six shared cloud scenes S1 to S6 of {@code rwg-harness/clouds/scenes.md}, as a {@link CloudSource}. Every style lane
 * renders these same inputs, so a picture compares only the style. The heights come from {@link CloudGeometry} with the
 * scenes' inputs and no ceiling: a cloud may rise above the build limit.
 *
 * <p>The field is flat: {@link #layers} gives the same column at every (x, z), which is what "the field extends to the
 * horizon" means for these scenes. The steering wind of every layer group is the scene's wind. Pure: it imports only
 * {@code java.*} and the planet's atmosphere package. The instance keeps one scratch {@link CloudGeometry.Layers}, so it
 * must be used from one thread.
 */
public final class SceneFixtureSource implements CloudSource {
    /** Source id base: scene {@code n} reports {@code SOURCE_ID_BASE + n}, so switching scenes clears every cache. */
    private static final long SOURCE_ID_BASE = 0x5CE7_E000L;

    /** Sea level, the ground of the fair-weather scenes. */
    private static final double SEA = 63;

    /** The rain-rate scale P0 of 4.1, in mm per tick (the reference of {@link CloudGeometry#lclEffective}). */
    private static final double P0 = CloudGeometry.P0;

    /** Blocks of air per m/s of drift: steering winds are m/s divided by 20 (ATMOSPHERE-DESIGN 4.4). */
    private static final double MPS_PER_BLOCK_TICK = 20.0;

    private final Scene scene;
    /** True when {@link #layers} draws at the game's scale (lifted decks, clearance); false for the scene document's true scale. */
    private final boolean drawnScale;
    private final List<CloudCell> cells = new ArrayList<>();
    private final CloudGeometry.Layers scratch = new CloudGeometry.Layers();

    public SceneFixtureSource(Scene scene) {
        this(scene, false);
    }

    /**
     * {@code drawnScale} puts the decks where {@code AtmosphereCloudSource} draws the same air: {@code CloudGeometry.layers}
     * with {@code CLOUD_LIFT} and {@code CLEARANCE}. The default (false) keeps the numbers of the scene document.
     */
    public SceneFixtureSource(Scene scene, boolean drawnScale) {
        this.scene = scene;
        this.drawnScale = drawnScale;
        Column c = scene.column;
        if (scene.hero) {
            // The hero cumulus of S1 and S2: centred at (-1000, 0), footprint radius 70, 55 blocks deep, on the field's base.
            double base = c.hMeanY + c.lcl;
            cells.add(new CloudCell(3L, CloudCell.KIND_FAIR_CUMULUS, CloudGeometry.STAGE_TOWERING, -1000, 0, 0, 0, 70, 0.5,
                    0, 0, 0, base, base + 55, base + 55, base + 55, base + 55, 0, 0, 0));
        }
        for (Storm storm : scene.storms) {
            cells.add(stormCell(storm));
        }
    }

    /** The scene this source renders. */
    public Scene scene() {
        return scene;
    }

    @Override
    public long sourceId() {
        return SOURCE_ID_BASE + scene.ordinal();
    }

    @Override
    public double tick() {
        return scene.dayTick;
    }

    @Override
    public boolean ready() {
        return true;
    }

    @Override
    public void layers(double x, double z, double groundY, LayerStack out) {
        Column c = scene.column;
        if (drawnScale) {
            CloudGeometry.layers(c.hMeanY, c.lcl, c.lclEff, c.c, c.h, c.bu, c.cloudSt, c.cloudCu, c.cloudMid, c.cloudHigh,
                    c.rate, c.tDay, c.fog, c.rh, groundY, false, scratch);
        } else {
            CloudGeometry.layersTrueScale(c.hMeanY, c.lcl, c.lclEff, c.c, c.h, c.bu, c.cloudSt, c.cloudCu, c.cloudMid,
                    c.cloudHigh, c.rate, c.tDay, c.fog, c.rh, groundY, false, scratch);
        }
        out.fromGeometry(scratch, groundY, c.lcl, c.fog, c.cloudSt, c.cloudCu, c.cloudMid, c.cloudHigh);
    }

    @Override
    public void cells(double x, double z, double radius, List<CloudCell> out) {
        double r2 = radius * radius;
        for (CloudCell cell : cells) {
            double dx = cell.x() - x;
            double dz = cell.z() - z;
            if (dx * dx + dz * dz <= r2) {
                out.add(cell);
            }
        }
    }

    @Override
    public void steeringWind(double x, double z, int layerGroup, double[] outXZ) {
        outXZ[0] = scene.windXMps / MPS_PER_BLOCK_TICK;
        outXZ[1] = scene.windZMps / MPS_PER_BLOCK_TICK;
    }

    @Override
    public float rainIntensity(double x, double z) {
        return (float) AtmosMath.smooth(scene.column.rate / (0.5 * P0));
    }

    /**
     * The sun's elevation in degrees for a day tick (scenes.md conventions): {@code 90 − |t − 6000|·360/24000}. Positive is
     * above the horizon. The moon is the opposite of the sun.
     */
    public static double sunElevationDeg(double dayTick) {
        return 90 - Math.abs(dayTick - 6000) * 360 / 24000;
    }

    /** The moon's elevation in degrees: diametrically opposite the sun. */
    public static double moonElevationDeg(double dayTick) {
        return -sunElevationDeg(dayTick);
    }

    /** Builds one storm's cell from {@link CloudGeometry#cellColumn} and the anvil reach of 2.8 item 19. */
    private static CloudCell stormCell(Storm s) {
        CloudGeometry.CellHeights h = new CloudGeometry.CellHeights();
        double el = CloudGeometry.equilibriumLevel(s.bu, s.tDay);
        CloudGeometry.cellColumnTrueScale(s.hMeanY, s.lclInflow, el, s.stage, s.a, s.w, h);
        double len = Math.hypot(s.anvilDirX, s.anvilDirZ);
        double dx = len > 0 ? s.anvilDirX / len : 0;
        double dz = len > 0 ? s.anvilDirZ / len : 0;
        return new CloudCell(s.id, s.kind, s.stage, s.x, s.z, s.vxMps, s.vzMps, s.r, s.a, s.w, s.coreRate,
                s.flashPerMin, h.baseY, h.topY, h.elY, h.anvilBaseY, h.anvilTopY, h.anvilSpread * s.r, dx, dz);
    }

    /**
     * The inputs of one column of 2.6.1 (scenes.md, "layers(...)" calls). {@code lclEff} is the rain-lowered LCL and is
     * computed from {@code lcl} and {@code rate}, as the scenes state.
     */
    public record Column(double hMeanY, double lcl, double lclEff, double c, double h, double bu, double cloudSt,
                         double cloudCu, double cloudMid, double cloudHigh, double rate, double tDay, double fog,
                         double rh) {
    }

    /** One storm cell's inputs (scenes.md, "cellColumn(...)" calls). Positions and r are blocks, velocities m/s. */
    public record Storm(long id, int kind, int stage, double x, double z, double r, double a, double w, double hMeanY,
                        double lclInflow, double bu, double tDay, double vxMps, double vzMps, double anvilDirX,
                        double anvilDirZ, double coreRate, double flashPerMin) {
    }

    /** The six scenes. Camera, sun and cloud inputs are exactly those of scenes.md. */
    public enum Scene {
        /** S1: fair-weather cumulus at noon, from the ground, with the hero cloud. */
        S1(6000, 64.62, -1, 0, 20, SEA, fairCumulus(SEA, 0.35), -6, 0, true),
        /** S2: the same field at sunset, with the hero cloud behind it. */
        S2(11600, 64.62, -1, 0, 20, SEA, fairCumulus(SEA, 0.35), -6, 0, true),
        /** S3: rainy overcast day, one nimbostratus deck, steady rain, wind 4 m/s from the east. */
        S3(6000, 64.62, -1, 0, 0, SEA, overcast(), -4, 0, false),
        /** S4: thunderstorm cell 15 km away under a fair sky, moving toward the camera at 10 m/s. */
        S4(9000, 64.62, 1, 0, 3, SEA, fairCumulus(SEA, 0.10), 0, 0, false,
                new Storm(4L, CloudCell.KIND_THUNDER, CloudGeometry.STAGE_MATURE, 15000, -1500, 1400, 0.45, 22, SEA, 60, 8,
                        25, -10, 0, -0.5, -0.866, 3 * P0, 4)),
        /** S5: plateau at Y 650 looking over cumulus, with a storm whose tower rises above the build limit. */
        S5(5000, 651.62, -1, 0, -15, 70, fairCumulus(70, 0.40), 0, 0, false,
                new Storm(5L, CloudCell.KIND_THUNDER, CloudGeometry.STAGE_MATURE, -1600, -1400, 1000, 0.4, 25, 200, 70, 8,
                        25, 0, 0, 0, 1, 3 * P0, 4)),
        /** S6: night under scattered cloud with a bright moon. */
        S6(15000, 64.62, 1, 0, 20, SEA, fairCumulus(SEA, 0.25), 0, 0, false);

        /** Day tick of the planet clock (0 to 18,000 in the scenes). */
        public final int dayTick;
        /** Camera eye Y in blocks. */
        public final double eyeY;
        /** Facing in the horizontal plane (unit vector, +X east, +Z south). */
        public final double facingX, facingZ;
        /** Camera pitch in degrees above the horizontal. */
        public final double pitchDeg;
        /** Ground height the scene's cloud columns stand on. */
        public final double groundY;
        /** The column inputs of the shared cloud field. */
        public final Column column;
        /** Steering wind, m/s, east and south components (negative east means the wind blows west). */
        public final double windXMps, windZMps;
        /** Whether the hero cumulus (centred at (-1000, 0)) is part of the scene. */
        public final boolean hero;
        /** The storm cells of the scene. */
        public final List<Storm> storms;

        Scene(int dayTick, double eyeY, double facingX, double facingZ, double pitchDeg, double groundY, Column column,
              double windXMps, double windZMps, boolean hero, Storm... storms) {
            this.dayTick = dayTick;
            this.eyeY = eyeY;
            this.facingX = facingX;
            this.facingZ = facingZ;
            this.pitchDeg = pitchDeg;
            this.groundY = groundY;
            this.column = column;
            this.windXMps = windXMps;
            this.windZMps = windZMps;
            this.hero = hero;
            this.storms = List.of(storms);
        }

        /** The scene's own column of the fair-weather cumulus at {@code hMeanY} with the given cumulus cover. */
        private static Column fairCumulus(double hMeanY, double cover) {
            double lcl = CloudGeometry.lclBlocks(26, 0.56);
            return new Column(hMeanY, lcl, lcl, 0.4, 0, 1, 0, cover, 0, 0, 0, 22, 0, 0.56);
        }

        /** S3's deep overcast: stratus and nimbostratus under steady rain at 0.3 P0. */
        private static Column overcast() {
            double lcl = CloudGeometry.lclBlocks(12, 0.475);
            double rate = 0.3 * P0;
            return new Column(SEA, lcl, CloudGeometry.lclEffective(lcl, rate), 1.2, 0, -1, 1, 0, 1, 0, rate, 12, 0, 0.475);
        }
    }
}
