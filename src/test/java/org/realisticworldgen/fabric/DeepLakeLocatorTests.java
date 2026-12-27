package org.realisticworldgen.fabric;

import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderOwner;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.biome.Biome;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DeepLakeLocatorTests {
    private static final Identifier LAKE = Identifier.parse("realistic_worldgen:deep_cave_lake");
    private static Holder<Biome> lake, other;

    @BeforeAll static void start() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var owner = new HolderOwner<Biome>() {};
        lake = Holder.Reference.createStandAlone(owner, ResourceKey.create(Registries.BIOME, LAKE));
        other = Holder.Reference.createStandAlone(owner,
                ResourceKey.create(Registries.BIOME, Identifier.parse("minecraft:snowy_taiga")));
    }

    // Small 1. Both banks straddle a zoom boundary, in opposite directions.
    @Test void rejectTaigaFeetEvenInsideALakeQuart() {
        var claim = PlanetSites.deepLakeClaim(1, (x,y,z) ->
                x == (-4760 >> 2) && y == (85 >> 2) && z == (-5733 >> 2) ? lake : other, LAKE);
        assertTrue(claim.at(-4760 >> 2, 85 >> 2, -5733 >> 2));
        assertFalse(claim.atBlock(-4760, 85, -5733));
    }

    @Test void keepTheRealLakeEvenOutsideItsRawQuart() {
        var claim = PlanetSites.deepLakeClaim(1, (x,y,z) ->
                x == (-3474 >> 2) && y == (67 >> 2) && z == (5691 >> 2) ? other : lake, LAKE);
        assertFalse(claim.at(-3474 >> 2, 67 >> 2, 5691 >> 2));
        assertTrue(claim.atBlock(-3474, 67, 5691));
    }
}
