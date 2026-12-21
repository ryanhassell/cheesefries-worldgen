package org.realisticworldgen.client;

/** Exact world-column conversion shared by WindAir's loaded-only visual query fences. */
final class WindVisualColumns {
    private WindVisualColumns() {}
    @FunctionalInterface interface Chunks { boolean has(int x,int z); }

    static boolean crestLoaded(Chunks chunks,double x,double z,int leeX,int leeZ) {
        int cx=block(x)>>4,cz=block(z)>>4;
        if(!chunks.has(cx,cz))return false;
        int lx=leeX>>4,lz=leeZ>>4;
        return (cx==lx&&cz==lz)||chunks.has(lx,lz);
    }

    static int block(double coordinate) {
        if(!Double.isFinite(coordinate)||coordinate<Integer.MIN_VALUE||coordinate>Integer.MAX_VALUE)
            throw new IllegalArgumentException("invalid wind visual coordinate");
        return (int)Math.floor(coordinate);
    }
}
