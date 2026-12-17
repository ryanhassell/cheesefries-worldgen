package org.realisticworldgen.fabric;

import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import org.realisticworldgen.planet.Ecoregions;
import org.realisticworldgen.planet.Shores;

/** Which Minecraft biome an ecoregion zone comes out as.
 *
 *  A table and nothing else, in a class of its own rather than beside the biome source, because the biome
 *  source cannot be loaded outside a running game: its codec is a static field built from the registry
 *  codecs, so touching the class from a unit test throws ExceptionInInitializerError before any test body
 *  runs. The table is the part worth testing exhaustively - a zone mapped to a biome the source does not
 *  declare is a crash at world load - so it lives where a test can reach it.
 */
public final class EcoregionBiomes {
    private EcoregionBiomes() {}
    /** Zone to biome. Several zones deliberately share a biome - two polar positions are both snowy plains,
     *  two hot ones are both savanna - and that is a feature rather than a shortfall: vanilla has no tundra
     *  and no thorn scrub, and merging two positions onto one biome makes the tract the player sees LARGER
     *  than the zone lattice underneath it, which is the direction R178 wants. Where a zone does split, it
     *  splits on flavour, which is planet-relative noise, so a whole tract is pine or a whole tract is
     *  spruce instead of the forest being speckled with both.
     *
     *  Old growth is gated on MATURITY and not on position, because a formation is what grows here and a
     *  stand is how long it has been growing. That is the whole of R179 in the mapping layer: the same
     *  zone comes out as ordinary taiga at the margin and as old-growth taiga on the sheltered, well
     *  watered, long-undisturbed ground the model found for it. */
    public static ResourceKey<Biome> of(Ecoregions.Region r) {
        boolean old=r.maturity()>=Ecoregions.CORE_MATURITY;
        double flavour=r.flavour();int band=r.band();
        return switch(r.zone()) {
            case POLAR_FROST -> flavour>.62?Biomes.ICE_SPIKES:Biomes.SNOWY_PLAINS;
            case POLAR_BARREN,POLAR_TUNDRA -> Biomes.SNOWY_PLAINS;
            case POLAR_SHRUB,POLAR_MIRE -> Biomes.SNOWY_TAIGA;
            case BOREAL_STEPPE -> Biomes.SNOWY_PLAINS;
            case BOREAL_OPEN -> Biomes.SNOWY_TAIGA;
            case BOREAL_TAIGA -> Biomes.TAIGA;
            case BOREAL_CLOSED -> old?oldTaiga(flavour):Biomes.TAIGA;
            case BOREAL_OLD_GROWTH -> oldTaiga(flavour);
            case COOL_STEPPE -> Biomes.PLAINS;
            case COOL_PLAINS -> flavour>.55?Biomes.SUNFLOWER_PLAINS:Biomes.PLAINS;
            // R266. The Dappled Forest takes the cool band's DECIDUOUS positions where the autumn coordinate says a wood
            // here actually turns: the cold, continental, moist side of temperate country (Ecoregions.autumn). It is the
            // aspen and poplar parkland that runs along the inside of every northern continent between the prairie and
            // the boreal forest, and this is the ground the model puts that on. The old-growth CORES are left alone --
            // a dark forest and an old-growth birch wood are stands that took centuries, and a poplar is the pioneer
            // that grows where they have not -- so only the young stand of the top position turns with the other two.
            case COOL_WOODLAND -> dappled(r)?Biomes.DAPPLED_FOREST:Biomes.BIRCH_FOREST;
            case COOL_FOREST -> dappled(r)?Biomes.DAPPLED_FOREST:flavour<-.62?Biomes.FLOWER_FOREST:Biomes.FOREST;
            case COOL_OLD_GROWTH -> old?(flavour<-.15?Biomes.OLD_GROWTH_BIRCH_FOREST:Biomes.DARK_FOREST)
                    :dappled(r)?Biomes.DAPPLED_FOREST:Biomes.FOREST;
            case WARM_DESERT -> Biomes.DESERT;
            case WARM_SCRUB -> Biomes.SAVANNA;
            case WARM_SAVANNA -> Biomes.PLAINS;
            case WARM_FOREST -> flavour>.60?Biomes.CHERRY_GROVE:Biomes.FOREST;
            case WARM_SWAMP -> Biomes.SWAMP;
            case HOT_DESERT -> Biomes.DESERT;
            case HOT_THORN,HOT_SAVANNA -> Biomes.SAVANNA;
            case HOT_FOREST -> Biomes.SPARSE_JUNGLE;
            case HOT_RAINFOREST -> old&&flavour>.35?Biomes.BAMBOO_JUNGLE:Biomes.JUNGLE;
            // The treeline series. Its steps are 52 m of climb apart and the treeline itself is 46 m lower on
            // the sunny side of a hill than on the shaded side, so which of these a column gets is where the
            // aspect signal reaches the snow line and the surface material a player reads together (R183).
            case MONTANE_WOODLAND -> band<=1?Biomes.GROVE:Biomes.WINDSWEPT_FOREST;
            case MONTANE_SCRUB -> band<=1?Biomes.SNOWY_SLOPES:Biomes.MEADOW;
            case MONTANE_SNOW -> band>=3?Biomes.WINDSWEPT_GRAVELLY_HILLS:Biomes.SNOWY_SLOPES;
            case MONTANE_ROCK -> band>=3?Biomes.STONY_PEAKS:flavour>0?Biomes.JAGGED_PEAKS:Biomes.FROZEN_PEAKS;
            // A gallery forest: the strip of different country a big river carries through dry land (R182).
            case RIPARIAN -> band<=1?Biomes.TAIGA:band>=4?Biomes.JUNGLE:Biomes.FOREST;
            // Placed from the bedding field, so the biome and the stepped terrain are the same mask (R169).
            case BADLANDS -> r.maturity()>.30?Biomes.WOODED_BADLANDS
                    :flavour>.45?Biomes.ERODED_BADLANDS:Biomes.BADLANDS;
            // Placed from the terrain's wetland field, at the waterline, on ground that was already wet
            // (R191, R192). Mangrove takes the warm end of the same coast and salt marsh the temperate end.
            case MANGROVE -> Biomes.MANGROVE_SWAMP;
            case MARSH -> Biomes.SWAMP;
            case WATER -> null;
        };
    }
    /** The shore the waves work (R227), or null where there is none. The material decides which: a beach is the
     *  sand the surf sorted and a stony shore the cobble or bare parent rock it could not (R167). */
    public static ResourceKey<Biome> shore(Shores.Kind kind) {
        return switch(kind) {
            case BEACH -> Biomes.BEACH;
            case SNOWY_BEACH -> Biomes.SNOWY_BEACH;
            case STONY_SHORE -> Biomes.STONY_SHORE;
            case NONE -> null;
        };
    }
    /** R266. Whether a cool-band wood is one that turns. One bar on one coordinate, read from the region the ecoregion
     *  model already handed over, so the Dappled Forest is placed by this planet's own climate and never by vanilla's
     *  climate table, and so a test can ask the question without a planet. */
    public static boolean dappled(Ecoregions.Region r) {return r.autumn()>=Ecoregions.AUTUMN_BAR;}
    /** Which conifer. Tract-relative, so a whole forest is one or the other. */
    private static ResourceKey<Biome> oldTaiga(double flavour) {
        return flavour>0?Biomes.OLD_GROWTH_PINE_TAIGA:Biomes.OLD_GROWTH_SPRUCE_TAIGA;
    }
}
