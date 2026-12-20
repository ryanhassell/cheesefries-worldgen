package org.realisticworldgen.client;

import net.minecraft.client.particle.Particle;
import net.minecraft.client.renderer.fog.FogData;

/** Optional client rendering. There are no hooks into simulation or persisted data. */
public interface WeatherVisuals {
    /** Called once during client initialization, before sections are meshed. */
    static void install(WeatherVisuals layer) { Holder.layer = java.util.Objects.requireNonNull(layer); }
    static WeatherVisuals current() { return Holder.layer; }

    final class Holder {
        private Holder() {}
        private static volatile WeatherVisuals layer = new WeatherVisuals() {};
    }

    // Called on mesh workers. Never read a level or mutable client state in these methods.
    default int foamBand(int packedRapid, int x, int z) { return 0; }
    default int tint(int color, int band) { return color; }

    // Camera fog is composed before the existing density control and weather hazard limits.
    default void mist(FogData fog, double sea, double ground, double cloud, double visibility, double range) {}
    default void wind(double x, double z, double rain) {}
    default double shedding(double rate) { return 0; }
    default void carry(Particle particle, double phase) {}
    default Flight flight(double phase) { return null; }

    interface Flight {
        void step();
        double vx();
        double vy();
        double vz();
        float roll();
    }
}
