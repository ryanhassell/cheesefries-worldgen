package org.realisticworldgen.fabric;

import java.util.ArrayList;
import java.util.List;

/** Pure allocation rules for weather cover attached inside a partial block's unoccupied volume. */
final class WeatherLoggedCoverPolicy {
    static final int POWDER_BLOCK_LAYERS=8;

    private WeatherLoggedCoverPolicy() {}

    /** Weather never changes an authored/player cover, and an attachment cannot exceed its measured cavity. */
    static int naturalTarget(int requestedLayers,int capacityLayers,boolean natural) {
        if(requestedLayers<0||capacityLayers<0)throw new IllegalArgumentException("negative cover depth");
        return natural?Math.min(requestedLayers,capacityLayers):0;
    }

    /** Natural freezing rain is capped at one half block even when a structural recess is deeper. */
    static int naturalIceTarget(int requestedLayers,int capacityLayers,boolean natural) {
        return naturalTarget(Math.min(requestedLayers,IceSheetPolicy.MAX_NATURAL_LAYERS),capacityLayers,natural);
    }

    /**
     * Splits total powder depth into a same-cell attachment followed by ordinary eight-layer blocks above it.
     * A non-full cavity cannot support an above-cell segment, so overflow is represented only after it fills.
     */
    static List<Integer> powderSegments(int totalLayers,int cavityCapacityLayers,int maxTotalLayers) {
        if(totalLayers<0||cavityCapacityLayers<1||cavityCapacityLayers>POWDER_BLOCK_LAYERS
                ||maxTotalLayers<0)throw new IllegalArgumentException("invalid powder allocation");
        int remaining=Math.min(totalLayers,maxTotalLayers);
        if(remaining==0)return List.of();
        var result=new ArrayList<Integer>();
        int attached=Math.min(remaining,cavityCapacityLayers);result.add(attached);remaining-=attached;
        if(attached<cavityCapacityLayers)return List.copyOf(result);
        while(remaining>0) {
            int segment=Math.min(remaining,POWDER_BLOCK_LAYERS);result.add(segment);remaining-=segment;
        }
        return List.copyOf(result);
    }

    static boolean weatherMayMutate(boolean natural,boolean exactHost) {return natural&&exactHost;}

    /** Zero means retire the natural sidecar; player cover remains unchanged even after neighbour support changes. */
    static int maintainedLayers(int currentLayers,int capacityLayers,boolean natural) {
        if(currentLayers<1||capacityLayers<0)throw new IllegalArgumentException("invalid maintained cover depth");
        return natural?Math.min(currentLayers,capacityLayers):currentLayers;
    }
}
