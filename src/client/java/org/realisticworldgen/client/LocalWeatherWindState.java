package org.realisticworldgen.client;

import org.realisticworldgen.fabric.WeatherWindPackets;

/** Pure receipt, ordering, smoothing and expiry state for owner-only wind force. */
final class LocalWeatherWindState {
    static final int STALE_TICKS = 8;
    static final int BLEND_TICKS = 3;

    record Force(double windX, double windZ, double exposure) {
        static final Force CLEAR = new Force(0, 0, 0);

        Force {
            if (!Double.isFinite(windX) || !Double.isFinite(windZ)
                    || !Double.isFinite(exposure) || exposure < 0 || exposure > 1)
                throw new IllegalArgumentException("invalid local wind force");
        }

        boolean active() {
            return exposure > 0 && Math.hypot(windX, windZ) > 0;
        }
    }

    private String dimension = "";
    private long sequence = -1;
    private long receivedTick = -1;
    private Force target = Force.CLEAR;
    private Force current = Force.CLEAR;

    void receive(WeatherWindPackets.State state, String currentDimension, long clientTick) {
        if (state == null || currentDimension == null || clientTick < 0)
            throw new IllegalArgumentException("invalid local wind receipt");
        // A delayed packet from the dimension just left must not erase a newer current-world force.
        if (!state.dimension().equals(currentDimension)) return;
        if (state.sequence() <= sequence) return;
        dimension = state.dimension();
        sequence = state.sequence();
        receivedTick = clientTick;
        target = state.exposure() == 0
                ? Force.CLEAR
                : new Force(state.windXMps(), state.windZMps(), state.exposure());
        if (!target.active()) clearForce();
    }

    Force tick(String currentDimension, long clientTick, boolean eligible) {
        if (currentDimension == null || clientTick < 0) {
            forget();
            return Force.CLEAR;
        }
        if (!dimension.equals(currentDimension)) {
            forget();
            return Force.CLEAR;
        }
        if (!eligible || receivedTick < 0 || clientTick - receivedTick > STALE_TICKS || !target.active()) {
            clearForce();
            return Force.CLEAR;
        }
        double blend = 1d / BLEND_TICKS;
        current = new Force(current.windX() + (target.windX() - current.windX()) * blend,
                current.windZ() + (target.windZ() - current.windZ()) * blend,
                current.exposure() + (target.exposure() - current.exposure()) * blend);
        return current;
    }

    void forget() {
        dimension = "";
        sequence = -1;
        receivedTick = -1;
        clearForce();
    }

    private void clearForce() {
        target = Force.CLEAR;
        current = Force.CLEAR;
    }
}
