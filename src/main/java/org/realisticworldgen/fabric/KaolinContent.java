package org.realisticworldgen.fabric;

import java.util.List;
import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import org.realisticworldgen.fabric.ageing.ShapeSet;

/** NO-7c. Shovel-dug white clay and its two fired finishes. */
final class KaolinContent {
    private KaolinContent() {}

    private static ShapeSet family(String name, boolean fired) {
        var key = ResourceKey.create(Registries.BLOCK, Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, name));
        var props = BlockBehaviour.Properties.of().setId(key).mapColor(MapColor.QUARTZ);
        if (fired) props.strength(1.25F, 4.2F).sound(BlockSoundSets.STONE).requiresCorrectToolForDrops();
        else props.strength(.6F).sound(BlockSoundSets.GRAVEL);
        return ShapeSet.build(name, new Block(props), true);
    }

    static final List<ShapeSet> SETS = List.of(family("kaolin", false), family("polished_kaolin", true),
            family("kaolin_bricks", true));
    static final Block KAOLIN = SETS.getFirst().baseBlock;

    static void register() {
        for (var set : SETS) {
            WorldgenContent.registerBlockItem(set.base, set.baseBlock);
            WorldgenContent.registerBlockItem(set.base + "_slab", set.slab);
            WorldgenContent.registerBlockItem(set.base + "_stairs", set.stairs);
            WorldgenContent.registerBlockItem(set.base + "_wall", set.wall);
        }
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.NATURAL_BLOCKS).register(tab -> tab.accept(KAOLIN));
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.BUILDING_BLOCKS).register(tab -> {
            for (var set : SETS) {
                tab.accept(set.baseBlock);
                tab.accept(set.slab);
                tab.accept(set.stairs);
                tab.accept(set.wall);
            }
        });
    }
}
