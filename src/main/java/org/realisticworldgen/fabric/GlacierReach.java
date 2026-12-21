package org.realisticworldgen.fabric;

import java.util.List;
import org.jspecify.annotations.Nullable;
import org.realisticworldgen.planet.GlacierCaveBranches;
import org.realisticworldgen.planet.GlacierCaves;
import org.realisticworldgen.planet.Glaciers;
import org.realisticworldgen.planet.PlanetModel;

/** The two meltwater inventories used by terrain. Firn cavities have separate eligibility and no
 *  conduit blocks, so this is not a filter for glacier ice, surface biomes or the cave census. */
record GlacierReach(GlacierCaves caves,GlacierCaveBranches branches) {
    @FunctionalInterface interface Tongues {
        List<Glaciers.Tongue> near(int minX,int minZ,int maxX,int maxZ);
    }

    /** Every owned cell, including the branch bed, requires Glaciers.at to return its tongue.
     *  That lookup uses the exact tongue boxes. Tidewater tongues cannot have parent conduits,
     *  and every branch requires a parent. Include a chunk of margin for adjacent repair work. */
    static boolean possible(Tongues tongues,int x,int z) {
        for(var tongue:tongues.near(x-16,z-16,x+31,z+31)) if(!tongue.tidewater()) return true;
        return false;
    }

    static @Nullable GlacierReach nearby(PlanetModel model,int x,int z) {
        // Reject before entering any construction flight, even while another region needs real ice.
        if(!possible(Glaciers.of(model)::near,x,z)) return null;
        // The first interested worker builds inline. Neither Core constructor calls this adapter
        // or needs another chunk task. A failed construction stays retryable in the model cache.
        return model.deriveOnce(GlacierReach.class,
                ()->new GlacierReach(GlacierCaves.of(model),GlacierCaveBranches.of(model)));
    }
}
