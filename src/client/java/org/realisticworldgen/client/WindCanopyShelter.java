package org.realisticworldgen.client;

import java.util.function.IntFunction;

/** Bounded proof that leaves, rather than a roof below them, are the first overhead motion blocker. */
final class WindCanopyShelter {
    static final int SCAN=16,NO_LEAVES=Integer.MIN_VALUE;
    enum Layer {OPEN,LEAVES,BLOCKER}
    private WindCanopyShelter() {}
    static int leafY(int firstY,int highestY,IntFunction<Layer> layer) {
        int end=Math.min(highestY,firstY+SCAN-1);
        for(int y=firstY;y<=end;y++)switch(layer.apply(y)) {
            case OPEN -> {}
            case LEAVES -> {return y;}
            case BLOCKER -> {return NO_LEAVES;}
        }
        return NO_LEAVES;
    }
    static boolean audible(boolean skyOpen,boolean underground,boolean leafShelter){return !underground&&(skyOpen||leafShelter);}
}
