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

/** Shell beds and shell crafting are shared with beach generation. */
public final class SeaOtterContent {
    private SeaOtterContent() {}
    private static Identifier id(String path) {return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path);}

    /** R296, R225. The shells on the floor under a raft and in the shallows beside it ({@link SeaShellsBlock}): pale, breaks
     *  at once, no collision, a shell's own brittle rattle borrowed from bone (nothing vanilla sounds like shell, and bone
     *  is the closest honest thing there is). */
    public static final SeaShellsBlock SEA_SHELLS=new SeaShellsBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("sea_shells")))
            .mapColor(MapColor.SAND).instabreak().noOcclusion().noCollision().sound(BlockSoundSets.BONE_BLOCK).pushReaction(PushReaction.POPPED));
    /** R296, R225. Shell-sand path ({@link ShellSandPathBlock}): pale, hard, and laid rather than found. */
    public static final ShellSandPathBlock SHELL_SAND_PATH=new ShellSandPathBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("shell_sand_path")))
            .mapColor(MapColor.SAND).strength(.6F).sound(BlockSoundSets.SAND));

    /** R296, R302, the use. One empty shell, picked up off the floor or off the beach. Three of anything made of shell take
     *  one, which is bone's own ratio. */
    public static final Item SEA_SHELL=new Item(new Item.Properties()
            .setId(ResourceKey.create(Registries.ITEM,id("sea_shell"))));
    /** R296. Shell meal ({@link ShellMealItem}): a fertiliser, exactly as bone meal is. */
    public static final Item SHELL_MEAL=new ShellMealItem(new Item.Properties()
            .setId(ResourceKey.create(Registries.ITEM,id("shell_meal"))));

    static void register() {
        Registry.register(BuiltInRegistries.ITEM,id("sea_shell"),SEA_SHELL);
        Registry.register(BuiltInRegistries.ITEM,id("shell_meal"),SHELL_MEAL);
        var shells=block("sea_shells",SEA_SHELLS);
        var path=block("shell_sand_path",SHELL_SAND_PATH);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.NATURAL_BLOCKS).register(entries->entries.accept(shells));
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.BUILDING_BLOCKS).register(entries->entries.accept(path));
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.INGREDIENTS).register(entries->{
            entries.accept(SEA_SHELL);entries.accept(SHELL_MEAL);
        });
    }
    private static BlockItem block(String name,Block block) {
        Registry.register(BuiltInRegistries.BLOCK,id(name),block);
        var item=new BlockItem(block,new Item.Properties().setId(ResourceKey.create(Registries.ITEM,id(name))).useBlockDescriptionPrefix());
        Registry.register(BuiltInRegistries.ITEM,id(name),item);item.registerBlocks(Item.BY_BLOCK,item);
        return item;
    }
}
