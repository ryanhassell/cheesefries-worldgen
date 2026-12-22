package org.realisticworldgen.fabric;

import net.minecraft.resources.Identifier;

/** MU-13. Only called in the water-at-eyes branch of Player.getDestroySpeed. */
public final class BronzeMining {
    private BronzeMining() {}

    private static final Identifier PICK=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"bronze_pickaxe");
    private static final Identifier SHOVEL=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"bronze_shovel");

    public static double submergedFactor(Identifier selected,double factor) {
        // Aqua Affinity has already brought the vanilla factor to 1. Preserve stronger effects and a disabled multiplier.
        if(factor>0&&factor<1&&(PICK.equals(selected)||SHOVEL.equals(selected))) return 1;
        return factor;
    }
}
