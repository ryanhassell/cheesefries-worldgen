package org.realisticworldgen.client;

import org.realisticworldgen.planet.atmosphere.WeatherSampler;

/** Selects the immediate sea-surface wind without changing the independently travelling swell. */
final class SurfWindAuthority {
    /** Legacy synthetic wind scale still used by WindAudio. */
    static final double METRES_PER_SECOND_PER_BLOCK_TICK=333;
    static final double MAX_METRES_PER_SECOND=24;
    record Wind(double x,double z) {}
    private SurfWindAuthority() {}

    static Wind select(double fallbackX,double fallbackZ,LocalWeatherView.Wind local) {
        if(local==null)return new Wind(fallbackX,fallbackZ);
        double speed=Math.hypot(local.x(),local.z());
        if(speed<1e-9)return new Wind(0,0);
        double metres=Math.min(MAX_METRES_PER_SECOND,speed*WeatherSampler.TICKS_PER_SECOND);
        return new Wind(local.x()/speed*metres,local.z()/speed*metres);
    }

    static boolean requiresRefresh(double fieldX,double fieldZ,LocalWeatherView.Wind local) {
        if(local==null)return false;
        double field=Math.hypot(fieldX,fieldZ),authoritative=Math.hypot(local.x(),local.z());
        // Surf wind is quantized to half-metre/second steps. One full step still moving against authoritative calm is a
        // meaningful stale field; zero after the replacement does not request another rebuild.
        if(authoritative<1e-9)return field>=.5;
        return field>=1e-9&&fieldX*local.x()+fieldZ*local.z()<0;
    }

    /** One-shot packet-expiry comparison. Ordinary fallback wobble stays on Surf's normal refresh cadence. */
    static boolean fallbackRequiresRefresh(double fieldX,double fieldZ,double fallbackX,double fallbackZ) {
        double field=Math.hypot(fieldX,fieldZ),fallback=Math.hypot(fallbackX,fallbackZ);
        if(fallback<.5)return field>=.5;
        if(field<.5)return true;
        return fieldX*fallbackX+fieldZ*fallbackZ<0;
    }

    /** State transition for the one-shot expiry request; reacquiring authority always cancels stale fallback work. */
    static boolean expiryPending(boolean known,boolean wasFresh,boolean fresh,boolean pending,boolean mismatchAtExpiry) {
        if(fresh)return false;
        return known&&wasFresh?mismatchAtExpiry:pending;
    }
}
