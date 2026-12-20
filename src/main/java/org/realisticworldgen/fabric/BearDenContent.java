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
import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.world.level.block.sounds.BlockSoundSet;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;

/** BD-5 (BEAR-DENS 4.3). The BLOCKS OF A BEAR'S DEN: the bed (plain bedding: the bears are real entities, there is no den block, user 2026-10-19), the
 *  loose things a bear leaves lying about (bones, fish bones, fur, a berry stain, an antler shed) and the rakes it cuts into
 *  its rock. Every one is made of vanilla pixels in the block texture standard and none of them is a carcass: bones are
 *  LOOSE SCATTERED sticks only (BEAR-DENS 4.1).
 *
 *  Registration only, in the usual content pattern; {@link WorldgenContent#register()} calls {@link #register()}. */
public final class BearDenContent {
    private BearDenContent() {}
    private static Identifier id(String path) {return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path);}
    private static BlockBehaviour.Properties props(String name) {
        return BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id(name)));
    }
    /** The common shape of a loose decal: no collision, no occlusion, gone in one hit, and it pops if its floor does. */
    private static BlockBehaviour.Properties decal(String name,MapColor color,ResourceKey<BlockSoundSet> sound) {
        return props(name).mapColor(color).instabreak().noCollision().noOcclusion().sound(sound)
                .pushReaction(PushReaction.POPPED);
    }

    /** The bed: dry grass, leaves and moss over packed earth. Flammable like a hay bale. */
    public static final Block DEN_BEDDING=new Block(props("den_bedding").mapColor(MapColor.DIRT).strength(.4F)
            .sound(BlockSoundSets.GRASS).ignitedByLava());

    public static final DenScatterBlock SCATTERED_BONES=new DenScatterBlock(
            decal("scattered_bones",MapColor.TERRACOTTA_WHITE,BlockSoundSets.BONE_BLOCK));
    public static final DenScatterBlock FISH_BONES=new DenScatterBlock(
            decal("fish_bones",MapColor.TERRACOTTA_WHITE,BlockSoundSets.BONE_BLOCK));
    public static final DenScatterBlock FUR_TUFTS=new DenScatterBlock(
            decal("fur_tufts",MapColor.COLOR_BROWN,BlockSoundSets.WOOL));
    public static final DenScatterBlock BERRY_STAIN=new DenScatterBlock.Three(
            decal("berry_stain",MapColor.COLOR_RED,BlockSoundSets.SWEET_BERRY_BUSH));
    public static final DenScatterBlock ANTLER_SHED=new DenScatterBlock.Two(
            decal("antler_shed",MapColor.TERRACOTTA_WHITE,BlockSoundSets.BONE_BLOCK));
    /** The rakes in a den's rock. */
    public static final RockScratchesBlock ROCK_SCRATCHES=new RockScratchesBlock(
            props("rock_scratches").mapColor(MapColor.STONE).instabreak().noCollision().noOcclusion()
                    .sound(BlockSoundSets.STONE).pushReaction(PushReaction.POPPED));

    /** The ids in creative-tab order, for tests that walk every block of the family. */
    public static final String[] IDS={"den_bedding","scattered_bones","fish_bones","fur_tufts","berry_stain",
            "antler_shed","rock_scratches"};

    private static BlockItem registerBlockItem(String name,Block block) {
        Registry.register(BuiltInRegistries.BLOCK,id(name),block);
        var item=new BlockItem(block,new Item.Properties().setId(ResourceKey.create(Registries.ITEM,id(name))).useBlockDescriptionPrefix());
        Registry.register(BuiltInRegistries.ITEM,id(name),item);item.registerBlocks(Item.BY_BLOCK,item);
        return item;
    }

    // The den archaeology table also drops these items on planets without Mobs.
    public static final Item BEAR_HIDE=new Item(new Item.Properties()
            .setId(ResourceKey.create(Registries.ITEM,id("bear_hide"))));
    public static final Item BEAR_FAT=new Item(new Item.Properties()
            .setId(ResourceKey.create(Registries.ITEM,id("bear_fat"))));
    /** Ticks a piece of rendered fat burns: 900, which is four and a half items smelted. Coal is 1600 for eight items;
     *  this is worse per item than coal and far better than anything else an animal gives, which is the right place for
     *  it -- a reason to hunt, not a reason to stop mining. */
    public static final int RENDERED_BURN=900;
    /** The long-burning fuel R304 asks for. */
    public static final Item RENDERED_BEAR_FAT=new Item(new Item.Properties()
            .setId(ResourceKey.create(Registries.ITEM,id("rendered_bear_fat")))
            // R267. 26.3 carries a fuel's burn time on the item as the minecraft:cooking_fuel component; Fabric dropped
            // the FuelValueEvents builder this used. Same RENDERED_BURN ticks, at the ordinary smelting speed.
            .component(net.minecraft.core.component.DataComponents.COOKING_FUEL,
                    new net.minecraft.world.item.component.CookingFuel(
                            new net.minecraft.world.level.storage.loot.providers.number.ints.ResolvableInt.Constant(RENDERED_BURN),
                            new net.minecraft.world.level.storage.loot.providers.number.floats.ResolvableFloat.Constant(1F))));

    static void register() {
        Registry.register(BuiltInRegistries.ITEM,id("bear_hide"),BEAR_HIDE);
        Registry.register(BuiltInRegistries.ITEM,id("bear_fat"),BEAR_FAT);
        Registry.register(BuiltInRegistries.ITEM,id("rendered_bear_fat"),RENDERED_BEAR_FAT);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.INGREDIENTS).register(entries->{
            entries.accept(BEAR_HIDE);entries.accept(BEAR_FAT);entries.accept(RENDERED_BEAR_FAT);
        });
        var bedding=registerBlockItem("den_bedding",DEN_BEDDING);
        var bones=registerBlockItem("scattered_bones",SCATTERED_BONES);
        var fish=registerBlockItem("fish_bones",FISH_BONES);
        var fur=registerBlockItem("fur_tufts",FUR_TUFTS);
        var berry=registerBlockItem("berry_stain",BERRY_STAIN);
        var antler=registerBlockItem("antler_shed",ANTLER_SHED);
        var scratches=registerBlockItem("rock_scratches",ROCK_SCRATCHES);
        // Hay burns at 60/20; the bed is the same stuff.
        try {FlammableBlockRegistry.getDefaultInstance().add(DEN_BEDDING,60,20);}
        catch(RuntimeException noFire) {/* the unit-test bootstrap has no hooked fire block; in game fire is always hooked */}
        // Beside the claw marks (natural blocks).
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.NATURAL_BLOCKS).register(entries->{
            entries.accept(bedding);entries.accept(bones);entries.accept(fish);entries.accept(fur);
            entries.accept(berry);entries.accept(antler);entries.accept(scratches);
        });
    }
}
