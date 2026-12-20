package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.fabricmc.fabric.api.registry.FlammableBlockRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LeafLitterBlock;
import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.level.storage.loot.providers.number.ints.ContextIntProviders;

public final class DecoContent {
    /** Flammability of the two litters, as leaf litter's: catch quickly, burn away fast. */
    static final int IGNITE_ODDS=60,BURN_ODDS=100;

    public static final class Deco {
        /** Dry, unlit lichen crust on bare stone: glow lichen's strength and sound, no light. */
        public static final RockLichenBlock ROCK_LICHEN=new RockLichenBlock(BlockBehaviour.Properties.of()
                .setId(blockKey("rock_lichen")).mapColor(MapColor.GLOW_LICHEN).noCollision().noOcclusion().strength(.2F)
                .sound(BlockSoundSets.GLOW_LICHEN).replaceable().pushReaction(PushReaction.POPPED));
        /** The strand line: dried kelp and weed, a flat litter of one to four segments. */
        public static final LeafLitterBlock BEACH_WRACK=new LeafLitterBlock(BlockBehaviour.Properties.of()
                .setId(blockKey("beach_wrack")).mapColor(MapColor.COLOR_BROWN).noCollision().noOcclusion().strength(0)
                .sound(BlockSoundSets.WET_GRASS).replaceable().ignitedByLava().pushReaction(PushReaction.POPPED));
        /** Small stones on a gravel bar, a moraine or a stony shore. */
        public static final LoosePebblesBlock LOOSE_PEBBLES=new LoosePebblesBlock(BlockBehaviour.Properties.of()
                .setId(blockKey("loose_pebbles")).mapColor(MapColor.STONE).noCollision().noOcclusion().strength(0)
                .sound(BlockSoundSets.GRAVEL).pushReaction(PushReaction.POPPED));
        /** Caddis cases on a river bed in shallow water: one to four tubes, wearing the look of the sand, gravel or black sand under them. */
        public static final CaddisBlock CADDIS_CASE=new CaddisBlock(BlockBehaviour.Properties.of()
                .setId(blockKey("caddis_case")).mapColor(MapColor.SAND).noCollision().noOcclusion().strength(0)
                .sound(BlockSoundSets.GRAVEL).pushReaction(PushReaction.POPPED));
        /** Dead sticks under a canopy and along a flood line, a flat litter of one to four segments. */
        public static final LeafLitterBlock FALLEN_BRANCHES=new LeafLitterBlock(BlockBehaviour.Properties.of()
                .setId(blockKey("fallen_branches")).mapColor(MapColor.WOOD).noCollision().noOcclusion().strength(0)
                .sound(BlockSoundSets.WOOD).replaceable().ignitedByLava().pushReaction(PushReaction.POPPED));
        /** Calcite spheres in a shallow drip pool. */
        public static final CavePearlsBlock CAVE_PEARLS=new CavePearlsBlock(BlockBehaviour.Properties.of()
                .setId(blockKey("cave_pearls")).mapColor(MapColor.QUARTZ).noCollision().noOcclusion().strength(.3F)
                .sound(BlockSoundSets.CALCITE).pushReaction(PushReaction.POPPED));

        private Deco() {}
    }

    private static Identifier id(String path) {return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path);}
    private static ResourceKey<Block> blockKey(String name) {return ResourceKey.create(Registries.BLOCK,id(name));}

    /** Registers a block and its block item; {@code compostable} lets the item go in a composter at leaf litter's chance. */
    private static BlockItem registerBlockItem(String name,Block block,boolean compostable) {
        Registry.register(BuiltInRegistries.BLOCK,id(name),block);
        var properties=new Item.Properties().setId(ResourceKey.create(Registries.ITEM,id(name))).useBlockDescriptionPrefix();
        if(compostable) properties=properties.compostable(ContextIntProviders.COMPOSTABLE_LOW);
        var item=new BlockItem(block,properties);
        Registry.register(BuiltInRegistries.ITEM,id(name),item);
        item.registerBlocks(Item.BY_BLOCK,item);
        return item;
    }

    private DecoContent() {}

    /** The litters catch fire like leaf litter. Fabric's registry hooks vanilla's fire block, which a plain unit-test bootstrap
     *  never applies (it throws {@code Not a hookable fire block}); in a running game it is, so the catch never fires there. */
    private static void registerFlammability() {
        try {
            FlammableBlockRegistry.getDefaultInstance().add(Deco.BEACH_WRACK,IGNITE_ODDS,BURN_ODDS);
            FlammableBlockRegistry.getDefaultInstance().add(Deco.FALLEN_BRANCHES,IGNITE_ODDS,BURN_ODDS);
        } catch(RuntimeException unhooked) {
            // test bootstrap only
        }
    }

    /** The five blocks, their items, the natural-blocks tab entries and the litters' flammability. Called beside
     *  {@code StreamLife.register()}. */
    static void register() {
        var lichen=registerBlockItem("rock_lichen",Deco.ROCK_LICHEN,false);
        var wrack=registerBlockItem("beach_wrack",Deco.BEACH_WRACK,true);
        var pebbles=registerBlockItem("loose_pebbles",Deco.LOOSE_PEBBLES,false);
        var branches=registerBlockItem("fallen_branches",Deco.FALLEN_BRANCHES,false);
        var pearls=registerBlockItem("cave_pearls",Deco.CAVE_PEARLS,false);
        var caddis=registerBlockItem("caddis_case",Deco.CADDIS_CASE,false);
        registerFlammability();
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.NATURAL_BLOCKS).register(entries->{
            entries.accept(lichen);entries.accept(wrack);entries.accept(pebbles);entries.accept(branches);entries.accept(pearls);entries.accept(caddis);
        });
    }
}
