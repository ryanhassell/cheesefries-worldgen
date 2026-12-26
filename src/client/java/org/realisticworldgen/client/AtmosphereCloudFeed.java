package org.realisticworldgen.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import org.realisticworldgen.client.clouds.source.AtmosphereCloudSource;
import org.realisticworldgen.client.clouds.source.FarWindowGather;
import org.realisticworldgen.planet.atmosphere.CellView;
import org.realisticworldgen.planet.atmosphere.WeatherFrame;
import org.realisticworldgen.planet.atmosphere.WeatherSample;
import org.realisticworldgen.planet.atmosphere.WeatherSampler;

import java.util.List;

/**
 * The live atmosphere ({@link AtmosphereView}) as the feed of {@link AtmosphereCloudSource} (P2-5, CR22). Every answer is
 * the view's pair evaluated at the current render frame's weather tick, so the clouds, like the sky, are a continuous
 * function of time and never a snapshot. Render thread only. A missing level or view reads as "no data", never an exception.
 */
final class AtmosphereCloudFeed implements AtmosphereCloudSource.Feed {
    private ClientLevel idLevel;
    private String idDimension = "";
    private int idIdentity;

    private AtmosphereCloudFeed() {}

    /** An atmosphere cloud source reading the live view. */
    static AtmosphereCloudSource source() {
        return new AtmosphereCloudSource(new AtmosphereCloudFeed());
    }

    private static ClientLevel level() {
        return Minecraft.getInstance().level;
    }

    private static double partial() {
        return Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(false);
    }

    @Override
    public boolean ready() {
        return level() != null && AtmosphereView.ready() && AtmosphereView.newest() != null;
    }

    @Override
    public long sourceId() {
        if (!identifyLevel()) return 0;
        return CloudSources.atmosphereSourceId(AtmosphereView.sourceId(), idDimension, idIdentity);
    }

    @Override
    public long geometrySeed() {
        if (!identifyLevel()) return 0;
        return CloudSources.atmosphereGeometrySeed(AtmosphereView.sourceId(), idDimension);
    }

    private boolean identifyLevel() {
        ClientLevel level = level();
        if (level == null) return false;
        if (level != idLevel) {
            idLevel = level;
            idDimension = level.dimension().identifier().toString();
            idIdentity = System.identityHashCode(level);
        }
        return true;
    }

    @Override
    public double tick() {
        return AtmosphereView.weatherTick(partial());
    }

    @Override
    public boolean sample(double x, double y, double z, double groundY, WeatherSample out) {
        if (!AtmosphereView.ready()) {
            return false;
        }
        AtmosphereView.sampleAt(x, y, z, groundY, partial(), out);
        return true;
    }

    @Override
    public double farHealth() {
        return AtmosphereView.healthFade();
    }

    @Override
    public boolean farAt(double x, double z, double[] out) {
        WeatherFrame geometry = AtmosphereView.newest();
        return geometry != null && FarWindowGather.gather(AtmosphereView.far(partial()), geometry, x, z, out);
    }

    @Override
    public void cells(double x, double z, double radius, List<CellView> out) {
        // The timeline already selects nearby cells on the planet. Its positions are canonical,
        // so leave the final radius check to the cloud source after choosing the camera's image.
        AtmosphereView.forEachCell(partial(), out::add);
    }

    @Override
    public void steering(double x, double z, double[] outXZ) {
        // The grid wind the sampler advects the cover with: not the surface wind (terrain factor, storm outflow rings).
        AtmosphereView.steeringAt(x, z, partial(), outXZ);
    }

    @Override
    public double driftX() {
        return CloudSources.atmosphereDriftX();
    }

    @Override
    public double driftZ() {
        return CloudSources.atmosphereDriftZ();
    }

    @Override
    public boolean wrapSides(double[] out) {
        return WeatherSampler.wrapSides(AtmosphereView.newest(), out);
    }

    @Override
    public WeatherFrame nearWindowIdentity() {
        return AtmosphereView.newest();
    }

    @Override
    public boolean nearExtent(double[] out) {
        WeatherFrame f = AtmosphereView.newest();
        if (f == null || f.cellsX() <= 0 || f.cellsZ() <= 0) {
            return false;
        }
        double w = f.cellWidth();
        out[0] = f.blockX(f.originX()) - w / 2;
        out[1] = f.blockZ(f.originZ()) - w / 2;
        out[2] = f.blockX(f.originX() + f.cellsX() - 1) + w / 2;
        out[3] = f.blockZ(f.originZ() + f.cellsZ() - 1) + w / 2;
        out[4] = w;
        return true;
    }
}
