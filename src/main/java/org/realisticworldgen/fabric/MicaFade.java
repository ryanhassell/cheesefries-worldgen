package org.realisticworldgen.fabric;

/** One step per scheduled tick. Incidental neighbor changes must never speed up discharge. */
final class MicaFade {
    private MicaFade() {}

    static int interval(int rate) {
        return switch (rate) {
            case 1 -> 2;
            case 2 -> 4;
            case 3 -> 8;
            default -> throw new IllegalArgumentException("Unknown rate " + rate);
        };
    }

    static int next(int power, boolean rearPowered, boolean scheduled) {
        if (rearPowered) return 15;
        return scheduled && power > 0 ? power - 1 : power;
    }
}
