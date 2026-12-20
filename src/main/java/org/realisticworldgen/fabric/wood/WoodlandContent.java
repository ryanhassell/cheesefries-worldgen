package org.realisticworldgen.fabric.wood;

import org.realisticworldgen.fabric.FoodRules;
import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.component.CookingFuel;
import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.properties.NoteBlockInstrument;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.level.storage.loot.providers.number.floats.ResolvableFloat;
import net.minecraft.world.level.storage.loot.providers.number.ints.ResolvableInt;
import org.realisticworldgen.fabric.RealisticWorldgen;
import org.realisticworldgen.fabric.mob.CanopyLife;

/** R303, R306, R307. What the living wood puts in the world: the hollow, the two litters animals leave, the squirrel's
 *  buried cache, and the three things a player gathers from all of it.
 *
 *  <h2>What each is worth (R302)</h2>
 *  <ul>
 *  <li>ACORNS and SPRUCE CONES come out of a squirrel's store in a hollow and out of its caches in the ground. Pushed into
 *      earth they are an oak and a spruce; an acorn is a mouthful of food besides, and a cone is good tinder.</li>
 *  <li>WOOD CHIPS come out of an old woodpecker nest and lie under a woodpecker's tree. They are the beaver's chips
 *      (R301, {@link org.realisticworldgen.fabric.WoodChipsBlock}) -- the same pale fresh wood from a bill as from teeth,
 *      so it is one block, written once -- and they burn.</li>
 *  <li>WOODPECKER EGGS come out of an occupied hollow, and are the framework's own egg with this bird's name and colour
 *      ({@link org.realisticworldgen.fabric.bird.BirdEggs}).</li>
 *  </ul> */
public final class WoodlandContent {
    private WoodlandContent() {}
    private static Identifier id(String path) {return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path);}
    private static ResourceKey<net.minecraft.world.level.block.Block> blockKey(String name) {return ResourceKey.create(Registries.BLOCK,id(name));}
    private static ResourceKey<Item> itemKey(String name) {return ResourceKey.create(Registries.ITEM,id(name));}

    /** R303. A hollow is a log with a hole in it and is exactly as hard, as flammable and as loud as the log. */
    public static final TreeHollowBlock TREE_HOLLOW=new TreeHollowBlock(BlockBehaviour.Properties.of()
            .setId(blockKey("tree_hollow")).mapColor(MapColor.WOOD).instrument(NoteBlockInstrument.BASS)
            .strength(2.0F).sound(BlockSoundSets.WOOD).ignitedByLava());
    /** R306. The stripped scales of a squirrel's cones beside the stump it eats them on. */
    public static final LitterBlock CONE_MIDDEN=new LitterBlock(BlockBehaviour.Properties.of()
            .setId(blockKey("cone_midden")).mapColor(MapColor.TERRACOTTA_BROWN).strength(.1F).noOcclusion()
            .sound(BlockSoundSets.AZALEA_LEAVES).pushReaction(PushReaction.POPPED).ignitedByLava().replaceable());
    /** R306. One buried nut. */
    public static final NutCacheBlock NUT_CACHE=new NutCacheBlock(BlockBehaviour.Properties.of()
            .setId(blockKey("nut_cache")).mapColor(MapColor.DIRT).instabreak().noOcclusion().noCollision()
            .sound(BlockSoundSets.ROOTED_DIRT).randomTicks().pushReaction(PushReaction.POPPED));

    /** R307, R401. A woodpecker's sap well on a living trunk: no collision, the bark's own sound, gone with the tree. */
    public static final SapWellBlock SAP_WELL=new SapWellBlock(BlockBehaviour.Properties.of()
            .setId(blockKey("sap_well")).mapColor(MapColor.WOOD).strength(.4F).noOcclusion().noCollision()
            .sound(BlockSoundSets.WOOD).randomTicks().pushReaction(PushReaction.POPPED));

    /** An acorn: a mouthful, and an oak. Bitter raw, which is why it is so little. */
    public static final NutItem ACORN=new NutItem(Wood.Nut.ACORN,new Item.Properties().setId(itemKey("acorn"))
            .food(FoodRules.plain(1, .1F)));
    /** A spruce cone: a spruce, and tinder. A cone burns about as long as two sticks. */
    public static final NutItem SPRUCE_CONE=new NutItem(Wood.Nut.CONE,new Item.Properties().setId(itemKey("spruce_cone"))
            .component(DataComponents.COOKING_FUEL,new CookingFuel(new ResolvableInt.Constant(200),new ResolvableFloat.Constant(1F))));

    public static void register() {
        Registry.register(BuiltInRegistries.BLOCK,id("tree_hollow"),TREE_HOLLOW);
        Registry.register(BuiltInRegistries.BLOCK,id("cone_midden"),CONE_MIDDEN);
        Registry.register(BuiltInRegistries.BLOCK,id("nut_cache"),NUT_CACHE);
        Registry.register(BuiltInRegistries.BLOCK,id("sap_well"),SAP_WELL);
        var hollow=blockItem("tree_hollow",TREE_HOLLOW,new Item.Properties());
        var well=blockItem("sap_well",SAP_WELL,new Item.Properties());
        var midden=blockItem("cone_midden",CONE_MIDDEN,new Item.Properties());
        Registry.register(BuiltInRegistries.ITEM,id("acorn"),ACORN);
        Registry.register(BuiltInRegistries.ITEM,id("spruce_cone"),SPRUCE_CONE);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.NATURAL_BLOCKS).register(entries->{
            entries.accept(hollow);entries.accept(well);entries.accept(midden);
        });
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.FOOD_AND_DRINKS).register(entries->entries.accept(ACORN));
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.INGREDIENTS).register(entries->entries.accept(SPRUCE_CONE));
        wireCanopy();
    }

    /** R401. THE SUGAR GLIDER'S TWO SEAMS, filled. The glider was written against {@link CanopyLife} before the hollows
     *  and the woodpecker existed, each seam answering "nothing here" and the glider falling back on a leaf nest in a
     *  fork and on blossom. These four lines are the whole of wiring it to the real thing: from here every glider dens
     *  in a REAL HOLLOW and drinks at a REAL SAP WELL a woodpecker drilled, and nothing in the glider changed.
     *
     *  A hollow is offered only if it is open, has no clutch in it, no other tenant has told the wood it lives there, and
     *  no woodpecker is sitting a finished nest in it -- which is R401's "competes with the woodpecker for them", from
     *  the hollow's side. A well is offered only while it is RUNNING: the glider's contract is never to be sent to a dry
     *  one, because standing at a dry hole is the one thing it must never be seen doing. */
    static void wireCanopy() {
        CanopyLife.hollows((level,from,radius)->WoodIndex.nearest(level,from,Math.min(radius,24),WoodIndex.Kind.HOLLOW,
                pos->offered(level,pos)));
        CanopyLife.den((level,hollow,count)->WoodIndex.tenants(level,hollow,count));
        CanopyLife.sapWells((level,from,radius)->WoodIndex.nearest(level,from,Math.min(radius,24),WoodIndex.Kind.WELL,
                pos->SapWellBlock.running(level.getBlockState(pos))));
        CanopyLife.drank((level,well)->SapWellBlock.drink(level,well));
    }
    /** Whether a hollow is free for a new tenant. */
    static boolean offered(net.minecraft.world.level.Level level,net.minecraft.core.BlockPos pos) {
        var state=level.getBlockState(pos);
        if(!TreeHollowBlock.vacant(state)||WoodIndex.tenants(level,pos)>0) return false;
        if(state.getValue(TreeHollowBlock.HELD)!=TreeHollowBlock.Held.CHIPS) return true;
        // A bed of chips with a woodpecker at it is a nest about to be laid in, not an empty hole.
        return !org.realisticworldgen.fabric.AnimalHabitats.current().nestingWoodpecker(level,pos);
    }
    private static BlockItem blockItem(String name,net.minecraft.world.level.block.Block block,Item.Properties properties) {
        var item=new BlockItem(block,properties.setId(itemKey(name)).useBlockDescriptionPrefix());
        Registry.register(BuiltInRegistries.ITEM,id(name),item);
        item.registerBlocks(Item.BY_BLOCK,item);
        return item;
    }
}
