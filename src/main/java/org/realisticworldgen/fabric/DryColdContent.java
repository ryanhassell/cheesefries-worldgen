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
import net.minecraft.world.level.block.state.properties.NoteBlockInstrument;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;

import java.util.List;

/** R479 to R485: seven blocks for places the planet already has, each a material or a growth nothing vanilla is honest
 *  to (R225), and each laid where the model's own fields say its cause is ({@link DryColdDecoration}).
 *
 *  <ul>
 *  <li>{@link #FULGURITE} (R479): the branching tube of sand fused to glass along a lightning strike's path, buried in dune sand where storms reach.</li>
 *  <li>{@link #VARNISHED_ROCK} (R480): a hyperarid cliff face glazed dark and glossy in streaks down from its lip.</li>
 *  <li>{@link #PENITENTE} (R481): the knife-blade snow spikes of a high, dry, sunlit snowfield.</li>
 *  <li>{@link #FROST_FLOWER} (R482): the feathery crystals that grow on fresh ice on a cold, clear night.</li>
 *  <li>{@link #BRINICLE} (R483): the ice stalactite of sinking brine under sea ice, freezing what it touches.</li>
 *  <li>{@link #STROMATOLITE} (R484): the laminated living-rock mounds of warm hypersaline shallows.</li>
 *  <li>{@link #COQUINA} (R485): beach rock made of cemented shells, in the intertidal band of warm coasts.</li>
 *  </ul>
 *  Registered from {@link WorldgenContent#register} with the rest, so the test bootstrap, which reopens the frozen
 *  registries for exactly that call, gets them too. */
public final class DryColdContent {
    private DryColdContent() {}
    private static Identifier id(String path) {return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path);}
    private static BlockBehaviour.Properties props(String name) {
        return BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id(name)));
    }

    /** R479. Glass: fragile (a tube a finger thick), ringing as the glass it is, and set loose by a piston. A connecting tube ({@link FulguriteBlock}). */
    public static final FulguriteBlock FULGURITE=new FulguriteBlock(props("fulgurite")
            .mapColor(MapColor.SAND).sound(BlockSoundSets.GLASS).strength(.3F).noOcclusion().pushReaction(PushReaction.POPPED));
    /** R480. The country's rock under its varnish: stone's hardness, stone's tool, stone's sound. */
    public static final Block VARNISHED_ROCK=new Block(props("varnished_rock")
            .mapColor(MapColor.TERRACOTTA_BLACK).instrument(NoteBlockInstrument.BASEDRUM).sound(BlockSoundSets.STONE)
            .strength(1.5F,6F).requiresCorrectToolForDrops());
    /** R481. Hard névé: packed snow's hardness, taken by a shovel, melting under a lamp. */
    public static final PenitenteBlock PENITENTE=new PenitenteBlock(props("penitente")
            .mapColor(MapColor.SNOW).sound(BlockSoundSets.SNOW).strength(.4F).noOcclusion().randomTicks()
            .requiresCorrectToolForDrops().pushReaction(PushReaction.POPPED));
    /** R482. Crystals a millimetre thick: no collision, gone at a touch, and ticking to melt and to grow. */
    public static final FrostFlowerBlock FROST_FLOWER=new FrostFlowerBlock(props("frost_flower")
            .mapColor(MapColor.SNOW).sound(BlockSoundSets.POWDER_SNOW).noCollision().instabreak().noOcclusion()
            .randomTicks().replaceable().pushReaction(PushReaction.POPPED));
    /** R483. Sea ice grown round a falling thread of brine: brittle, ringing like glass, and set loose by a piston. */
    public static final BrinicleBlock BRINICLE=new BrinicleBlock(props("brinicle")
            .mapColor(MapColor.ICE).sound(BlockSoundSets.GLASS).strength(.5F).noOcclusion()
            .dynamicShape().pushReaction(PushReaction.POPPED));
    /** R484. Carbonate grown by a mat of cyanobacteria: a soft limestone. */
    public static final StromatoliteBlock STROMATOLITE=new StromatoliteBlock(props("stromatolite")
            .mapColor(MapColor.TERRACOTTA_BROWN).instrument(NoteBlockInstrument.BASEDRUM).sound(BlockSoundSets.CALCITE)
            .strength(1.2F,5F).requiresCorrectToolForDrops());
    /** R485. A weakly cemented shell hash: softer than stone, calcite's ring. */
    public static final Block COQUINA=new Block(props("coquina")
            .mapColor(MapColor.SAND).instrument(NoteBlockInstrument.BASEDRUM).sound(BlockSoundSets.CALCITE)
            .strength(1.0F,4F).requiresCorrectToolForDrops());

    static void register() {
        var items=List.of(block("fulgurite",FULGURITE),block("varnished_rock",VARNISHED_ROCK),block("penitente",PENITENTE),
                block("frost_flower",FROST_FLOWER),block("brinicle",BRINICLE),block("stromatolite",STROMATOLITE),
                block("coquina",COQUINA));
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.NATURAL_BLOCKS).register(entries->items.forEach(entries::accept));
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.BUILDING_BLOCKS).register(entries->{
            entries.accept(items.get(1));entries.accept(items.get(6));
        });
    }
    private static BlockItem block(String name,Block block) {
        Registry.register(BuiltInRegistries.BLOCK,id(name),block);
        var item=new BlockItem(block,new Item.Properties().setId(ResourceKey.create(Registries.ITEM,id(name))).useBlockDescriptionPrefix());
        Registry.register(BuiltInRegistries.ITEM,id(name),item);item.registerBlocks(Item.BY_BLOCK,item);
        return item;
    }
}
