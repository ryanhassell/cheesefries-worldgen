package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;

/** CP-I. The cluster grows on a sturdy face. Placement in caves belongs to the formation pass. */
public final class CavePurposeContent {
    private CavePurposeContent() {}

    private static final Identifier CLUSTER = Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "rock_crystal_cluster");
    private static final Identifier SHARD = Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "rock_crystal_shard");

    public static final MineralClusterBlock ROCK_CRYSTAL_CLUSTER = new MineralClusterBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK, CLUSTER)).mapColor(MapColor.QUARTZ).forceSolidOn().noOcclusion()
            .sound(BlockSoundSets.AMETHYST_CLUSTER).strength(.4F).pushReaction(PushReaction.POPPED));
    public static final Item ROCK_CRYSTAL_SHARD = new Item(new Item.Properties().setId(ResourceKey.create(Registries.ITEM, SHARD)));

    private static final Identifier RIND = Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "geode_rind");
    private static final Identifier AGATE = Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "banded_agate");
    public static final Block GEODE_RIND = new Block(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK, RIND))
            .mapColor(MapColor.TERRACOTTA_WHITE).strength(1.5F).sound(BlockSoundSets.CALCITE).requiresCorrectToolForDrops());
    public static final Block BANDED_AGATE = new Block(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK, AGATE))
            .mapColor(MapColor.TERRACOTTA_ORANGE).strength(1.5F).sound(BlockSoundSets.AMETHYST_BLOCK).requiresCorrectToolForDrops());

    private static void registerStone(Identifier id, Block block) {
        Registry.register(BuiltInRegistries.BLOCK, id, block);
        var item = new BlockItem(block, new Item.Properties().setId(ResourceKey.create(Registries.ITEM, id)).useBlockDescriptionPrefix());
        Registry.register(BuiltInRegistries.ITEM, id, item);
        item.registerBlocks(Item.BY_BLOCK, item);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.NATURAL_BLOCKS).register(entries -> entries.accept(item));
    }

    static void register() {
        Registry.register(BuiltInRegistries.BLOCK, CLUSTER, ROCK_CRYSTAL_CLUSTER);
        var cluster = new BlockItem(ROCK_CRYSTAL_CLUSTER, new Item.Properties()
                .setId(ResourceKey.create(Registries.ITEM, CLUSTER)).useBlockDescriptionPrefix());
        Registry.register(BuiltInRegistries.ITEM, CLUSTER, cluster);
        cluster.registerBlocks(Item.BY_BLOCK, cluster);
        Registry.register(BuiltInRegistries.ITEM, SHARD, ROCK_CRYSTAL_SHARD);
        registerStone(RIND, GEODE_RIND);
        registerStone(AGATE, BANDED_AGATE);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.NATURAL_BLOCKS).register(entries -> entries.accept(cluster));
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.INGREDIENTS).register(entries -> entries.accept(ROCK_CRYSTAL_SHARD));
    }
}
