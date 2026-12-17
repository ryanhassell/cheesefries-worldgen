package org.realisticworldgen.fabric;

import net.minecraft.util.RandomSource;

import java.util.Locale;

public enum CrayfishVariant {
    /** Signal and noble crayfish: the common form everywhere. */
    OLIVE,
    /** Rusty crayfish: RARE, cool and temperate clear streams, a little in the warm. */
    RUSTY,
    /** Red swamp crayfish: warm water, above all warm mud. */
    RED,
    /** Blue morphs: rare everywhere, less rare in the warm. */
    BLUE,
    /** Orange morphs: rare everywhere. */
    ORANGE,
    /** Cave crayfish: pale and blind, still fresh CAVE water only. */
    GHOST,
    /** White river crawfish and the white morph of the red swamp crawfish: RARE, warm water and warm mud, a little in the
     *  temperate. Appended after GHOST so the synced ordinals of the first six never move. */
    WHITE_RIVER,
    /** Calico crayfish: RARE, temperate and warm water (never in mud, cold or caves). */
    CALICO;

    /** The kinds of water the weights are given for (CF-3 decides which one a column is). */
    public enum Habitat {COLD,TEMPERATE,WARM,WARM_MUD,CAVE}

    /** Integer weights, one row per {@link Habitat} in declaration order, one column per variant in declaration order.
     *  Every row sums to {@link #TOTAL} (200, so a half percent is a whole weight); design 2.2. */
    private static final int[][] WEIGHTS={
            //              OLIVE RUSTY RED BLUE ORANGE GHOST WHITE_RIVER CALICO
            /* COLD      */ {192,  4,   0,  2,   2,    0,    0,          0},
            /* TEMPERATE */ {169,  4,  20,  2,   2,    0,    1,          2},
            /* WARM      */ { 83,  2, 100,  6,   4,    0,    3,          2},
            /* WARM_MUD  */ { 25,  2, 160,  6,   4,    0,    3,          0},
            /* CAVE      */ {  0,  0,   0,  0,   0,  200,    0,          0}};
    /** What every habitat's weights add up to. */
    public static final int TOTAL=200;

    /** The weights of a habitat, a copy, in variant order. */
    public static int[] weights(Habitat habitat) {return WEIGHTS[habitat.ordinal()].clone();}

    /** One variant for a spot of this habitat. Never GHOST outside CAVE, and nothing but GHOST inside it; WHITE_RIVER never in
     *  COLD or CAVE; CALICO only in TEMPERATE and WARM. */
    public static CrayfishVariant pick(Habitat habitat,RandomSource random) {
        int[] row=WEIGHTS[habitat.ordinal()];
        int total=0;
        for(int w:row) total+=w;
        int roll=random.nextInt(total);
        for(int i=0;i<row.length;i++) {
            roll-=row[i];
            if(roll<0) return values()[i];
        }
        return OLIVE;
    }

    /** The variant saved under this name; anything unknown or missing is OLIVE. */
    public static CrayfishVariant byName(String name) {
        if(name!=null)
            for(var v:values()) if(v.name().equals(name.toUpperCase(Locale.ROOT))) return v;
        return OLIVE;
    }
    /** The synced byte of a variant, and the variant of a synced byte (out of range is OLIVE). */
    public byte id() {return (byte)ordinal();}
    public static CrayfishVariant byId(int id) {return id>=0&&id<values().length?values()[id]:OLIVE;}
}
