package org.realisticworldgen.fabric.ageing;

/** The four shapes of an ageing set. The waxed form of each is a plain twin, so it is not a shape of its own. */
public enum AgeShape {
    BLOCK("block"),CUT("cut"),SLAB("cut_slab"),STAIRS("cut_stairs");
    public final String suffix;
    AgeShape(String suffix) {this.suffix=suffix;}
    /** Full cubes (block and cut) share one class. */
    public boolean full() {return this==BLOCK||this==CUT;}
}
