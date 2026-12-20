package org.realisticworldgen.fabric.bird;

import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import org.realisticworldgen.fabric.RealisticWorldgen;

/** R336, R366. What the bird framework puts in the world: the nest and the egg that goes in it.
 *
 *  ONE EGG ITEM, AND IT CARRIES A SPECIES. The framework first shipped an anonymous egg and wrote down that it owed
 *  one: "eggs do not yet carry a species, which R337's cuckoo will need". {@link BirdEggs} is that debt paid, and it
 *  is still one item -- the species is a data component on the stack and a property on the nest, and the colour is a
 *  tint over one authored grey egg, so the gannet, the pelican, the penguin and the cuckoo cost a line of an enum
 *  each rather than an item, a texture, a model and a loot table each. */
public final class BirdContent {
    private BirdContent() {}
    private static Identifier id(String path) {return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path);}

    /** R336, R225. The nest: soft, instantly broken, no collision, and the sound of leaves, because every kind of it
     *  is made of stuff a bird carried there. */
    public static final BirdNestBlock BIRD_NEST=new BirdNestBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("bird_nest")))
            .mapColor(MapColor.WOOD).instabreak().noOcclusion().noCollision()
            .sound(BlockSoundSets.AZALEA_LEAVES).pushReaction(PushReaction.POPPED));
    /** BN-8. The burrow: a bank block carved by a kingfisher or a burrowing owl. Dirt's hardness and blast resistance and
     *  its (gravel) sound; mined, it drops the earth it was dug in. It has no item of its own. */
    public static final BirdBurrowBlock BIRD_BURROW=new BirdBurrowBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("bird_burrow")))
            .mapColor(MapColor.DIRT).strength(.5F).sound(BlockSoundSets.GRAVEL));
    /** BN-8. The swiftlet's saliva cup glued to a cave wall: soft, instantly broken, no collision. */
    public static final WallNestBlock WALL_NEST=new WallNestBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("wall_nest")))
            .mapColor(MapColor.TERRACOTTA_WHITE).instabreak().noOcclusion().noCollision()
            .sound(BlockSoundSets.BONE_BLOCK).pushReaction(PushReaction.POPPED));
    /** R336's egg: what a player takes out of a nest, and {@link BirdEggs#SPECIES} says whose it is. It is authored in
     *  a neutral grey so the species' own shell colour tints it; an egg with no species on it is a heron's. */
    public static final Item BIRD_EGG=new Item(new Item.Properties()
            .setId(ResourceKey.create(Registries.ITEM,id("bird_egg"))).stacksTo(16));

    public static void register() {
        Registry.register(BuiltInRegistries.BLOCK,id("bird_nest"),BIRD_NEST);
        var nest=new BlockItem(BIRD_NEST,new Item.Properties()
                .setId(ResourceKey.create(Registries.ITEM,id("bird_nest"))).useBlockDescriptionPrefix());
        Registry.register(BuiltInRegistries.ITEM,id("bird_nest"),nest);
        nest.registerBlocks(Item.BY_BLOCK,nest);
        Registry.register(BuiltInRegistries.BLOCK,id("bird_burrow"),BIRD_BURROW);
        Registry.register(BuiltInRegistries.BLOCK,id("wall_nest"),WALL_NEST);
        var cup=new BlockItem(WALL_NEST,new Item.Properties()
                .setId(ResourceKey.create(Registries.ITEM,id("wall_nest"))).useBlockDescriptionPrefix());
        Registry.register(BuiltInRegistries.ITEM,id("wall_nest"),cup);
        cup.registerBlocks(Item.BY_BLOCK,cup);
        Registry.register(BuiltInRegistries.ITEM,id("bird_egg"),BIRD_EGG);
        // R337. Whose egg it is, registered before anything can lay one.
        BirdEggs.register();
        // BN-9. A claimed burrow never ages or collapses: the nest claims are what the burrow block asks.
        NestClaims.install();
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.NATURAL_BLOCKS).register(entries->{entries.accept(nest);entries.accept(cup);});
        // One egg a species, so the creative menu shows what a player will actually find in a nest rather than one
        // anonymous egg with a component a player cannot set.
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.INGREDIENTS).register(entries->{
            for(var species:BirdEggs.Species.values()) entries.accept(BirdEggs.egg(species));
        });
    }
}
