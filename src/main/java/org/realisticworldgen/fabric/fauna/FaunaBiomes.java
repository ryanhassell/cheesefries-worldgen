package org.realisticworldgen.fabric.fauna;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Biome;

/** SMALL FAUNA 2.0.2 (SF2-1b). The biome keys a landform habitat rule asks the block half about
 *  ({@code level.getBiome(pos).is(key)}): the biome is the authority at a block, the model claim only predicts it.
 *
 *  Data only: a {@link ResourceKey} is a name, so this class loads with no game bootstrapped (a census or a unit test reads it).
 *  The ids are the biome JSON files under {@code data/realistic_worldgen/worldgen/biome}; a test asserts each file exists.
 *
 *  Program 2's landforms (tiankeng, tower karst, patterned ground, thermokarst, kelp forest) are keyed first; PROGRAM 3's (user,
 *  2026-10-27: "Great start the two things on hold") follow: natron and soda lakes, salar, glaciers, ice shelves, gypsum dunes,
 *  yardangs, hyperarid and stony desert, oasis, hot springs, geyser basins, hydrothermal vents, bioluminescent bays, tepui summit,
 *  fynbos, stone forest, slot canyon, lomas, prairie potholes. */
public final class FaunaBiomes {
    private FaunaBiomes() {}

    private static ResourceKey<Biome> key(String path) {
        return ResourceKey.create(Registries.BIOME,Identifier.fromNamespaceAndPath("realistic_worldgen",path));
    }

    public static final ResourceKey<Biome> TIANKENG=key("tiankeng");
    public static final ResourceKey<Biome> TOWER_KARST=key("tower_karst");
    public static final ResourceKey<Biome> DROWNED_TOWER_KARST=key("drowned_tower_karst");
    public static final ResourceKey<Biome> PATTERNED_GROUND=key("patterned_ground");
    public static final ResourceKey<Biome> THERMOKARST=key("thermokarst");
    public static final ResourceKey<Biome> KELP_FOREST=key("kelp_forest");

    // PROGRAM 3 (SF2-1b)
    public static final ResourceKey<Biome> SODA_LAKES=key("soda_lakes");
    public static final ResourceKey<Biome> NATRON_LAKES=key("natron_lakes");
    public static final ResourceKey<Biome> SALAR=key("salar");
    public static final ResourceKey<Biome> GLACIER=key("glacier");
    public static final ResourceKey<Biome> ICE_SHELF=key("ice_shelf");
    public static final ResourceKey<Biome> HYPERARID_DESERT=key("hyperarid_desert");
    public static final ResourceKey<Biome> STONY_DESERT=key("stony_desert");
    public static final ResourceKey<Biome> OASIS=key("oasis");
    public static final ResourceKey<Biome> GYPSUM_DUNES=key("gypsum_dunes");
    public static final ResourceKey<Biome> YARDANGS=key("yardangs");
    public static final ResourceKey<Biome> SLOT_CANYON=key("slot_canyon");
    public static final ResourceKey<Biome> STONE_FOREST=key("stone_forest");
    public static final ResourceKey<Biome> LOMAS=key("lomas");
    public static final ResourceKey<Biome> PRAIRIE_POTHOLES=key("prairie_potholes");
    public static final ResourceKey<Biome> HYDROTHERMAL_VENTS=key("hydrothermal_vents");
    public static final ResourceKey<Biome> BIOLUMINESCENT_BAY=key("bioluminescent_bay");
    public static final ResourceKey<Biome> HOT_SPRINGS=key("hot_springs");
    public static final ResourceKey<Biome> GEYSER_BASINS=key("geyser_basins");
    public static final ResourceKey<Biome> TEPUI_SUMMIT=key("tepui_summit");
    public static final ResourceKey<Biome> FYNBOS=key("fynbos");

    /** Every key above, for the test that checks each names a biome file. */
    public static final java.util.List<ResourceKey<Biome>> ALL=java.util.List.of(TIANKENG,TOWER_KARST,DROWNED_TOWER_KARST,PATTERNED_GROUND,THERMOKARST,KELP_FOREST,
            SODA_LAKES,NATRON_LAKES,SALAR,GLACIER,ICE_SHELF,HYPERARID_DESERT,STONY_DESERT,OASIS,GYPSUM_DUNES,YARDANGS,SLOT_CANYON,STONE_FOREST,
            LOMAS,PRAIRIE_POTHOLES,HYDROTHERMAL_VENTS,BIOLUMINESCENT_BAY,HOT_SPRINGS,GEYSER_BASINS,TEPUI_SUMMIT,FYNBOS);
}
