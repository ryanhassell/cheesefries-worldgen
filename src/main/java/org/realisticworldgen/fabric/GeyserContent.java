package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.fabricmc.fabric.api.particle.v1.FabricParticleTypes;
import net.minecraft.core.Registry;
import net.minecraft.core.particles.SimpleParticleType;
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
import net.minecraft.world.level.block.state.properties.NoteBlockInstrument;
import net.minecraft.world.level.material.MapColor;

/** R222. What a geyser basin is made of that vanilla has not got.
 *
 *  TWO blocks, and no more: nothing here duplicates something the game or this mod already owns. The basin's water is
 *  vanilla water; its coloured bands are vanilla's own sulfur and cinnabar, natural rock, as a hot spring's are;
 *  its quiet steam is R231's {@code WorldgenContent.SPRING_STEAM}; and R206's travertine is the carbonate
 *  cousin a geyser basin does not make. What is genuinely new is the sinter, the orifice and the water an eruption
 *  throws. */
public final class GeyserContent {
    private GeyserContent() {}
    private static Identifier id(String path) {return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path);}

    /** R222, R225. Siliceous sinter, geyserite: the grey-white opaline silica a geyser throws down where its water flashes
     *  to steam, in millimetre laminae that build the whole floor of a basin. Nothing vanilla is it. Calcite and diorite are
     *  massive crystalline rock and the wrong white; quartz is a gem block; tuff and the smooth stones are grey lavas and
     *  sediment, not a spring deposit; and R206's travertine is the CARBONATE deposit of a carbonate spring, cream and
     *  banded, which is the rock a geyser basin does not make. Sinter is porous and only moderately hard, softer than
     *  stone, a shade harder than travertine's pores allow, and it rings dully. */
    public static final Block SILICEOUS_SINTER=new Block(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id("siliceous_sinter")))
            .mapColor(MapColor.TERRACOTTA_WHITE).sound(BlockSoundSets.TUFF).strength(1.1F,3F).requiresCorrectToolForDrops()
            .instrument(NoteBlockInstrument.BASEDRUM));
    /** R222. A geyser vent ({@link GeyserVentBlock}): the orifice in a cone's crest, sinter's own hardness and sound, that
     *  drops plain sinter unless it is taken with Silk Touch. */
    public static final GeyserVentBlock GEYSER_VENT=new GeyserVentBlock(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id("geyser_vent")))
            .mapColor(MapColor.TERRACOTTA_WHITE).sound(BlockSoundSets.TUFF).strength(1.1F,3F).requiresCorrectToolForDrops()
            .instrument(NoteBlockInstrument.BASEDRUM));
    /** R222. A drop of the water an eruption throws: the column of spray a jet stands in, and the drops that arc out of
     *  it and fall back onto the sinter. Drawn by the client's GeyserSprayParticle and spawned only by
     *  {@link GeyserVentBlock#animateTick}, only while a vent is actually erupting and only where a player can see it.
     *  The STEAM of a basin is not its own type: water vapour off hot water is water vapour off hot water, so the
     *  quiet steaming of the pools and the sheet, and the steam torn off the top of a jet, are R231's own
     *  {@link WorldgenContent#SPRING_STEAM}. */
    public static final SimpleParticleType GEYSER_SPRAY=FabricParticleTypes.simple();
    /** R222. The geyser basins' biome, for what has to know a basin from its biome rather than from the model: the
     *  decoration where only the zoomed biome holds, and the client, which has no model, for its steam. */
    public static final ResourceKey<Biome> GEYSER_BASINS_BIOME=ResourceKey.create(Registries.BIOME,id("geyser_basins"));

    static void register() {
        var sinter=block("siliceous_sinter",SILICEOUS_SINTER);
        var vent=block("geyser_vent",GEYSER_VENT);
        Registry.register(BuiltInRegistries.PARTICLE_TYPE,id("geyser_spray"),GEYSER_SPRAY);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.NATURAL_BLOCKS).register(entries->{
            entries.accept(sinter);entries.accept(vent);
        });
    }
    private static BlockItem block(String name,Block block) {
        Registry.register(BuiltInRegistries.BLOCK,id(name),block);
        var item=new BlockItem(block,new Item.Properties().setId(ResourceKey.create(Registries.ITEM,id(name))).useBlockDescriptionPrefix());
        Registry.register(BuiltInRegistries.ITEM,id(name),item);item.registerBlocks(Item.BY_BLOCK,item);
        return item;
    }
}
