package org.realisticworldgen.fabric;

import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import org.realisticworldgen.planet.Fumaroles;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.Sabkhas;
import org.realisticworldgen.planet.Sands;
import org.realisticworldgen.planet.Sediment;
import org.realisticworldgen.planet.SubBiomes;
import org.realisticworldgen.planet.Wetlands;
import org.realisticworldgen.planet.Shores;
import org.realisticworldgen.planet.Soil;
import org.realisticworldgen.planet.MountainCover;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import java.util.Set;

/** Which biomes stand for vegetation and which for a shore, and the two decisions of the surface pass at the shore:
 *  whether a column is laid with sediment, and how much soil it keeps. In a class of its own so the R227
 *  census asks exactly the questions {@link PlanetChunkGenerator#buildSurface} asks. Keys rather than tags, so the
 *  answer does not depend on a datapack's tag files and a test can ask it of stand-alone holders. */
public final class GroundCover {
    private GroundCover() {}
    /** Biomes named for the trees they grow: every vanilla biome whose own tree feature asks that a sapling survive
     *  on the ground it is placed on. Grove is left out on purpose — its spruces stand on snow through their own
     *  feature, not on soil — and so are plains and meadow, whose trees are a rare accent rather than the biome. */
    public static final Set<ResourceKey<Biome>> TREE_BEARING=Set.of(
            Biomes.FOREST,Biomes.FLOWER_FOREST,Biomes.BIRCH_FOREST,Biomes.OLD_GROWTH_BIRCH_FOREST,Biomes.DARK_FOREST,
            Biomes.PALE_GARDEN,Biomes.TAIGA,Biomes.SNOWY_TAIGA,Biomes.OLD_GROWTH_PINE_TAIGA,Biomes.OLD_GROWTH_SPRUCE_TAIGA,
            Biomes.JUNGLE,Biomes.SPARSE_JUNGLE,Biomes.BAMBOO_JUNGLE,Biomes.CHERRY_GROVE,Biomes.WINDSWEPT_FOREST,
            Biomes.WOODED_BADLANDS,Biomes.SWAMP,Biomes.MANGROVE_SWAMP,Biomes.SAVANNA,Biomes.SAVANNA_PLATEAU,
            Biomes.WINDSWEPT_SAVANNA);
    /** The shore biomes: ground the waves work, which carries transported sediment rather than soil. */
    public static final Set<ResourceKey<Biome>> SHORE=Set.of(Biomes.BEACH,Biomes.SNOWY_BEACH,Biomes.STONY_SHORE);
    /** Dry ground low enough that the swash could reach it: the only ground whose cover depends on the biome. */
    public static boolean margin(int sea,double height,double water) {
        return !Double.isFinite(water)&&height<=sea+Fumaroles.SHORE_MARGIN;
    }
    /** Whether the surface pass lays transported sediment on a column instead of soil (R227).
     *
     *  Under standing water, always. On dry ground only inside the berm margin, and only where the biome placed there
     *  IS a shore. The margin alone used to decide it, and that was the half of the defect the biome did not cause:
     *  every column of flat ground within four metres of the sea — which on the big presets is a coastal plain
     *  hundreds of blocks across — was stripped of its soil whatever stood on it, so a forest behind a beach was
     *  sand and basalt and banded rock with no ground for a tree. Reading the ZOOMED biome at the column, the one the
     *  surface rule and the tree features read, makes the sediment and the biome the same edge block for block: sand
     *  where the beach is, soil where the forest is, and never one under the other. The shore itself is decided by the
     *  model ({@link Shores}), so this follows a cause rather than a name. */
    public static boolean sedimented(int sea,double height,double water,Holder<Biome> biome) {
        return Double.isFinite(water)||margin(sea,height,water)&&shore(biome);
    }
    /** A zoomed sabkha can cover the grass seam on dry land. Only a real sabkha claim
     *  can replace a submerged bed. Keep the channel and wetland exclusions of Sabkhas.holds. */
    static boolean sabkhaFringe(PlanetModel.Sample s) {
        return !Double.isFinite(s.water())&&s.channelDistance()>1.3&&s.wetland()<Wetlands.BIOME_BAR;
    }
    /** The sediment pass still lays a bed at exactly sea level. Let the actual sabkha's
     *  wet grade continue across that last column, never a zoomed biome or a dry crust. */
    static boolean tidalSilt(PlanetModel model,PlanetModel.Sample s,int x,int y,int z,BlockState top) {
        int sea=model.config.seaLevel();
        return top.is(Blocks.PACKED_MUD)&&s.sediment()==Sediment.SILT&&s.water()==sea&&s.height()<=sea
                &&y==s.top(sea)&&SubBiomes.sabkha(model,s,x,z)&&Sabkhas.of(model).floor(s,x,z)==Sabkhas.Floor.MUD;
    }
    /** Keep a real pan. A neighbouring salt-flat quart can close a dry grass seam,
     *  but must respect the same wetland and channel margins as a zoomed sabkha. */
    static boolean saltFlatCrust(PlanetModel.Sample s,boolean flat,boolean zoomed) {
        return flat||zoomed&&sabkhaFringe(s);
    }
    /** Blocks of soil the surface pass keeps on a column: none where sediment is laid, and {@link Soil#blocks}
     *  everywhere else (R187's depth, present up to R239's holding slope) — the same rule the rocky shore claim reads. */
    public static int soilBlocks(boolean sedimented,double slope,double temperature,double moisture,double uplift,long seed,int blockX,int blockZ) {
        return sedimented?0:Soil.blocks(slope,temperature,moisture,uplift,seed,blockX,blockZ);
    }
    /** Restore a supported mountain soil top even when vanilla's mountain biome initially chose stone.
     * Below the top, only continue a soil column actually opened above; named materials never enter as base stone. */
    public static BlockState mountainSoil(boolean baseStone,boolean soilAbove,int depth,MountainCover.Result cover) {
        if(cover==null||!baseStone||depth<0||depth>=cover.soilBlocks()||depth>0&&!soilAbove)return null;
        return (depth>0?Blocks.DIRT:cover.ground()==MountainCover.Kind.GRASS?Blocks.GRASS_BLOCK:Blocks.COARSE_DIRT).defaultBlockState();
    }
    /** Ordinary dirt and grass tops share the same supported result as stone. Distinct ecosystem
     * soils, such as podzol and mycelium, keep their own material and decoration relationships. */
    public static BlockState mountainSoil(BlockState old,boolean baseStone,boolean soilAbove,int depth,MountainCover.Result cover) {
        var restored=mountainSoil(baseStone,soilAbove,depth,cover);
        if(restored!=null)return restored;
        if(depth!=0||cover==null||cover.soilBlocks()<=0
                ||!(old.is(Blocks.GRASS_BLOCK)||old.is(Blocks.DIRT)||old.is(Blocks.COARSE_DIRT)))return null;
        return cover.ground()==MountainCover.Kind.GRASS
                ?old.is(Blocks.GRASS_BLOCK)?old:Blocks.GRASS_BLOCK.defaultBlockState():Blocks.COARSE_DIRT.defaultBlockState();
    }
    /** Surface water was filled before the material rules ran. A vanilla swamp
     * rule can select water for the solid bed itself at fixed Y levels, even on
     * a dry bank. Preserve the mud floor and any water already above it. */
    static BlockState waterOnFloor(Holder<Biome> biome, BlockState substrate, BlockState selected, boolean submerged) {
        if (biome.is(Biomes.SWAMP) || biome.is(Biomes.MANGROVE_SWAMP)) return Blocks.MUD.defaultBlockState();
        return submerged ? selected : substrate;
    }
    public static boolean frozenSurface(BlockState state) {
        return state!=null&&(state.is(Blocks.SNOW_BLOCK)||state.is(Blocks.POWDER_SNOW)||state.is(Blocks.ICE)
                ||state.is(Blocks.PACKED_ICE)||state.is(Blocks.BLUE_ICE));
    }
    /** Called only on a fresh vanilla material-rule answer over default terrain. Existing feature ice
     * and later seasonal snow layers are outside this provenance boundary. */
    public static BlockState mountainFrozen(BlockState selected,MountainCover.Result cover,BlockState fallback) {
        return cover!=null&&!cover.snowSupported()&&frozenSurface(selected)?fallback:selected;
    }
    /** R228. Which sand the surface pass lays where its palette lays plain sand: on the sea's own shore and bed, the
     *  sand {@link Sands} says the grains there came from; anywhere else — a lake above the sea, a river's bed, which
     *  lays its own bed class — ordinary sand. The caller has already decided the column is laid with sediment at all
     *  ({@link #sedimented}) and the surf has decided it is sand (R167), so this chooses a colour and never a grade. */
    public static Sands.Kind sand(Sands sands,int sea,int blockX,int blockZ,org.realisticworldgen.planet.PlanetModel.Sample s) {
        if(s.channelDistance()<1||Double.isFinite(s.water())&&s.water()>sea+.01) return Sands.Kind.TAN;
        return sands.at(blockX,blockZ,sea-s.height());
    }
    /** How far above the berm the biome zoom can carry a shore biome up a bank, in metres: the zoom moves a quart's edge
     *  by up to two blocks, and a backshore rises a few blocks over that. */
    public static final int FRINGE=8;
    /** R228. Whether the surface pass recolours the vanilla beach sand on a dry column just above its berm. The pass lays
     *  no sediment there (the swash does not reach), so vanilla's surface rule for the shore biome the zoom carried up the
     *  bank is what stands, and that is plain sand: a tan rim along the back of a black or coral beach, on the ground the
     *  sediment rule and the zoomed biome disagree about. Such a column's top sand is laid as the shore's own. */
    public static boolean fringe(int sea,double height,double water,Holder<Biome> biome) {
        return !Double.isFinite(water)&&height>sea+Fumaroles.SHORE_MARGIN&&height<=sea+Fumaroles.SHORE_MARGIN+FRINGE&&shore(biome);
    }
    public static boolean treeBearing(Holder<Biome> biome) {return in(biome,TREE_BEARING);}
    public static boolean shore(Holder<Biome> biome) {return in(biome,SHORE);}
    private static boolean in(Holder<Biome> biome,Set<ResourceKey<Biome>> keys) {
        return biome!=null&&biome.unwrapKey().map(keys::contains).orElse(false);
    }
}
