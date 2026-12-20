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
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.PushReaction;
import org.realisticworldgen.planet.Speleothems;
import java.util.EnumMap;
import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.properties.NoteBlockInstrument;
import net.minecraft.world.level.material.MapColor;

/** pkg/speleo. The two rocks that dripstone BLOCK used to stand for. Dripstone block is not a rock: it is vanilla's decoration of a
 *  dripstone-cave biome (the stuff a stalactite grows from there), and the lithology had been using it as the weathered limestone
 *  of KARST and the ore district's skarn. Each is now its own block. */
public final class SpeleoContent {
    private SpeleoContent() {}
    private static Identifier id(String path) {return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path);}

    /** Karst: weathered, pitted limestone, the rock a cave system is dissolved into. Pale grey-buff, honeycombed with solution pits.
     *  As hard as the mod's limestone (the same carbonate), a shade softer for the pitting. */
    public static final Block KARST=new Block(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("karst"))).mapColor(MapColor.STONE)
            .sound(BlockSoundSets.CALCITE).strength(1.1F,5F).requiresCorrectToolForDrops()
            .instrument(NoteBlockInstrument.BASEDRUM));
    /** Skarn: calc-silicate rock, dark brown with garnet and pyroxene, where a granite's fluids met limestone: the host of the contact
     *  ores. Hard and tough, like the hornfels beside it. */
    public static final Block SKARN=new Block(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("skarn"))).mapColor(MapColor.TERRACOTTA_BROWN)
            .sound(BlockSoundSets.STONE).strength(2.4F,8F).requiresCorrectToolForDrops()
            .instrument(NoteBlockInstrument.BASEDRUM));

    /** The hanging root: base, middle and tip, computed from the neighbours ({@link HangingRootBlock}). Vanilla's hanging roots, as to its hardness, sound and offset. */
    public static final HangingRootBlock HANGING_ROOT=new HangingRootBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("hanging_root"))).mapColor(MapColor.DIRT).replaceable().noCollision().instabreak()
            .sound(BlockSoundSets.HANGING_ROOTS).offsetType(BlockBehaviour.OffsetType.XZ).pushReaction(PushReaction.POPPED).ignitedByLava());

    // ------------------------------------------------------------------------------------------------ the speleothem family
    private static final EnumMap<Speleothems.Family,MineralSpeleothemBlock> SPELEOTHEMS=new EnumMap<>(Speleothems.Family.class);
    static {
        for(var family:Speleothems.Family.values()) {
            if(family==Speleothems.Family.HALITE) continue;   // the salt caves' own pointed halite
            double hard=switch(family) {case CALCITE->.5;case GYPSUM->.3;case OPAL->1.0;case LIMONITE->.8;default->.7;};
            var sound=switch(family) {case OPAL->BlockSoundSets.GLASS;case LIMONITE,GYPSUM->BlockSoundSets.TUFF;default->BlockSoundSets.CALCITE;};
            var colour=switch(family) {case CALCITE->MapColor.TERRACOTTA_WHITE;case GYPSUM->MapColor.QUARTZ;case OPAL->MapColor.SNOW;
                case LIMONITE->MapColor.TERRACOTTA_ORANGE;default->MapColor.EMERALD;};
            SPELEOTHEMS.put(family,new MineralSpeleothemBlock(BlockBehaviour.Properties.of()
                    .setId(ResourceKey.create(Registries.BLOCK,id(family.id()+"_speleothem"))).mapColor(colour).sound(sound)
                    .strength((float)hard,(float)hard).noOcclusion().dynamicShape().offsetType(BlockBehaviour.OffsetType.XZ).forceSolidOn()
                    .isValidSpawn(Blocks::never).isRedstoneConductor(Blocks::never).isSuffocating(Blocks::never).isViewBlocking((state,level,pos,box)->false)
                    .pushReaction(PushReaction.POPPED),family));
        }
    }
    /** The stalactite and stalagmite block of a mineral, or null for halite (pointed halite is its own block). */
    public static MineralSpeleothemBlock speleothem(Speleothems.Family family) {return SPELEOTHEMS.get(family);}
    public static java.util.Collection<MineralSpeleothemBlock> speleothems() {return SPELEOTHEMS.values();}

    static void register() {
        var karst=block("karst",KARST);
        var skarn=block("skarn",SKARN);
        var root=block("hanging_root",HANGING_ROOT);
        var formations=new java.util.ArrayList<BlockItem>();
        formations.add(root);
        for(var e:SPELEOTHEMS.entrySet()) formations.add(block(e.getKey().id()+"_speleothem",e.getValue()));
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.NATURAL_BLOCKS).register(entries->{
            entries.accept(karst);entries.accept(skarn);
            formations.forEach(entries::accept);
        });
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.BUILDING_BLOCKS).register(entries->{
            entries.accept(karst);entries.accept(skarn);
        });
    }
    static BlockItem block(String name,Block block) {
        Registry.register(BuiltInRegistries.BLOCK,id(name),block);
        var item=new BlockItem(block,new Item.Properties().setId(ResourceKey.create(Registries.ITEM,id(name))).useBlockDescriptionPrefix());
        Registry.register(BuiltInRegistries.ITEM,id(name),item);item.registerBlocks(Item.BY_BLOCK,item);
        return item;
    }
}
