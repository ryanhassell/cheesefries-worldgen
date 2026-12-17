package org.realisticworldgen.client;

/** Exact world-column conversion shared by WindAir's loaded-only visual query fences. */
final class WindVisualColumns {
    private WindVisualColumns() {}
    static int block(double coordinate) {
        if(!Double.isFinite(coordinate)||coordinate<Integer.MIN_VALUE||coordinate>Integer.MAX_VALUE)
            throw new IllegalArgumentException("invalid wind visual coordinate");
        return (int)Math.floor(coordinate);
    }
}
