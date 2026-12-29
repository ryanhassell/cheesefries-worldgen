package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.particle.v1.FabricParticleTypes;
import net.minecraft.core.particles.SimpleParticleType;
import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.util.ColorRGBA;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BrushableBlock;
import net.minecraft.world.level.block.entity.BlockEntityTypes;
import net.fabricmc.fabric.api.object.builder.v1.block.entity.FabricBlockEntityType;
import net.minecraft.world.level.block.SandBlock;
import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.TransparentBlock;
import org.realisticworldgen.planet.Sands;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;

public final class WorldgenContent {
    private WorldgenContent() {}
    private static final Identifier PILE_ID=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"salt_pile");
    private static final Identifier SALT_ID=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"salt");
    public static final SaltPileBlock SALT_PILE=new SaltPileBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,PILE_ID)).mapColor(MapColor.SNOW)
            .strength(.15F).sound(BlockSoundSets.SAND).noOcclusion().pushReaction(PushReaction.POPPED));
    public static final BlockItem SALT=new SaltItem(SALT_PILE,new Item.Properties()
            .setId(ResourceKey.create(Registries.ITEM,SALT_ID)).useItemDescriptionPrefix());
    public static final GlowWormBlock GLOW_WORMS=new GlowWormBlock(properties("glow_worms")
            .instabreak().sound(BlockSoundSets.CAVE_VINES).noCollision().noOcclusion());// no light: the glow is drawn emissive
    /** The three stages of a glowing drop falling from a glow-worm thread: it hangs, falls, and lies briefly where it
     *  lands. Registered here because the registry is shared; drawn by the client's GlowWormDripParticle. */
    public static final SimpleParticleType GLOW_WORM_DRIP_HANG=FabricParticleTypes.simple(),
            GLOW_WORM_DRIP_FALL=FabricParticleTypes.simple(),GLOW_WORM_DRIP_LAND=FabricParticleTypes.simple();
    /** R203. Tufa: porous spring-deposited limestone. Calcite is the nearest vanilla block and is the wrong rock, a
     *  crystalline vein mineral, smooth and white; tufa is knobbly, pitted and cream-tan, so it is its own block.
     *  Softer than stone because it is mostly pore space, and it sounds like the calcite it is made of. */
    /** Duckweed on calm river water. Instant to break, no collision, broken by pistons; randomly ticked, because the film washes out and creeps (RL-11, {@link DuckweedLife}). */
    public static final DuckweedBlock DUCKWEED=new DuckweedBlock(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id("duckweed")))
            .mapColor(MapColor.PLANT).instabreak().sound(BlockSoundSets.LILY_PAD).noOcclusion().noCollision().randomTicks().pushReaction(PushReaction.POPPED));
    /** Flowering pads use vanilla lily pad collision and need no seasonal random ticks. */
    public static final FloweringLilyPadBlock FLOWERING_LILY_PAD=new FloweringLilyPadBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("flowering_lily_pad")))
            .mapColor(MapColor.PLANT).instabreak().sound(BlockSoundSets.LILY_PAD).noOcclusion()
            .pushReaction(PushReaction.POPPED));
    public static final Block TUFA=new Block(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id("tufa")))
            .mapColor(MapColor.TERRACOTTA_WHITE).sound(BlockSoundSets.CALCITE).strength(.9F,3F).requiresCorrectToolForDrops()
            .instrument(net.minecraft.world.level.block.state.properties.NoteBlockInstrument.BASEDRUM));
    /** R229. A spring vent in a soda lake's bed: tufa round an orifice the water comes up through. Its own block, as tufa's
     *  hardness and sound, that drops plain tufa unless taken with Silk Touch. */
    public static final TufaVentBlock TUFA_VENT=new TufaVentBlock(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id("tufa_vent")))
            .mapColor(MapColor.TERRACOTTA_WHITE).sound(BlockSoundSets.CALCITE).strength(.9F,3F).requiresCorrectToolForDrops()
            .instrument(net.minecraft.world.level.block.state.properties.NoteBlockInstrument.BASEDRUM));
    /** R229. Sand tufa: the columns a spring leaves when it rose through a sandy shore instead of the lake, carbonate
     *  cement around the vent binding the sand, dug out by the wind. Neither tufa, which grew in open water and is a
     *  porous limestone, nor sandstone, which is bedded sand cemented by burial and draws strata stripes down every
     *  wall, is that rock: it is paler, grainy and lumpy, and it crumbles. So it is its own block, softer than tufa. */
    public static final Block SAND_TUFA=new Block(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id("sand_tufa")))
            .mapColor(MapColor.SAND).sound(BlockSoundSets.CALCITE).strength(.6F,2F).requiresCorrectToolForDrops()
            .instrument(net.minecraft.world.level.block.state.properties.NoteBlockInstrument.BASEDRUM));
    /** R249. Halite, rock salt: the white to pale grey crystalline salt, faintly pink, that a salt pan is made of, a sabkha's
     *  dry crust and a soda lake's strandlines with it, and the rock R213's halite caves are to be cut in. Named for the rock,
     *  as calcite and tuff are, and not for a surface condition. Calcite is a vein mineral and the wrong rock for a salt
     *  pan, though a good-looking one, so the salt flat keeps it in patches. Salt is soft (Mohs two and a half), a little
     *  softer than calcite, and brittle, and it rings like the calcite family. */
    public static final Block HALITE=new Block(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id("halite")))
            .mapColor(MapColor.SNOW).sound(BlockSoundSets.CALCITE).strength(.6F,.6F).requiresCorrectToolForDrops()
            .instrument(net.minecraft.world.level.block.state.properties.NoteBlockInstrument.BASEDRUM));
    /** R249. Gypsum: the pale, powdery, very soft evaporite rock, calcium sulfate, white to buff with faint bedding, that a
     *  drying brine lays down beside and under its salt: the pale ground of the sulfur flats between vanilla's sulfur and
     *  halite, the gypsum beds in a sabkha's mud, and the host rock of the selenite chambers (R209), whose crystals are this
     *  rock grown clear. A fingernail scratches it, so it breaks faster than halite and crumbles rather than rings. Its
     *  beds show on its sides only; the top is the same powder seen across them. */
    public static final Block GYPSUM=new Block(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id("gypsum")))
            .mapColor(MapColor.QUARTZ).sound(BlockSoundSets.TUFF).strength(.4F,.5F).requiresCorrectToolForDrops()
            .instrument(net.minecraft.world.level.block.state.properties.NoteBlockInstrument.BASEDRUM));
    /** R205. A wisp of steam leaving a fumarole's orifice, a hot spring or hot sulfur ground, drawn by the client's
     *  SulfurSteamParticle and spawned there, and only there, by SulfurSteam. */
    public static final SimpleParticleType SULFUR_STEAM=FabricParticleTypes.simple();
    /** R205. The sulfur flats' biome, for what has to know a sulfur flat from its biome rather than from the model: the
     *  decoration where only the zoomed biome holds, and the client's steam. */
    public static final ResourceKey<net.minecraft.world.level.biome.Biome> SULFUR_FLATS_BIOME=ResourceKey.create(Registries.BIOME,id("sulfur_flats"));
    /** R206. Travertine: the banded cream-to-white stone a hot carbonate spring lays down its terraces, bed over bed. Vanilla
     *  calcite is used where the stone is fresh, the white lip of every rim and the floor of every pool, and is honest there;
     *  it is not honest for the body of the deposit, which is layered, cream and porous, and no vanilla block is banded
     *  carbonate (limestone and marble here are massive rocks, sandstone is bedded sand). Harder than tufa, whose pores are
     *  most of it, softer than stone, and it rings like the calcite it is made of. */
    public static final Block TRAVERTINE=new Block(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id("travertine")))
            .mapColor(MapColor.TERRACOTTA_WHITE).sound(BlockSoundSets.CALCITE).strength(1.2F,4F).requiresCorrectToolForDrops()
            .instrument(net.minecraft.world.level.block.state.properties.NoteBlockInstrument.BASEDRUM));
    /** Banded flowstone. Its vertical runs use the same tile down the whole column. */
    public static final CaveOnyxBlock CAVE_ONYX=new CaveOnyxBlock(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id("cave_onyx")))
            .mapColor(MapColor.TERRACOTTA_YELLOW).sound(BlockSoundSets.CALCITE).strength(1.5F,4F).requiresCorrectToolForDrops()
            .instrument(net.minecraft.world.level.block.state.properties.NoteBlockInstrument.BASEDRUM));
    /** R206. The travertine terraces' biome, for what has to know the terraces from their biome rather than from the model:
     *  the decoration where only the zoomed biome holds. */
    public static final ResourceKey<net.minecraft.world.level.biome.Biome> TRAVERTINE_TERRACES_BIOME=ResourceKey.create(Registries.BIOME,id("travertine_terraces"));
    /** Retain the ignimbrite block for existing structures and inventories. */
    public static final Block IGNIMBRITE=new Block(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id("ignimbrite")))
            .mapColor(MapColor.TERRACOTTA_WHITE).sound(BlockSoundSets.TUFF).strength(1.1F,4F).requiresCorrectToolForDrops()
            .instrument(net.minecraft.world.level.block.state.properties.NoteBlockInstrument.BASEDRUM));
    /** R223. Frozen peat: the black fibrous ground of a permafrost lowland, half plant and half ice, which is what the
     *  centre of a frost polygon and the bed a pingo lifts are actually made of. Nothing vanilla is this material (R225):
     *  dirt and rooted dirt are mineral soil, coarse dirt is gravelly silt, podzol is a forest floor with its own grey ash
     *  band, and mud is wet grey clay that never freezes. Frozen through, so it is firmer than mud and duller than ice, and
     *  it digs with a shovel. */
    public static final Block FROZEN_PEAT=new Block(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id("frozen_peat")))
            .mapColor(MapColor.COLOR_BROWN).sound(BlockSoundSets.ROOTED_DIRT).strength(.65F)
            .instrument(net.minecraft.world.level.block.state.properties.NoteBlockInstrument.BASEDRUM));
    /** R274, R225. TERMITE MOUND: the wall of a cathedral mound, and it is not fired clay however much it looks like
     *  it. A mound is subsoil carried up grain by grain and cemented with saliva and dung into something that sets as
     *  hard as a weak concrete and stands through a wet season; a farmer breaks one up with a mattock. Nothing vanilla
     *  is it: terracotta is FIRED clay with a smooth manufactured face and comes in sixteen dyed colours, packed mud
     *  is a brick a player makes, clay is wet and soft, and coarse dirt is loose. Harder than clay and softer than
     *  stone, quicker with a pickaxe, and it smelts to terracotta -- which is R274's "mined for its baked clay", and
     *  is also what actually happens to a lump of mound clay in a kiln. */
    public static final Block TERMITE_MOUND=new Block(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id("termite_mound")))
            .mapColor(MapColor.COLOR_ORANGE).sound(BlockSoundSets.PACKED_MUD).strength(1.15F,3F)
            .instrument(net.minecraft.world.level.block.state.properties.NoteBlockInstrument.BASEDRUM));
    /** R274, R318, R225. TERMITE COMB: the fragile fungus-comb nursery in the base of a mound, which is what the mound
     *  is FOR and what a mound-breaker tears the wall open to reach. Soft, papery and broken by hand, so a player who
     *  has cut through the wall gets the inside easily; it drops the termites themselves. It seals a breach on a random tick
     *  ({@link TermiteCombBlock}), which is what makes a mound alive: leave any comb and it heals itself. */
    public static final TermiteCombBlock TERMITE_COMB=new TermiteCombBlock(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id("termite_comb")))
            .mapColor(MapColor.COLOR_BROWN).sound(BlockSoundSets.NETHER_WART).strength(.35F).randomTicks());
    /** R318, R225. The torn wall of a mound and the clay the colony is rebuilding over it: see {@link TermiteScarBlock}
     *  for why the healing is a walk through the world rather than a countdown. Softer than the wall, because fresh
     *  mound clay has not cured. */
    public static final TermiteScarBlock TERMITE_SCAR=new TermiteScarBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("termite_scar")))
            .mapColor(MapColor.COLOR_BROWN).sound(BlockSoundSets.PACKED_MUD).strength(.55F,2F).randomTicks());
    /** TM-5. THE NEST: the mouth in the flank of a big mound that holds its three termites as a number: see
     *  {@link TermiteNestBlock}. Wall-hard, a little softer than the wall; it is none of the three blocks the animals eat. */
    public static final TermiteNestBlock TERMITE_NEST=new TermiteNestBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("termite_nest")))
            .mapColor(MapColor.COLOR_ORANGE).sound(BlockSoundSets.PACKED_MUD).strength(.9F,2.5F)
            .instrument(net.minecraft.world.level.block.state.properties.NoteBlockInstrument.BASEDRUM));
    public static final net.minecraft.world.level.block.entity.BlockEntityType<TermiteNestBlockEntity> TERMITE_NEST_ENTITY=
            new net.minecraft.world.level.block.entity.BlockEntityType<>(TermiteNestBlockEntity::new,java.util.Set.of(TERMITE_NEST));
    /** R274, R318, R302. The termites themselves, out of a broken comb: the one thing a mound actually contains that
     *  is worth carrying away, and the food a mound-breaker is after. Chickens take them: the item is in vanilla's
     *  chicken_food tag (data/minecraft/tags/item/chicken_food.json, TM-2), which is what makes a mound field worth finding
     *  for a player who has no farm yet. */
    public static final Item TERMITES=new Item(new Item.Properties()
            .setId(ResourceKey.create(Registries.ITEM,id("termites"))));

    /** R223. The patterned ground's biome: the frost-sorted tundra and the pingos standing in it. */
    public static final ResourceKey<net.minecraft.world.level.biome.Biome> PATTERNED_GROUND_BIOME=ResourceKey.create(Registries.BIOME,id("patterned_ground"));
    /** R231. A wisp of steam leaving a hot spring's water or its warm ground, drawn by the client's SpringSteamParticle and
     *  spawned there, and only there, by SpringSteam. Its own type and not R205's sulfur steam: a spring's vapour is clean
     *  water, white rather than faintly yellow, and it rises in a slower, taller column off a pool than off a fumarole. */
    public static final SimpleParticleType SPRING_STEAM=FabricParticleTypes.simple();
    /** R231. The hot springs' biome, for what has to know a spring from its biome rather than from the model: the decoration
     *  where only the zoomed biome holds, the water's regeneration, and the client's steam. */
    public static final ResourceKey<net.minecraft.world.level.biome.Biome> HOT_SPRINGS_BIOME=ResourceKey.create(Registries.BIOME,id("hot_springs"));

    /** R224. Grey mud ({@link GreyMudBlock}): the cool grey mud a mud volcano erupts, which its cones, pools and tongues are
     *  made of. Soft, wet ground: it digs with a shovel as fast as vanilla mud and it squelches like it. */
    public static final GreyMudBlock GREY_MUD=new GreyMudBlock(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id("grey_mud")))
            .mapColor(MapColor.STONE).sound(BlockSoundSets.MUD).strength(.5F)
            .instrument(net.minecraft.world.level.block.state.properties.NoteBlockInstrument.BASEDRUM));
    /** R224. Dried mud crust: the pale, cracked skin an old mud flow dries into, over most of a field's ground and along the
     *  margins and toes of every tongue. Harder than the wet mud under it, and it sounds like the packed mud it is. */
    public static final Block DRIED_MUD=new Block(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id("dried_mud")))
            .mapColor(MapColor.TERRACOTTA_WHITE).sound(BlockSoundSets.PACKED_MUD).strength(.8F)
            .instrument(net.minecraft.world.level.block.state.properties.NoteBlockInstrument.BASEDRUM));
    /** R224. The mud volcanoes' biome. */
    public static final ResourceKey<net.minecraft.world.level.biome.Biome> MUD_VOLCANOES_BIOME=ResourceKey.create(Registries.BIOME,id("mud_volcanoes"));

    /** R209. Selenite, the clear gypsum of a crystal cave's beams ({@link SeleniteBlock}): translucent and milky, soft enough to
     *  break by hand, and nothing spawns on it. */
    public static final SeleniteBlock SELENITE=new SeleniteBlock(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id("selenite")))
            .mapColor(MapColor.QUARTZ).sound(BlockSoundSets.CALCITE).strength(.6F,1F).noOcclusion()
            .isValidSpawn(Blocks::never).isRedstoneConductor(Blocks::never).isSuffocating(Blocks::never).isViewBlocking((state,level,pos,box)->false)
            .instrument(net.minecraft.world.level.block.state.properties.NoteBlockInstrument.HAT));
    /** R209. A cluster of young selenite blades on a crystal cave's rock ({@link SeleniteClusterBlock}). */
    public static final SeleniteClusterBlock SELENITE_CLUSTER=new SeleniteClusterBlock(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id("selenite_cluster")))
            .mapColor(MapColor.QUARTZ).forceSolidOn().noOcclusion().sound(BlockSoundSets.CALCITE).strength(.4F).pushReaction(PushReaction.POPPED));
    /** A dry, fibrous gypsum rosette on a sulfate cave wall. */
    public static final GypsumFlowerBlock GYPSUM_FLOWER=new GypsumFlowerBlock(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id("gypsum_flower")))
            .mapColor(MapColor.QUARTZ).forceSolidOn().noOcclusion().sound(BlockSoundSets.CALCITE).strength(.25F).pushReaction(PushReaction.POPPED));
    /** CB-A1. The cream aragonite bush of the aragonite gardens ({@link AragoniteBushBlock}): a cross plant on a sturdy floor. */
    public static final AragoniteBushBlock ARAGONITE_BUSH=new AragoniteBushBlock(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id("aragonite_bush")))
            .mapColor(MapColor.QUARTZ).noCollision().noOcclusion().instabreak().sound(BlockSoundSets.CALCITE).pushReaction(PushReaction.POPPED),false);
    /** CB-A1. The anthodite tuft ({@link AragoniteBushBlock}): the same mineral hung from a sturdy roof. */
    public static final AragoniteBushBlock ANTHODITE_TUFT=new AragoniteBushBlock(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id("anthodite_tuft")))
            .mapColor(MapColor.QUARTZ).noCollision().noOcclusion().instabreak().sound(BlockSoundSets.CALCITE).pushReaction(PushReaction.POPPED),true);
    /** WN-C2. The gypsum blade of a chandelier ({@link HangingCrystalBlock}): a flat cross sprite hung under a gypsum tier. */
    public static final HangingCrystalBlock GYPSUM_BLADE=new HangingCrystalBlock(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id("gypsum_blade")))
            .mapColor(MapColor.QUARTZ).noCollision().noOcclusion().instabreak().sound(BlockSoundSets.CALCITE).pushReaction(PushReaction.POPPED),false);
    /** WN-C2. The helictite strand of a chandelier ({@link HangingCrystalBlock}): a thin twisted calcite strand, a flat cross sprite. */
    public static final HangingCrystalBlock HELICTITE=new HangingCrystalBlock(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id("helictite")))
            .mapColor(MapColor.QUARTZ).noCollision().noOcclusion().instabreak().sound(BlockSoundSets.CALCITE).pushReaction(PushReaction.POPPED),true);
    /** R209. The crystal caves' biome, for what has to know a crystal chamber from its biome rather than from the model. */
    public static final ResourceKey<net.minecraft.world.level.biome.Biome> CRYSTAL_CAVES_BIOME=ResourceKey.create(Registries.BIOME,id("crystal_caves"));
    /** R383. The slot canyons' biome, for what has to know a canyon from its biome rather than from the model: the
     *  server-side gate on {@link SlotCanyonFlood}, which is one lookup a player a quarter second. */
    public static final ResourceKey<net.minecraft.world.level.biome.Biome> SLOT_CANYON_BIOME=ResourceKey.create(Registries.BIOME,id("slot_canyon"));
    /** R384. The salar's biome, for the client's own mirror over its film. */
    public static final ResourceKey<net.minecraft.world.level.biome.Biome> SALAR_BIOME=ResourceKey.create(Registries.BIOME,id("salar"));

    /** Weather-owned surface frost. */
    public static final SurfaceFrostBlock SURFACE_FROST=new SurfaceFrostBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("surface_frost")))
            .mapColor(MapColor.SNOW).sound(BlockSoundSets.POWDER_SNOW).replaceable().noCollision().strength(.05F).noOcclusion().randomTicks()
            .pushReaction(PushReaction.POPPED));
    /** Natural generated and weather-owned surface snow, distinct from player-placed vanilla snow. SX-7: it props like vanilla
     *  {@code minecraft:snow} (layered collision, you stand ON deep snow; default occlusion; {@code forceSolidOff};
     *  shovel-gated drops; view blocking at 8 layers). Declared exception: NO {@code randomTicks} (see {@link SurfaceSnowBlock}). */
    public static final SurfaceSnowBlock SURFACE_SNOW=new SurfaceSnowBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("surface_snow")))
            .mapColor(MapColor.SNOW).sound(BlockSoundSets.SNOW).replaceable().forceSolidOff().strength(.1F).requiresCorrectToolForDrops()
            .isViewBlocking((state,level,pos,box)->state.getValue(SnowLayerBlock.LAYERS)>=8)
            .pushReaction(PushReaction.POPPED));
    /** Loose storm snow retains one-to-eight-layer geometry and can accumulate in several stacked blocks. */
    public static final PowderSnowLayerBlock POWDER_SNOW_LAYER=new PowderSnowLayerBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("powder_snow_layer")))
            .mapColor(MapColor.SNOW).sound(BlockSoundSets.POWDER_SNOW).replaceable().strength(.1F).noOcclusion()
            .isValidSpawn(Blocks::never).isRedstoneConductor(Blocks::never).isSuffocating(Blocks::never)
            .isViewBlocking((state,level,pos,box)->false).noLootTable().pushReaction(PushReaction.POPPED));
    /** One to eight snow layers retain the original grass, fern or flower beneath them. */
    public static final SnowloggedVegetationBlock SNOWLOGGED_VEGETATION=new SnowloggedVegetationBlock(BlockBehaviour.Properties.of()
            .setId(SnowloggedVegetationBlock.KEY)
            .mapColor(MapColor.SNOW).sound(BlockSoundSets.SNOW).replaceable().strength(.1F).noOcclusion()
            .isSuffocating(Blocks::never).isViewBlocking((state,level,pos,box)->false)
            .noLootTable().pushReaction(PushReaction.POPPED));
    /** Thin rain cover with no free-flowing fluid; wetness remains owned by the weather simulation. */
    public static final RainPuddleBlock RAIN_PUDDLE=new RainPuddleBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("rain_puddle")))
            .mapColor(MapColor.WATER).sound(BlockSoundSets.WET_SPONGE).replaceable().noCollision().strength(0).noOcclusion()
            .noLootTable().pushReaction(PushReaction.POPPED));
    /** Shallow rain cover preserves the plant and its original state for drying or a transition to snow. */
    public static final PuddleloggedVegetationBlock PUDDLELOGGED_VEGETATION=new PuddleloggedVegetationBlock(BlockBehaviour.Properties.of()
            .setId(PuddleloggedVegetationBlock.KEY)
            .mapColor(MapColor.WATER).sound(BlockSoundSets.WET_SPONGE).replaceable().strength(0).noOcclusion().friction(.98F)
            .isSuffocating(Blocks::never).isViewBlocking((state,level,pos,box)->false)
            .noLootTable().pushReaction(PushReaction.POPPED));
    /** Thin slippery glaze from freezing rain, also stackable by players in sixteenth-block layers. */
    public static final IceSheetBlock ICE_SHEET=new IceSheetBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("ice_sheet")))
            .mapColor(MapColor.ICE).sound(BlockSoundSets.GLASS).strength(.5F).friction(.98F).noOcclusion()
            .isSuffocating(Blocks::never).isViewBlocking((state,level,pos,box)->false)
            .pushReaction(PushReaction.POPPED));
    static final FuseCordBlock FUSE_CORD = new FuseCordBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK, id("fuse_cord"))).mapColor(MapColor.SAND)
            .noCollision().noOcclusion().instabreak().sound(BlockSoundSets.GRASS).pushReaction(PushReaction.POPPED)
            .lightLevel(state -> state.getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.LIT) ? 7 : 0));
    public static final GalliumSolarCellBlock GALLIUM_SOLAR_CELL=new GalliumSolarCellBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("gallium_solar_cell")))
            .mapColor(MapColor.WOOD).sound(BlockSoundSets.WOOD).strength(1.5F).requiresCorrectToolForDrops());
    public static final GalliumSwitchBlock GALLIUM_SWITCH=new GalliumSwitchBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("gallium_switch")))
            .mapColor(MapColor.METAL).sound(BlockSoundSets.METAL).strength(2F,4F).requiresCorrectToolForDrops());
    public static final GalvanicCellBlock GALVANIC_CELL=new GalvanicCellBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("galvanic_cell")))
            .mapColor(MapColor.METAL).sound(BlockSoundSets.METAL).strength(2F,4F));
    public static final AnemometerBlock ANEMOMETER=new AnemometerBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("anemometer")))
            .mapColor(MapColor.GOLD).sound(BlockSoundSets.METAL).strength(2F,4F));
    public static final BarometerBlock BAROMETER=new BarometerBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("barometer")))
            .mapColor(MapColor.METAL).sound(BlockSoundSets.GLASS).strength(.3F).noOcclusion().noCollision()
            .pushReaction(PushReaction.POPPED));
    /** A wall-mounted local-temperature gauge crafted with the mercury collected from cinnabar fault galleries. */
    public static final ThermometerBlock THERMOMETER=new ThermometerBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("thermometer")))
            .mapColor(MapColor.QUARTZ).sound(BlockSoundSets.GLASS).strength(.3F).noOcclusion().noCollision()
            .pushReaction(PushReaction.POPPED));
    /** Seasonal frozen source water, separate from player-placed ice and permanent ice features. */
    public static final SeasonalIceBlock SEASONAL_ICE=new SeasonalIceBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("seasonal_ice")))
            .mapColor(MapColor.ICE).sound(BlockSoundSets.GLASS).strength(.5F).friction(.98F).noOcclusion()
            .randomTicks().noLootTable());
    /** Registered provenance identity only; no live service currently places generated flood water. */
    public static final SurfaceFloodWaterBlock SURFACE_FLOOD_WATER=new SurfaceFloodWaterBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("surface_flood_water"))).mapColor(MapColor.WATER)
            .noCollision().noOcclusion().strength(100F,3_600_000F).pushReaction(PushReaction.IMMOVEABLE));
    public static final ResourceKey<net.minecraft.world.level.biome.Biome> MERCURY_CAVES_BIOME=ResourceKey.create(Registries.BIOME,id("mercury_caves"));
    /** R211. A lavacicle ({@link LavacicleBlock}): a drip of remelted basaltic glaze hanging from a lava tube's roof, or the drip
     *  cone standing under one. Brittle glass, so it breaks fast, but a pickaxe keeps it. */
    public static final LavacicleBlock LAVACICLE=new LavacicleBlock(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id("lavacicle")))
            .mapColor(MapColor.COLOR_BLACK).forceSolidOn().noOcclusion().sound(BlockSoundSets.BASALT).strength(.8F,2F).requiresCorrectToolForDrops()
            .pushReaction(PushReaction.POPPED).isValidSpawn(Blocks::never).isRedstoneConductor(Blocks::never).isSuffocating(Blocks::never));
    /** R211. The lava tubes' biome, for what has to know a tube from its biome rather than from the model. */
    public static final ResourceKey<net.minecraft.world.level.biome.Biome> LAVA_TUBES_BIOME=ResourceKey.create(Registries.BIOME,id("lava_tubes"));
    /** R213. Pointed halite ({@link PointedHaliteBlock}): a salt stalactite hanging from a salt cave's roof, or the salt stalagmite
     *  under one. Brittle salt: it breaks fast and needs no tool to keep. */
    public static final PointedHaliteBlock POINTED_HALITE=new PointedHaliteBlock(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id("pointed_halite")))
            .mapColor(MapColor.SNOW).forceSolidOn().noOcclusion().sound(BlockSoundSets.CALCITE).strength(.3F,.5F).pushReaction(PushReaction.POPPED)
            .isValidSpawn(Blocks::never).isRedstoneConductor(Blocks::never).isSuffocating(Blocks::never));
    /** R213. A halite cluster ({@link HaliteClusterBlock}): cubes of salt grown where brine evaporates in a salt cave. */
    public static final HaliteClusterBlock HALITE_CLUSTER=new HaliteClusterBlock(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id("halite_cluster")))
            .mapColor(MapColor.SNOW).forceSolidOn().noOcclusion().sound(BlockSoundSets.CALCITE).strength(.3F).pushReaction(PushReaction.POPPED));
    /** R213. The salt caves' biome, for what has to know a salt cave from its biome rather than from the model. */
    public static final ResourceKey<net.minecraft.world.level.biome.Biome> SALT_CAVES_BIOME=ResourceKey.create(Registries.BIOME,id("salt_caves"));
    /** R212. One flash of a bioluminescent bay's plankton, where something moved through the water in the dark: drawn full
     *  bright by the client's BioluminescenceParticle and spawned there, and only there, by BayGlow. */
    public static final SimpleParticleType BIOLUMINESCENCE=FabricParticleTypes.simple();
    /** R212. The bioluminescent bays' biome, for the client, which has no model and knows a bay only by its biome. */
    public static final ResourceKey<net.minecraft.world.level.biome.Biome> BIOLUMINESCENT_BAY_BIOME=ResourceKey.create(Registries.BIOME,id("bioluminescent_bay"));
    /** R212. Mangrove oysters ({@link MangroveOysterBlock}): a crust of oysters and barnacles on a mangrove's prop roots at a bay's
     *  waterline, face by face. Breaks at once, sounds like the shelly coral it is closest to, no collision, no light. */
    public static final MangroveOysterBlock MANGROVE_OYSTERS=new MangroveOysterBlock(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id("mangrove_oysters")))
            .mapColor(MapColor.TERRACOTTA_WHITE).sound(BlockSoundSets.CORAL_BLOCK).noCollision().strength(.3F).noOcclusion()
            .pushReaction(PushReaction.POPPED));

    /** R216. Sulfide: the massive sulfide of a black smoker's chimney and the rubble of its mound, pyrite, chalcopyrite and
     *  sphalerite precipitated from the vent's smoke. No vanilla block is one: blackstone and basalt are lavas, gilded
     *  blackstone is a Nether rock veined with gold, and the ores are veins in stone, not a chimney built on the sea floor. So
     *  its own block, heavy and brittle, rather softer than basalt, and it sounds like the stone it breaks like. */
    public static final Block SULFIDE=new Block(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id("sulfide")))
            .mapColor(MapColor.COLOR_BLACK).sound(BlockSoundSets.DEEPSLATE).strength(1.8F,4F).requiresCorrectToolForDrops()
            .instrument(net.minecraft.world.level.block.state.properties.NoteBlockInstrument.BASEDRUM));
    /** R216. A black smoker's orifice ({@link SulfideVentBlock}), sulfide's hardness and sound, that drops sulfide unless taken
     *  with Silk Touch. */
    public static final SulfideVentBlock SULFIDE_VENT=new SulfideVentBlock(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id("sulfide_vent")))
            .mapColor(MapColor.COLOR_BLACK).sound(BlockSoundSets.DEEPSLATE).strength(1.8F,4F).requiresCorrectToolForDrops()
            .instrument(net.minecraft.world.level.block.state.properties.NoteBlockInstrument.BASEDRUM));
    /** R216. Tube worms at a vent's warm seep ({@link TubeWormBlock}): seagrass's properties, a water creature's bush. */
    public static final TubeWormBlock TUBE_WORMS=new TubeWormBlock(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id("tube_worms")))
            .mapColor(MapColor.COLOR_RED).replaceable().noCollision().instabreak().sound(BlockSoundSets.WET_GRASS).pushReaction(PushReaction.POPPED));
    /** R216. The black plume leaving a smoker's orifice, and the shimmer of warm water over a vent's seeps: drawn by the client's
     *  VentSmokeParticle and VentShimmerParticle and spawned only by the orifice's display tick. */
    public static final SimpleParticleType VENT_SMOKE=FabricParticleTypes.simple(),VENT_SHIMMER=FabricParticleTypes.simple();
    /** R216. The hydrothermal vents' biome, for what has to know a vent field from its biome rather than from the model. */
    public static final ResourceKey<net.minecraft.world.level.biome.Biome> HYDROTHERMAL_VENTS_BIOME=ResourceKey.create(Registries.BIOME,id("hydrothermal_vents"));
    /** R217. Brine ({@link BrineBlock}): a brine pool's hypersaline water, a water source that draws its own surface. Replaced
     *  like water, walked and swum through, dropping nothing, and moved by nothing but a bucket; no item, as water has none. */
    public static final BrineBlock BRINE=new BrineBlock(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id("brine")))
            .mapColor(MapColor.WATER).replaceable().noCollision().noOcclusion().strength(100F).pushReaction(PushReaction.POPPED)
            .noLootTable().liquid().noSound().isValidSpawn(Blocks::never).isRedstoneConductor(Blocks::never)
            .isSuffocating(Blocks::never).isViewBlocking((state,level,pos,box)->false));
    /** R220. Banded obsidian: the black volcanic glass of a rhyolite flow streaked with the grey, half-frothed bands the lava
     *  was folded into as it crept. Vanilla obsidian IS the dense glass and is what the flow's body is built of; nothing
     *  vanilla is the banded rock beside it, so this is its own block. Obsidian's own strength and sound, so a flow breaks
     *  the way a flow should. Like vanilla obsidian it sits in #minecraft:needs_diamond_tool, because it is the same glass. */
    public static final Block BANDED_OBSIDIAN=new Block(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id("banded_obsidian")))
            .mapColor(MapColor.COLOR_BLACK).sound(BlockSoundSets.STONE).strength(50F,1200F).requiresCorrectToolForDrops()
            .instrument(net.minecraft.world.level.block.state.properties.NoteBlockInstrument.BASEDRUM));
    /** R220. Pumice: the frothy grey glass of a rhyolite flow's carapace and of the rubble in its troughs, so full of gas
     *  bubbles it floats. No vanilla block is one -- tuff is a welded ash, calcite and diorite are crystalline, and vanilla's
     *  only foamed rock is the Nether's -- so its own block: light, soft enough to break by hand in a moment, and it grates
     *  like the froth it is. */
    public static final Block PUMICE=new Block(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id("pumice")))
            .mapColor(MapColor.STONE).sound(BlockSoundSets.TUFF).strength(.8F,1.5F).requiresCorrectToolForDrops()
            .instrument(net.minecraft.world.level.block.state.properties.NoteBlockInstrument.BASEDRUM));
    /** R270. Dirty ice: the bare surface of a glacier below its firn line, grey with the dust and rock flour the ice
     *  carries and the wind lays on it. Vanilla's three ices are all CLEAN -- packed ice is a snowfield turned to ice,
     *  blue ice the dense clear stuff deep in a tongue, ordinary ice a frozen pond -- and all three are used in this
     *  glacier as they are (R225). What none of them is, is dirty, and the dirty band is most of what a player walking
     *  a glacier actually stands on. As hard and as slippery as packed ice, and it does not melt.
     *
     *  Deliberately NOT slippery-and-frictionless in the way ordinary ice is: a glacier surface below the firn line is
     *  rough weathered ice with grit in it, which is why one can walk up it at all. */
    public static final Block DIRTY_ICE=new Block(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id("dirty_ice")))
            .mapColor(MapColor.COLOR_LIGHT_GRAY).sound(BlockSoundSets.GLASS).strength(.5F)
            .friction(.85F).instrument(net.minecraft.world.level.block.state.properties.NoteBlockInstrument.CHIME));
    /** R270. Glacial flour: the rock a glacier has ground to powder under itself, laid out below its snout as the bed
     *  of the meltwater and the flats it braids over, and the reason a glacier's river is milky. Nothing vanilla is it
     *  (R225): sand is a quartz grain and far warmer, gravel is the coarse end of the same load rather than the fine
     *  one, clay is plastic lake-bottom that was never ground by anything, and the concrete powders are made things.
     *  Soft, matt and dug with a shovel. */
    public static final Block GLACIAL_FLOUR=new Block(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id("glacial_flour")))
            .mapColor(MapColor.COLOR_LIGHT_GRAY).sound(BlockSoundSets.SAND).strength(.5F)
            .instrument(net.minecraft.world.level.block.state.properties.NoteBlockInstrument.SNARE));
    /** R270. The valley glaciers' biome: the ice itself, its moraines, the ground it has lately left and the meltwater
     *  running off it. */
    public static final ResourceKey<net.minecraft.world.level.biome.Biome> GLACIER_BIOME=ResourceKey.create(Registries.BIOME,id("glacier"));
    /** R232. Peat: the block a bog is made of, ten thousand years of dead sphagnum packed into a wet black-brown mass
     *  that is half water. Nothing vanilla is it -- dirt and coarse dirt are mineral soil, mud is a mineral silt that
     *  slumps and drips, podzol is a forest soil horizon and moss is the living plant rather than what it turns into --
     *  so this is its own block (R225). Soft, dug with a shovel, and it squelches like the mud it lies in.
     *
     *  It does not burn. Wet peat is nine tenths water, which is why every peat-cutting country in the world stacks it
     *  to dry before it goes near a fire; that is what the furnace does to it, and {@link #PEAT_BRICK} is the result. */
    public static final Block PEAT=new Block(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id("peat")))
            .mapColor(MapColor.TERRACOTTA_BROWN).sound(BlockSoundSets.MUD).strength(.6F)
            .instrument(net.minecraft.world.level.block.state.properties.NoteBlockInstrument.BASEDRUM));
    /** R232. The sphagnum lawn: the living surface of a bog, a carpet of capitula in ochre, gold and olive. Vanilla's
     *  moss block is a bright green forest-floor moss and is tinted nothing like this; a bog lawn is the colour of old
     *  brass, which is the single thing that makes a bog read as a bog from the air. Its own block, soft and quiet. */
    public static final Block SPHAGNUM_MOSS=new Block(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id("sphagnum_moss")))
            .mapColor(MapColor.TERRACOTTA_YELLOW).sound(BlockSoundSets.MOSS).strength(.1F));
    /** R232. The red hummock moss, sphagnum capillifolium and rubellum, which builds the tussocks between the lawns and
     *  turns them crimson. The lawn's block in the other colour the moss comes in; the two together are what a bog's
     *  hummock-and-hollow surface looks like. */
    public static final Block RED_SPHAGNUM=new Block(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id("red_sphagnum")))
            .mapColor(MapColor.COLOR_RED).sound(BlockSoundSets.MOSS).strength(.1F));
    /** R232. Cotton grass ({@link CottonGrassBlock}). */
    public static final CottonGrassBlock COTTON_GRASS=new CottonGrassBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("cotton_grass"))).mapColor(MapColor.PLANT)
            .replaceable().noCollision().instabreak().sound(BlockSoundSets.GRASS).offsetType(BlockBehaviour.OffsetType.XZ)
            .pushReaction(PushReaction.POPPED));
    /** R391, R225. Bulrush ({@link BulrushBlock}): the emergent reed that rings a prairie pothole. */
    public static final BulrushBlock BULRUSH=new BulrushBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("bulrush"))).mapColor(MapColor.PLANT)
            .replaceable().noCollision().instabreak().sound(BlockSoundSets.WET_GRASS)
            .offsetType(BlockBehaviour.OffsetType.XZ).pushReaction(PushReaction.POPPED));
    /** R391. The prairie potholes' biome: the kettle-pocked till plain, its ponds, its reed beds and its open grass. */
    public static final ResourceKey<net.minecraft.world.level.biome.Biome> PRAIRIE_POTHOLES_BIOME=
            ResourceKey.create(Registries.BIOME,id("prairie_potholes"));
    /** R394. The thermokarst's biome: the slumping ground, the thaw lakes with their collapsing banks and the drunken
     *  forest standing over them. */
    public static final ResourceKey<net.minecraft.world.level.biome.Biome> THERMOKARST_BIOME=
            ResourceKey.create(Registries.BIOME,id("thermokarst"));
    /** R232. Suspicious peat: a block of peat with something in it. Vanilla's own {@link BrushableBlock}, because
     *  archaeology is already a vanilla mechanic and reinventing it would be the wrong kind of new block; what is new is
     *  that peat is the one ground in the world that PRESERVES what falls into it -- leather, wood, cloth, bone and the
     *  metal that precipitates round them -- which is why a bog is worth digging at all. Brushed away it leaves plain
     *  peat behind, and it sounds like sand rather than gravel because peat is soft. */
    public static final BrushableBlock SUSPICIOUS_PEAT=new BrushableBlock(PEAT,SoundEvents.BRUSH_SAND,SoundEvents.BRUSH_SAND_COMPLETED,
            BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id("suspicious_peat")))
                    .mapColor(MapColor.TERRACOTTA_BROWN).sound(BlockSoundSets.MUD).strength(.35F).pushReaction(PushReaction.POPPED));
    /** How long a dried peat brick burns, in ticks: six items smelted, against coal's eight and a plank's one and a half. */
    public static final int PEAT_BURN=1200;
    /** R232. A dried peat brick, the sod a bog is cut into and stacked to dry -- the fuel half the north Atlantic burned
     *  before coal reached it. Smelted from wet {@link #PEAT}, which is the drying, and worth {@link #PEAT_BURN} ticks
     *  in a furnace: more than a plank (300) and less than coal (1600), because peat carries about half the heat of coal
     *  for its bulk. Drying one costs an eighth of a coal, so a bog is a fuel supply like a forest is and never a better
     *  one than a coal seam. */
    public static final Item PEAT_BRICK=new Item(new Item.Properties().setId(ResourceKey.create(Registries.ITEM,id("peat_brick")))
            // R267. 26.3 carries a fuel's burn time on the item itself, as the minecraft:cooking_fuel component, and Fabric
            // dropped FuelValueEvents with the builder it fed. The value is the same {@link #PEAT_BURN} ticks, at the
            // ordinary smelting speed.
            .component(net.minecraft.core.component.DataComponents.COOKING_FUEL,
                    new net.minecraft.world.item.component.CookingFuel(
                            new net.minecraft.world.level.storage.loot.providers.number.ints.ResolvableInt.Constant(PEAT_BURN),
                            new net.minecraft.world.level.storage.loot.providers.number.floats.ResolvableFloat.Constant(1F))));
    /** R273. Quicksand ({@link QuicksandBlock}): saturated fine sand or silt with water rising through it, so that the
     *  grains stop touching and the ground carries nothing. No vanilla block is one and none can be made to be: sand and
     *  red sand are dry piles that a body stands on, mud and packed mud are cohesive and hold their shape, soul sand is
     *  a full collision block that only slows a walk, and powder snow is the one block with the right physics and every
     *  other thing about it wrong -- it is white, it freezes a body, it is put out by a bucket and a mob avoids it
     *  rather than walking in (R225). Its texture is authored in {@code art/quicksand}: the wet grey top and the
     *  structureless section. Dug with a shovel, soft, and it squelches like the wet sand it is.
     *
     *  It drops itself, which is the honest answer to digging a suspension out with a spade: what comes up on the blade
     *  is the wet sand, and set down anywhere it is the same wet sand again. */
    public static final QuicksandBlock QUICKSAND=new QuicksandBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("quicksand")))
            .mapColor(MapColor.TERRACOTTA_GRAY).sound(BlockSoundSets.MUD).strength(.5F)
            // SOLID to everything that asks whether the ground is there, and only the collision shape says it is not.
            // Without this the block is legally a hole: water beside a river bar or over a tidal flat would spread
            // into it and wash a patch away the moment its chunk ticked, and rain, snow and the motion-blocking
            // heightmap would all read the ground as being under it. It suffocates nobody and blocks nobody's view,
            // because the one thing it must NOT do is wall a body in.
            .forceSolidOn().isSuffocating((state,level,pos)->false).isViewBlocking((state,level,pos,box)->false)
            .instrument(net.minecraft.world.level.block.state.properties.NoteBlockInstrument.BASEDRUM));
    public static final ManganeseNoduleBlock MANGANESE_NODULE=new ManganeseNoduleBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("manganese_nodule"))).mapColor(MapColor.COLOR_BLACK)
            .noCollision().noOcclusion().instabreak().sound(BlockSoundSets.STONE).pushReaction(PushReaction.POPPED));
    /** R217. Seep mussels ({@link SeepMusselsBlock}): live mussels heaped on the bed and thinning out past it. */
    public static final SeepMusselsBlock SEEP_MUSSELS=new SeepMusselsBlock(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id("seep_mussels")))
            .mapColor(MapColor.COLOR_BLACK).sound(BlockSoundSets.CORAL_BLOCK).strength(.3F).noOcclusion().pushReaction(PushReaction.POPPED));
    /** R217. THE SEEP MUSSEL BED: the band round a brine pool's shore where Bathymodiolus lives packed shell to shell on the
     *  brine's methane, as the Gulf of Mexico's brine pools are rimmed. A full block of mussels -- the shore's own ground,
     *  made of shell -- laid in a band that wanders in width along the shore and is widest toward the seep
     *  ({@link org.realisticworldgen.planet.BrinePools.Column#bedWidth}). Nothing vanilla is it: a nautilus shell is one
     *  shell, coral is a warm reef, and gravel is stone. Shovel-dug, coral's shelly sound, and it gives itself back. */
    public static final net.minecraft.world.level.block.Block MUSSEL_BED=new net.minecraft.world.level.block.Block(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("mussel_bed")))
            .mapColor(MapColor.COLOR_BLACK).sound(BlockSoundSets.CORAL_BLOCK).strength(.8F)
            .instrument(net.minecraft.world.level.block.state.properties.NoteBlockInstrument.BASEDRUM));
    /** R217. The brine pools' biome, for what has to know a brine pool from its biome rather than from the model. */
    public static final ResourceKey<net.minecraft.world.level.biome.Biome> BRINE_POOL_BIOME=ResourceKey.create(Registries.BIOME,id("brine_pool"));

    /** R229. One alkali fly of a swarm hanging over a soda lake's water at the shore, drawn by the client's
     *  AlkaliFlyParticle and spawned there by AlkaliFlies. */
    public static final SimpleParticleType ALKALI_FLY=FabricParticleTypes.simple();

    /** R229. The two soda lake biomes, the cool green-blue one and the hot red one ({@code SodaLakes.hot} decides which a
     *  lake is), for everything that has to know a soda lake from its biome rather than from the model: the decoration
     *  where only the zoomed biome holds, and the client, which has no model, for its alkali flies. */
    public static final ResourceKey<net.minecraft.world.level.biome.Biome> SODA_LAKES_BIOME=ResourceKey.create(Registries.BIOME,id("soda_lakes")),
            NATRON_LAKES_BIOME=ResourceKey.create(Registries.BIOME,id("natron_lakes"));
    public static boolean sodaLakeBiome(net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome> biome) {
        return biome.is(SODA_LAKES_BIOME)||biome.is(NATRON_LAKES_BIOME);
    }

    /** R228. The sands a beach is made of when its grains came from somewhere in particular ({@link Sands}). Each is
     *  vanilla's own sand block class with vanilla sand's properties — it falls, it dusts in its own colour, a shovel
     *  takes it, it sits in #minecraft:sand so cactus, sugar cane, dead bushes, bamboo and camels take it as sand —
     *  and only the two that are silica smelt to glass. Vanilla's sandstone, concrete powder and TNT recipes name sand
     *  and red sand by item and are left to them: sandstone pressed from black or coral sand would be a rock of its
     *  own, not vanilla's. Ordinary tan sand stays vanilla's. */
    public static final SandBlock BLACK_SAND=sand("black_sand",0x2B292B,MapColor.COLOR_BLACK);
    public static final SandBlock OLIVINE_SAND=sand("olivine_sand",0x5F6A3C,MapColor.COLOR_GREEN);
    public static final SandBlock CORAL_SAND=sand("coral_sand",0xE6DFCF,MapColor.QUARTZ);
    public static final SandBlock PINK_SAND=sand("pink_sand",0xE3C8BE,MapColor.TERRACOTTA_WHITE);
    public static final SandBlock QUARTZ_SAND=sand("quartz_sand",0xE5E4DE,MapColor.SNOW);
    /** R272. Gypsum sand: the dune sand of a dried evaporite pan, and a different mineral from every sand above it --
     *  calcium sulfate, not silica. It is whiter than the whitest quartz sand the provenance model can make, which is
     *  the requirement, and it does NOT smelt to glass, which is the honest consequence of being a sulfate. It is not
     *  one of {@link Sands.Kind}, because it is not a beach sand: {@link org.realisticworldgen.planet.GypsumDunes}
     *  places every block of it, downwind of the pan that makes it, and no shore ever carries it. */
    public static final SandBlock GYPSUM_SAND=sand("gypsum_sand",0xF3F4F4,MapColor.SNOW);
    public static final SandBlock QUARTZ_PEBBLE_SAND=sand("quartz_pebble_sand",0xD6C69C,MapColor.SAND);
    /** Vanilla sand's properties exactly, with this sand's own map colour; the dust colour is its ground texel. */
    private static SandBlock sand(String name,int dust,MapColor color) {
        return new SandBlock(new ColorRGBA(dust),BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id(name)))
                .mapColor(color).instrument(net.minecraft.world.level.block.state.properties.NoteBlockInstrument.SNARE)
                .strength(.5F).sound(BlockSoundSets.SAND));
    }
    /** The block a provenance sand is laid as: vanilla's sand for ordinary tan sand. */
    public static Block sand(Sands.Kind kind) {
        return switch(kind) {
            case TAN -> Blocks.SAND;
            case BLACK -> BLACK_SAND;
            case OLIVINE -> OLIVINE_SAND;
            case CORAL -> CORAL_SAND;
            case PINK -> PINK_SAND;
            case QUARTZ -> QUARTZ_SAND;
            case PEBBLE -> QUARTZ_PEBBLE_SAND;
        };
    }

    /** Whether a block stops a body moving through it, exactly as 26.2's BlockState.blocksMotion answered it: a solid block
     *  that is not cobweb or a bamboo sapling. 26.3 (R267) removed that method in favour of the #minecraft:blocks_motion tag,
     *  which is data and is not bound in the offline block tests; the placement rules that read it keep this definition, and
     *  the mod's solid blocks are in the tag too, for the heightmaps, suffocation and fluids that now read only the tag. */
    @SuppressWarnings("deprecation")
    public static boolean blocksMotion(net.minecraft.world.level.block.state.BlockState state) {
        return state.isSolid()&&!state.is(Blocks.COBWEB)&&!state.is(Blocks.BAMBOO_SAPLING);
    }
    // ---------------------------------------------------------------- R304, R310: what the bear and the run leave

    /** R297, R225. GUANO: the white a seabird cliff is caked in below its ledges.
     *
     *  It is a FULL BLOCK and not a layer or a face decoration, and the reason is what R297 asks for at the end: it
     *  is "gathered as a fertiliser", which means a player takes a pickaxe to it and comes away with a stack. A thin
     *  skin over the rock would look right and give a player one item a cliff. What is actually being described is a
     *  deposit metres thick that people have mined off islands for two centuries, so it is a deposit metres thick.
     *
     *  Soft: a shovel takes it faster than a pick, because it is not stone however much of a cliff it is part of. */
    public static final Block GUANO=new Block(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("guano")))
            .mapColor(MapColor.TERRACOTTA_WHITE).strength(.6F).sound(BlockSoundSets.SAND));
    /** R397, R225. THE REDD ({@link ReddBlock}): the nest a salmon cut in the bed of a headwater, and the eggs in it.
     *
     *  Nothing vanilla is this (R225). Frogspawn is a raft of jelly laid on the surface of still water and is the one
     *  thing a redd must not be mistaken for -- a redd is DUG, in gravel, in water that is moving, and what you see is
     *  the gravel rather than the eggs. Turtle eggs are laid on sand above the waterline. So it is a block of its own:
     *  gravel's own sound and hardness, because that is exactly what a player's shovel is going through, and no
     *  occlusion, because it is not a full cube and a river bed drawn dark under it would be wrong.
     *
     *  Random-ticked, because its whole life ({@link ReddBlock.Stage}) is random ticks and costs nothing at all until
     *  a player is standing on the bank. */
    public static final ReddBlock REDD=new ReddBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("redd")))
            .mapColor(MapColor.SAND).strength(.6F).noOcclusion()
            .sound(BlockSoundSets.GRAVEL).randomTicks());
    /** R397. Salmon roe: what a player gets for digging a redd out, at the cost of the fish that would have come from
     *  it. A food -- rich, and eaten raw, which is what roe is -- and the game's best bait ({@link Roe}). */
    public static final net.minecraft.world.item.Item SALMON_ROE=new net.minecraft.world.item.Item(
            new net.minecraft.world.item.Item.Properties()
                    .setId(ResourceKey.create(Registries.ITEM,id("salmon_roe")))
                    .food(FoodRules.plain(3, .9F)));
    /** R304, R305, R225. Churned earth ({@link ChurnedEarthBlock}): ground a bear or a boar has turned over for roots.
     *  Soft, dirt's own sound, and it grows back over. */
    public static final ChurnedEarthBlock CHURNED_EARTH=new ChurnedEarthBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("churned_earth")))
            .mapColor(MapColor.DIRT).strength(.5F).sound(BlockSoundSets.ROOTED_DIRT).randomTicks());
    /** R304, R225. Claw marks on a trunk ({@link ClawMarksBlock}): the mark a bear leaves on the tree it keeps coming
     *  back to. A thin plate on the face it was cut into, no collision, and it falls if the log goes. */
    public static final ClawMarksBlock CLAW_MARKS=new ClawMarksBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("bear_claw_marks")))
            .mapColor(MapColor.WOOD).strength(.3F).noOcclusion().noCollision()
            .sound(BlockSoundSets.WOOD).pushReaction(PushReaction.POPPED));

    /** RR-8c. The spring vent ({@link SpringVentBlock}): the bed of a spring pool where the water comes up, an upward bubble
     *  column source through the vanilla tag minecraft:enables_bubble_column_push_up (no soul sand in the overworld). Gravel's
     *  own sound and a shovel's hardness; random-ticked so it heals the column above it. */
    public static final SpringVentBlock SPRING_VENT=new SpringVentBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("spring_vent")))
            .mapColor(MapColor.SAND).strength(.6F).sound(BlockSoundSets.GRAVEL).randomTicks());

    /** R301. The chips: instabreak, no collision, and they lie in water. */
    public static final WoodChipsBlock WOOD_CHIPS=new WoodChipsBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("wood_chips")))
            .mapColor(MapColor.SAND).instabreak().noOcclusion().noCollision().sound(BlockSoundSets.WOOD)
            .pushReaction(PushReaction.POPPED));

    private static Identifier id(String path) {return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path);}
    private static BlockBehaviour.Properties properties(String name) {
        return BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id(name)))
                .mapColor(MapColor.COLOR_CYAN).pushReaction(PushReaction.POPPED);
    }
    static BlockItem registerBlockItem(String name,Block block) {
        Registry.register(BuiltInRegistries.BLOCK,id(name),block);
        var item=new BlockItem(block,new Item.Properties().setId(ResourceKey.create(Registries.ITEM,id(name))).useBlockDescriptionPrefix());
        Registry.register(BuiltInRegistries.ITEM,id(name),item);item.registerBlocks(Item.BY_BLOCK,item);
        return item;
    }

    public static void register() {
        RockContent.register();
        // ORES-EVERY-ROCK OR-3. The ores laid in the rocks geology puts them in (the generated HostOreTable), basalt diamond ore among them.
        HostOreContent.register();
        NewOreItems.register();
        PeridotContent.register();
        Chromite.register();
        Registry.register(BuiltInRegistries.RECIPE_SERIALIZER,id("platinum_plating"),PlatinumPlating.SERIALIZER);
        FieldMinerals.register();
        AdditionalMinerals.register();
        BronzeContent.register();
        LeadContent.register();
        RadiationContent.register();
        UraniumGlassContent.register();
        SaltedFoods.register();
        SilverContent.register();
        // LAND BOULDERS LB-6a. The 15 moss-topped blocks, one per boulder rock.
        MossToppedContent.register();
        org.realisticworldgen.fabric.ageing.AgeingRegistry.registerContent();// MU-1: empty until a ladder or a shape set is added
        Registry.register(BuiltInRegistries.BLOCK,PILE_ID,SALT_PILE);
        Registry.register(BuiltInRegistries.ITEM,SALT_ID,SALT);
        SALT.registerBlocks(Item.BY_BLOCK,SALT);
        var worms=registerBlockItem("glow_worms",GLOW_WORMS);
        Registry.register(BuiltInRegistries.PARTICLE_TYPE,id("glow_worm_drip_hang"),GLOW_WORM_DRIP_HANG);
        Registry.register(BuiltInRegistries.PARTICLE_TYPE,id("glow_worm_drip_fall"),GLOW_WORM_DRIP_FALL);
        Registry.register(BuiltInRegistries.PARTICLE_TYPE,id("glow_worm_drip_land"),GLOW_WORM_DRIP_LAND);
        Registry.register(BuiltInRegistries.BLOCK,id("duckweed"),DUCKWEED);
        var duckweed=new net.minecraft.world.item.PlaceOnFluidBlockItem(DUCKWEED,new Item.Properties().setId(ResourceKey.create(Registries.ITEM,id("duckweed"))).useBlockDescriptionPrefix());
        Registry.register(BuiltInRegistries.ITEM,id("duckweed"),duckweed);duckweed.registerBlocks(Item.BY_BLOCK,duckweed);
        // R474. On water, as vanilla's lily pad is: the item is the one that may be used on the water's surface.
        Registry.register(BuiltInRegistries.BLOCK,id("flowering_lily_pad"),FLOWERING_LILY_PAD);
        var floweringLily=new net.minecraft.world.item.PlaceOnFluidBlockItem(FLOWERING_LILY_PAD,
                new Item.Properties().setId(ResourceKey.create(Registries.ITEM,id("flowering_lily_pad"))).useBlockDescriptionPrefix());
        Registry.register(BuiltInRegistries.ITEM,id("flowering_lily_pad"),floweringLily);floweringLily.registerBlocks(Item.BY_BLOCK,floweringLily);
        Registry.register(BuiltInRegistries.PARTICLE_TYPE,id("alkali_fly"),ALKALI_FLY);
        var tufa=registerBlockItem("tufa",TUFA);
        var tufaVent=registerBlockItem("tufa_vent",TUFA_VENT);
        var sandTufa=registerBlockItem("sand_tufa",SAND_TUFA);
        var halite=registerBlockItem("halite",HALITE);
        var gypsum=registerBlockItem("gypsum",GYPSUM);
        var travertine=registerBlockItem("travertine",TRAVERTINE);
        var onyx=registerBlockItem("cave_onyx",CAVE_ONYX);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.NATURAL_BLOCKS).register(entries->entries.accept(onyx));
        var ignimbrite=registerBlockItem("ignimbrite",IGNIMBRITE);
        var frozenPeat=registerBlockItem("frozen_peat",FROZEN_PEAT);
        // R274, R318, R321. The termite mound savanna's own blocks, the animals that work it, and what they leave.
        var termiteMound=registerBlockItem("termite_mound",TERMITE_MOUND);
        var termiteComb=registerBlockItem("termite_comb",TERMITE_COMB);
        var termiteScar=registerBlockItem("termite_scar",TERMITE_SCAR);
        var termiteNest=registerBlockItem("termite_nest",TERMITE_NEST);
        Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE,id("termite_nest"),TERMITE_NEST_ENTITY);
        TermiteNestBlockEntity.register();
        Registry.register(BuiltInRegistries.ITEM,id("termites"),TERMITES);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.NATURAL_BLOCKS).register(entries->{
            entries.accept(termiteMound);entries.accept(termiteComb);entries.accept(termiteScar);entries.accept(termiteNest);
        });
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.INGREDIENTS).register(entries->entries.accept(TERMITES));
        Registry.register(BuiltInRegistries.PARTICLE_TYPE,id("spring_steam"),SPRING_STEAM);
        var greyMud=registerBlockItem("grey_mud",GREY_MUD);
        var driedMud=registerBlockItem("dried_mud",DRIED_MUD);
        var selenite=registerBlockItem("selenite",SELENITE);
        var seleniteCluster=registerBlockItem("selenite_cluster",SELENITE_CLUSTER);
        var gypsumFlower=registerBlockItem("gypsum_flower",GYPSUM_FLOWER);
        var aragoniteBush=registerBlockItem("aragonite_bush",ARAGONITE_BUSH);
        var anthoditeTuft=registerBlockItem("anthodite_tuft",ANTHODITE_TUFT);
        var gypsumBlade=registerBlockItem("gypsum_blade",GYPSUM_BLADE);
        var helictite=registerBlockItem("helictite",HELICTITE);
        Registry.register(BuiltInRegistries.BLOCK,id("surface_frost"),SURFACE_FROST);
        Registry.register(BuiltInRegistries.BLOCK,id("surface_snow"),SURFACE_SNOW);
        Registry.register(BuiltInRegistries.BLOCK,id("powder_snow_layer"),POWDER_SNOW_LAYER);
        Registry.register(BuiltInRegistries.BLOCK,SnowloggedVegetationBlock.ID,SNOWLOGGED_VEGETATION);
        Registry.register(BuiltInRegistries.BLOCK,id("rain_puddle"),RAIN_PUDDLE);
        Registry.register(BuiltInRegistries.BLOCK,PuddleloggedVegetationBlock.ID,PUDDLELOGGED_VEGETATION);
        var iceSheet=registerBlockItem("ice_sheet",ICE_SHEET);
        var fuseCord = registerBlockItem("fuse_cord", FUSE_CORD);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.REDSTONE_BLOCKS)
                .register(entries -> entries.accept(fuseCord));
        var solarCell=registerBlockItem("gallium_solar_cell",GALLIUM_SOLAR_CELL);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.REDSTONE_BLOCKS)
                .register(entries->entries.accept(solarCell));
        var heatSwitch=registerBlockItem("gallium_switch",GALLIUM_SWITCH);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.REDSTONE_BLOCKS)
                .register(entries->entries.accept(heatSwitch));
        var galvanicCell=registerBlockItem("galvanic_cell",GALVANIC_CELL);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.REDSTONE_BLOCKS)
                .register(entries->entries.accept(galvanicCell));
        var anemometer=registerBlockItem("anemometer",ANEMOMETER);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.TOOLS_AND_UTILITIES)
                .register(entries->entries.accept(anemometer));
        var barometer=registerBlockItem("barometer",BAROMETER);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.TOOLS_AND_UTILITIES)
                .register(entries->entries.accept(barometer));
        var thermometer=registerBlockItem("thermometer",THERMOMETER);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.TOOLS_AND_UTILITIES)
                .register(entries->entries.accept(thermometer));
        Registry.register(BuiltInRegistries.BLOCK,id("seasonal_ice"),SEASONAL_ICE);
        Registry.register(BuiltInRegistries.BLOCK,id("surface_flood_water"),SURFACE_FLOOD_WATER);
        var lavacicle=registerBlockItem("lavacicle",LAVACICLE);
        var pointedHalite=registerBlockItem("pointed_halite",POINTED_HALITE);
        var haliteCluster=registerBlockItem("halite_cluster",HALITE_CLUSTER);
        Registry.register(BuiltInRegistries.PARTICLE_TYPE,id("sulfur_steam"),SULFUR_STEAM);
        Registry.register(BuiltInRegistries.PARTICLE_TYPE,id("bioluminescence"),BIOLUMINESCENCE);
        var oysters=registerBlockItem("mangrove_oysters",MANGROVE_OYSTERS);
        BioBayContent.register();
        // Shared terrain features and river mechanics are present with or without animal spawns.
        WhaleFallBlocks.register();
        RiverLifeContent.register();
        var chips=registerBlockItem("wood_chips",WOOD_CHIPS);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.NATURAL_BLOCKS).register(entries->{
            entries.accept(chips);
        });
        // R336. The shared bird framework's own block: the nest every bird in this mod builds into.
        org.realisticworldgen.fabric.bird.BirdContent.register();
        // R303, R306, R307. The living wood's blocks -- the hollow, the chips and the midden an animal's work leaves, the
        // squirrel's buried nut -- and the oak saplings, cones and chips a player takes out of them.
        org.realisticworldgen.fabric.wood.WoodlandContent.register();
        // DECO-BLOCKS DB-2. The five decoration blocks (rock lichen, beach wrack, loose pebbles, fallen branches, cave pearls).
        DecoContent.register();
        // VOLCANIC-UNDERWORLD VU-K1. Pele's hair (basalt diamond ore is a host ore, registered by HostOreContent).
        org.realisticworldgen.fabric.volcanic.VolcanicDepthsBlockContent.register();
        // SV-20. The eight storm game rules (severe_weather, storm_block_damage and the rest of SEVERE-VORTICES-V2 4.8).
        StormGameRules.register();
        // VO-6. The two volcano game rules (volcano_changes_blocks, volcano_block_budget) the eruption block-write policy reads.
        VolcanoGameRules.register();
        // VO-6. Drops the per-level eruption policies when a server stops (they hold their ServerLevel strongly).
        EruptionWritesLevel.register();
        // VO-11. The volcanic bomb: a custom entity (not a falling block) whose landing asks the eruption policy for every block.
        VolcanicBombEntity.register();
        // The speed at which weather travels (clouds, fronts, storm cells, cyclones, tornado tracks): percent of the wind, default 33.
        WeatherSpeedRules.register();
        // R304, R310. The three blocks the bear and the run leave in the world.
        // R297. The guano a seabird cliff is caked in, and the fertiliser a player gathers off it. The item
        // FERTILISES FIRST AND PLACES SECOND ({@link GuanoItem}), and it does its growing by calling vanilla's own
        // bone meal rather than by reimplementing plant growth, which would be a second thing to keep in step for no
        // gain a player could ever see.
        Registry.register(BuiltInRegistries.BLOCK,id("guano"),GUANO);
        var guano=new GuanoItem(GUANO,new net.minecraft.world.item.Item.Properties()
                .setId(ResourceKey.create(Registries.ITEM,id("guano"))).useBlockDescriptionPrefix());
        Registry.register(BuiltInRegistries.ITEM,id("guano"),guano);
        guano.registerBlocks(net.minecraft.world.item.Item.BY_BLOCK,guano);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.NATURAL_BLOCKS).register(entries->entries.accept(guano));
        var churnedEarth=registerBlockItem("churned_earth",CHURNED_EARTH);
        var clawMarks=registerBlockItem("bear_claw_marks",CLAW_MARKS);
        // R397. The redd and the roe a player digs out of one.
        var redd=registerBlockItem("redd",REDD);
        var springVent=registerBlockItem("spring_vent",SPRING_VENT);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.NATURAL_BLOCKS).register(entries->entries.accept(springVent));
        Registry.register(BuiltInRegistries.ITEM,id("salmon_roe"),SALMON_ROE);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.NATURAL_BLOCKS).register(entries->{
            entries.accept(churnedEarth);entries.accept(clawMarks);entries.accept(redd);
        });
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.FOOD_AND_DRINKS).register(entries->entries.accept(SALMON_ROE));
        var sulfide=registerBlockItem("sulfide",SULFIDE);
        var sulfideVent=registerBlockItem("sulfide_vent",SULFIDE_VENT);
        var tubeWorms=registerBlockItem("tube_worms",TUBE_WORMS);
        Registry.register(BuiltInRegistries.PARTICLE_TYPE,id("vent_smoke"),VENT_SMOKE);
        Registry.register(BuiltInRegistries.PARTICLE_TYPE,id("vent_shimmer"),VENT_SHIMMER);
        KelpForestContent.register();
        // R222. The geyser basins' two blocks and the jet's spray, registered here with the rest so the test bootstrap,
        // which reopens the frozen registries for exactly this call, gets them too.
        GeyserContent.register();
        SeaOtterContent.register();
        TiankengContent.register();
        // R381. The tepui's quartzite, its black crust and the sun pitcher, registered here with the rest so the
        // test bootstrap, which reopens the frozen registries for exactly this call, gets them too.
        TepuiContent.register();
        // R254. The páramo's two blocks, the frailejón's trunk of its own dead leaves and the felted rosette on it,
        // registered here with the rest for the test bootstrap's sake as the tepui's are.
        ParamoContent.register();
        // R387 and R388. The hyperarid desert's pavement and the lomas's rootless fog plant, registered here with the
        // rest for the tepui's and the páramo's reason: the test bootstrap reopens the frozen registries for this call.
        AtacamaContent.register();
        // R386. The date palm's trunk, fronds and dates, registered here with the rest for the test bootstrap's sake.
        OasisContent.register();
        // R392. The fynbos: its three plants, the rootstock a sprouting shrub comes back from and the ash a fire
        // leaves, registered here with the rest so the test bootstrap gets them too.
        FynbosContent.register();
        // SB-B1. Heather and wind-combed grass, the two picked blocks of the six surface biomes (bubble ice waits for its pick).
        SurfaceSixContent.register();
        // R176. The ophiolite's two ultramafic rocks. They have to be registered before the lithology tags are read,
        // which is here.
        OphioliteContent.register();
        GreisenContent.register();
        JaspiliteContent.register();
        LateriteContent.register();
        KaolinContent.register();
        SpeleoContent.register();
        VolcanoContent.register();// R440
        GossanContent.register();
        IndicatorFlowers.register();
        FlowerPots.register();
        OreFloatBlock.register();
        // R382. The one block a tower karst plain needs that nothing else has: the black algal band at the waterline.
        TowerKarstContent.register();
        AnchialineContent.register();
        // R479-R485. The seven dry and cold blocks, registered here with the rest for the test bootstrap's sake.
        DryColdContent.register();
        // R222's GeyserContent.register() is called ONCE, a few lines above. Two merges each brought their own copy of
        // the call and of the comment on it, and the second one threw "Adding duplicate key geyser_vent" the moment any
        // in-memory test ran this method -- which is every test that bootstraps content, so the whole suite was failing
        // on main for a reason that had nothing to do with any of them.
        Registry.register(BuiltInRegistries.BLOCK,id("brine"),BRINE);
        var mussels=registerBlockItem("seep_mussels",SEEP_MUSSELS);
        var musselBed=registerBlockItem("mussel_bed",MUSSEL_BED);
        // R273. Quicksand, which belongs to no biome of its own: it is laid inside the biomes that already exist.
        var quicksand=registerBlockItem("quicksand",QUICKSAND);
        var bandedObsidian=registerBlockItem("banded_obsidian",BANDED_OBSIDIAN);
        var pumice=registerBlockItem("pumice",PUMICE);
        // R232. The peat bog's blocks. Suspicious peat is registered into VANILLA's brushable block entity type rather
        // than into one of its own, because it IS a brushable block and a second type would mean a second brush.
        var dirtyIce=registerBlockItem("dirty_ice",DIRTY_ICE);
        var glacialFlour=registerBlockItem("glacial_flour",GLACIAL_FLOUR);
        var peat=registerBlockItem("peat",PEAT);
        var sphagnum=registerBlockItem("sphagnum_moss",SPHAGNUM_MOSS);
        var redSphagnum=registerBlockItem("red_sphagnum",RED_SPHAGNUM);
        var cottonGrass=registerBlockItem("cotton_grass",COTTON_GRASS);
        var suspiciousPeat=registerBlockItem("suspicious_peat",SUSPICIOUS_PEAT);
        // R391. The bulrush of the pothole margins: the one emergent in this world, and the thing a player sees a
        // pothole by from across the plain.
        var bulrush=registerBlockItem("bulrush",BULRUSH);
        // Fabric implements addValidBlock through a mixin on BlockEntityType, and the offline test JVM has no loader
        // and so no mixins: there the call asserts, and catching it leaves suspicious peat a block with no block entity,
        // which is all a test that never places one in a world needs. In the game the mixin is applied and the block
        // brushes exactly as vanilla's suspicious sand and gravel do.
        try {((FabricBlockEntityType)BlockEntityTypes.BRUSHABLE_BLOCK).addValidBlock(SUSPICIOUS_PEAT);}
        catch(AssertionError|LinkageError offline) {/* no mixins outside the game */}
        Registry.register(BuiltInRegistries.ITEM,id("peat_brick"),PEAT_BRICK);
        var sands=java.util.List.of(registerBlockItem("black_sand",BLACK_SAND),registerBlockItem("olivine_sand",OLIVINE_SAND),
                registerBlockItem("coral_sand",CORAL_SAND),registerBlockItem("pink_sand",PINK_SAND),
                registerBlockItem("quartz_sand",QUARTZ_SAND),registerBlockItem("quartz_pebble_sand",QUARTZ_PEBBLE_SAND),
                registerBlockItem("gypsum_sand",GYPSUM_SAND));
        var nodule=registerBlockItem("manganese_nodule",MANGANESE_NODULE);

        // MU-26. Platinum stays bright without wax.
        var platinum=registerBlockItem("platinum_block",new Block(BlockBehaviour.Properties.ofFullCopy(Blocks.IRON_BLOCK)
                .setId(ResourceKey.create(Registries.BLOCK,id("platinum_block")))));
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.BUILDING_BLOCKS).register(entries->entries.accept(platinum));

        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.INGREDIENTS).register(entries->entries.accept(PEAT_BRICK));
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.NATURAL_BLOCKS).register(entries->{
            entries.accept(SALT);entries.accept(worms);entries.accept(tufa);entries.accept(duckweed);entries.accept(tufaVent);entries.accept(sandTufa);entries.accept(halite);entries.accept(gypsum);entries.accept(travertine);entries.accept(ignimbrite);entries.accept(frozenPeat);entries.accept(selenite);entries.accept(seleniteCluster);entries.accept(gypsumFlower);entries.accept(lavacicle);entries.accept(pointedHalite);entries.accept(haliteCluster);entries.accept(oysters);
            entries.accept(SALT);entries.accept(worms);entries.accept(tufa);entries.accept(duckweed);entries.accept(tufaVent);entries.accept(sandTufa);entries.accept(halite);entries.accept(gypsum);entries.accept(travertine);entries.accept(ignimbrite);entries.accept(selenite);entries.accept(seleniteCluster);entries.accept(lavacicle);entries.accept(pointedHalite);entries.accept(haliteCluster);entries.accept(oysters);
            entries.accept(SALT);entries.accept(worms);entries.accept(tufa);entries.accept(duckweed);entries.accept(tufaVent);entries.accept(sandTufa);entries.accept(halite);entries.accept(gypsum);entries.accept(travertine);entries.accept(ignimbrite);entries.accept(greyMud);entries.accept(driedMud);entries.accept(selenite);entries.accept(seleniteCluster);entries.accept(lavacicle);entries.accept(pointedHalite);entries.accept(haliteCluster);entries.accept(oysters);
            entries.accept(sulfide);entries.accept(sulfideVent);entries.accept(tubeWorms);entries.accept(musselBed);entries.accept(mussels);entries.accept(nodule);
            entries.accept(bandedObsidian);entries.accept(pumice);
            entries.accept(peat);entries.accept(sphagnum);entries.accept(redSphagnum);entries.accept(cottonGrass);entries.accept(suspiciousPeat);
            entries.accept(bulrush);entries.accept(floweringLily);
            entries.accept(aragoniteBush);entries.accept(anthoditeTuft);entries.accept(gypsumBlade);entries.accept(helictite);
            entries.accept(dirtyIce);entries.accept(glacialFlour);
            entries.accept(quicksand);
            entries.accept(iceSheet);
            sands.forEach(entries::accept);
        });

        // MU-54. A plain storage block, outside the weathering ladders.
        var tin=registerBlockItem("tin_block",new Block(BlockBehaviour.Properties.ofFullCopy(Blocks.IRON_BLOCK)
                .setId(ResourceKey.create(Registries.BLOCK,id("tin_block")))));
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.BUILDING_BLOCKS).register(entries->entries.accept(tin));

        // MU-51. Keep glass visibility and placement rules, with obsidian's blast resistance.
        var window=registerBlockItem("sapphire_glass",new TransparentBlock(BlockBehaviour.Properties.ofFullCopy(Blocks.GLASS)
                .setId(ResourceKey.create(Registries.BLOCK,id("sapphire_glass")))
                .strength(.6F,Blocks.OBSIDIAN.getExplosionResistance())));
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.COLORED_BLOCKS).register(entries->entries.accept(window));
    }
}
