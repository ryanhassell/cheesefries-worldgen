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
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;

/** R254: what a páramo has that vanilla does not, which is exactly two things — the frailejón's trunk of its own dead
 *  leaves and the felted rosette on top of it. Everything else up here is already in the game or already in this mod and
 *  is reused as R225 asks: the tussock grass is vanilla's short and tall grass, the mire is this mod's own peat,
 *  sphagnum and cotton grass from R232's bogs (a cushion bog IS a peat mire, cold, wet and base-poor, and inventing a
 *  second set of blocks for one would be inventing a difference that is not there), and the tarns are the lake model's
 *  own water.
 *
 *  THE FOG is a hook and not an effect here. The biome's JSON asks the game for the mist colour and for a near fog
 *  start and end, which is data and costs nothing; the DRIFTING cloud a player walks through belongs to the atmosphere
 *  lane, which owns every such effect in this mod, and it finds this biome by {@link #PARAMO_BIOME}. The mountain cloud it
 *  borrowed from the tepui until then -- the mist particle and the fog pulled in round the player -- was taken out of the
 *  game everywhere on 2026-09-22, as asked for from play ("remove the cloud effect at the top of tepuis from the game
 *  everywhere it is"). */
public final class ParamoContent {
    private ParamoContent() {}
    private static Identifier id(String path) {return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path);}

    /** The shaggy sleeve of dead leaves a frailejón stands on. */
    public static final FrailejonTrunkBlock FRAILEJON_TRUNK=new FrailejonTrunkBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("frailejon_trunk"))).mapColor(MapColor.TERRACOTTA_BROWN).strength(.4F)
            .sound(BlockSoundSets.WOOD).noOcclusion().ignitedByLava().pushReaction(PushReaction.POPPED));
    /** The white felted rosette on top of it. */
    public static final FrailejonBlock FRAILEJON=new FrailejonBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("frailejon"))).mapColor(MapColor.TERRACOTTA_LIGHT_GREEN)
            .noCollision().instabreak().sound(BlockSoundSets.AZALEA_LEAVES).noOcclusion().ignitedByLava().pushReaction(PushReaction.POPPED));
    /** The páramo's biome, for what has to know one from its biome rather than from the model — the atmosphere lane's
     *  mist among them. */
    public static final ResourceKey<Biome> PARAMO_BIOME=ResourceKey.create(Registries.BIOME,id("paramo"));

    static void register() {
        var trunk=block("frailejon_trunk",FRAILEJON_TRUNK);
        var rosette=block("frailejon",FRAILEJON);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.NATURAL_BLOCKS).register(entries->{
            entries.accept(trunk);entries.accept(rosette);
        });
    }
    private static BlockItem block(String name,Block block) {
        Registry.register(BuiltInRegistries.BLOCK,id(name),block);
        var item=new BlockItem(block,new Item.Properties().setId(ResourceKey.create(Registries.ITEM,id(name))).useBlockDescriptionPrefix());
        Registry.register(BuiltInRegistries.ITEM,id(name),item);item.registerBlocks(Item.BY_BLOCK,item);
        return item;
    }
}
