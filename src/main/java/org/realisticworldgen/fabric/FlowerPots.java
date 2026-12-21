package org.realisticworldgen.fabric;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FlowerPotBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;

/** Decorative only. Vanilla handles insertion, removal and pick-block.
 * The potted block has no item of its own and is never a wild prospecting clue. */
final class FlowerPots {
    private FlowerPots() {}

    static void register() {
        for (var flower : SurfaceProspecting.Flower.values()) pot(IndicatorFlowers.block(flower));
        pot(VolcanoContent.FIREWEED);
        pot(SurfaceSixContent.HEATHER);
        pot(FynbosContent.ERICA);
        pot(FynbosContent.PROTEA);
        pot(WorldgenContent.FLOWERING_LILY_PAD);
    }

    private static void pot(Block plant) {
        var name = BuiltInRegistries.BLOCK.getKey(plant);
        var id = Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "potted_" + name.getPath());
        var properties = BlockBehaviour.Properties.ofFullCopy(Blocks.FLOWER_POT)
                .setId(ResourceKey.create(Registries.BLOCK, id));
        Registry.register(BuiltInRegistries.BLOCK, id, new FlowerPotBlock(plant, properties));
    }
}
