package org.realisticworldgen.fabric;

import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeGenerationSettings;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;

import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/** VANILLA'S ORE, TAKEN OUT OF EVERY BIOME THE PLANET GENERATES (docs/PLAN-ore.md). The ore is the deposits' ({@code Deposits}); the
 *  features that place it without asking the rock are not wanted in any biome, and the planet's biome source hands out vanilla's own
 *  biomes (plains, forest, desert, the mountains) as well as this mod's, so a file edit of the mod's fifty is not enough: vanilla's
 *  biomes carry the same {@code minecraft:ore_*} placed features and are not the mod's to edit.
 *
 *  So the generator is given settings with those features left out: every placed feature of the {@code minecraft} namespace whose path
 *  starts {@code ore_} or {@code ice_cave_ore_} (coal, iron, copper, gold, redstone, lapis, diamond and emerald, and the granite, diorite, andesite and tuff blobs,
 *  gravel, dirt, clay and infested stone that go with them), and the two fossil features ({@code fossil_upper}, {@code fossil_lower}), whose
 *  skeletons are built of bone block with coal ore in them and, in the lower one, diamond ore: found by reading the saved chunks of a
 *  world with the ore features already gone, where 23 coal and 51 diamond ore blocks stood in a bone block's fossil in volcanic rock.
 *  Everything else a biome lists is kept, in its own step and order. The
 *  feature order the generator derives from its biome source is derived from these settings, so it is consistent with what is placed.
 *
 *  The cache is the closure's own, held by the generator it was made for, and a biome's filtered settings are a pure function of the
 *  biome, so a rebuild after a drop is the same. */
final class OreFeatureFilter {
    private OreFeatureFilter() {}

    /** Whether a placed feature is one of vanilla's ore features, or a fossil, which carries coal and diamond ore with it. */
    static boolean vanillaOre(Holder<PlacedFeature> feature) {
        var key=feature.unwrapKey();
        if(key.isEmpty()) return false;
        return vanillaOre(key.get().identifier());
    }

    static boolean vanillaOre(Identifier id) {
        if(!id.getNamespace().equals("minecraft")) return false;
        // Deep Freeze adds a separate family that can replace packed ice and calcite.
        // Keep the cave, icicles, crystals and crevasses, but let planet deposits own ore.
        var path=id.getPath();
        return path.startsWith("ore_")||path.startsWith("ice_cave_ore_")||path.startsWith("fossil_");
    }

    /** The settings of a biome without its vanilla ore. The biome's own settings object where it lists none. */
    static BiomeGenerationSettings without(BiomeGenerationSettings settings) {
        boolean any=false;
        for(var step:settings.features()) for(var feature:step) if(vanillaOre(feature)) {any=true;break;}
        if(!any) return settings;
        var builder=new BiomeGenerationSettings.PlainBuilder();
        for(var carver:settings.getCarvers()) builder.addCarver(carver);
        var steps=settings.features();
        for(int i=0;i<steps.size();i++) {
            HolderSet<PlacedFeature> step=steps.get(i);
            for(var feature:step) if(!vanillaOre(feature)) builder.addFeature(i,feature);
        }
        return builder.build();
    }

    /** The function the chunk generator takes: a biome's settings, without vanilla's ore, remembered per biome. */
    static Function<Holder<Biome>,BiomeGenerationSettings> of() {
        var cache=new ConcurrentHashMap<Holder<Biome>,BiomeGenerationSettings>();
        return biome->cache.computeIfAbsent(biome,b->without(b.value().getGenerationSettings()));
    }
}
