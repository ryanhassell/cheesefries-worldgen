package org.realisticworldgen.fabric.mob;

import org.realisticworldgen.fabric.Heights;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.fabric.RealisticWorldgen;
import org.realisticworldgen.fabric.CrayfishVariant;
import org.realisticworldgen.fabric.PlanetChunkGenerator;
import org.realisticworldgen.fabric.RiverFlow;
import org.realisticworldgen.planet.Ecoregions;
import org.realisticworldgen.planet.Freezing;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.RiverFlowLaw;
import org.realisticworldgen.planet.Shores;
import org.realisticworldgen.planet.TermiteMounds;
import org.realisticworldgen.planet.VolcanicDepths;
import org.realisticworldgen.planet.Wetlands;

/** R366. Places an animal from the model's own fields, the way a biome claim does.
 *
 *  R202 asks for CAUSE: a thing appears because the model describes the process that makes it, never because noise
 *  scattered it over ground that could not produce it. A biome claim has read the planet model directly since the
 *  beginning; an animal's spawn rule has not, and the usual substitute -- a biome list plus "is it on sand" -- is
 *  exactly the noise-scattering R202 forbids, because vanilla's beach biome covers ground the shore rule never claimed.
 *
 *  So an animal asks the same questions the biome source asks, of the same model, at the same column. Every test here
 *  has two forms: one that takes a {@link PlanetModel} and is pure, which a census test and a report tool can call
 *  offline for any preset and any seed; and one that takes a level and finds the model behind it. They are the same
 *  rule, which is what lets a census predict what the game will do rather than describe a different thing. */
public final class MobSpawns {
    private MobSpawns() {}
    public static final TagKey<Block> CRAYFISH_BEDS=TagKey.create(
            Registries.BLOCK,Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"crayfish_beds"));

    /** Shared by the shore decoration pass and the Adelie spawn predicate. */
    public static boolean adelieCoastColumn(PlanetModel planet,int blockX,int blockZ) {
        if(!seabirdStrandColumn(planet,blockX,blockZ,-1.0,SEA_COLD)) return false;
        var shore=shore(planet,blockX,blockZ);
        return shore==Shores.Kind.STONY_SHORE||shore==Shores.Kind.SNOWY_BEACH;
    }

    /** The planet behind a level, or null where the world is not one of ours (a superflat test world, another mod's
     *  dimension). An animal whose rule cannot be answered is not spawned, rather than spawned everywhere. */
    public static PlanetModel planet(LevelAccessor level) {
        if(!(level instanceof ServerLevelAccessor server)) return null;
        return server.getLevel().getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator
                ?generator.model():null;
    }

    // ---------------------------------------------------------------- the shore

    /** The shore the R227 rule claims at a column: beach, snowy beach, stony shore, or none. The BIOME at a block is
     *  not the same question -- a soda lake's band, a sabkha or a wetland takes the shore's ground before the shore
     *  does -- so an animal of the rocky and sandy shores asks this and not the biome. */
    public static Shores.Kind shore(PlanetModel planet,int blockX,int blockZ) {
        return Shores.at(planet,blockX,blockZ);
    }
    public static Shores.Kind shore(LevelAccessor level,BlockPos pos) {
        var planet=planet(level);
        return planet==null?Shores.Kind.NONE:Shores.at(planet,pos.getX(),pos.getZ());
    }
    /** A shore above the waterline that is not frozen over: where a shore animal walks. */
    public static boolean onBareShore(PlanetModel planet,int blockX,int blockZ) {
        var kind=shore(planet,blockX,blockZ);
        if(kind!=Shores.Kind.BEACH&&kind!=Shores.Kind.STONY_SHORE) return false;
        var column=planet.column(blockX,blockZ);
        return column.height()>planet.config.seaLevel()-Shores.SHALLOW;
    }

    // ---------------------------------------------------------------- the wetland

    /** A wetland strong enough for the biome source to have named it one: a marsh, a mangrove, a bog. */
    public static boolean inWetland(PlanetModel planet,int blockX,int blockZ) {
        return planet.column(blockX,blockZ).wetland()>=Wetlands.BIOME_BAR;
    }
    /** Warm wetland, which is where mangrove stands rather than salt marsh, read from the column's own temperature. */
    public static boolean inMangrove(PlanetModel planet,int blockX,int blockZ) {
        var column=planet.column(blockX,blockZ);
        return column.wetland()>=Wetlands.BIOME_BAR&&column.temperature()>.5
                &&Math.abs(column.height()-planet.config.seaLevel())<6;
    }

    // ---------------------------------------------------------------- the fresh-water margin

    /** How far from a channel's centre, in channel widths, a river's own margin reaches. The chunk generator lays a
     *  river's banks out to 2.5, so this is the bank and not the hill behind it. */
    public static final double CHANNEL_MARGIN=2.6;
    /** How far above or below the water's own surface, in metres, ground still counts as its margin. A wader stands in
     *  water it can see the bottom of, so this is ankle deep in one direction and a bank in the other. */
    public static final double MARGIN_DEPTH=2.5;

    /** The margin of fresh or brackish water a wader feeds on: a RIVER'S own bank, a LAKE'S edge, a REED BED or marsh,
     *  or the flat of an ESTUARY where a channel meets the sea. Those are four different fields of the model and they
     *  are asked for separately, because a rule that only knew about rivers would put a heron on a mountain torrent
     *  and none on an oxbow -- and R314 names the oxbows.
     *
     *  Frozen water is excluded on the model's own line ({@link Freezing#MOVING_WATER}), because a wader cannot feed
     *  through ice and a heron on a frozen marsh is exactly the kind of scattering R202 forbids.
     *
     *  This is the whole of what a heron, an egret, a stork, a crane or a snipe needs, which is why it is here rather
     *  than in one of them. */
    public static boolean freshMarginColumn(PlanetModel planet,int blockX,int blockZ) {
        var column=planet.column(blockX,blockZ);
        if(column.temperature()<=Freezing.MOVING_WATER) return false;
        int sea=planet.config.seaLevel();
        double ground=column.height();
        // A river's bank: near the channel, and level with the water the channel is carrying.
        if(column.channelDistance()<CHANNEL_MARGIN&&Double.isFinite(column.riverWater())
                &&Math.abs(ground-column.riverWater())<=MARGIN_DEPTH) return true;
        // A lake's edge: a standing water surface above the sea, and ground at it.
        if(Double.isFinite(column.water())&&column.water()>sea+.01
                &&Math.abs(ground-column.water())<=MARGIN_DEPTH) return true;
        // An estuary: a channel reaching the sea, and ground at the waterline.
        if(column.channelDistance()<CHANNEL_MARGIN&&Math.abs(ground-sea)<=MARGIN_DEPTH) return true;
        // A reed bed, a marsh, an oxbow: the wetland field's own claim, which is where the last three of R314's five
        // named places actually live.
        return column.wetland()>=Wetlands.BIOME_BAR&&ground>=sea-MARGIN_DEPTH;
    }
    // ---------------------------------------------------------------- the prairie potholes (R391)

    /** How far out past a pond's own outline its margin reaches, as a share of the outline: the reed ring and the wet
     *  shore a duck loafs on, and not the dry plain between two ponds. */
    public static final double POTHOLE_MARGIN=1.35;

    /** R391, R202. A PRAIRIE POTHOLE with water in it, or the reed and wet shore round one.
     *
     *  Asked of {@link org.realisticworldgen.planet.PrairiePotholes} and not of the column's water, because the ponds are
     *  cut into the plain after the surface pass and the model's own water field has never heard of them -- which is
     *  exactly why a heron's {@link #freshMarginColumn} found none of them until this clause existed. And asked of the
     *  water the world actually HOLDS: the generator lays every pond at its year's mean
     *  ({@link org.realisticworldgen.planet.PrairiePotholes#mean}) and nothing moves it afterwards -- the seasonal pass
     *  that did was water the game ran, and is gone -- so a hollow the mean leaves dry is a mud scrape with no waterfowl
     *  on it, and a pond that holds water holds it all year. The rule and the blocks cannot disagree. */
    public static boolean potholeColumn(PlanetModel planet,int blockX,int blockZ) {
        return potholeWithin(planet,blockX,blockZ,POTHOLE_MARGIN);
    }
    /** {@link #potholeColumn} with the reach chosen: {@code 1.0} is the pond's own outline (the water itself), the margin
     *  is the outline and its reed and wet shore. */
    public static boolean potholeWithin(PlanetModel planet,int blockX,int blockZ,double reach) {
        var potholes=org.realisticworldgen.planet.PrairiePotholes.of(planet);
        if(!potholes.touches(blockX-8,blockZ-8)) return false;
        var g=potholes.ground(blockX,blockZ);
        if(g==null) return false;
        var field=potholes.field(blockX,blockZ);
        if(field==null) return false;
        var layout=potholes.layout(field);
        for(var pond:layout.at(blockX,blockZ)) {
            if(org.realisticworldgen.planet.PrairiePotholes.mean(pond)==Integer.MIN_VALUE) continue;
            if(layout.depthAt(pond,blockX+.5,blockZ+.5)<reach) return true;
        }
        return false;
    }
    /** The same rule at a position in a level: on the water of a pothole that holds some, or standing on its wet shore
     *  in the open air. */
    public static boolean atPothole(LevelAccessor level,BlockPos pos) {
        var planet=planet(level);
        if(planet==null) return false;
        var state=level.getBlockState(pos);
        boolean onWater=state.getFluidState().is(FluidTags.WATER);
        if(!onWater) {
            if(!state.isAir()) return false;
            var under=level.getBlockState(pos.below());
            if(!under.isSolid()&&!under.getFluidState().is(FluidTags.WATER)) return false;
        } else if(!level.getBlockState(pos.above()).isAir()) return false;
        return potholeColumn(planet,pos.getX(),pos.getZ());
    }

    /** The same rule at a position in a level, with the block conditions a spawn also needs: standing on solid ground
     *  in the open air, at or about the water it is going to feed in. */
    public static boolean atFreshMargin(LevelAccessor level,BlockPos pos) {
        var planet=planet(level);
        if(planet==null) return false;
        if(!level.getBlockState(pos).isAir()) return false;
        var under=level.getBlockState(pos.below());
        if(!under.isSolid()&&!under.getFluidState().is(FluidTags.WATER)) return false;
        // R391. A prairie pothole is a lake's edge the model's water field cannot see, so it is asked for by name.
        if(potholeColumn(planet,pos.getX(),pos.getZ())) return true;
        return freshMarginColumn(planet,pos.getX(),pos.getZ());
    }

    // ---------------------------------------------------------------- the beaver's valley and the otter's bank

    /** How much water a channel may be carrying and still be a stream a beaver can wall across. R301 says it in as
     *  many words -- "a channel NARROW AND SHALLOW ENOUGH TO HOLD" -- and this is that clause at the model's scale,
     *  where {@code flow} is a reach's discharge: below this is the headwater stream a colony dams, above it is a
     *  river that would take the dam out overnight. A channel has to be carrying SOMETHING, too: an empty one is a
     *  dry valley. (The in-world half of the same test is {@link org.realisticworldgen.fabric.BeaverPond#channel},
     *  which measures the actual bank-to-bank width at the actual block the animal is standing at; this is the coarse
     *  half, which is all a spawn rule can ask.) */
    public static final double BEAVER_FLOW_LEAST=org.realisticworldgen.planet.BeaverColonies.FLOW_LEAST,
            BEAVER_FLOW_MOST=org.realisticworldgen.planet.BeaverColonies.FLOW_MOST;
    /** The wood a colony lives in: the same moisture bar the bear's country uses, because it is the same wood. */
    public static final double BEAVER_WET=org.realisticworldgen.planet.BeaverColonies.WET;
    /** The warm end of the beaver's range. R301: "from boreal forest to temperate broadleaf" -- so it reaches a little
     *  further into the warm than the bear does and stops well short of the subtropics. The cold end is the freezing
     *  line for moving water, because a stream that never runs is a stream with no dam on it. */
    public static final double BEAVER_WARMEST=org.realisticworldgen.planet.BeaverColonies.WARMEST;

    /** R202, R301. BEAVER COUNTRY: wooded land above the sea, unfrozen, boreal to temperate, ON OR BESIDE A SMALL
     *  STREAM.
     *
     *  The stream is not optional here the way the river is optional for a bear, and that is the difference between
     *  the two rules: a bear that never finds a river is still a bear, and a beaver that never finds a stream is
     *  nothing at all. So the channel is part of the rule, and the census counts what the rule finds rather than what
     *  a biome list would have allowed. */
    public static boolean beaverValleyColumn(PlanetModel planet,int blockX,int blockZ) {
        // The one rule, the colonies the world starts with read it too (BeaverColonies.valleyColumn): the valley floor,
        // not the hillside over it, because a dam is built where the animal can stand in the water.
        return org.realisticworldgen.planet.BeaverColonies.valleyColumn(planet,planet.column(blockX,blockZ));
    }
    /** The same rule at a position in a level. */
    public static boolean inBeaverValley(LevelAccessor level,BlockPos pos) {
        var planet=planet(level);
        return planet!=null&&beaverValleyColumn(planet,pos.getX(),pos.getZ());
    }

    /** How wooded a bank has to be for an otter to hole up in it. R365 names "rivers, lakes and THEIR WOODED BANKS",
     *  and the wood is what a holt is dug under the roots of. */
    public static final double OTTER_WET=.34;

    /** R202, R365. THE OTTER'S WATER: the same fresh margin a heron feeds on -- a river's bank, a lake's edge, a reed
     *  bed, an estuary -- with a wood on it.
     *
     *  Deliberately the SAME field as the heron's, and deliberately wider than the beaver's: an otter travels a whole
     *  drainage and does not care how much water a reach is carrying, so where a beaver's rule is a thin thread up the
     *  headwaters, an otter's covers every bank on the system. That relationship -- the otter is common on water the
     *  beaver is rare on, and both are found on the same streams -- is the thing the census has to show. */
    public static boolean otterBankColumn(PlanetModel planet,int blockX,int blockZ) {
        if(!freshMarginColumn(planet,blockX,blockZ)) return false;
        var column=planet.column(blockX,blockZ);
        return column.height()>planet.config.seaLevel()&&column.moisture()>=OTTER_WET;
    }
    /** The same rule at a position in a level, on ground or in the shallows: an otter spawns on its own bank. */
    public static boolean onOtterBank(LevelAccessor level,BlockPos pos) {
        var planet=planet(level);
        if(planet==null) return false;
        var under=level.getBlockState(pos.below());
        if(!under.isSolid()&&!under.getFluidState().is(FluidTags.WATER)) return false;
        return otterBankColumn(planet,pos.getX(),pos.getZ());
    }

    // ---------------------------------------------------------------- the cold north

    /** R223's own frozen-ground line, borrowed rather than re-guessed. The patterned ground rule says the polar band
     *  is where frost sorts stones, and R298 puts the musk ox on exactly that country; asking the same field at the
     *  same thresholds is what makes "the patterned ground and tundra of R223" true in code rather than in a comment. */
    public static final double FROZEN_FULL=org.realisticworldgen.planet.PatternedGround.FROZEN_FULL,
            FROZEN_GONE=org.realisticworldgen.planet.PatternedGround.FROZEN_GONE;
    /** How far the reindeer's country reaches past the musk ox's: the taiga's edge. R300 names "tundra, bog and boreal
     *  country" and R298 names the patterned ground alone, so the reindeer's rule is the musk ox's widened and the two
     *  animals share the tundra -- which is the only honest reading of the two requirements standing next to each
     *  other, and is what gives a wolf pack a choice of herd on the ground where both live (R312).
     *
     *  It is -.15 and not warmer, which is {@link org.realisticworldgen.planet.Ecoregions}' own boreal/temperate band
     *  edge (-.13) with a hair of margin. The first value was -.085, which is INSIDE the temperate band, and the
     *  census called a quarter of all the land on SMALL reindeer country -- true to the number and false to the
     *  words: "boreal" is a band this project already draws, and an animal of the cold north does not live in mixed
     *  broadleaf woodland. */
    public static final double BOREAL_GONE=-.15;
    /** Wet enough for anything to grow on: the same aridity gate R223 uses, because a polar desert grows no forage and
     *  carries neither animal. */
    public static final double WET_GONE=org.realisticworldgen.planet.PatternedGround.WET_GONE;
    /** How much relief the open tundra a musk ox herd grazes and rings on will carry, and how much broken ground a
     *  reindeer's range will. A ring needs ground to stand on; a reindeer crosses country a musk ox does not. */
    public static final double OPEN_RELIEF=34,RANGE_RELIEF=96;
    /** How high over the sea the country runs, in metres. The bottom keeps both animals off the tidal flat and the top
     *  keeps them off the ice cap, which is scoured rock and carries no forage. */
    public static final double ABOVE_SEA=2,TUNDRA_TOP=320,RANGE_TOP=520;

    /** How cold a column is on R223's own thermal field. Split out because both rules below want it and because a
     *  census wants to plot it. */
    public static double thermal(PlanetModel planet,int blockX,int blockZ) {
        var at=planet.grid.facePoint(blockX,blockZ);
        return planet.ecoregions().thermal(at.face(),at.u(),at.v(),planet.column(blockX,blockZ).height());
    }
    /** How far from a desert a column is, on the same field R223 reads. */
    public static double wetness(PlanetModel planet,int blockX,int blockZ) {
        var at=planet.grid.facePoint(blockX,blockZ);
        var column=planet.column(blockX,blockZ);
        return planet.ecoregions().aridity(at.face(),at.u(),at.v(),column.moisture(),column.continental());
    }

    /** R298. THE MUSK OX'S COUNTRY: the patterned ground and tundra of R223 -- frozen through, wet enough to carry
     *  forage, open, low and dry underfoot.
     *
     *  This is deliberately the same four clauses R223 lays its polygon fields out on, and for the same reason R202
     *  gives: the animal is placed because the model describes the process that makes its country, not because a biome
     *  list happened to catch it. A musk ox on a frozen lake, on the ice cap, or in a polar desert would each be the
     *  scattering R202 forbids, and each of the four clauses is what refuses one of them. */
    public static boolean tundraColumn(PlanetModel planet,int blockX,int blockZ) {
        var column=planet.column(blockX,blockZ);
        int sea=planet.config.seaLevel();
        double ground=column.height();
        if(ground<=sea+ABOVE_SEA||ground>sea+TUNDRA_TOP) return false;
        // Standing water is not grazing: a frozen lake takes the ground before the tundra does.
        if(Double.isFinite(column.water())&&column.water()>ground-.5) return false;
        if(thermal(planet,blockX,blockZ)>FROZEN_GONE) return false;
        if(wetness(planet,blockX,blockZ)<WET_GONE) return false;
        return planet.relief(planet.grid.cellAt(blockX,blockZ))<=OPEN_RELIEF;
    }
    /** R300. THE REINDEER'S COUNTRY: the same tundra, and the bog and boreal country beyond it. Warmer at the edge,
     *  broken ground allowed, and a wetland counts rather than being excluded -- R300 names the bog by name, and a
     *  wetland column that would fail the dry-ground test a musk ox needs is reindeer country precisely because it is
     *  wet. */
    public static boolean coldRangeColumn(PlanetModel planet,int blockX,int blockZ) {
        var column=planet.column(blockX,blockZ);
        int sea=planet.config.seaLevel();
        double ground=column.height();
        if(ground<=sea+ABOVE_SEA||ground>sea+RANGE_TOP) return false;
        if(Double.isFinite(column.water())&&column.water()>ground-.5) return false;
        if(thermal(planet,blockX,blockZ)>BOREAL_GONE) return false;
        // A bog is wet by definition and is named in the requirement, so it is let through the dryness gate the tundra
        // has to pass.
        boolean bog=column.wetland()>=Wetlands.BIOME_BAR;
        if(!bog&&wetness(planet,blockX,blockZ)<WET_GONE) return false;
        return planet.relief(planet.grid.cellAt(blockX,blockZ))<=RANGE_RELIEF;
    }

    /** The level-side forms: the column rule, plus the block conditions a spawn needs -- room to stand, solid ground
     *  under it, and open sky, because both of these animals live out in the open and neither dens. */
    public static boolean onTundra(LevelAccessor level,BlockPos pos) {return onColdGround(level,pos,true);}
    public static boolean inColdRange(LevelAccessor level,BlockPos pos) {return onColdGround(level,pos,false);}
    private static boolean onColdGround(LevelAccessor level,BlockPos pos,boolean tundra) {
        var planet=planet(level);
        if(planet==null) return false;
        if(!level.getBlockState(pos).isAir()||!level.getBlockState(pos.above()).isAir()) return false;
        var under=level.getBlockState(pos.below());
        if(!under.isSolid()||under.getFluidState().is(FluidTags.WATER)) return false;
        return tundra?tundraColumn(planet,pos.getX(),pos.getZ()):coldRangeColumn(planet,pos.getX(),pos.getZ());
    }

    // ---------------------------------------------------------------- bear country

    /** The coolest and the warmest country a brown bear lives in, on the model's own -1 to 1 temperature. The cold end
     *  is the freezing line for moving water, because a bear's whole year depends on there being a river with fish in
     *  it and on the ground thawing; the warm end is where the temperate forest gives out. Between them is R304's
     *  "boreal and temperate forest, mountain valleys and river country". */
    public static final double BEAR_COLDEST=Freezing.MOVING_WATER,BEAR_WARMEST=.25;
    /** How wet the ground has to be to carry the wood a bear lives in. Below this is steppe, scrub and desert, which
     *  have bears in the real world and do not have R304's bear. */
    public static final double BEAR_WET=.40;

    /** R202, R304. Bear country: unfrozen, cool-to-temperate, WOODED land above the sea.
     *
     *  The point of reading this from the model rather than from a biome list is the same point the heron's rule makes:
     *  vanilla's taiga biome is every cold forest from a coastal rainforest to a frozen bog, and a bear lives in some
     *  of those. The model knows which column is which. What it deliberately does NOT require is a river -- R304 names
     *  river country as one of three places, not as the only one, and a bear in a dry upland wood that walks down to
     *  the river in autumn is the animal, so the river is where it goes rather than where it is put. */
    public static boolean bearCountryColumn(PlanetModel planet,int blockX,int blockZ) {
        var column=planet.column(blockX,blockZ);
        if(column.height()<=planet.config.seaLevel()) return false;
        if(Double.isFinite(column.water())&&column.water()>column.height()) return false;
        double t=column.temperature();
        if(t<=BEAR_COLDEST||t>BEAR_WARMEST) return false;
        return column.moisture()>=BEAR_WET;
    }
    /** The same rule at a position in a level. */
    public static boolean inBearCountry(LevelAccessor level,BlockPos pos) {
        var planet=planet(level);
        return planet!=null&&bearCountryColumn(planet,pos.getX(),pos.getZ());
    }
    /** Bear country WITH a river in it: not a spawn rule, but what the census measures apart, because R304's fishing
     *  and R310's run only happen where the two coincide and the share that does is the thing worth knowing. */
    public static boolean bearRiverColumn(PlanetModel planet,int blockX,int blockZ) {
        if(!bearCountryColumn(planet,blockX,blockZ)) return false;
        var column=planet.column(blockX,blockZ);
        return column.channelDistance()<CHANNEL_MARGIN&&Double.isFinite(column.riverWater());
    }

    // ---------------------------------------------------------------- the living wood

    /** R306, R307. The coarse filters vanilla's spawner is told: every wood vanilla names. The fine rules below refuse
     *  the young and the dry. Kept HERE, beside the fine rules, so the census counts the same two layers the game asks. */
    public static final java.util.List<net.minecraft.resources.ResourceKey<net.minecraft.world.level.biome.Biome>> DEAD_WOOD_BIOMES=
            java.util.List.of(net.minecraft.world.level.biome.Biomes.FOREST,net.minecraft.world.level.biome.Biomes.FLOWER_FOREST,
                    net.minecraft.world.level.biome.Biomes.BIRCH_FOREST,net.minecraft.world.level.biome.Biomes.OLD_GROWTH_BIRCH_FOREST,
                    net.minecraft.world.level.biome.Biomes.DARK_FOREST,net.minecraft.world.level.biome.Biomes.PALE_GARDEN,
                    net.minecraft.world.level.biome.Biomes.TAIGA,net.minecraft.world.level.biome.Biomes.OLD_GROWTH_PINE_TAIGA,
                    net.minecraft.world.level.biome.Biomes.OLD_GROWTH_SPRUCE_TAIGA,net.minecraft.world.level.biome.Biomes.WINDSWEPT_FOREST,
                    net.minecraft.world.level.biome.Biomes.JUNGLE,net.minecraft.world.level.biome.Biomes.SPARSE_JUNGLE,
                    net.minecraft.world.level.biome.Biomes.SAVANNA,net.minecraft.world.level.biome.Biomes.WOODED_BADLANDS,
                    net.minecraft.world.level.biome.Biomes.SWAMP);
    public static final java.util.List<net.minecraft.resources.ResourceKey<net.minecraft.world.level.biome.Biome>> NUT_WOOD_BIOMES=
            java.util.List.of(net.minecraft.world.level.biome.Biomes.FOREST,net.minecraft.world.level.biome.Biomes.FLOWER_FOREST,
                    net.minecraft.world.level.biome.Biomes.DARK_FOREST,net.minecraft.world.level.biome.Biomes.PALE_GARDEN,
                    net.minecraft.world.level.biome.Biomes.OLD_GROWTH_BIRCH_FOREST,net.minecraft.world.level.biome.Biomes.BIRCH_FOREST,
                    net.minecraft.world.level.biome.Biomes.TAIGA,net.minecraft.world.level.biome.Biomes.OLD_GROWTH_PINE_TAIGA,
                    net.minecraft.world.level.biome.Biomes.OLD_GROWTH_SPRUCE_TAIGA,net.minecraft.world.level.biome.Biomes.WINDSWEPT_FOREST,
                    net.minecraft.world.level.biome.Biomes.GROVE);

    /** R202, R307. DEAD WOOD: a stand the model says is old, wet and rotten enough to carry hollows
     *  ({@link org.realisticworldgen.planet.TreeHollows#rate}), which is the wood a woodpecker works. */
    public static boolean deadWoodColumn(PlanetModel planet,int blockX,int blockZ) {
        return org.realisticworldgen.planet.TreeHollows.deadWood(planet,blockX,blockZ);
    }
    /** R202, R306. NUT WOOD: forest of the boreal and temperate bands, whose trees bear the acorns and cones a squirrel
     *  caches ({@link org.realisticworldgen.planet.TreeHollows#nutWood}). */
    public static boolean nutWoodColumn(PlanetModel planet,int blockX,int blockZ) {
        return org.realisticworldgen.planet.TreeHollows.nutWood(planet,blockX,blockZ);
    }
    /** The level forms: the column rule, standing room, and ground under it that is not water. */
    public static boolean inDeadWood(LevelAccessor level,BlockPos pos) {
        var planet=planet(level);
        return planet!=null&&onWoodFloor(level,pos)&&deadWoodColumn(planet,pos.getX(),pos.getZ());
    }
    public static boolean inNutWood(LevelAccessor level,BlockPos pos) {
        var planet=planet(level);
        return planet!=null&&onWoodFloor(level,pos)&&nutWoodColumn(planet,pos.getX(),pos.getZ());
    }
    private static boolean onWoodFloor(LevelAccessor level,BlockPos pos) {
        if(!level.getBlockState(pos).isAir()) return false;
        var under=level.getBlockState(pos.below());
        return under.isSolid()&&!under.getFluidState().is(FluidTags.WATER);
    }

    // ---------------------------------------------------------------- the glider's wood

    /** R401, R202. The warm end and the cool end of the country a sugar glider lives in, on the model's own -1 to 1
     *  temperature, and how wet it has to be to carry the trees.
     *
     *  A sugar glider is an animal of the WARM WET FORESTS -- eucalypt woodland, subtropical and tropical broadleaf --
     *  and the cool end is real: it does not live where the winter kills the blossom, because blossom and sap are the
     *  whole of what it eats. So the band sits ABOVE the bear's warm end rather than overlapping it, and the two
     *  animals share no country, which is what makes finding one mean something. The wet bar is higher than the bear's
     *  too: a glider needs a CLOSED canopy, not a wood, because every journey it makes is from one crown to another. */
    public static final double GLIDER_COOLEST=.22,GLIDER_WARMEST=.92;
    public static final double GLIDER_WET=.52;

    /** R202, R401. Glider country: warm, wet, wooded land above the sea and not standing in water. */
    public static boolean gliderWoodColumn(PlanetModel planet,int blockX,int blockZ) {
        var column=planet.column(blockX,blockZ);
        if(column.height()<=planet.config.seaLevel()) return false;
        if(Double.isFinite(column.water())&&column.water()>column.height()) return false;
        double t=column.temperature();
        if(t<GLIDER_COOLEST||t>GLIDER_WARMEST) return false;
        return column.moisture()>=GLIDER_WET;
    }
    /** The same rule at a position in a level, plus the one thing the column cannot answer: THERE HAS TO BE A TREE.
     *  A glider on open ground is an animal in the wrong place, and the column model knows the country is wooded
     *  without knowing whether this particular block has a trunk on it. */
    public static boolean inGliderWood(LevelAccessor level,BlockPos pos) {
        var planet=planet(level);
        if(planet==null||!gliderWoodColumn(planet,pos.getX(),pos.getZ())) return false;
        // At chunk generation the spawn step may read only its own chunk; in play, the whole ring.
        return Trees.trunkNear(level,pos,6,4,level instanceof net.minecraft.server.level.WorldGenRegion)!=null;
    }

    // ---------------------------------------------------------------- the termite mound savanna

    /** How far a column may be from ground that actually carries mounds and still be a mound-breaker's range, in
     *  blocks. An animal that had to be standing ON a mound field would spawn only in its middle; one that walks half
     *  a kilometre to it is not an animal of that country. */
    public static final int MOUND_RANGE=48;
    /** TM-3. And a colony within this many blocks, because mounds now stand in colonies with wide empty country between and
     *  an animal spawned in the middle of it would be a long walk from food. At most {@link #MOUND_COLD_CELLS} colony cell
     *  is drawn per try: the rest of a cold neighbourhood fills in over later tries. */
    public static final int COLONY_RANGE=128,MOUND_COLD_CELLS=1;

    public static final int ANTEATER_COLONY_PAD=32;
    public static boolean anteaterColumn(PlanetModel planet,int blockX,int blockZ) {
        var mounds=TermiteMounds.of(planet);
        if(!mounds.colonies().reachesCached(blockX,blockZ,ANTEATER_COLONY_PAD,MOUND_COLD_CELLS)) return false;
        if(!grazedGrasslandColumn(planet,blockX,blockZ)) return false;
        return anteaterWarm(thermal(planet,blockX,blockZ));
    }
    /** BF-CENSUS-3. The anteater's design is hot and warm savanna: the grazed rule's own bar ({@link TermiteMounds#WARM_LOW}) opens the cool band, and
     *  with the pad of 32 a census found 231 of its 1,545 MEDIUM 847 columns in it. Thermal over {@link #WARM_BAND}. */
    public static boolean anteaterWarm(double thermal) {return thermal>WARM_BAND;}
    /** The same rule at a position in a level, with the block conditions a spawn needs: room to stand, solid dry ground under it. */
    public static boolean inAnteaterCountry(LevelAccessor level,BlockPos pos) {
        var planet=planet(level);
        if(planet==null) return false;
        if(!level.getBlockState(pos).isAir()||!level.getBlockState(pos.above()).isAir()) return false;
        var under=level.getBlockState(pos.below());
        if(!under.isSolid()||under.getFluidState().is(FluidTags.WATER)) return false;
        return anteaterColumn(planet,pos.getX(),pos.getZ());
    }

    /** R318, R202. THE MOUND-BREAKER'S COUNTRY: the termite mound savanna of R274, asked of the same class that builds
     *  it.
     *
     *  The point of reading {@link TermiteMounds#strength} rather than a biome list is the point the heron's rule
     *  makes: vanilla's savanna biome is painted by the engine's own biome zoom over ground the mound rule never
     *  claimed -- the wet hollows, the closed gallery forest along a creek, the sandy stretches -- and an animal whose
     *  whole living is opening mounds has no business on any of it. The model knows which column is which, and it is
     *  the SAME call the census makes offline, so what is measured is what appears. */
    public static boolean moundSavannaColumn(PlanetModel planet,int blockX,int blockZ) {
        var mounds=TermiteMounds.of(planet);
        // TM-3: mounds stand in colonies now, so the ground that carries mounds is not where they are. No colony near, no animal.
        if(!mounds.colonies().reachesCached(blockX,blockZ,COLONY_RANGE,MOUND_COLD_CELLS)) return false;
        if(mounds.strength(blockX,blockZ)>=TermiteMounds.FIELD_LOW) return true;
        // Or within a night's walk of some: a sampled ring rather than a scan, because this is a spawn rule and it
        // runs on every attempt the engine makes.
        for(int a=0;a<8;a++) {
            double angle=a*Math.PI/4;
            int x=blockX+(int)(MOUND_RANGE*Math.cos(angle)),z=blockZ+(int)(MOUND_RANGE*Math.sin(angle));
            if(mounds.strength(x,z)>=TermiteMounds.FIELD_LOW) return true;
        }
        return false;
    }
    /** The same rule at a position in a level, with the block conditions a spawn needs: room to stand, solid dry
     *  ground under it. */
    public static boolean inMoundSavanna(LevelAccessor level,BlockPos pos) {
        var planet=planet(level);
        if(planet==null) return false;
        if(!level.getBlockState(pos).isAir()||!level.getBlockState(pos.above()).isAir()) return false;
        var under=level.getBlockState(pos.below());
        if(!under.isSolid()||under.getFluidState().is(FluidTags.WATER)) return false;
        return moundSavannaColumn(planet,pos.getX(),pos.getZ());
    }

    /** R321, R202. THE GRAZED GRASSLAND: warm open country with grass on it, which is where grazing animals are and
     *  therefore where the dung beetle's country is.
     *
     *  DELIBERATELY WIDER THAN THE MOUND SAVANNA. R321 says "grassland, savanna and anywhere grazing animals leave
     *  dung", and the mound rule's own clauses -- clay under the ground, deep enough soil, a fall to shed the wet --
     *  are about BUILDING a mound and have nothing to do with where a cow stands. So this reads the two clauses that
     *  do matter, the thermal band and the open end of the habitability continuum, and refuses the wet hollows and
     *  the closed canopy that neither animal lives in. The two ranges overlap over the mound fields, which is where a
     *  player meets both animals at once, and each runs out where the other does not. */
    public static boolean grazedGrasslandColumn(PlanetModel planet,int blockX,int blockZ) {
        var column=planet.column(blockX,blockZ);
        int sea=planet.config.seaLevel();
        if(!grazedLand(column,sea)) return false;
        if(!grazedDry(column)) return false;
        if(!grazedNotWetland(column)) return false;
        var at=planet.grid.facePoint(blockX,blockZ);
        var eco=planet.ecoregions();
        if(!grazedWarm(eco.thermal(at.face(),at.u(),at.v(),column.height()))) return false;
        double hab=eco.habitability(at.face(),at.u(),at.v(),column,0);
        return grazedOpen(hab);
    }
    // The grazed grassland's clauses, one each, shared by the rule above and by the census (BF-CENSUS-2).
    static boolean grazedLand(PlanetModel.Sample column,int sea) {return column.height()>sea+TermiteMounds.ABOVE_SEA;}
    static boolean grazedDry(PlanetModel.Sample column) {return !(Double.isFinite(column.water())&&column.water()>column.height()-.5);}
    static boolean grazedNotWetland(PlanetModel.Sample column) {return column.wetland()<Wetlands.BIOME_BAR;}
    /** BF-CENSUS-3. The edge of the WARM band, {@code Ecoregions.bandEdge(2)} = +.13: the big warm-country animals (crocodile, hippo, elephant,
     *  giant anteater) live in the warm and hot bands, not the cool band that {@link TermiteMounds#WARM_LOW} (-.13) opens. Thermal above this. */
    public static final double WARM_BAND=Ecoregions.bandEdge(2);
    static boolean grazedWarm(double thermal) {return thermal>TermiteMounds.WARM_LOW;}
    static boolean grazedOpen(double hab) {return hab>TermiteMounds.DRY_LOW&&hab<TermiteMounds.CANOPY_GONE;}
    /** Census: the clauses of {@link #grazedGrasslandColumn} in the order land, dry, notWetland, thermal, open. */
    public static boolean[] grazedClauses(PlanetModel planet,int blockX,int blockZ) {
        var column=planet.column(blockX,blockZ);
        var at=planet.grid.facePoint(blockX,blockZ);
        var eco=planet.ecoregions();
        return new boolean[] {grazedLand(column,planet.config.seaLevel()),grazedDry(column),grazedNotWetland(column),
                grazedWarm(eco.thermal(at.face(),at.u(),at.v(),column.height())),
                grazedOpen(eco.habitability(at.face(),at.u(),at.v(),column,0))};
    }
    /** LF2-G0. HOT SAVANNA: grazed grassland ({@link #grazedGrasslandColumn}) in the HOT_THORN or HOT_SAVANNA zone, read as
     *  {@code MeerkatContent.meerkat} reads it, so it never stands in WARM_SCRUB (the kangaroo's country). The giraffe, white rhinoceros,
     *  wildebeest, lion and ostrich rows ask this. */
    public static boolean hotSavannaZone(Ecoregions.Zone zone) {return zone==Ecoregions.Zone.HOT_THORN||zone==Ecoregions.Zone.HOT_SAVANNA;}
    public static boolean hotSavannaColumn(PlanetModel planet,int blockX,int blockZ) {
        if(!grazedGrasslandColumn(planet,blockX,blockZ)) return false;
        return hotSavannaZone(planet.ecoregions().at(blockX,blockZ,planet.column(blockX,blockZ)).zone());
    }
    /** LF2-G0. THE JUNGLE: dry land whose ecoregion zone is HOT_RAINFOREST or HOT_FOREST, the two zones that
     *  {@code EcoregionBiomes} maps to JUNGLE, BAMBOO_JUNGLE and SPARSE_JUNGLE. */
    public static boolean jungleZone(Ecoregions.Zone zone) {return zone==Ecoregions.Zone.HOT_RAINFOREST||zone==Ecoregions.Zone.HOT_FOREST;}
    public static boolean jungleColumn(PlanetModel planet,int blockX,int blockZ) {
        var column=planet.column(blockX,blockZ);
        if(!dryLand(column,planet.config.seaLevel())) return false;
        return jungleZone(planet.ecoregions().at(blockX,blockZ,column).zone());
    }
    /** LF2-G0. THE HOT GALLERY: the strip of riparian forest a big river carries through hot country (RIPARIAN in band 4 is JUNGLE in
     *  {@code EcoregionBiomes}), on dry land. */
    public static boolean galleryZone(Ecoregions.Zone zone,int band) {return zone==Ecoregions.Zone.RIPARIAN&&band>=4;}
    public static boolean galleryColumn(PlanetModel planet,int blockX,int blockZ) {
        var column=planet.column(blockX,blockZ);
        if(!dryLand(column,planet.config.seaLevel())) return false;
        var region=planet.ecoregions().at(blockX,blockZ,column);
        return galleryZone(region.zone(),region.band());
    }
    /** The same rule at a position in a level, with the block conditions a spawn needs. */
    public static boolean onGrazedGrassland(LevelAccessor level,BlockPos pos) {
        var planet=planet(level);
        if(planet==null) return false;
        if(!level.getBlockState(pos).isAir()) return false;
        var under=level.getBlockState(pos.below());
        if(!under.isSolid()||under.getFluidState().is(FluidTags.WATER)) return false;
        return grazedGrasslandColumn(planet,pos.getX(),pos.getZ());
    }

    // ---------------------------------------------------------------- the block the animal stands on

    /** Ground a shore animal will stand on: the surf-sorted sand and gravel of a beach, or the rock of a stony one.
     *  Read from the block, not from the model, because by the time an animal spawns the surface pass has run and the
     *  block is the ground -- the model says WHERE a shore is, the block says what the surf left there. */
    public static boolean shoreGround(BlockState state) {
        return state.is(Blocks.SAND)||state.is(Blocks.GRAVEL)||state.is(Blocks.RED_SAND)
                ||state.is(Blocks.STONE)||state.is(Blocks.COBBLESTONE)||state.is(Blocks.ANDESITE)
                ||state.is(Blocks.BASALT)||state.is(Blocks.CALCITE)||state.is(Blocks.CLAY)
                ||state.is(Blocks.MUD)||state.is(Blocks.MUDDY_MANGROVE_ROOTS);
    }
    /** Wet sand: sand or gravel with water within a block of it, which is what a burrowing shore animal digs into and
     *  what the tideline actually is. */
    public static boolean wetSand(LevelAccessor level,BlockPos pos) {
        // Burrowing animals check this repeatedly. Never fetch a neighboring
        // chunk for a possible tideline, even when the animal crosses a seam.
        if(!level.hasChunkAt(pos))return false;
        var state=level.getBlockState(pos);
        if(!state.is(Blocks.SAND)&&!state.is(Blocks.GRAVEL)&&!state.is(Blocks.RED_SAND)&&!state.is(Blocks.CLAY)) return false;
        for(var side:net.minecraft.core.Direction.values()) {
            var neighbor=pos.relative(side);
            if(level.hasChunkAt(neighbor)&&level.getFluidState(neighbor).is(FluidTags.WATER)) return true;
        }
        return level.getFluidState(pos.above(2)).is(FluidTags.WATER);
    }

    // ---------------------------------------------------------------- the whole rule

    /** The rule a shore animal spawns on: standing on the ground of a shore the R227 rule claims, or on the ground of a
     *  wetland's own tidal fringe, at the waterline rather than up the hill behind it, in the open air.
     *
     *  This is the whole of what a crab, a hermit crab, a turnstone or a sandhopper needs, which is why it is here
     *  rather than in one of them. */
    public static boolean onTheStrand(LevelAccessor level,BlockPos pos,int aboveSea,int belowSea) {
        var planet=planet(level);
        if(planet==null) return false;
        int sea=planet.config.seaLevel();
        if(pos.getY()>sea+aboveSea||pos.getY()<sea-belowSea) return false;
        if(!level.getBlockState(pos).isAir()) return false;
        if(!shoreGround(level.getBlockState(pos.below()))) return false;
        return onBareShore(planet,pos.getX(),pos.getZ())||inWetland(planet,pos.getX(),pos.getZ());
    }
    /** The same rule read from the model alone, for a census: no blocks, so it answers for a column rather than for a
     *  position, and it is the part of the rule a report can measure over a whole planet. */
    public static boolean strandColumn(PlanetModel planet,int blockX,int blockZ,int aboveSea,int belowSea) {
        var column=planet.column(blockX,blockZ);
        int sea=planet.config.seaLevel();
        double ground=Double.isFinite(column.water())?column.water():column.height();
        if(ground>sea+aboveSea||ground<sea-belowSea) return false;
        return onBareShore(planet,blockX,blockZ)||inWetland(planet,blockX,blockZ);
    }

    // ---------------------------------------------------------------- the seabird coast (R344, R332, R362, R297)

    /** THE SEABIRD COAST RULES, in one place so the coasts do not drift apart.
     *
     *  A SEABIRD COAST IS NOT A BEACH. What makes one is what is IN the water -- the penguin wants a cold coast with a
     *  shoal -- so the field that decides is {@code PlanetModel.Sample.productivity}, the nutrient that
     *  upwelling and runoff bring onto a shelf, which is the same field R042's mask and R296's kelp forests already
     *  read. A coast with no productivity has no shoal under it and therefore no seabird over it, however handsome the
     *  cliff is, and that is the whole causal chain R202 asks for.
     *
     *  THE TEMPERATURE IS THE SEPARATOR: one rule with a band, so the penguin takes the cold end.
     *
     *  Everything here is column reads and arithmetic. No blocks, so a census answers it for a whole planet offline. */

    /** Productivity at which there is a shoal worth a bird's while. Kelp's own fertile bar is where a coast starts to
     *  be fed at all; a seabird colony wants better than the start of it. */
    public static final double SHOAL=.36;
    /** The cold and the warm ends of the sea, on the climate table's own scale. A penguin works the cold alone; bait balls
     *  (Baitballs) cut their predators at these lines. */
    public static final double SEA_COLD=.30,SEA_WARM=.52;
    /** How deep the sea under a colony on FAST ICE may be. Here rather than in PenguinContent because it is a fact about
     *  sea ice and not about the bird, and because a headless tool can read it here: PenguinContent's own initialiser
     *  builds EntityTypes and needs a bootstrapped game. PenguinContent.FAST_ICE_DEEPEST reads this. */
    public static final int FAST_ICE_DEEPEST=40;
    /** How far above the sea a coast has to stand before it is a CLIFF a bird will nest on the face of (R297, R344),
     *  and how high is past being a sea cliff at all -- R227's own ceiling for bare rock at the waterline. */
    public static final int CLIFF_LEAST=11,CLIFF_MOST=(int)org.realisticworldgen.planet.Shores.CLIFF_TOP;

    /** Whether there is a shoal off this column: productive water, within a band of temperature. The one question the
     *  seabird coasts ask that is about the sea rather than about the rock. */
    public static boolean shoalWater(PlanetModel planet,int blockX,int blockZ,double coldest,double warmest) {
        var column=planet.column(blockX,blockZ);
        if(column.temperature()<coldest||column.temperature()>warmest) return false;
        return column.productivity()>=SHOAL;
    }
    /** Sea a seabird can work: open water with a shoal in it. The openness is R227's own fetch ring, so a lagoon two
     *  dozen blocks across is refused here for the same reason it grows no beach. */
    public static boolean seabirdSeaColumn(PlanetModel planet,int blockX,int blockZ,double coldest,double warmest) {
        var column=planet.column(blockX,blockZ);
        int sea=planet.config.seaLevel();
        if(column.height()>sea-2) return false;
        if(!shoalWater(planet,blockX,blockZ,coldest,warmest)) return false;
        return org.realisticworldgen.planet.Shores.openness(planet,blockX,blockZ,sea)>=.35;
    }
    /** Whether any sea within a short reach of a dry column carries a shoal. Sixteen points on a ring, which is what
     *  the shore rule itself uses and is enough for a coast that runs in any direction. */
    public static boolean seaNear(PlanetModel planet,int blockX,int blockZ,double coldest,double warmest) {
        int sea=planet.config.seaLevel();
        for(int[] offset:SEAWARD) {
            int x=blockX+offset[0],z=blockZ+offset[1];
            if(planet.column(x,z).height()>sea) continue;
            if(shoalWater(planet,x,z,coldest,warmest)) return true;
        }
        return false;
    }
    /** A ring of offsets out to the reach a cliff's own foot can be at. */
    private static final int[][] SEAWARD=ring(28);
    private static int[][] ring(int reach) {
        var out=new int[16][2];
        for(int k=0;k<16;k++) {
            double angle=k*Math.PI/8;
            out[k][0]=(int)Math.round(Math.cos(angle)*reach);
            out[k][1]=(int)Math.round(Math.sin(angle)*reach);
        }
        return out;
    }
    /** R332, R362. The FLAT seabird coast: a sandbar, a spit or a low shore with productive water off it, which is
     *  where a penguin's colony sits. No cliff wanted, and the ground is the
     *  shore's own sand or gravel rather than bare rock. */
    public static boolean seabirdStrandColumn(PlanetModel planet,int blockX,int blockZ,double coldest,double warmest) {
        int sea=planet.config.seaLevel();
        double above=planet.column(blockX,blockZ).height()-sea;
        if(above<0||above>CLIFF_LEAST) return false;
        if(shore(planet,blockX,blockZ)==org.realisticworldgen.planet.Shores.Kind.NONE) return false;
        return seaNear(planet,blockX,blockZ,coldest,warmest);
    }
    /** The level form of {@link #seabirdStrandColumn}: standing on shore ground at the waterline in the open air. */
    public static boolean onSeabirdStrand(LevelAccessor level,BlockPos pos,double coldest,double warmest) {
        var planet=planet(level);
        if(planet==null) return false;
        if(!level.getBlockState(pos).isAir()) return false;
        if(!shoreGround(level.getBlockState(pos.below()))) return false;
        return seabirdStrandColumn(planet,pos.getX(),pos.getZ(),coldest,warmest);
    }

    // ---------------------------------------------------------------- the frozen sea (R363, R364)

    /** THE ARCTIC IS ONE FIELD ASKED TWICE, and it is the same field the rivers freeze on.
     *
     *  R363 puts the walrus on "arctic coasts and pack ice" and R364 puts the narwhal "under and around the sea ice",
     *  so both animals are placed by where the sea has a LID on it -- and this planet already knows where that is:
     *  {@link Freezing#MOVING_WATER} is the line the climate table hands its frozen biomes, which is what puts ice on
     *  the ocean's surface in the first place. Reading it here rather than inventing a second cold line is the same
     *  discipline the tundra rule follows, and it means a walrus hauls out at exactly the latitude a player sees the
     *  sea go white.
     *
     *  The two animals then split the same water by DEPTH, which is what actually separates them: a walrus feeds on
     *  the bottom and cannot live where the bottom is out of reach, and a narwhal is a deep-water whale that comes
     *  into the shallows for nothing. One rule, one field, two bands -- as the seabirds' coast is one rule with three
     *  temperature bands. */
    public static boolean frozenSeaColumn(PlanetModel planet,int blockX,int blockZ) {
        var column=planet.column(blockX,blockZ);
        if(column.height()>planet.config.seaLevel()) return false;
        return Freezing.freezesMovingWater(column.temperature());
    }
    /** How deep a walrus will go for a clam, in metres. It is a bottom feeder and a shallow-shelf animal: past this
     *  the floor is out of reach and the animal has no reason to be there. */
    public static final int WALRUS_DIVE=24;
    /** How deep the water a narwhal keeps to, and how far the two animals' bands overlap -- deliberately a little,
     *  because the edge of a shelf is where both of them actually are. */
    public static final int NARWHAL_DEEP=16;
    /** How far above the sea a floe or a shingle bank a walrus hauls out on may stand. A walrus levers itself out of
     *  the water with its tusks and cannot climb: a cliff is not a haul-out, however arctic it is. */
    public static final int HAUL_OUT_TOP=4;

    /** The sea floor a walrus roots clams out of: frozen water, within its dive, over SOFT ground.
     *
     *  The sediment clause is the causal one and it is the whole of why this is not "cold shallow water". A clam bed
     *  is something that lives IN the bottom, so the bottom has to be something a whisker can be pushed into -- sand,
     *  silt or clay -- and a walrus rooting a gravel bar or a bare volcanic shelf would be the scattering R202
     *  forbids. {@link org.realisticworldgen.planet.Sediment} is the model's own answer for what the floor is made
     *  of, and it is what the chunk generator lays the floor from. */
    public static boolean clamBedColumn(PlanetModel planet,int blockX,int blockZ) {
        if(!frozenSeaColumn(planet,blockX,blockZ)) return false;
        var column=planet.column(blockX,blockZ);
        if(planet.config.seaLevel()-column.height()>WALRUS_DIVE) return false;
        return softFloor(column.sediment());
    }
    /** Ground a whisker can be pushed into. Gravel, carbonate, volcanic and abyssal floors are not. */
    public static boolean softFloor(org.realisticworldgen.planet.Sediment sediment) {
        return sediment==org.realisticworldgen.planet.Sediment.SAND
                ||sediment==org.realisticworldgen.planet.Sediment.SILT
                ||sediment==org.realisticworldgen.planet.Sediment.CLAY;
    }

    /** R363. THE WALRUS'S HAUL-OUT: a low arctic shore with a clam bed off it.
     *
     *  Both halves are required and each refuses a different wrong place. Without the shore the animal is a seal in
     *  open water; without the CLAM BED it is an animal with nothing to eat, standing on a frozen coast because the
     *  coast was frozen -- which is the "exists in code and means nothing" failure R202 was written about. A herd of
     *  walrus on a beach means there is a clam bed under the water in front of it, the same way a working line of
     *  a seabird means there are fish. */
    public static boolean walrusCoastColumn(PlanetModel planet,int blockX,int blockZ) {
        int sea=planet.config.seaLevel();
        double above=planet.column(blockX,blockZ).height()-sea;
        if(above<0||above>HAUL_OUT_TOP) return false;
        if(!Freezing.freezesMovingWater(planet.column(blockX,blockZ).temperature())) return false;
        if(shore(planet,blockX,blockZ)==Shores.Kind.NONE) return false;
        return clamBedNear(planet,blockX,blockZ);
    }
    /** Whether any sea within a short reach of a dry column is a clam bed. The same sixteen-point ring the seabird
     *  rules use, for the same reason: a coast runs in any direction and one offset would only find the ones that
     *  happen to face it. */
    public static boolean clamBedNear(PlanetModel planet,int blockX,int blockZ) {
        for(int[] offset:SEAWARD) if(clamBedColumn(planet,blockX+offset[0],blockZ+offset[1])) return true;
        return false;
    }
    /** The level form: standing on shore ground at the waterline, or on the ice itself, under open sky. A walrus is
     *  as much at home on a floe as on shingle, and R363 names both, so the ice counts as ground here. */
    public static boolean onWalrusCoast(LevelAccessor level,BlockPos pos) {
        var planet=planet(level);
        if(planet==null) return false;
        if(!level.getBlockState(pos).isAir()) return false;
        var under=level.getBlockState(pos.below());
        if(!shoreGround(under)&&!under.is(net.minecraft.tags.BlockTags.ICE)) return false;
        return walrusCoastColumn(planet,pos.getX(),pos.getZ());
    }

    /** R364. THE NARWHAL'S WATER: deep, frozen over, and OPEN -- a pod lives under a sheet of ice and not in a fjord
     *  puddle, so R227's own fetch ring decides the openness, exactly as it does for a seabird's sea. */
    public static boolean narwhalWaterColumn(PlanetModel planet,int blockX,int blockZ) {
        if(!frozenSeaColumn(planet,blockX,blockZ)) return false;
        int sea=planet.config.seaLevel();
        if(sea-planet.column(blockX,blockZ).height()<NARWHAL_DEEP) return false;
        return Shores.openness(planet,blockX,blockZ,sea)>=.45;
    }
    /** The level form: in water, with the column rule under it. */
    public static boolean inNarwhalWater(LevelAccessor level,BlockPos pos) {
        var planet=planet(level);
        if(planet==null) return false;
        if(!level.getFluidState(pos).is(FluidTags.WATER)) return false;
        return narwhalWaterColumn(planet,pos.getX(),pos.getZ());
    }

    // ---------------------------------------------------------------- the dark water (R291, R292, R293)

    /** How deep under the sea a floor has to be before it is the DEEP floor a giant isopod lives on. The two features
     *  R293 names have their own minimums -- a brine pool needs {@link org.realisticworldgen.planet.BrinePools#DEEP_MIN}
     *  and a vent field {@link org.realisticworldgen.planet.HydrothermalVents#DEPTH_MIN} -- so this is not a third
     *  opinion about where the deep sea is, it is the shallower of the two, and the features themselves do the rest. */
    public static final double ISOPOD_DEEP=Math.min(org.realisticworldgen.planet.BrinePools.DEEP_MIN,
            org.realisticworldgen.planet.HydrothermalVents.DEPTH_MIN);

    /** R291. Water in a cave: the mod's own cave rivers (R201's passages and pools) and R275's anchialine caves.
     *
     *  CAUSE (R202), not a biome list. A blind cave fish lives where there is water underground with a roof over it, and
     *  that is a fact about the hydrology: a cave river's wetted channel, or an anchialine system's flooded void. Both
     *  are computed by the model whether a chunk exists or not, so a census can count them and the game spawns by the
     *  same answer. */
    public static boolean caveWaterColumn(PlanetModel planet,int blockX,int blockZ) {
        var anchialine=planet.anchialineCaves().column(blockX,blockZ);
        if(anchialine!=null&&anchialine.inside) return true;
        var river=planet.caveRivers().column(blockX,blockZ);
        return river!=null&&river.wet;
    }
    /** R292. The STILL water of a cave: an anchialine cave, whose whole body stands, and a cave river's pools and its
     *  flooded sump -- never its running channel. An olm lies on the bottom of a pool for hours at a time and a current
     *  is the one thing that would make that impossible, so the rule is the hydrology's own word for standing water
     *  ({@link org.realisticworldgen.planet.CaveRivers.Column#still()}) rather than a guess from the terrain. */
    public static boolean stillCaveWaterColumn(PlanetModel planet,int blockX,int blockZ) {
        var anchialine=planet.anchialineCaves().column(blockX,blockZ);
        if(anchialine!=null&&anchialine.inside) return true;
        var river=planet.caveRivers().column(blockX,blockZ);
        return river!=null&&river.still();
    }
    /** Whether an anchialine system claims this column at all, which is what tells the fish there is a halocline here to
     *  keep under. Null where there is none, so a caller can tell "no system" from "a system, and this is its fresh". */
    public static org.realisticworldgen.planet.AnchialineCaves.Column anchialine(PlanetModel planet,int blockX,int blockZ) {
        var column=planet.anchialineCaves().column(blockX,blockZ);
        return column!=null&&column.inside?column:null;
    }

    /** R291, R292, in the game. The block must be water the level agrees is water -- the fine rule never invents water
     *  the chunk has not got -- AND the model must say which water it is. In an anchialine cave the fish belongs BELOW
     *  the halocline and the olm in either layer, which is the one difference between the two rules.
     *
     *  @param salt true for an animal that must be in the salt water under the halocline (the blind cave fish). */
    public static boolean inCaveWater(LevelAccessor level,BlockPos pos,boolean still,boolean salt) {
        if(!level.getFluidState(pos).is(FluidTags.WATER)) return false;
        var planet=planet(level);
        if(planet==null) return false;
        int x=pos.getX(),y=pos.getY(),z=pos.getZ();
        var anchialine=anchialine(planet,x,z);
        if(anchialine!=null) return salt?anchialine.salt(y):anchialine.salt(y)||anchialine.fresh(y);
        var river=planet.caveRivers().column(x,z);
        if(river==null||!river.wet) return false;
        if(still&&!river.still()) return false;
        // Inside the water itself, not the rock under it or the air over it.
        return y>river.bed&&y<=river.level;
    }

    /** R293. The deep sea floor a giant isopod scavenges: round a brine pool of R217, or over a hydrothermal field of
     *  R216. Both are the model's own features, sited by the processes that make them -- a salt dome's collapse and a
     *  spreading ridge's heat -- so R202's "caused" is satisfied by asking THEM and never by scattering an animal over
     *  deep water, which is most of the planet.
     *
     *  The cold seep of R293's third clause is the brine pool's own: the mussel beds the dressing lays on the first
     *  blocks of a pool's shore ARE the seep, so a rule that takes the pool's window takes its seeps with it. */
    public static boolean isopodFloorColumn(PlanetModel planet,int blockX,int blockZ) {
        var column=planet.column(blockX,blockZ);
        if(column.height()>planet.config.seaLevel()-ISOPOD_DEEP) return false;
        var brine=planet.brinePools().column(blockX,blockZ);
        // A pool's window is the bowl, its rim and its shore, which is exactly "round the brine pool". The brine itself
        // is included: an isopod walks into a brine pool's edge and out again, which is what they are famously seen doing.
        if(brine!=null&&(brine.brine||brine.shore>=0)) return true;
        var fields=planet.hydrothermalVents().near(blockX,blockZ,blockX,blockZ);
        for(var field:fields) if(field.outline(blockX,blockZ)<1.4) return true;
        for(var field:fields) for(var edifice:field.edifices())
            if(Math.hypot(blockX+.5-edifice.x,blockZ+.5-edifice.z)<edifice.reach()) return true;
        return false;
    }
    /** The same in the game, at a block: the floor rule, plus water over it, because an isopod walks the floor UNDER the
     *  sea and not the dry rim of anything. */
    public static boolean onIsopodFloor(LevelAccessor level,BlockPos pos) {
        var planet=planet(level);
        if(planet==null) return false;
        if(!level.getFluidState(pos).is(FluidTags.WATER)) return false;
        return isopodFloorColumn(planet,pos.getX(),pos.getZ());
    }

    // ---------------------------------------------------------------- the open ocean (R319, R333)

    /** R319, R202. THE WHALE'S ROAD, in the game: water the level agrees is water, over a column
     *  {@link org.realisticworldgen.planet.WhaleRoads#road} calls open deep ocean.
     *
     *  This is the loosest animal rule in the mod and it is loose on purpose. Every other animal here is placed by a
     *  narrow cause -- a brine pool's rim, a crag above the treeline, a beach at the waterline -- because every other
     *  animal lives in a particular kind of place. A great whale does not: crossing the whole ocean from the ice to the
     *  tropics is the thing the animal IS, and a rule that pinned it to one band would be inventing a habitat R319 does
     *  not describe. What the rule refuses is everything that is not an ocean: the shelf, the sound, the fjord, the
     *  lagoon and the strait, all of which fail on depth or on R227's own fetch ring. */
    public static boolean inWhaleWater(LevelAccessor level,BlockPos pos) {
        var planet=planet(level);
        if(planet==null) return false;
        if(!level.getFluidState(pos).is(FluidTags.WATER)) return false;
        return org.realisticworldgen.planet.WhaleRoads.road(planet,pos.getX(),pos.getZ());
    }
    /** R333, R202. THE POD'S WATER: the cold and polar end of the same sea, shallower-bounded because an orca works a
     *  shelf and an ice edge as readily as it works the deep. */
    public static boolean inOrcaWater(LevelAccessor level,BlockPos pos) {
        var planet=planet(level);
        if(planet==null) return false;
        if(!level.getFluidState(pos).is(FluidTags.WATER)) return false;
        return org.realisticworldgen.planet.WhaleRoads.orcaWater(planet,pos.getX(),pos.getZ());
    }

    // ---------------------------------------------------------------- the crags (R331)

    /** How broken the ground of a crag is, on the same relief field the tundra rules read. The tundra is capped at
     *  {@link #OPEN_RELIEF}=34 and a reindeer's range at 96; a cliff an ibex stands on is the other end of that
     *  scale entirely, which is what makes one number enough to say "crag" rather than "hill". */
    public static final double CRAG_RELIEF=120;
    /** How far above the local treeline the ground must stand. R331 says "above the treeline" and this planet has a
     *  real one -- {@link org.realisticworldgen.planet.Ecoregions#treeline} -- so the rule reads it rather than
     *  guessing an altitude. Zero would be the line itself; a few metres of margin keeps an ibex out of the last
     *  scrub, which is where the montane series is still woodland. */
    /*  BF-CENSUS-4 (user yes, 2026-11-10, from the census sweeps): was 24 (a margin ABOVE the line); now -60, so the crag reaches 60 m BELOW the local
     *  treeline, where the montane scrub and the ragged line are still bare broken rock. Read by the ibex, the snow leopard and the condor's crag48
     *  only; the canyon wren and the rock hyrax keep {@link #WREN_CRAG_ABOVE_TREELINE}. */
    public static final double ABOVE_TREELINE=-60;
    /** The canyon wren's (and, through wrenWallColumn, the rock hyrax's) treeline bar: the old 24, unchanged by BF-CENSUS-4. */
    public static final double WREN_CRAG_ABOVE_TREELINE=24;
    /** How high is past living on at all: the ice cap carries no forage and no lichen, and an ibex is a grazer. */
    public static final double CRAG_TOP=1400;

    /** R331, R202. THE IBEX'S COUNTRY: bare broken rock standing above the treeline.
     *
     *  Three clauses, and the middle one is the requirement's own word. ABOVE THE TREELINE is asked of
     *  {@link org.realisticworldgen.planet.Ecoregions}, which already computes where trees give out on this planet
     *  from thermal coordinate, continental dryness and the aspect of the slope, with sixty metres of ragged
     *  variation on it so the limit follows gullies up and spurs down -- so an ibex's range has the same edge a
     *  player sees the forest stop at, rather than a contour drawn at a chosen altitude. BROKEN is the relief field,
     *  and it is what makes the difference between an alpine meadow and a crag. And DRY LAND, because a frozen
     *  tarn at four thousand metres is not a ledge. */
    public static boolean cragColumn(PlanetModel planet,int blockX,int blockZ) {
        return cragColumn(planet,blockX,blockZ,ABOVE_TREELINE);
    }
    /** The same rule with the treeline bar passed in (BF-CENSUS-3: the rule above calls this with {@link #ABOVE_TREELINE}; the census sweeps the bar). */
    public static boolean cragColumn(PlanetModel planet,int blockX,int blockZ,double aboveTreelineBar) {
        var column=planet.column(blockX,blockZ);
        int sea=planet.config.seaLevel();
        if(!cragLand(column,sea)) return false;
        if(!cragDry(column)) return false;
        if(!cragBroken(planet,blockX,blockZ)) return false;
        return cragAboveTreeline(planet,blockX,blockZ,aboveTreelineBar);
    }
    // The crag rule's clauses, one each, shared by the rule above and by the census (BF-CENSUS-2).
    static boolean cragLand(PlanetModel.Sample column,int sea) {
        double ground=column.height();
        return ground>sea&&ground<=sea+CRAG_TOP;
    }
    static boolean cragDry(PlanetModel.Sample column) {
        return !(Double.isFinite(column.water())&&column.water()>column.height()-.5);
    }
    static boolean cragBroken(PlanetModel planet,int blockX,int blockZ) {
        return planet.relief(planet.grid.cellAt(blockX,blockZ))>=CRAG_RELIEF;
    }
    static boolean cragAboveTreeline(PlanetModel planet,int blockX,int blockZ) {
        return cragAboveTreeline(planet,blockX,blockZ,ABOVE_TREELINE);
    }
    static boolean cragAboveTreeline(PlanetModel planet,int blockX,int blockZ,double bar) {
        return aboveTreeline(planet,blockX,blockZ)>=bar;
    }
    /** Census: the four clauses of {@link #cragColumn}, in the order land, dry, broken, aboveTreeline. */
    public static boolean[] cragClauses(PlanetModel planet,int blockX,int blockZ) {
        var column=planet.column(blockX,blockZ);
        return new boolean[] {cragLand(column,planet.config.seaLevel()),cragDry(column),cragBroken(planet,blockX,blockZ),
                cragAboveTreeline(planet,blockX,blockZ)};
    }
    /** Metres this column stands above its own local treeline, negative below it. Split out because the census plots
     *  it and because R287's licks will want the same number to decide how far DOWN a lick is. */
    public static double aboveTreeline(PlanetModel planet,int blockX,int blockZ) {
        return planet.ecoregions().at(blockX,blockZ,planet.column(blockX,blockZ)).treeline();
    }

    /** The level form: room to stand on solid rock, under open sky, on a crag. Deliberately NOT asking for two
     *  blocks of clearance sideways -- R331's animal lives on ledges a block wide and a rule that wanted elbow room
     *  would put it everywhere except the ground it is supposed to be on. */
    public static boolean onCrag(LevelAccessor level,BlockPos pos) {
        var planet=planet(level);
        if(planet==null) return false;
        if(!level.getBlockState(pos).isAir()||!level.getBlockState(pos.above()).isAir()) return false;
        var under=level.getBlockState(pos.below());
        if(!under.isSolid()||under.getFluidState().is(FluidTags.WATER)) return false;
        return cragColumn(planet,pos.getX(),pos.getZ());
    }

    // ---------------------------------------------------------------- the crayfish's water (CRAYFISH 2.3)

    /** Which fresh water a column is, for the crayfish: the four kinds of 2.3.1, or NONE. */
    public enum CrayfishWater {NONE,RIVER,LAKE,POTHOLE,WETLAND}
    /** How deep the water over the bed may be, in metres: a crayfish walks the bed, so a column with less than half a
     *  metre over it is a wet bank and one deeper than the cap is a pool it has no business in. A river's cap is 5, a
     *  lake's 6; a wetland's is the pool depth {@link Wetlands#POOL}. */
    public static final double CRAYFISH_LEAST=.5,CRAYFISH_RIVER_DEEPEST=5,CRAYFISH_LAKE_DEEPEST=6;
    /** How far from a channel's centre, in channel widths, a river column still counts as IN the channel. */
    public static final double CRAYFISH_CHANNEL=1.0;
    /** The thermal value above which crayfish water is WARM: the edge between Ecoregions' temperate band (2) and its warm
     *  band (3), {@code Ecoregions.bandEdge(2)} = +.13 in the units the bands are cut in. (The design guessed about +.25
     *  and asked for the project's own edge; the cold side's {@link #BOREAL_GONE} is its edge -.13 less a hair.) */
    public static final double CRAYFISH_WARM=Ecoregions.bandEdge(2);
    /** How far under the model's ground a position must be to be read as CAVE water (GHOST), in blocks. */
    public static final int CRAYFISH_CAVE_BELOW=4;

    /** The model half that needs only a column: a river channel, a lake or a wetland pool with {@link #CRAYFISH_LEAST} to
     *  its depth limit of water over the bed, unfrozen. Pure over a {@link PlanetModel.Sample}, so a test builds a column by hand.
     *  The prairie pothole is not here (it is asked of the pond layout, not the column): see
     *  {@link #crayfishWaterKind(PlanetModel,int,int)}. */
    public static CrayfishWater crayfishWaterKind(PlanetModel.Sample column,int sea) {
        if(column.temperature()<=Freezing.MOVING_WATER) return CrayfishWater.NONE;
        double ground=column.height();
        // A river channel: inside it, and running above the sea (a tidal reach is the sea's).
        if(column.channelDistance()<CRAYFISH_CHANNEL&&Double.isFinite(column.riverWater())&&column.riverWater()>sea+1) {
            double depth=column.riverWater()-ground;
            if(depth>=CRAYFISH_LEAST&&depth<=CRAYFISH_RIVER_DEEPEST) return CrayfishWater.RIVER;
        }
        // A lake: a standing surface above the sea.
        if(Double.isFinite(column.water())&&column.water()>sea+.01) {
            double depth=column.water()-ground;
            if(depth>=CRAYFISH_LEAST&&depth<=CRAYFISH_LAKE_DEEPEST) return CrayfishWater.LAKE;
        }
        // A wetland pool: the wetland field's own claim, the ground below its waterline (the lake's surface if it has one).
        if(column.wetland()>=Wetlands.BIOME_BAR) {
            double surface=Double.isFinite(column.water())&&column.water()>sea?column.water():sea;
            double depth=surface-ground;
            if(depth>=CRAYFISH_LEAST&&depth<=Wetlands.POOL) return CrayfishWater.WETLAND;
        }
        return CrayfishWater.NONE;
    }
    /** The whole model half, 2.3.1: the column rule, then a prairie pothole that holds water (inside its outline). */
    public static CrayfishWater crayfishWaterKind(PlanetModel planet,int blockX,int blockZ) {
        var column=planet.column(blockX,blockZ);
        var kind=crayfishWaterKind(column,planet.config.seaLevel());
        if(kind!=CrayfishWater.NONE) return kind;
        if(column.temperature()<=Freezing.MOVING_WATER) return CrayfishWater.NONE;
        return potholeWithin(planet,blockX,blockZ,1.0)?CrayfishWater.POTHOLE:CrayfishWater.NONE;
    }
    /** Whether the model says a crayfish could live in the water at this column. What the census counts. */
    public static boolean crayfishWaterColumn(PlanetModel planet,int blockX,int blockZ) {
        return crayfishWaterKind(planet,blockX,blockZ)!=CrayfishWater.NONE;
    }

    /** 2.3.2, pure: COLD at or below the boreal edge, WARM above {@link #CRAYFISH_WARM} (WARM_MUD when the bed is soft or
     *  the water is wetland), else TEMPERATE. */
    public static CrayfishVariant.Habitat crayfishHabitat(double thermal,boolean softBed,boolean wetland) {
        if(thermal<=BOREAL_GONE) return CrayfishVariant.Habitat.COLD;
        if(thermal>CRAYFISH_WARM) return softBed||wetland?CrayfishVariant.Habitat.WARM_MUD:CrayfishVariant.Habitat.WARM;
        return CrayfishVariant.Habitat.TEMPERATE;
    }
    /** 2.3.2 read from the model at a column: the same call the census and the game make. */
    public static CrayfishVariant.Habitat crayfishHabitat(PlanetModel planet,int blockX,int blockZ) {
        var column=planet.column(blockX,blockZ);
        return crayfishHabitat(thermal(planet,blockX,blockZ),softFloor(column.sediment()),column.wetland()>=Wetlands.BIOME_BAR);
    }

    /** Whether the live flow at a position lets a crayfish hold the bed: slower than a RAPID. */
    public static boolean crayfishFlowOk(LevelAccessor level,BlockPos pos) {
        var flow=RiverFlow.velocity(level,pos);
        return flow==null||Math.hypot(flow.x,flow.z)<RiverFlowLaw.SpeedClass.RAPID.min;
    }
    /** 2.3.1, the block half: water over a solid bed block of the {@code crayfish_beds} tag, slower than a rapid, in a
     *  column the model passes. A crayfish holds a riffle but not a rapid. */
    public static boolean inCrayfishWater(LevelAccessor level,BlockPos pos) {
        if(!level.getFluidState(pos).is(FluidTags.WATER)) return false;
        if(!level.getBlockState(pos.below()).is(CRAYFISH_BEDS)) return false;
        var planet=planet(level);
        if(planet==null) return false;
        if(!crayfishFlowOk(level,pos)) return false;
        return crayfishWaterColumn(planet,pos.getX(),pos.getZ());
    }
    /** The cave half (GHOST): still FRESH cave water with a solid bed under it. An anchialine cave's salt layer is not
     *  fresh and is refused; a cave river must be still. */
    public static boolean inCrayfishCaveWater(LevelAccessor level,BlockPos pos) {
        if(!inCaveWater(level,pos,true,false)) return false;
        var planet=planet(level);
        if(planet==null) return false;
        var anchialine=anchialine(planet,pos.getX(),pos.getZ());
        if(anchialine!=null&&!anchialine.fresh(pos.getY())) return false;
        return level.getBlockState(pos.below()).isSolid();
    }
    /** The habitat at a position in a level, for the colour a crayfish is rolled: CAVE in cave water well under the model's
     *  ground, else the model's surface habitat, and TEMPERATE where there is no planet (a spawn egg in a test world). */
    public static CrayfishVariant.Habitat crayfishHabitatAt(LevelAccessor level,BlockPos pos) {
        var planet=planet(level);
        if(planet==null) return CrayfishVariant.Habitat.TEMPERATE;
        var column=planet.column(pos.getX(),pos.getZ());
        if(pos.getY()<column.height()-CRAYFISH_CAVE_BELOW&&inCrayfishCaveWater(level,pos)) return CrayfishVariant.Habitat.CAVE;
        return crayfishHabitat(planet,pos.getX(),pos.getZ());
    }
    // ---------------------------------------------------------------- the small fauna's columns (SMALL FAUNA 2.0.2, SF-1)
    //
    // Model functions on (planet, x, z), so the census tool samples them offline. Each has a PURE core over the numbers it
    // reads (a hand-made column, a thermal, a wetness) so a test can state the rule without a planet. First values: the
    // census prints them, a miss is logged as debt and never tuned in a loop.

    /** The thermal below which no fresh water is stocked (the polar band's edge, {@code Ecoregions.BAND_EDGE[0]}). */
    public static final double FRESH_COLDEST=-.40;
    /** The warmest a brook trout stream gets: under about 20 C, a cool temperate stream (inference). */
    public static final double STREAM_WARMEST=.05;
    /** How far from a column the river model is asked for a RUN or faster current (blocks). */
    public static final int RUN_REACH=16;
    private static final int[][] RUN_RING=runRing();
    private static int[][] runRing() {
        var out=new java.util.ArrayList<int[]>();
        out.add(new int[]{0,0});
        for(int r:new int[]{RUN_REACH/2,RUN_REACH}) for(int dx=-1;dx<=1;dx++) for(int dz=-1;dz<=1;dz++) if(dx!=0||dz!=0) out.add(new int[]{dx*r,dz*r});
        return out.toArray(new int[0][]);
    }
    /** The thermal bands of the pond animals (2.0.2). */
    public enum Pond {
        PERCH(-.30,.25),BLUEGILL(-.10,.40),TURTLE(-.13,.35),NEWT(-.30,.20);
        public final double coldest,warmest;
        Pond(double coldest,double warmest) {this.coldest=coldest;this.warmest=warmest;}
        public boolean holds(double thermal) {return thermal>=coldest&&thermal<=warmest;}
    }
    /** Catfish: the water is at least this warm (thermal), over mud, silt or clay. */
    public static final double CATFISH_COLDEST=.00;
    /** Flounder: ocean water 2 to 30 blocks under the sea, no warmer than this. */
    public static final int FLOUNDER_LEAST=2,FLOUNDER_DEEPEST=30;
    public static final double FLOUNDER_WARMEST=.30;
    /** Herring: ocean at least this deep, no warmer than the temperate band's edge. */
    public static final int HERRING_DEEPEST=6;
    public static final double HERRING_WARMEST=Ecoregions.bandEdge(2);
    /** Archerfish: the estuary clause needs this much thermal (the subtropical band). */
    public static final double BRACKISH_COLDEST=.25;
    /** Lizard: land this far over the sea, no colder than this thermal, with wetness in {@code [SUN_DRIEST, SUN_WETTEST]}. */
    public static final int SUN_ABOVE_SEA=2;
    public static final double SUN_COLDEST=.05,SUN_DRIEST=.06,SUN_WETTEST=.30;
    /** The wet forest floor of a newt eft, and the pond it must be within reach of (blocks). */
    public static final double WET_FULL=org.realisticworldgen.planet.PatternedGround.WET_FULL;
    public static final int NEWT_POND_REACH=24;
    /** Sable: no colder than this thermal. */
    public static final double SABLE_COLDEST=-.40;

    // -- fresh water

    /** The river clause of {@link #freshMarginColumn}: near the channel and level with the water it carries. */
    public static boolean riverBankClause(PlanetModel.Sample column) {
        return column.channelDistance()<CHANNEL_MARGIN&&Double.isFinite(column.riverWater())
                &&Math.abs(column.height()-column.riverWater())<=MARGIN_DEPTH;
    }
    /** The lake-edge clause of {@link #freshMarginColumn}: a standing surface above the sea, and ground at it. */
    public static boolean lakeEdgeClause(PlanetModel.Sample column,int sea) {
        return Double.isFinite(column.water())&&column.water()>sea+.01&&Math.abs(column.height()-column.water())<=MARGIN_DEPTH;
    }
    /** The estuary clause: a channel reaching the sea, ground at the waterline. */
    public static boolean estuaryClause(PlanetModel.Sample column,int sea) {
        return column.channelDistance()<CHANNEL_MARGIN&&Math.abs(column.height()-sea)<=MARGIN_DEPTH;
    }
    /** A test of one block column (x,z), for the pure forms of the ring helpers. */
    @FunctionalInterface public interface ColumnTest {boolean at(int blockX,int blockZ);}
    /** MF-G0d (design/more-fauna/G0.md card MF-G0d, RUN3.md 4): whether a river mouth is within {@code reach} of the column: the
     *  estuary clause at the column, or at one of 16 ring points (8 at {@code reach/2}, 8 at {@code reach}, the corners and edge
     *  middles of two squares). The beluga's summer water and the manatee's and sturgeon's mouths use it; each keeps its own
     *  thermal bar. Pure over {@code estuaryAt}. */
    public static boolean mouthWithin(ColumnTest estuaryAt,int blockX,int blockZ,int reach) {
        if(estuaryAt.at(blockX,blockZ)) return true;
        for(int r:new int[]{reach/2,reach}) for(int dx=-1;dx<=1;dx++) for(int dz=-1;dz<=1;dz++)
            if((dx!=0||dz!=0)&&estuaryAt.at(blockX+dx*r,blockZ+dz*r)) return true;
        return false;
    }
    /** {@link #mouthWithin(ColumnTest,int,int,int)} over the planet's {@link #estuaryClause}. */
    public static boolean mouthWithin(PlanetModel planet,int blockX,int blockZ,int reach) {
        int sea=planet.config.seaLevel();
        return mouthWithin((bx,bz)->estuaryClause(planet.column(bx,bz),sea),blockX,blockZ,reach);
    }
    /** {@code freshWaterColumn} pure: a fresh margin or a prairie pothole, not polar. */
    public static boolean freshWater(boolean margin,boolean pothole,double thermal) {
        return (margin||pothole)&&thermal>FRESH_COLDEST;
    }
    /** River bank, lake edge, wetland (frozen excluded) or prairie pothole, thermal above {@link #FRESH_COLDEST}. */
    public static boolean freshWaterColumn(PlanetModel planet,int blockX,int blockZ) {
        double thermal=thermal(planet,blockX,blockZ);
        if(thermal<=FRESH_COLDEST) return false;
        return freshWater(freshMarginColumn(planet,blockX,blockZ),potholeColumn(planet,blockX,blockZ),thermal);
    }
    /** {@code coldStreamColumn} pure: a beaver valley, or a river bank with a RUN or faster current near, thermal in
     *  {@code [FRESH_COLDEST, STREAM_WARMEST]}. */
    public static boolean coldStream(boolean beaverValley,boolean riverBank,boolean runNear,double thermal) {
        if(thermal<FRESH_COLDEST||thermal>STREAM_WARMEST) return false;
        return beaverValley||(riverBank&&runNear);
    }
    /** Whether the river model has a current of RUN or faster at the column or within {@link #RUN_REACH} blocks (a 17
     *  point ring: the centre, 8 at half the reach, 8 at the reach). {@code RiverCurrents.flow} is cached by chunk. */
    public static boolean runWithin(PlanetModel planet,int blockX,int blockZ) {
        var currents=org.realisticworldgen.planet.RiverCurrents.of(planet);
        for(int[] o:RUN_RING) {
            var flow=currents.flow(blockX+o[0],blockZ+o[1]);
            if(flow.present()&&flow.baseSpeed()>=RiverFlowLaw.SpeedClass.RUN.min) return true;
        }
        return false;
    }
    public static boolean coldStreamColumn(PlanetModel planet,int blockX,int blockZ) {
        double thermal=thermal(planet,blockX,blockZ);
        if(thermal<FRESH_COLDEST||thermal>STREAM_WARMEST) return false;
        var column=planet.column(blockX,blockZ);
        boolean beaver=beaverValleyColumn(planet,blockX,blockZ);
        boolean bank=column.temperature()>Freezing.MOVING_WATER&&riverBankClause(column);
        return coldStream(beaver,bank,bank&&runWithin(planet,blockX,blockZ),thermal);
    }
    /** A pond: a prairie pothole or the lake-edge clause of the fresh margin (unfrozen). */
    public static boolean pondColumn(PlanetModel planet,int blockX,int blockZ) {
        var column=planet.column(blockX,blockZ);
        if(column.temperature()<=Freezing.MOVING_WATER) return false;
        if(!lakeEdgeClause(column,planet.config.seaLevel())&&!potholeColumn(planet,blockX,blockZ)) return false;
        // Shallow soda and natron water meet the same depth test. Check the water itself so a
        // freshwater inlet sharing the lake's biome remains eligible.
        return !org.realisticworldgen.planet.SodaLakes.of(planet).water(column,blockX,blockZ);
    }
    /** {@link #pondColumn} within one animal's thermal band. */
    public static boolean pondColumn(PlanetModel planet,int blockX,int blockZ,Pond pond) {
        return pond.holds(thermal(planet,blockX,blockZ))&&pondColumn(planet,blockX,blockZ);
    }
    /** Mud, silt, clay or organic muck at the bed: the catfish's bottom (sand is a soft floor for a walrus, not a catfish bed). */
    public static boolean muddyFloor(org.realisticworldgen.planet.Sediment sediment) {
        return sediment==org.realisticworldgen.planet.Sediment.SILT||sediment==org.realisticworldgen.planet.Sediment.CLAY
                ||sediment==org.realisticworldgen.planet.Sediment.ORGANIC;
    }
    /** {@code warmMuddyColumn} pure: a river or lake column, thermal at least {@link #CATFISH_COLDEST}, muddy bed. */
    public static boolean warmMuddy(PlanetModel.Sample column,int sea,double thermal) {
        if(thermal<CATFISH_COLDEST||column.temperature()<=Freezing.MOVING_WATER) return false;
        boolean river=column.channelDistance()<CRAYFISH_CHANNEL&&Double.isFinite(column.riverWater())&&column.riverWater()>sea+1
                &&column.riverWater()-column.height()>=CRAYFISH_LEAST;
        boolean lake=Double.isFinite(column.water())&&column.water()>sea+.01&&column.water()-column.height()>=CRAYFISH_LEAST;
        return (river||lake)&&muddyFloor(column.sediment());
    }
    public static boolean warmMuddyColumn(PlanetModel planet,int blockX,int blockZ) {
        return warmMuddy(planet.column(blockX,blockZ),planet.config.seaLevel(),thermal(planet,blockX,blockZ));
    }

    // -- the sea

    /** {@code sandySeabedColumn} pure: an ocean column {@link #FLOUNDER_LEAST} to {@link #FLOUNDER_DEEPEST} under the sea,
     *  a sand bed, thermal at most {@link #FLOUNDER_WARMEST}. */
    public static boolean sandySeabed(PlanetModel.Sample column,int sea,double thermal) {
        double depth=sea-column.height();
        if(depth<FLOUNDER_LEAST||depth>FLOUNDER_DEEPEST||thermal>FLOUNDER_WARMEST) return false;
        return column.sediment()==org.realisticworldgen.planet.Sediment.SAND;
    }
    public static boolean sandySeabedColumn(PlanetModel planet,int blockX,int blockZ) {
        return sandySeabed(planet.column(blockX,blockZ),planet.config.seaLevel(),thermal(planet,blockX,blockZ));
    }
    /** {@code coldSeaColumn} pure: an ocean column at least {@link #HERRING_DEEPEST} deep, thermal at most the temperate edge. */
    public static boolean coldSea(PlanetModel.Sample column,int sea,double thermal) {
        return sea-column.height()>=HERRING_DEEPEST&&thermal<=HERRING_WARMEST;
    }
    public static boolean coldSeaColumn(PlanetModel planet,int blockX,int blockZ) {
        return coldSea(planet.column(blockX,blockZ),planet.config.seaLevel(),thermal(planet,blockX,blockZ));
    }
    /** {@code warmBrackishColumn}: mangrove, or an estuary with thermal at least {@link #BRACKISH_COLDEST}. */
    public static boolean warmBrackishColumn(PlanetModel planet,int blockX,int blockZ) {
        if(inMangrove(planet,blockX,blockZ)) return true;
        var column=planet.column(blockX,blockZ);
        return column.temperature()>Freezing.MOVING_WATER&&estuaryClause(column,planet.config.seaLevel())
                &&thermal(planet,blockX,blockZ)>=BRACKISH_COLDEST;
    }

    // -- land

    /** {@code sunRockColumn} pure: land at least {@link #SUN_ABOVE_SEA} over the sea, thermal at least {@link #SUN_COLDEST},
     *  wetness in {@code [SUN_DRIEST, SUN_WETTEST]} (scrub, steppe, desert edge, mesa; not the hyperarid core, not land
     *  wetter than WET_FULL), no standing water. */
    public static boolean sunRock(PlanetModel.Sample column,int sea,double thermal,double wetness) {
        if(column.height()<=sea+SUN_ABOVE_SEA) return false;
        if(Double.isFinite(column.water())&&column.water()>column.height()-.5) return false;
        return thermal>=SUN_COLDEST&&wetness>=SUN_DRIEST&&wetness<=SUN_WETTEST;
    }
    public static boolean sunRockColumn(PlanetModel planet,int blockX,int blockZ) {
        var column=planet.column(blockX,blockZ);
        if(column.height()<=planet.config.seaLevel()+SUN_ABOVE_SEA) return false;
        return sunRock(column,planet.config.seaLevel(),thermal(planet,blockX,blockZ),wetness(planet,blockX,blockZ));
    }
    /** {@code newtWoodColumn} pure: wet enough, thermal in the newt's band, a pond near. */
    public static boolean newtWood(double wetness,double thermal,boolean pondNear) {
        return wetness>=WET_FULL&&Pond.NEWT.holds(thermal)&&pondNear;
    }
    /** Whether a pond of one animal's band lies within {@code reach} of the column (the centre and a 16 point ring). */
    public static boolean pondWithin(PlanetModel planet,int blockX,int blockZ,Pond pond,int reach) {
        if(pondColumn(planet,blockX,blockZ,pond)) return true;
        for(int r:new int[]{reach/2,reach}) for(int dx=-1;dx<=1;dx++) for(int dz=-1;dz<=1;dz++)
            if((dx!=0||dz!=0)&&pondColumn(planet,blockX+dx*r,blockZ+dz*r,pond)) return true;
        return false;
    }
    public static boolean newtWoodColumn(PlanetModel planet,int blockX,int blockZ) {
        double thermal=thermal(planet,blockX,blockZ);
        if(!Pond.NEWT.holds(thermal)) return false;
        double wet=wetness(planet,blockX,blockZ);
        if(wet<WET_FULL) return false;
        return newtWood(wet,thermal,pondWithin(planet,blockX,blockZ,Pond.NEWT,NEWT_POND_REACH));
    }
    /** {@code sableColumn} pure: cold range country, not colder than {@link #SABLE_COLDEST}, not tundra. */
    public static boolean sable(boolean coldRange,boolean tundra,double thermal) {
        return coldRange&&!tundra&&thermal>=SABLE_COLDEST;
    }
    public static boolean sableColumn(PlanetModel planet,int blockX,int blockZ) {
        if(!coldRangeColumn(planet,blockX,blockZ)) return false;
        return sable(true,tundraColumn(planet,blockX,blockZ),thermal(planet,blockX,blockZ));
    }
    /** The ground a worm comes up on (the block half is the {@code worm_soil} tag): land over the sea, unfrozen, not a
     *  desert. */
    public static boolean wormGroundColumn(PlanetModel planet,int blockX,int blockZ) {
        var column=planet.column(blockX,blockZ);
        if(column.height()<=planet.config.seaLevel()+1) return false;
        return thermal(planet,blockX,blockZ)>FRESH_COLDEST&&wetness(planet,blockX,blockZ)>=WET_GONE;
    }

    // ================================================================ SMALL FAUNA 2: the habitat columns (design 2.0.2, SF2-1b)
    //
    // SCOPE: program 2's fourteen rules only (user, 2026-10-26: "can we not do the third small animal batch rn too"). Program 3's rules
    // stay the false stubs of FaunaTwoDomains until that batch is asked for.
    //
    // Each rule is three things: a PURE decision on scalars (a test calls it with hand-made columns), a COLUMN half
    // {@code <rule>Column(planet,x,z)} that reads the model and calls the pure decision (the census samples it offline), and a BLOCK half
    // {@code in<Rule>(level,pos)} that adds the block test for the one cell an animal is put on. The numbers are the design's first values.

    /** The landforms program 2's rules read. {@code landform} replays the claim the biome source makes; the BLOCK half of a rule asks the
     *  biome itself ({@code level.getBiome(pos).is(key)}), which is authoritative where a higher-priority claim overlaps. */
    public enum Landform {TIANKENG,TOWER_KARST,DROWNED_TOWER_KARST,PATTERNED_GROUND,THERMOKARST,KELP_FORESTS,
        // PROGRAM 3 (SF2-1b, user 2026-10-27)
        SODA_LAKES,NATRON_LAKES,SALAR,GLACIERS,ICE_SHELVES,HYPERARID_DESERT,STONY_DESERT,OASIS,GYPSUM_DUNES,YARDANGS,SLOT_CANYON,
        STONE_FOREST,LOMAS,PRAIRIE_POTHOLES,HYDROTHERMAL_VENTS,BIOLUMINESCENT_BAYS,HOT_SPRINGS,GEYSER_BASINS,TEPUI_SUMMIT,FYNBOS}

    /** The claim the biome source makes at the column's surface quart (quart centre {@code q*4+2}, the quart row of the ground; of the
     *  bed for a kelp forest): the SAME call as {@code PlanetBiomeSource.biome}. NOT VERIFIED that a claim alone is the biome where a
     *  higher-priority claim overlaps it: the block half is authoritative and the test counts the disagreements. */
    public static boolean landform(PlanetModel planet,Landform landform,int blockX,int blockZ) {
        int qx=Math.floorDiv(blockX,4)*4+2,qz=Math.floorDiv(blockZ,4)*4+2;
        var column=planet.column(blockX,blockZ);
        int qy=Math.floorDiv((int)Math.floor(column.height()),4)*4+2;
        switch(landform) {
            case TIANKENG: return org.realisticworldgen.planet.Tiankengs.of(planet).claims(qx,qy,qz);
            case PATTERNED_GROUND: return org.realisticworldgen.planet.PatternedGround.of(planet).claims(qx,qy,qz);
            case THERMOKARST: return org.realisticworldgen.planet.Thermokarst.of(planet).claims(qx,qy,qz);
            case TOWER_KARST: case DROWNED_TOWER_KARST: {
                if(planet.towerKarst.fields().isEmpty()) return false;
                var place=planet.towerKarst.place(qx,qz);
                if(place.band()==org.realisticworldgen.planet.TowerKarst.Band.NONE) return false;
                return place.field().drowned()==(landform==Landform.DROWNED_TOWER_KARST);
            }
            case KELP_FORESTS: {
                var centre=planet.column(qx,qz);
                return qy<=planet.config.seaLevel()+24&&org.realisticworldgen.planet.KelpForests.of(planet).forest(centre,qx,qz);
            }
            // PROGRAM 3. The ones PlanetBiomeSource reads at the quart's CORNER column (soda lakes, hot springs, geyser basins) use cx,cz;
            // every other reads the centre block (qx,qy,qz), as the source does.
            case SODA_LAKES: case NATRON_LAKES: {
                int cx=Math.floorDiv(blockX,4)*4,cz=Math.floorDiv(blockZ,4)*4;
                var soda=org.realisticworldgen.planet.SodaLakes.of(planet);
                int lake=soda.claimant(planet.column(cx,cz),cx,cz);
                return lake>=0&&soda.hot(lake)==(landform==Landform.NATRON_LAKES);
            }
            case SALAR: return org.realisticworldgen.planet.Salars.of(planet).claims(qx,qy,qz);
            case GLACIERS: return org.realisticworldgen.planet.Glaciers.of(planet).claims(qx,qy,qz);
            case ICE_SHELVES: return org.realisticworldgen.planet.IceShelves.of(planet).claims(qx,qy,qz);
            case HYPERARID_DESERT: return org.realisticworldgen.planet.Hyperarid.of(planet).claims(qx,qy,qz);
            case STONY_DESERT: return org.realisticworldgen.planet.StonyDesert.of(planet).claims(qx,qy,qz);
            case OASIS: return org.realisticworldgen.planet.Oases.of(planet).claims(qx,qy,qz);
            case GYPSUM_DUNES: return org.realisticworldgen.planet.GypsumDunes.of(planet).claims(qx,qy,qz);
            case YARDANGS: return org.realisticworldgen.planet.Yardangs.of(planet).claims(qx,qy,qz);
            case SLOT_CANYON: return org.realisticworldgen.planet.SlotCanyons.of(planet).claims(qx,qy,qz);
            case STONE_FOREST: return org.realisticworldgen.planet.StoneForests.of(planet).claims(qx,qy,qz);
            case LOMAS: return org.realisticworldgen.planet.Lomas.of(planet).claims(qx,qy,qz);
            case PRAIRIE_POTHOLES: return org.realisticworldgen.planet.PrairiePotholes.of(planet).claims(qx,qy,qz);
            case HYDROTHERMAL_VENTS: return org.realisticworldgen.planet.HydrothermalVents.of(planet).claims(qx,qy,qz);
            case BIOLUMINESCENT_BAYS: return org.realisticworldgen.planet.BioBays.of(planet).claimsQuart(Math.floorDiv(blockX,4),Math.floorDiv(qy,4),Math.floorDiv(blockZ,4),false,false);
            case HOT_SPRINGS: return org.realisticworldgen.planet.HotSprings.of(planet).claims(Math.floorDiv(blockX,4)*4,Math.floorDiv(blockZ,4)*4);
            case GEYSER_BASINS: {
                int cx=Math.floorDiv(blockX,4)*4,cz=Math.floorDiv(blockZ,4)*4;
                return org.realisticworldgen.planet.GeyserBasins.of(planet).claims(planet.column(cx,cz),cx,cz);
            }
            case TEPUI_SUMMIT: return !planet.tepuis.tepuis().isEmpty()&&planet.tepuis.place(qx,qz).band()==org.realisticworldgen.planet.Tepuis.Band.SUMMIT;
            case FYNBOS: return org.realisticworldgen.planet.Fynbos.of(planet).fynbos(qx,qz);
        }
        return false;
    }

    // -- the numbers

    /** Land this far over the sea (2.0.2 "land 2+ above sea"). */
    public static final int LAND_LEAST=2;
    /** Meadow thermal [-.13, .40]; hedge thermal [-.13, .30]; snake pond thermal [-.30, .30]; kingfisher thermal [-.13, .40]. */
    public static final double MEADOW_COLDEST=-.13,MEADOW_WARMEST=.40,HEDGE_WARMEST=.30,SNAKE_COLDEST=-.30,SNAKE_WARMEST=.30,KINGFISHER_WARMEST=.40;
    /** Bloom: thermal at least .05, wetness at least .20. */
    public static final double BLOOM_COLDEST=.05,BLOOM_WETNESS=.20;
    /** The pond ring a snake looks for water on: 8 points at this radius round the column (and the column), a pond within 16. */
    public static final int SNAKE_RING=12,SNAKE_REACH=16;
    /** Krill: a cold sea this many blocks of water deep, or an open frozen sea this deep. */
    public static final int KRILL_COLD_DEEP=12,KRILL_FROZEN_DEEP=6;
    /** Swash: ground within this many blocks of the sea (below, above). Tide pool: water 1 to {@link Shores#SHALLOW} deep. */
    public static final int SWASH_BELOW=2,SWASH_ABOVE=1;
    /** Rocky seabed: 3 to 30 deep, thermal at least -.13. Seagrass: 2 to 12 deep, thermal at least .05. Reef and kelp: 2 to 20 deep, warm from .25. */
    public static final int ROCKY_LEAST=3,ROCKY_MOST=30,SEAGRASS_LEAST=2,SEAGRASS_MOST=12,REEF_LEAST=2,REEF_MOST=20;
    public static final double ROCKY_COLDEST=-.13,SEAGRASS_COLDEST=.05,REEF_WARMEST_BAR=.25;
    /** Rainforest: thermal at least .40 and wet enough. */
    public static final double RAINFOREST_COLDEST=.40;
    /** What the block halves search, in blocks: a trunk for the meadow, a trunk or bush for the hedge, a flower for the hummingbird, the
     *  perch and the earth face of the kingfisher, a coral for the reef, seagrass for the seahorse. */
    public static final int MEADOW_TRUNK=16,HEDGE_BUSH=6,BLOOM_FLOWER=8,PERCH_REACH=3,BANK_REACH=16,CORAL_REACH=3,SEAGRASS_REACH=2;

    // -- the land rules (pure)

    /** Dry land: 2+ over the sea, no standing water over the ground, no marsh. */
    public static boolean dryLand(PlanetModel.Sample column,int sea) {
        if(column.height()<sea+LAND_LEAST) return false;
        if(Double.isFinite(column.water())&&column.water()>column.height()-.5) return false;
        return column.wetland()<Wetlands.BIOME_BAR;
    }
    /** {@code meadowColumn} pure: dry land, thermal [-.13,.40], wetness at least WET_FULL, relief at most OPEN_RELIEF. */
    public static boolean meadow(PlanetModel.Sample column,int sea,double thermal,double wetness,double relief) {
        return dryLand(column,sea)&&thermal>=MEADOW_COLDEST&&thermal<=MEADOW_WARMEST&&wetness>=WET_FULL&&relief<=OPEN_RELIEF;
    }
    /** {@code hedgeColumn} pure: dry land, thermal [-.13,.30], wetness at least WET_FULL. */
    public static boolean hedge(PlanetModel.Sample column,int sea,double thermal,double wetness) {
        return dryLand(column,sea)&&thermal>=MEADOW_COLDEST&&thermal<=HEDGE_WARMEST&&wetness>=WET_FULL;
    }
    /** Soil a mole can tunnel: a soft bed that is not sand (silt, clay) or muck, and no wind-blown sand laid on it. */
    public static boolean moleSoil(org.realisticworldgen.planet.Sediment sediment,double sand) {
        if(sand>0) return false;
        return sediment==org.realisticworldgen.planet.Sediment.ORGANIC
                ||(softFloor(sediment)&&sediment!=org.realisticworldgen.planet.Sediment.SAND);
    }
    /** {@code moleMeadowColumn} pure: a meadow on soft soil that is not a prairie pothole. */
    public static boolean moleMeadow(boolean meadow,boolean soil,boolean pothole) {return meadow&&soil&&!pothole;}
    /** {@code snakePondColumn} pure: a pond within reach and thermal [-.30,.30]. */
    public static boolean snakePond(double thermal,boolean pondNear) {
        return pondNear&&thermal>=SNAKE_COLDEST&&thermal<=SNAKE_WARMEST;
    }
    /** {@code kingfisherColumn} pure: the river or lake clause of the fresh margin (an estuary and a marsh are not a kingfisher's bank),
     *  unfrozen, thermal [-.13,.40]. */
    public static boolean kingfisher(PlanetModel.Sample column,int sea,double thermal) {
        if(column.temperature()<=Freezing.MOVING_WATER) return false;
        if(thermal<MEADOW_COLDEST||thermal>KINGFISHER_WARMEST) return false;
        return riverBankClause(column)||lakeEdgeClause(column,sea);
    }
    /** {@code bloomColumn} pure: land 2+ over the sea with no water over it (a flower meadow can be damp), thermal at least .05, wetness at least .20. */
    public static boolean bloom(PlanetModel.Sample column,int sea,double thermal,double wetness) {
        if(column.height()<sea+LAND_LEAST) return false;
        if(Double.isFinite(column.water())&&column.water()>column.height()-.5) return false;
        return thermal>=BLOOM_COLDEST&&wetness>=BLOOM_WETNESS;
    }
    /** {@code ptarmiganColumn} pure: tundra, or the cold range above its treeline, or patterned ground or thermokarst. */
    public static boolean ptarmigan(boolean tundra,boolean coldRange,double aboveTreeline,boolean patternedOrThermokarst) {
        return tundra||(coldRange&&aboveTreeline>0)||patternedOrThermokarst;
    }
    /** {@code rainforestColumn} pure: dry land, thermal at least .40, wetness at least WET_FULL. */
    public static boolean rainforest(PlanetModel.Sample column,int sea,double thermal,double wetness) {
        return dryLand(column,sea)&&thermal>=RAINFOREST_COLDEST&&wetness>=WET_FULL;
    }

    // -- the shore and sea rules (pure)

    /** {@code krillSeaColumn} pure: a cold sea (thermal at most the temperate edge) with 12+ blocks of water, or a frozen sea 6+ deep (open water under the floe). */
    public static boolean krillSea(double depth,double thermal,boolean frozenSea) {
        if(frozenSea) return depth>=KRILL_FROZEN_DEEP;
        return thermal<=HERRING_WARMEST&&depth>=Math.max(HERRING_DEEPEST,KRILL_COLD_DEEP);
    }
    /** {@code swashColumn} pure: a BEACH (not SNOWY_BEACH, not STONY_SHORE) whose ground is within 2 under and 1 over the sea. */
    public static boolean swash(Shores.Kind kind,double height,int sea) {
        return kind==Shores.Kind.BEACH&&height>=sea-SWASH_BELOW&&height<=sea+SWASH_ABOVE;
    }
    /** {@code tidePoolColumn} pure: a STONY_SHORE or BEACH with water 1 to {@link Shores#SHALLOW} deep over the column. */
    public static boolean tidePool(Shores.Kind kind,double height,int sea) {
        if(kind!=Shores.Kind.STONY_SHORE&&kind!=Shores.Kind.BEACH) return false;
        double depth=sea-height;
        return depth>=1&&depth<=Shores.SHALLOW;
    }
    /** {@code rockySeabedColumn} pure: ocean 3 to 30 deep, thermal at least -.13, a bed that is not a soft floor, or a kelp forest. */
    public static boolean rockySeabed(double depth,double thermal,org.realisticworldgen.planet.Sediment bed,boolean kelpForest) {
        if(depth<ROCKY_LEAST||depth>ROCKY_MOST||thermal<ROCKY_COLDEST) return false;
        return !softFloor(bed)||kelpForest;
    }
    /** {@code seagrassColumn} pure: ocean 2 to 12 deep, thermal at least .05 (the plants themselves are the block half). */
    public static boolean seagrass(double depth,double thermal) {
        return depth>=SEAGRASS_LEAST&&depth<=SEAGRASS_MOST&&thermal>=SEAGRASS_COLDEST;
    }
    /** {@code reefKelpColumn} pure: ocean 2 to 20 deep and either warm enough for coral (thermal at least .25) or a kelp forest. */
    public static boolean reefKelp(double depth,double thermal,boolean kelpForest) {
        if(depth<REEF_LEAST||depth>REEF_MOST) return false;
        return thermal>=REEF_WARMEST_BAR||kelpForest;
    }

    // -- the column halves

    public static boolean meadowColumn(PlanetModel planet,int blockX,int blockZ) {
        var column=planet.column(blockX,blockZ);
        int sea=planet.config.seaLevel();
        if(!dryLand(column,sea)) return false;
        double thermal=thermal(planet,blockX,blockZ);
        if(thermal<MEADOW_COLDEST||thermal>MEADOW_WARMEST) return false;
        double wetness=wetness(planet,blockX,blockZ);
        if(wetness<WET_FULL) return false;
        return meadow(column,sea,thermal,wetness,planet.relief(planet.grid.cellAt(blockX,blockZ)));
    }
    public static boolean hedgeColumn(PlanetModel planet,int blockX,int blockZ) {
        var column=planet.column(blockX,blockZ);
        int sea=planet.config.seaLevel();
        if(!dryLand(column,sea)) return false;
        double thermal=thermal(planet,blockX,blockZ);
        if(thermal<MEADOW_COLDEST||thermal>HEDGE_WARMEST) return false;
        return hedge(column,sea,thermal,wetness(planet,blockX,blockZ));
    }
    public static boolean moleMeadowColumn(PlanetModel planet,int blockX,int blockZ) {
        if(!meadowColumn(planet,blockX,blockZ)) return false;
        var column=planet.column(blockX,blockZ);
        return moleMeadow(true,moleSoil(column.sediment(),column.sand()),potholeColumn(planet,blockX,blockZ));
    }
    public static boolean snakePondColumn(PlanetModel planet,int blockX,int blockZ) {
        double thermal=thermal(planet,blockX,blockZ);
        if(thermal<SNAKE_COLDEST||thermal>SNAKE_WARMEST) return false;
        boolean near=pondColumn(planet,blockX,blockZ);
        for(int dx=-1;dx<=1&&!near;dx++) for(int dz=-1;dz<=1&&!near;dz++)
            if(dx!=0||dz!=0) near=pondColumn(planet,blockX+dx*SNAKE_RING,blockZ+dz*SNAKE_RING);
        return snakePond(thermal,near);
    }
    public static boolean kingfisherColumn(PlanetModel planet,int blockX,int blockZ) {
        return kingfisher(planet.column(blockX,blockZ),planet.config.seaLevel(),thermal(planet,blockX,blockZ));
    }
    public static boolean bloomColumn(PlanetModel planet,int blockX,int blockZ) {
        var column=planet.column(blockX,blockZ);
        int sea=planet.config.seaLevel();
        if(column.height()<sea+LAND_LEAST) return false;
        double thermal=thermal(planet,blockX,blockZ);
        if(thermal<BLOOM_COLDEST) return false;
        return bloom(column,sea,thermal,wetness(planet,blockX,blockZ));
    }
    /** SF2-16, BIRDS-NESTS 2.11: the nest reach of a tree bird (robin, hummingbird): a column with hollow-bearing wood
     *  ({@link org.realisticworldgen.planet.TreeHollows#rate} at or over its {@code FLOOR}) at the column or on 8 bearings at radius 14
     *  or 28 (17 model reads at most, early out), so none is stocked where it can never breed. */
    public static boolean hollowWoodNear(PlanetModel planet,int blockX,int blockZ) {
        return hollowWoodNear((x,z)->org.realisticworldgen.planet.TreeHollows.rate(planet,x,z),blockX,blockZ);
    }
    /** The same over any rate function (x, z), so the reach can be pinned on a synthetic wood. */
    public static boolean hollowWoodNear(java.util.function.BiFunction<Integer,Integer,Double> rate,int blockX,int blockZ) {
        double floor=org.realisticworldgen.planet.TreeHollows.FLOOR;
        if(rate.apply(blockX,blockZ)>=floor) return true;
        for(int radius:new int[]{HOLLOW_REACH_NEAR,HOLLOW_REACH_FAR}) for(int k=0;k<8;k++) {
            double a=k*Math.PI/4;
            if(rate.apply(blockX+(int)Math.round(radius*Math.cos(a)),blockZ+(int)Math.round(radius*Math.sin(a)))>=floor) return true;
        }
        return false;
    }
    public static final int HOLLOW_REACH_NEAR=14,HOLLOW_REACH_FAR=28;
    public static boolean ptarmiganColumn(PlanetModel planet,int blockX,int blockZ) {
        if(tundraColumn(planet,blockX,blockZ)) return true;
        if(coldRangeColumn(planet,blockX,blockZ)&&aboveTreeline(planet,blockX,blockZ)>0) return true;
        return landform(planet,Landform.PATTERNED_GROUND,blockX,blockZ)||landform(planet,Landform.THERMOKARST,blockX,blockZ);
    }
    public static boolean krillSeaColumn(PlanetModel planet,int blockX,int blockZ) {
        var column=planet.column(blockX,blockZ);
        int sea=planet.config.seaLevel();
        if(column.height()>=sea) return false;
        return krillSea(sea-column.height(),thermal(planet,blockX,blockZ),frozenSeaColumn(planet,blockX,blockZ));
    }
    public static boolean swashColumn(PlanetModel planet,int blockX,int blockZ) {
        var column=planet.column(blockX,blockZ);
        int sea=planet.config.seaLevel();
        if(column.height()<sea-SWASH_BELOW||column.height()>sea+SWASH_ABOVE) return false;
        return swash(Shores.at(planet,blockX,blockZ,column),column.height(),sea);
    }
    public static boolean tidePoolColumn(PlanetModel planet,int blockX,int blockZ) {
        var column=planet.column(blockX,blockZ);
        int sea=planet.config.seaLevel();
        if(column.height()>=sea||sea-column.height()>Shores.SHALLOW) return false;
        return tidePool(Shores.at(planet,blockX,blockZ,column),column.height(),sea);
    }
    public static boolean rockySeabedColumn(PlanetModel planet,int blockX,int blockZ) {
        var column=planet.column(blockX,blockZ);
        double depth=planet.config.seaLevel()-column.height();
        if(depth<ROCKY_LEAST||depth>ROCKY_MOST) return false;
        double thermal=thermal(planet,blockX,blockZ);
        if(thermal<ROCKY_COLDEST) return false;
        boolean kelp=softFloor(column.sediment())&&landform(planet,Landform.KELP_FORESTS,blockX,blockZ);
        return rockySeabed(depth,thermal,column.sediment(),kelp);
    }
    public static boolean seagrassColumn(PlanetModel planet,int blockX,int blockZ) {
        var column=planet.column(blockX,blockZ);
        double depth=planet.config.seaLevel()-column.height();
        if(depth<SEAGRASS_LEAST||depth>SEAGRASS_MOST) return false;
        return seagrass(depth,thermal(planet,blockX,blockZ));
    }
    public static boolean reefKelpColumn(PlanetModel planet,int blockX,int blockZ) {
        var column=planet.column(blockX,blockZ);
        double depth=planet.config.seaLevel()-column.height();
        if(depth<REEF_LEAST||depth>REEF_MOST) return false;
        double thermal=thermal(planet,blockX,blockZ);
        return reefKelp(depth,thermal,thermal<REEF_WARMEST_BAR&&landform(planet,Landform.KELP_FORESTS,blockX,blockZ));
    }
    public static boolean rainforestColumn(PlanetModel planet,int blockX,int blockZ) {
        var column=planet.column(blockX,blockZ);
        int sea=planet.config.seaLevel();
        if(!dryLand(column,sea)) return false;
        double thermal=thermal(planet,blockX,blockZ);
        if(thermal<RAINFOREST_COLDEST) return false;
        return rainforest(column,sea,thermal,wetness(planet,blockX,blockZ));
    }

    // -- the block halves: the model column rule at the position, then the blocks a cell needs

    /** A cell an animal can stand in: air, or a plant with no collision and no fluid (grass, a flower, a snow layer). */
    public static boolean freeCell(LevelAccessor level,BlockPos pos) {
        var state=level.getBlockState(pos);
        return state.isAir()||(state.canBeReplaced()&&state.getFluidState().isEmpty()&&state.getCollisionShape(level,pos).isEmpty());
    }
    private static boolean isWater(LevelAccessor level,BlockPos pos) {return level.getFluidState(pos).is(FluidTags.WATER);}
    /** Water cells in the column through {@code pos}, bed to surface, counted to {@code cap}. */
    public static int waterDepth(LevelAccessor level,BlockPos pos,int cap) {
        int n=0;
        var m=pos.mutable();
        while(n<cap&&isWater(level,m)) {n++;m.move(net.minecraft.core.Direction.DOWN);}
        m.set(pos).move(net.minecraft.core.Direction.UP);
        while(n<cap&&isWater(level,m)) {n++;m.move(net.minecraft.core.Direction.UP);}
        return n;
    }
    private static boolean biomeIs(LevelAccessor level,BlockPos pos,net.minecraft.resources.ResourceKey<net.minecraft.world.level.biome.Biome> key) {
        return level.getBiome(pos).is(key);
    }
    /** Whether any block in the box {@code reach} round {@code pos} (and {@code below} to {@code above} vertically) matches. */
    private static boolean anyNear(LevelAccessor level,BlockPos pos,int reach,int below,int above,java.util.function.Predicate<BlockState> test) {
        var m=new BlockPos.MutableBlockPos();
        for(int dx=-reach;dx<=reach;dx++) for(int dz=-reach;dz<=reach;dz++) for(int dy=-below;dy<=above;dy++) {
            m.set(pos.getX()+dx,pos.getY()+dy,pos.getZ()+dz);
            if(test.test(level.getBlockState(m))) return true;
        }
        return false;
    }
    private static boolean leaves(BlockState state) {return state.is(net.minecraft.tags.BlockTags.LEAVES);}
    /** Grass, podzol, coarse dirt or moss: the top a hedge animal or a rainforest floor has (plain dirt is bare ground). */
    private static boolean greenGround(BlockState state) {
        return state.is(Blocks.GRASS_BLOCK)||state.is(Blocks.PODZOL)||state.is(Blocks.COARSE_DIRT)||state.is(Blocks.MOSS_BLOCK);
    }

    public static boolean inMeadow(LevelAccessor level,BlockPos pos) {
        var planet=planet(level);
        if(planet==null||!freeCell(level,pos)||!level.getBlockState(pos.below()).is(Blocks.GRASS_BLOCK)||!level.canSeeSky(pos)) return false;
        if(!meadowColumn(planet,pos.getX(),pos.getZ())) return false;
        return Trees.trunkNear(level,pos,MEADOW_TRUNK,6)!=null;
    }
    public static boolean inHedge(LevelAccessor level,BlockPos pos) {
        var planet=planet(level);
        if(planet==null||!freeCell(level,pos)||!greenGround(level.getBlockState(pos.below()))) return false;
        if(!hedgeColumn(planet,pos.getX(),pos.getZ())) return false;
        if(anyNear(level,pos,HEDGE_BUSH,0,1,MobSpawns::leaves)) return true;
        return Trees.trunkNear(level,pos,HEDGE_BUSH,1)!=null;
    }
    public static boolean inMoleMeadow(LevelAccessor level,BlockPos pos) {
        var planet=planet(level);
        if(planet==null||!moleMeadowColumn(planet,pos.getX(),pos.getZ())) return false;
        return inMeadow(level,pos);
    }
    public static boolean inSnakePond(LevelAccessor level,BlockPos pos) {
        var planet=planet(level);
        if(planet==null||!freeCell(level,pos)||!snakePondColumn(planet,pos.getX(),pos.getZ())) return false;
        var under=level.getBlockState(pos.below());
        if(!under.isSolid()||under.getFluidState().is(FluidTags.WATER)) return false;
        // Water in sight: the pond itself, not just a column the model calls pond country.
        var m=new BlockPos.MutableBlockPos();
        for(int r=4;r<=SNAKE_REACH;r+=4) for(int dx=-1;dx<=1;dx++) for(int dz=-1;dz<=1;dz++) {
            if(dx==0&&dz==0) continue;
            for(int dy=-2;dy<=1;dy++) {
                m.set(pos.getX()+dx*r,pos.getY()+dy,pos.getZ()+dz*r);
                if(isWater(level,m)) return true;
            }
        }
        return false;
    }
    /** A perch (leaves, a log, a fence) within {@link #PERCH_REACH} with water 1 to 3 deep 1 to 4 blocks under it. */
    public static boolean perchOverWater(LevelAccessor level,BlockPos pos) {
        var m=new BlockPos.MutableBlockPos();
        for(int dx=-PERCH_REACH;dx<=PERCH_REACH;dx++) for(int dz=-PERCH_REACH;dz<=PERCH_REACH;dz++) for(int dy=-1;dy<=4;dy++) {
            m.set(pos.getX()+dx,pos.getY()+dy,pos.getZ()+dz);
            var state=level.getBlockState(m);
            if(!(leaves(state)||state.is(net.minecraft.tags.BlockTags.LOGS)||state.is(net.minecraft.tags.BlockTags.FENCES))) continue;
            for(int below=1;below<=4;below++) {
                var water=m.below(below);
                if(!isWater(level,water)) continue;
                if(isWater(level,water.above())) break;
                int depth=waterDepth(level,water,4);
                if(depth>=1&&depth<=3) return true;
                break;
            }
        }
        return false;
    }
    /** A vertical earth face (dirt, coarse dirt, sand, clay or gravel with air or water beside it) within {@link #BANK_REACH}. */
    public static boolean earthFaceNear(LevelAccessor level,BlockPos pos) {
        var m=new BlockPos.MutableBlockPos();
        for(int dx=-BANK_REACH;dx<=BANK_REACH;dx+=2) for(int dz=-BANK_REACH;dz<=BANK_REACH;dz+=2) for(int dy=-2;dy<=2;dy++) {
            m.set(pos.getX()+dx,pos.getY()+dy,pos.getZ()+dz);
            var state=level.getBlockState(m);
            if(!(state.is(Blocks.DIRT)||state.is(Blocks.COARSE_DIRT)||state.is(Blocks.SAND)||state.is(Blocks.CLAY)||state.is(Blocks.GRAVEL))) continue;
            for(var side:net.minecraft.core.Direction.Plane.HORIZONTAL) {
                var beside=level.getBlockState(m.relative(side));
                if(beside.isAir()||beside.getFluidState().is(FluidTags.WATER)) return true;
            }
        }
        return false;
    }
    public static boolean inKingfisher(LevelAccessor level,BlockPos pos) {
        var planet=planet(level);
        if(planet==null||!kingfisherColumn(planet,pos.getX(),pos.getZ())) return false;
        return perchOverWater(level,pos)&&earthFaceNear(level,pos);
    }
    public static boolean inBloom(LevelAccessor level,BlockPos pos) {
        var planet=planet(level);
        if(planet==null||!freeCell(level,pos)||!level.getBlockState(pos.below()).isSolid()||!bloomColumn(planet,pos.getX(),pos.getZ())) return false;
        // SF2-16: a flower IN BLOOM by the published season field's cell (FlowerVisit.source); where no level is served (a test world) or
        // no field is published the source falls back to the breeding season, as the design's fallback says.
        if(level instanceof net.minecraft.server.level.ServerLevel server) {
            var source=org.realisticworldgen.fabric.fauna.FlowerVisit.source(server,pos);
            var m=new BlockPos.MutableBlockPos();
            for(int dx=-BLOOM_FLOWER;dx<=BLOOM_FLOWER;dx++) for(int dz=-BLOOM_FLOWER;dz<=BLOOM_FLOWER;dz++) for(int dy=-1;dy<=2;dy++) {
                m.set(pos.getX()+dx,pos.getY()+dy,pos.getZ()+dz);
                if(source.bloom(level.getBlockState(m),m)) return true;
            }
            return false;
        }
        if(org.realisticworldgen.fabric.bird.BirdSeason.breeding(level,pos)<=.12F) return false;
        return anyNear(level,pos,BLOOM_FLOWER,1,2,s->s.is(net.minecraft.tags.BlockTags.FLOWERS));
    }
    /** Thermokarst tussocks and patterned-ground centres include podzol and frozen peat alongside bare dirt. */
    private static boolean coldSoil(BlockState state) {
        return state.is(net.minecraft.tags.BlockTags.DIRT)||state.is(Blocks.GRASS_BLOCK)||state.is(Blocks.PODZOL)
                ||state.is(org.realisticworldgen.fabric.WorldgenContent.FROZEN_PEAT);
    }
    private static boolean ptarmiganGround(BlockState state) {
        return state.is(Blocks.SNOW_BLOCK)||coldSoil(state)||state.is(Blocks.GRAVEL)||state.is(Blocks.COBBLESTONE)
                ||state.is(net.minecraft.tags.BlockTags.BASE_STONE_OVERWORLD);
    }
    public static boolean inPtarmigan(LevelAccessor level,BlockPos pos) {
        var planet=planet(level);
        if(planet==null||!freeCell(level,pos)||!level.canSeeSky(pos)) return false;
        if(!ptarmiganGround(level.getBlockState(pos.below()))) return false;
        if(tundraColumn(planet,pos.getX(),pos.getZ())) return true;
        if(coldRangeColumn(planet,pos.getX(),pos.getZ())&&aboveTreeline(planet,pos.getX(),pos.getZ())>0) return true;
        return biomeIs(level,pos,org.realisticworldgen.fabric.fauna.FaunaBiomes.PATTERNED_GROUND)
                ||biomeIs(level,pos,org.realisticworldgen.fabric.fauna.FaunaBiomes.THERMOKARST);
    }
    public static boolean inKrillSea(LevelAccessor level,BlockPos pos) {
        var planet=planet(level);
        if(planet==null||!isWater(level,pos)||!krillSeaColumn(planet,pos.getX(),pos.getZ())) return false;
        return waterDepth(level,pos,KRILL_FROZEN_DEEP)>=KRILL_FROZEN_DEEP;
    }
    public static boolean inSwash(LevelAccessor level,BlockPos pos) {
        var planet=planet(level);
        if(planet==null) return false;
        int sea=planet.config.seaLevel();
        var sand=pos.below();
        if(sand.getY()>sea||sand.getY()<sea-SWASH_BELOW) return false;
        if(!level.getBlockState(pos).isAir()&&!isWater(level,pos)) return false;
        if(!swashColumn(planet,pos.getX(),pos.getZ())) return false;
        return wetSand(level,sand);
    }
    /** A rock the tide pool and the rocky seabed are made of: stone, gravel, cobble. */
    public static boolean rockBlock(BlockState state) {
        return state.is(net.minecraft.tags.BlockTags.BASE_STONE_OVERWORLD)||state.is(Blocks.GRAVEL)||state.is(Blocks.COBBLESTONE)
                ||state.is(Blocks.MOSSY_COBBLESTONE)||state.is(Blocks.BASALT)||state.is(Blocks.CALCITE);
    }
    private static BlockState bedOf(LevelAccessor level,BlockPos pos) {
        var m=pos.mutable();
        int guard=0;
        while(isWater(level,m)&&guard++<80) m.move(net.minecraft.core.Direction.DOWN);
        return level.getBlockState(m);
    }
    public static boolean inTidePool(LevelAccessor level,BlockPos pos) {
        var planet=planet(level);
        if(planet==null||!isWater(level,pos)||!tidePoolColumn(planet,pos.getX(),pos.getZ())) return false;
        int depth=waterDepth(level,pos,(int)Shores.SHALLOW+1);
        if(depth<1||depth>Shores.SHALLOW) return false;
        if(rockBlock(bedOf(level,pos))) return true;
        for(var side:net.minecraft.core.Direction.Plane.HORIZONTAL) if(rockBlock(level.getBlockState(pos.relative(side)))) return true;
        return false;
    }
    public static boolean inRockySeabed(LevelAccessor level,BlockPos pos) {
        var planet=planet(level);
        if(planet==null||!isWater(level,pos)||!rockySeabedColumn(planet,pos.getX(),pos.getZ())) return false;
        return rockBlock(bedOf(level,pos))||biomeIs(level,pos,org.realisticworldgen.fabric.fauna.FaunaBiomes.KELP_FOREST);
    }
    public static boolean inSeagrass(LevelAccessor level,BlockPos pos) {
        var planet=planet(level);
        if(planet==null||!isWater(level,pos)||!seagrassColumn(planet,pos.getX(),pos.getZ())) return false;
        return anyNear(level,pos,SEAGRASS_REACH,1,1,s->s.is(Blocks.SEAGRASS)||s.is(Blocks.TALL_SEAGRASS)||s.is(Blocks.KELP)||s.is(Blocks.KELP_PLANT));
    }
    public static boolean inReefKelp(LevelAccessor level,BlockPos pos) {
        var planet=planet(level);
        if(planet==null||!isWater(level,pos)||!reefKelpColumn(planet,pos.getX(),pos.getZ())) return false;
        if(biomeIs(level,pos,org.realisticworldgen.fabric.fauna.FaunaBiomes.KELP_FOREST)) return true;
        return anyNear(level,pos,CORAL_REACH,CORAL_REACH,CORAL_REACH,s->s.is(net.minecraft.tags.BlockTags.CORAL_BLOCKS)||s.is(net.minecraft.tags.BlockTags.CORALS)
                ||s.is(net.minecraft.tags.BlockTags.WALL_CORALS));
    }
    public static boolean inRainforest(LevelAccessor level,BlockPos pos) {
        var planet=planet(level);
        if(planet==null||!freeCell(level,pos)||!rainforestColumn(planet,pos.getX(),pos.getZ())) return false;
        var under=level.getBlockState(pos.below());
        if(!greenGround(under)&&!leaves(under)) return false;
        boolean wet=level.getBiome(pos).is(net.minecraft.tags.BiomeTags.IS_JUNGLE)
                ||biomeIs(level,pos,org.realisticworldgen.fabric.fauna.FaunaBiomes.TIANKENG)||biomeIs(level,pos,org.realisticworldgen.fabric.fauna.FaunaBiomes.TOWER_KARST);
        if(!wet) return false;
        var m=new BlockPos.MutableBlockPos();
        for(int up=2;up<=10;up++) if(leaves(level.getBlockState(m.set(pos.getX(),pos.getY()+up,pos.getZ())))) return true;
        return false;
    }

    // ---------------------------------------------------------------- Volcanic Depths zones (VU-F4)

    /** VU-F4. The three animals the Volcanic Depths keep, and the heat zones of the hall each may be put down in. HOT (within 10 of lava) takes
     *  none of them (the design's "no fauna"), FAR (past 48) none either: a lobster is the WARM pools' only (the pools are sited there), a
     *  woodrat the WARM and OUTER floors (the trade rat's rooms), the heat-proof lava lizard the WARM floor (it basks on warm and magma rock but
     *  is not put down at the lake). */
    public enum DepthsAnimal {
        SQUAT_LOBSTER(VolcanicDepths.Zone.WARM),
        CAVE_WOODRAT(VolcanicDepths.Zone.WARM,VolcanicDepths.Zone.OUTER),
        LAVA_LIZARD(VolcanicDepths.Zone.WARM);
        private final java.util.EnumSet<VolcanicDepths.Zone> zones;
        DepthsAnimal(VolcanicDepths.Zone first,VolcanicDepths.Zone... more) {zones=java.util.EnumSet.of(first,more);}
        /** Whether a cell of this zone may take the animal (null, a cell outside every hall, never does). */
        public boolean allows(VolcanicDepths.Zone zone) {return zone!=null&&zones.contains(zone);}
        public java.util.Set<VolcanicDepths.Zone> zones() {return java.util.Collections.unmodifiableSet(zones);}
    }

    /** VU-F4. A column whose horizontal distance to the lake or a window pool is under this is over the lava: HOT whatever its height. */
    public static final double OVER_LAKE=3;

    /** VU-F4. Whether the body's living space (the air its biome claims, and the water of its pools) holds the cell, and if so its heat zone
     *  on the code grid; null for rock, for lava and for any cell the hall does not hold. Pure: a fixture body answers it as the planet's. */
    public static VolcanicDepths.Zone volcanicDepthsZone(VolcanicDepths.Body body,int x,int y,int z) {
        if(!body.mayHold(Math.floorDiv(x,16)*16,Math.floorDiv(z,16)*16)) return null;
        // air the biome claims (the 3-block shell of the carved voids and the hall's wall skin are rock the claim also holds: not living space), or a pool's water
        boolean inside=body.kind(x,y,z)==VolcanicDepths.Kind.AIR?body.claims(x,y,z):body.code(x,y,z)==VolcanicDepths.Code.POOL_WATER;
        if(!inside) return null;
        // the column over the lake (a lava pillar's top, a raft, the air a plume rises through) is the lake's own heat at any height: HOT, not the WARM its height above the lava would give
        if(body.lavaDistance(x,body.hall.poolY,z)<OVER_LAKE) return VolcanicDepths.Zone.HOT;
        return body.zone(x,y,z);
    }
    /** VU-F4. The same on a planet: behind the reach gate (a surface query or a cell far from every live volcano never builds the model),
     *  then the bodies that may hold the chunk. Null away from every hall. */
    public static VolcanicDepths.Zone volcanicDepthsZone(PlanetModel planet,int x,int y,int z) {
        if(!VolcanicDepths.mayTouch(planet,x,z)) return null;
        for(var body:VolcanicDepths.of(planet).nearChunk(Math.floorDiv(x,16)*16,Math.floorDiv(z,16)*16)) {
            var zone=volcanicDepthsZone(body,x,y,z);
            if(zone!=null) return zone;
        }
        return null;
    }
    /** VU-F4. The column rule for a stock row: some hall's box lies over the column (model only; the cell rule does the rest). */
    public static boolean volcanicDepthsColumn(PlanetModel planet,int blockX,int blockZ) {
        if(!VolcanicDepths.mayTouch(planet,blockX,blockZ)) return false;
        for(var body:VolcanicDepths.of(planet).nearChunk(Math.floorDiv(blockX,16)*16,Math.floorDiv(blockZ,16)*16))
            if(blockX>=body.minX&&blockX<=body.maxX&&blockZ>=body.minZ&&blockZ<=body.maxZ) return true;
        return false;
    }
    /** VU-F4. The animal's zone rule at a cell, in the game: true away from every hall (the animal's own rules decide there), inside a hall
     *  only where the cell's zone takes the animal. */
    public static boolean depthsAllows(LevelAccessor level,BlockPos pos,DepthsAnimal animal) {
        var planet=planet(level);
        if(planet==null) return true;
        var zone=volcanicDepthsZone(planet,pos.getX(),pos.getY(),pos.getZ());
        return zone==null||animal.allows(zone);
    }
    /** VU-F4. True only INSIDE a hall, in a zone that takes the animal (what lets a lobster into a warm pool and a lizard onto a warm floor,
     *  where the lava tubes' biome or the sunlit surface would not). */
    public static boolean inDepthsZone(LevelAccessor level,BlockPos pos,DepthsAnimal animal) {
        var planet=planet(level);
        return planet!=null&&animal.allows(volcanicDepthsZone(planet,pos.getX(),pos.getY(),pos.getZ()));
    }

    /** VU-F4. Whether a cell of the code grid is a place this animal may be put down (the grid form of the animal's own block rules, for the
     *  plan picture and the tests): a lobster in pool water with no magma within 2; a woodrat or a lizard standing on solid with two cells of
     *  air; and the cell's zone takes the animal. */
    public static boolean depthsSpawnCell(DepthsAnimal animal,VolcanicDepths.Body body,int x,int y,int z) {
        // the cheap kind reads first, the zone (a model lookup) only for a cell that could take the animal at all
        if(animal==DepthsAnimal.SQUAT_LOBSTER) {
            if(body.code(x,y,z)!=VolcanicDepths.Code.POOL_WATER||body.kind(x,y-1,z)==VolcanicDepths.Kind.AIR) return false;
            for(int dx=-2;dx<=2;dx++) for(int dy=-2;dy<=2;dy++) for(int dz=-2;dz<=2;dz++) {
                var c=body.code(x+dx,y+dy,z+dz);
                if(c.magma()||body.kind(x+dx,y+dy,z+dz)==VolcanicDepths.Kind.LAVA) return false;
            }
        } else if(body.kind(x,y,z)!=VolcanicDepths.Kind.AIR||body.kind(x,y+1,z)!=VolcanicDepths.Kind.AIR||body.kind(x,y-1,z)!=VolcanicDepths.Kind.SOLID) return false;
        return animal.allows(volcanicDepthsZone(body,x,y,z));
    }

    // -- the numbers (the design's first values)

    /** Wren: the crag clause is warm (thermal at least .05) and dry (wetness under .30); a wall is stone 3+ high beside the air. */
    public static final double WREN_COLDEST=.05,WREN_WETNESS=.30;
    public static final int WALL_HIGH=3;
    /** Owl: no trunk within this many blocks. Swiftlet roost: this many blocks of air, sky within this many sideways. */
    public static final int OWL_TRUNK=8,ROOST_AIR=6,ROOST_SKY=16;
    /** Bunting: a glacier edge is a glacier column and open ground within this many blocks of each other. */
    public static final int GLACIER_EDGE=24;
    /** Bay: water at least this deep. Flamingo: water this deep (blocks), or its shore within {@link #FLAMINGO_SHORE}. */
    public static final double BAY_DEEP=2,FLAMINGO_LEAST=.2,FLAMINGO_MOST=1.5;
    public static final int FLAMINGO_SHORE=2;
    /** Dune flank: a rise of 1 block in 3 within 8 (probed at 3 and 6 on the four axes). */
    public static final double DUNE_SLOPE=1.0/3;
    public static final int[] DUNE_PROBES={3,6};
    /** Snow monkeys: thermal [-.40, .13] and a cell whose coldest daily mean is under {@link org.realisticworldgen.planet.season.RabbitCoatRule#COLD_CELL_C}. */
    public static final double MONKEY_COLDEST=-.40,MONKEY_WARMEST=.13;
    /** A smoker chimney's vent block is looked for this far round a vent animal (blocks across, below, above). */
    public static final int VENT_REACH=4,VENT_BELOW=8,VENT_ABOVE=4;

    // -- the pure rules

    /** {@code wrenWallColumn}: a wall landform (slot canyon, tower karst, drowned tower karst, stone forest) on ground, or a crag that is warm and dry. */
    public static boolean wrenWall(boolean wallLandform,boolean crag,double thermal,double wetness,boolean dry) {
        if(!dry) return false;
        return wallLandform||(crag&&thermal>=WREN_COLDEST&&wetness<WREN_WETNESS);
    }
    /** {@code owlGroundColumn}: prairie potholes, lomas, stony desert or grazed grassland, on dry ground. */
    public static boolean owlGround(boolean pothole,boolean lomas,boolean stonyDesert,boolean grazed,boolean dry) {
        return dry&&(pothole||lomas||stonyDesert||grazed);
    }
    /** {@code swiftletCaveColumn}: tiankeng, tower karst, drowned tower karst or stone forest, on ground. */
    public static boolean swiftletCave(boolean karst,boolean dry) {return dry&&karst;}
    /** A glacier edge: of the sampled columns round a column at least one is glacier and at least one is not. */
    public static boolean glacierEdge(boolean[] glacierAt) {
        boolean ice=false,ground=false;
        for(boolean g:glacierAt) {if(g) ice=true;else ground=true;}
        return ice&&ground;
    }
    /** {@code buntingColumn}: tundra, patterned ground or thermokarst, or a glacier edge. */
    public static boolean bunting(boolean tundra,boolean patternedOrThermokarst,boolean glacierEdge) {
        return tundra||patternedOrThermokarst||glacierEdge;
    }
    /** {@code brineWaterColumn}: soda or natron lake water, or a wet salar's sheet. */
    public static boolean brineWater(boolean sodaWater,boolean salarSheet) {return sodaWater||salarSheet;}
    /** {@code iceWormColumn}: glacier or ice shelf. */
    public static boolean iceWorm(boolean glacier,boolean shelf) {return glacier||shelf;}
    /** {@code bioBayColumn}: bay water {@link #BAY_DEEP} or more deep. */
    public static boolean bioBay(boolean bayWater,double depth) {return bayWater&&depth>=BAY_DEEP;}
    /** Whether a brine depth (blocks, NaN = no brine) is a flamingo's wading depth. */
    public static boolean flamingoDepth(double brineDepth) {return brineDepth>=FLAMINGO_LEAST&&brineDepth<=FLAMINGO_MOST;}
    /** {@code flamingoColumn}: wading-deep brine here, or (beside it, a shore) wading-deep brine within {@link #FLAMINGO_SHORE}. */
    public static boolean flamingo(double depthHere,double[] depthRound) {
        if(flamingoDepth(depthHere)) return true;
        for(double d:depthRound) if(flamingoDepth(d)) return true;
        return false;
    }
    /** {@code pupfishColumn}: an oasis pool, or hot spring water that is bathing water; never a geyser basin. */
    public static boolean pupfish(boolean oasisPool,boolean springBathing,boolean geyser) {return !geyser&&(oasisPool||springBathing);}
    /** {@code fennecColumn}: hyperarid desert, gypsum dunes or yardangs, on ground. */
    public static boolean fennec(boolean hyperarid,boolean gypsum,boolean yardangs,boolean dry) {return dry&&(hyperarid||gypsum||yardangs);}
    /** The steepest rise or fall per block from {@code centre} to the probes at {@code distance} (same order). */
    public static double steepest(double centre,double[] heights,int[] distance) {
        double best=0;
        for(int i=0;i<heights.length;i++) best=Math.max(best,Math.abs(heights[i]-centre)/distance[i]);
        return best;
    }
    /** {@code duneColumn}: gypsum dunes or hyperarid desert, sand on top, and a flank of at least {@link #DUNE_SLOPE}. */
    public static boolean dune(boolean gypsumOrHyperarid,boolean sandy,double steepest) {
        return gypsumOrHyperarid&&sandy&&steepest>=DUNE_SLOPE;
    }
    /** {@code snowMonkeyColumn}: a hot spring or geyser basin in thermal [-.40, .13] whose cell's coldest daily mean is under 0 C. */
    public static boolean snowMonkey(boolean springOrGeyser,double thermal,double coldestDailyMeanC) {
        return springOrGeyser&&thermal>=MONKEY_COLDEST&&thermal<=MONKEY_WARMEST&&coldestDailyMeanC<org.realisticworldgen.planet.season.RabbitCoatRule.COLD_CELL_C;
    }

    // -- pure geometry for the block halves (a test hands it hand-made columns)

    /** The length of the run of solid cells through offset 0 (0 when offset 0 is not solid): a wall face seen from the cell beside it. */
    public static int verticalRun(java.util.function.IntPredicate solidAtDy,int reach) {
        if(!solidAtDy.test(0)) return 0;
        int n=1;
        for(int dy=1;dy<=reach&&solidAtDy.test(dy);dy++) n++;
        for(int dy=-1;dy>=-reach&&solidAtDy.test(dy);dy--) n++;
        return n;
    }
    /** A swiftlet roost: a stone ceiling {@code airUp} blocks over the cell and {@code airDown} of air under the cell, together {@link #ROOST_AIR} or more,
     *  no sky straight above the cell, and sky within {@link #ROOST_SKY} sideways. */
    public static boolean roost(int airUp,boolean ceilingStone,int airDown,boolean skyOver,boolean skyBeside) {
        return ceilingStone&&airUp+airDown+1>=ROOST_AIR&&!skyOver&&skyBeside;
    }

    // -- the column halves

    private static boolean dryColumn(PlanetModel planet,int x,int z) {
        return dryLand(planet.column(x,z),planet.config.seaLevel());
    }
    private static boolean overSea(PlanetModel planet,int x,int z) {return planet.column(x,z).height()<planet.config.seaLevel();}
    private static boolean karstLandform(PlanetModel planet,int x,int z) {
        return landform(planet,Landform.TOWER_KARST,x,z)||landform(planet,Landform.DROWNED_TOWER_KARST,x,z)||landform(planet,Landform.TIANKENG,x,z)
                ||landform(planet,Landform.STONE_FOREST,x,z);
    }
    public static boolean wrenWallColumn(PlanetModel planet,int blockX,int blockZ) {
        var column=planet.column(blockX,blockZ);
        if(column.height()<=planet.config.seaLevel()) return false;
        boolean wall=landform(planet,Landform.SLOT_CANYON,blockX,blockZ)||landform(planet,Landform.TOWER_KARST,blockX,blockZ)
                ||landform(planet,Landform.DROWNED_TOWER_KARST,blockX,blockZ)||landform(planet,Landform.STONE_FOREST,blockX,blockZ);
        if(wall) return wrenWall(true,false,0,0,true);
        if(!cragColumn(planet,blockX,blockZ,WREN_CRAG_ABOVE_TREELINE)) return false;
        return wrenWall(false,true,thermal(planet,blockX,blockZ),wetness(planet,blockX,blockZ),true);
    }
    public static boolean owlGroundColumn(PlanetModel planet,int blockX,int blockZ) {
        if(!dryColumn(planet,blockX,blockZ)) return false;
        return owlGround(landform(planet,Landform.PRAIRIE_POTHOLES,blockX,blockZ),landform(planet,Landform.LOMAS,blockX,blockZ),
                landform(planet,Landform.STONY_DESERT,blockX,blockZ),grazedGrasslandColumn(planet,blockX,blockZ),true);
    }
    public static boolean swiftletCaveColumn(PlanetModel planet,int blockX,int blockZ) {
        if(planet.column(blockX,blockZ).height()<=planet.config.seaLevel()) return false;
        return swiftletCave(karstLandform(planet,blockX,blockZ),true)||roostHalls.test(planet,blockX,blockZ);
    }
    /** SF2-20 / CAVE-BIOMES-FIVE: the id of the roost halls' biome. Admitted by a STRING, so nothing here imports the cave-biome code and
     *  nothing changes while that biome does not exist (no biome ever has this id, so {@link #swiftletBiome} stays as before). */
    public static final String ROOST_CAVES_ID="realistic_worldgen:roost_caves";
    /** The biome ids a swiftlet roosts under: the karst four (what {@link #KARST_BIOMES} lists) and the roost halls. */
    public static boolean swiftletBiome(String id) {
        if(ROOST_CAVES_ID.equals(id)) return true;
        for(var key:KARST_BIOMES) if(key.identifier().toString().equals(id)) return true;
        return false;
    }
    /** The column half of the roost halls: a column over a hall of the roost-caves biome. The planet model cannot see a cave biome, so this is a hook
     *  that says no until the cave-biome code sets it (CB-S1 only verifies that); {@link #swiftletBiome} is what the block half asks. */
    public static volatile PlanetColumnTest roostHalls=(p,x,z)->false;
    @FunctionalInterface public interface PlanetColumnTest {boolean test(PlanetModel planet,int blockX,int blockZ);}
    /** A glacier edge at a column: glacier and open ground both in the 9 points {@link #GLACIER_EDGE} apart round it. */
    public static boolean glacierEdgeColumn(PlanetModel planet,int blockX,int blockZ) {
        var at=new boolean[9];
        int i=0;
        for(int dx=-1;dx<=1;dx++) for(int dz=-1;dz<=1;dz++) at[i++]=landform(planet,Landform.GLACIERS,blockX+dx*GLACIER_EDGE,blockZ+dz*GLACIER_EDGE);
        return glacierEdge(at);
    }
    public static boolean buntingColumn(PlanetModel planet,int blockX,int blockZ) {
        if(planet.column(blockX,blockZ).height()<=planet.config.seaLevel()) return false;
        if(tundraColumn(planet,blockX,blockZ)) return true;
        boolean patterned=landform(planet,Landform.PATTERNED_GROUND,blockX,blockZ)||landform(planet,Landform.THERMOKARST,blockX,blockZ);
        return bunting(false,patterned,!patterned&&glacierEdgeColumn(planet,blockX,blockZ));
    }
    /** Soda or natron lake water at a column (the water a flamingo wades, a shrimp swims). */
    public static boolean sodaWaterColumn(PlanetModel planet,int blockX,int blockZ) {
        var column=planet.column(blockX,blockZ);
        return org.realisticworldgen.planet.SodaLakes.of(planet).water(column,blockX,blockZ);
    }
    /** A wet salar's sheet at a column. */
    public static boolean salarSheetColumn(PlanetModel planet,int blockX,int blockZ) {
        var salars=org.realisticworldgen.planet.Salars.of(planet);
        if(!salars.wet(blockX,blockZ)) return false;
        return salars.claims(blockX,(int)Math.floor(planet.column(blockX,blockZ).height()),blockZ);
    }
    public static boolean brineWaterColumn(PlanetModel planet,int blockX,int blockZ) {
        return brineWater(sodaWaterColumn(planet,blockX,blockZ),salarSheetColumn(planet,blockX,blockZ));
    }
    /** How deep the brine is at a column (blocks), NaN where there is none. A salar's sheet is one block deep. */
    public static double brineDepth(PlanetModel planet,int blockX,int blockZ) {
        if(sodaWaterColumn(planet,blockX,blockZ)) {
            var c=planet.column(blockX,blockZ);
            return c.water()-c.height();
        }
        return salarSheetColumn(planet,blockX,blockZ)?1:Double.NaN;
    }
    public static boolean flamingoColumn(PlanetModel planet,int blockX,int blockZ) {
        double here=brineDepth(planet,blockX,blockZ);
        if(flamingoDepth(here)) return true;
        var round=new double[4];
        int[][] o={{FLAMINGO_SHORE,0},{-FLAMINGO_SHORE,0},{0,FLAMINGO_SHORE},{0,-FLAMINGO_SHORE}};
        for(int i=0;i<4;i++) round[i]=brineDepth(planet,blockX+o[i][0],blockZ+o[i][1]);
        return flamingo(here,round);
    }
    public static boolean iceWormColumn(PlanetModel planet,int blockX,int blockZ) {
        return iceWorm(landform(planet,Landform.GLACIERS,blockX,blockZ),landform(planet,Landform.ICE_SHELVES,blockX,blockZ));
    }
    public static boolean ventChimneyColumn(PlanetModel planet,int blockX,int blockZ) {
        return overSea(planet,blockX,blockZ)&&landform(planet,Landform.HYDROTHERMAL_VENTS,blockX,blockZ);
    }
    public static boolean bioBayColumn(PlanetModel planet,int blockX,int blockZ) {
        var column=planet.column(blockX,blockZ);
        int sea=planet.config.seaLevel();
        if(column.height()>=sea) return false;
        return bioBay(org.realisticworldgen.planet.BioBays.of(planet).water(column,blockX,blockZ),sea-column.height());
    }
    public static boolean oasisPoolColumn(PlanetModel planet,int blockX,int blockZ) {
        return org.realisticworldgen.planet.Oases.of(planet).pond(blockX,blockZ)!=Integer.MIN_VALUE;
    }
    public static boolean springBathingColumn(PlanetModel planet,int blockX,int blockZ) {
        var springs=org.realisticworldgen.planet.HotSprings.of(planet);
        if(springs.nearest(blockX,blockZ)==null) return false;
        return springs.bathing(blockX,blockZ,planet.column(blockX,blockZ).height()+.5);
    }
    public static boolean pupfishColumn(PlanetModel planet,int blockX,int blockZ) {
        boolean oasis=oasisPoolColumn(planet,blockX,blockZ),spring=!oasis&&springBathingColumn(planet,blockX,blockZ);
        if(!oasis&&!spring) return false;
        return pupfish(oasis,spring,landform(planet,Landform.GEYSER_BASINS,blockX,blockZ));
    }
    public static boolean fennecColumn(PlanetModel planet,int blockX,int blockZ) {
        if(!dryColumn(planet,blockX,blockZ)) return false;
        return fennec(landform(planet,Landform.HYPERARID_DESERT,blockX,blockZ),landform(planet,Landform.GYPSUM_DUNES,blockX,blockZ),
                landform(planet,Landform.YARDANGS,blockX,blockZ),true);
    }
    public static boolean duneColumn(PlanetModel planet,int blockX,int blockZ) {
        var column=planet.column(blockX,blockZ);
        if(!dryLand(column,planet.config.seaLevel())) return false;
        boolean sandy=column.sand()>0||column.sediment()==org.realisticworldgen.planet.Sediment.SAND;
        if(!sandy) return false;
        if(!(landform(planet,Landform.GYPSUM_DUNES,blockX,blockZ)||landform(planet,Landform.HYPERARID_DESERT,blockX,blockZ))) return false;
        var heights=new double[DUNE_PROBES.length*4];
        var distance=new int[heights.length];
        int i=0;
        for(int d:DUNE_PROBES) for(int[] o:new int[][]{{1,0},{-1,0},{0,1},{0,-1}}) {
            heights[i]=planet.column(blockX+o[0]*d,blockZ+o[1]*d).height();
            distance[i++]=d;
        }
        return dune(true,true,steepest(column.height(),heights,distance));
    }
    public static boolean tepuiSummitColumn(PlanetModel planet,int blockX,int blockZ) {
        return dryColumn(planet,blockX,blockZ)&&landform(planet,Landform.TEPUI_SUMMIT,blockX,blockZ);
    }
    public static boolean fynbosColumn(PlanetModel planet,int blockX,int blockZ) {
        return dryColumn(planet,blockX,blockZ)&&landform(planet,Landform.FYNBOS,blockX,blockZ);
    }
    private static final java.util.Map<PlanetModel,java.util.concurrent.ConcurrentHashMap<Integer,Double>> COLDEST=
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
    /** The coldest daily mean of the cell the column is in, lapsed to the column's ground: the SAME source as {@code FaunaClimate.coldestDailyMean}
     *  (the model's cell air over the year's {@link org.realisticworldgen.planet.Year#DAYS} noons), read offline. Cached per planet and cell. */
    public static double coldestDailyMeanC(PlanetModel planet,int blockX,int blockZ) {
        int cell=planet.grid.cellAt(blockX+.5,blockZ+.5);
        var known=COLDEST.computeIfAbsent(planet,p->new java.util.concurrent.ConcurrentHashMap<>());
        Double held=known.get(cell);
        if(held==null) {
            double cold=Double.POSITIVE_INFINITY;
            for(int d=0;d<org.realisticworldgen.planet.Year.DAYS;d++)
                cold=Math.min(cold,org.realisticworldgen.planet.SurfaceMicroclimate.airCelsius(planet,cell,
                        d*org.realisticworldgen.planet.Year.TICKS_A_DAY+org.realisticworldgen.planet.Year.TICKS_A_DAY/2));
            held=cold;
            known.put(cell,held);
        }
        return org.realisticworldgen.fabric.season.FaunaClimate.lapse(held,planet.height(cell),planet.column(blockX,blockZ).height());
    }
    /** The ice worm's `when` gate offline: whether some day's dusk air at the column (the cell's air at tick 13000 of each of the year's days, lapsed to the
     *  ground) is within [-7, 5] C. The game reads {@code FaunaClimate.surfaceAirC}, which adds the surface anomaly; this is the model's own cell air. */
    public static boolean duskAirInIceWormBand(PlanetModel planet,int blockX,int blockZ) {
        int cell=planet.grid.cellAt(blockX+.5,blockZ+.5);
        double lapse=org.realisticworldgen.fabric.season.FaunaClimate.lapse(0,planet.height(cell),planet.column(blockX,blockZ).height());
        for(int d=0;d<org.realisticworldgen.planet.Year.DAYS;d++) {
            double air=org.realisticworldgen.planet.SurfaceMicroclimate.airCelsius(planet,cell,d*org.realisticworldgen.planet.Year.TICKS_A_DAY+13000)+lapse;
            if(air>=-7&&air<=5) return true;
        }
        return false;
    }
    public static boolean snowMonkeyColumn(PlanetModel planet,int blockX,int blockZ) {
        if(!dryColumn(planet,blockX,blockZ)) return false;
        boolean spring=landform(planet,Landform.HOT_SPRINGS,blockX,blockZ)||landform(planet,Landform.GEYSER_BASINS,blockX,blockZ);
        if(!spring) return false;
        double thermal=thermal(planet,blockX,blockZ);
        if(thermal<MONKEY_COLDEST||thermal>MONKEY_WARMEST) return false;
        return snowMonkey(true,thermal,coldestDailyMeanC(planet,blockX,blockZ));
    }

    // -- the block halves

    /** Whether a biome holder is one a swiftlet roosts under ({@link #swiftletBiome(String)} by its id). */
    private static boolean swiftletBiome(net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome> biome) {
        var key=biome.unwrapKey();
        return key.isPresent()&&swiftletBiome(key.get().identifier().toString());
    }
    private static boolean biomeAny(LevelAccessor level,BlockPos pos,java.util.List<net.minecraft.resources.ResourceKey<net.minecraft.world.level.biome.Biome>> keys) {
        var biome=level.getBiome(pos);
        for(var key:keys) if(biome.is(key)) return true;
        return false;
    }
    private static final java.util.List<net.minecraft.resources.ResourceKey<net.minecraft.world.level.biome.Biome>>
            WALL_BIOMES=java.util.List.of(org.realisticworldgen.fabric.fauna.FaunaBiomes.SLOT_CANYON,org.realisticworldgen.fabric.fauna.FaunaBiomes.TOWER_KARST,
                    org.realisticworldgen.fabric.fauna.FaunaBiomes.DROWNED_TOWER_KARST,org.realisticworldgen.fabric.fauna.FaunaBiomes.STONE_FOREST),
            KARST_BIOMES=java.util.List.of(org.realisticworldgen.fabric.fauna.FaunaBiomes.TIANKENG,org.realisticworldgen.fabric.fauna.FaunaBiomes.TOWER_KARST,
                    org.realisticworldgen.fabric.fauna.FaunaBiomes.DROWNED_TOWER_KARST,org.realisticworldgen.fabric.fauna.FaunaBiomes.STONE_FOREST),
            BRINE_BIOMES=java.util.List.of(org.realisticworldgen.fabric.fauna.FaunaBiomes.NATRON_LAKES,org.realisticworldgen.fabric.fauna.FaunaBiomes.SODA_LAKES,
                    org.realisticworldgen.fabric.fauna.FaunaBiomes.SALAR),
            OWL_BIOMES=java.util.List.of(org.realisticworldgen.fabric.fauna.FaunaBiomes.PRAIRIE_POTHOLES,org.realisticworldgen.fabric.fauna.FaunaBiomes.LOMAS,
                    org.realisticworldgen.fabric.fauna.FaunaBiomes.STONY_DESERT),
            FENNEC_BIOMES=java.util.List.of(org.realisticworldgen.fabric.fauna.FaunaBiomes.HYPERARID_DESERT,org.realisticworldgen.fabric.fauna.FaunaBiomes.GYPSUM_DUNES,
                    org.realisticworldgen.fabric.fauna.FaunaBiomes.YARDANGS),
            DUNE_BIOMES=java.util.List.of(org.realisticworldgen.fabric.fauna.FaunaBiomes.GYPSUM_DUNES,org.realisticworldgen.fabric.fauna.FaunaBiomes.HYPERARID_DESERT);

    /** Exposed ore in a natural wall stays usable without making it replaceable stone or seabed. */
    public static final TagKey<Block> FIELD_MINERAL_FACES=TagKey.create(
            Registries.BLOCK,Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"field_mineral_faces"));

    /** Stone a wall or a ceiling is made of. */
    public static boolean wallStone(BlockState state) {
        return rockBlock(state)||state.is(FIELD_MINERAL_FACES)||state.is(Blocks.SANDSTONE)||state.is(Blocks.RED_SANDSTONE)||state.is(net.minecraft.tags.BlockTags.TERRACOTTA)
                ||state.is(Blocks.DRIPSTONE_BLOCK)||state.is(Blocks.TUFF);
    }
    private static boolean wallBeside(LevelAccessor level,BlockPos pos) {
        var m=new BlockPos.MutableBlockPos();
        for(var side:net.minecraft.core.Direction.Plane.HORIZONTAL) {
            int sx=pos.getX()+side.getStepX(),sz=pos.getZ()+side.getStepZ(),y=pos.getY();
            if(verticalRun(dy->wallStone(level.getBlockState(m.set(sx,y+dy,sz))),6)>=WALL_HIGH) return true;
        }
        return false;
    }
    public static boolean inWrenWall(LevelAccessor level,BlockPos pos) {
        var planet=planet(level);
        if(planet==null||!freeCell(level,pos)) return false;
        if(!biomeAny(level,pos,WALL_BIOMES)) {
            if(!cragColumn(planet,pos.getX(),pos.getZ(),WREN_CRAG_ABOVE_TREELINE)) return false;
            if(!wrenWall(false,true,thermal(planet,pos.getX(),pos.getZ()),wetness(planet,pos.getX(),pos.getZ()),true)) return false;
        }
        return wallBeside(level,pos);
    }
    private static boolean bareOwlGround(BlockState state) {
        return state.is(Blocks.DIRT)||state.is(Blocks.COARSE_DIRT)||state.is(Blocks.SAND)||state.is(Blocks.RED_SAND)||state.is(Blocks.GRAVEL)||state.is(Blocks.GRASS_BLOCK);
    }
    public static boolean inOwlGround(LevelAccessor level,BlockPos pos) {
        var planet=planet(level);
        if(planet==null||!freeCell(level,pos)||!bareOwlGround(level.getBlockState(pos.below()))||!level.canSeeSky(pos)) return false;
        if(!biomeAny(level,pos,OWL_BIOMES)&&!grazedGrasslandColumn(planet,pos.getX(),pos.getZ())) return false;
        return Trees.trunkNear(level,pos,OWL_TRUNK,6)==null;
    }
    public static boolean inSwiftletCave(LevelAccessor level,BlockPos pos) {
        if(planet(level)==null||!level.getBlockState(pos).isAir()||level.canSeeSky(pos)||!swiftletBiome(level.getBiome(pos))) return false;
        var m=new BlockPos.MutableBlockPos();
        int up=0;
        while(up<ROOST_SKY&&level.getBlockState(m.set(pos.getX(),pos.getY()+up+1,pos.getZ())).isAir()) up++;
        if(!wallStone(level.getBlockState(m.set(pos.getX(),pos.getY()+up+1,pos.getZ())))) return false;
        int down=0;
        while(down<ROOST_SKY&&level.getBlockState(m.set(pos.getX(),pos.getY()-down-1,pos.getZ())).isAir()) down++;
        boolean skyBeside=false;
        for(int r=4;r<=ROOST_SKY&&!skyBeside;r+=4) for(int dx=-1;dx<=1&&!skyBeside;dx++) for(int dz=-1;dz<=1&&!skyBeside;dz++)
            if((dx!=0||dz!=0)&&level.canSeeSky(m.set(pos.getX()+dx*r,pos.getY(),pos.getZ()+dz*r))) skyBeside=true;
        return roost(up,true,down,false,skyBeside);
    }
    private static boolean openColdGround(BlockState state) {
        return state.is(Blocks.SNOW_BLOCK)||state.is(Blocks.SNOW)||coldSoil(state)||state.is(Blocks.GRAVEL)||state.is(Blocks.ICE)
                ||state.is(Blocks.PACKED_ICE)||state.is(Blocks.BLUE_ICE)||state.is(net.minecraft.tags.BlockTags.BASE_STONE_OVERWORLD)||state.is(Blocks.MOSS_BLOCK);
    }
    public static boolean inBunting(LevelAccessor level,BlockPos pos) {
        var planet=planet(level);
        if(planet==null||!freeCell(level,pos)||!level.canSeeSky(pos)||!openColdGround(level.getBlockState(pos.below()))) return false;
        return buntingColumn(planet,pos.getX(),pos.getZ())||biomeIs(level,pos,org.realisticworldgen.fabric.fauna.FaunaBiomes.PATTERNED_GROUND)
                ||biomeIs(level,pos,org.realisticworldgen.fabric.fauna.FaunaBiomes.THERMOKARST);
    }
    public static boolean inBrineWater(LevelAccessor level,BlockPos pos) {
        if(planet(level)==null||!isWater(level,pos)) return false;
        return biomeAny(level,pos,BRINE_BIOMES);
    }
    /** The tops an ice worm lies on: ice, packed ice, blue ice, a snow block, dirty ice or an ice sheet. */
    public static boolean iceTop(BlockState state) {
        return state.is(Blocks.ICE)||state.is(Blocks.PACKED_ICE)||state.is(Blocks.BLUE_ICE)||state.is(Blocks.SNOW_BLOCK)
                ||state.is(org.realisticworldgen.fabric.WorldgenContent.DIRTY_ICE)||state.is(org.realisticworldgen.fabric.WorldgenContent.ICE_SHEET);
    }
    public static boolean inIceWorm(LevelAccessor level,BlockPos pos) {
        if(planet(level)==null||!freeCell(level,pos)||!level.canSeeSky(pos)||!iceTop(level.getBlockState(pos.below()))) return false;
        return biomeIs(level,pos,org.realisticworldgen.fabric.fauna.FaunaBiomes.GLACIER)||biomeIs(level,pos,org.realisticworldgen.fabric.fauna.FaunaBiomes.ICE_SHELF);
    }
    public static boolean inVentChimney(LevelAccessor level,BlockPos pos) {
        if(planet(level)==null||!isWater(level,pos)||!biomeIs(level,pos,org.realisticworldgen.fabric.fauna.FaunaBiomes.HYDROTHERMAL_VENTS)) return false;
        // Only a smoker has the vent block (HydrothermalVents.Rock.VENT is laid at a smoker's orifices): a waning chimney has sulfide and no vent.
        return anyNear(level,pos,VENT_REACH,VENT_BELOW,VENT_ABOVE,s->s.is(org.realisticworldgen.fabric.WorldgenContent.SULFIDE_VENT));
    }
    public static boolean inBioBay(LevelAccessor level,BlockPos pos) {
        if(planet(level)==null||!isWater(level,pos)||!biomeIs(level,pos,org.realisticworldgen.fabric.fauna.FaunaBiomes.BIOLUMINESCENT_BAY)) return false;
        return waterDepth(level,pos,(int)BAY_DEEP+1)>=BAY_DEEP;
    }
    private static boolean shallowBrine(LevelAccessor level,BlockPos water) {
        return isWater(level,water)&&biomeAny(level,water,BRINE_BIOMES)&&waterDepth(level,water,3)==1;
    }
    public static boolean inFlamingo(LevelAccessor level,BlockPos pos) {
        if(planet(level)==null||!freeCell(level,pos)) return false;
        var under=pos.below();
        if(isWater(level,under)) return shallowBrine(level,under);
        if(!level.getBlockState(under).isSolid()) return false;
        var m=new BlockPos.MutableBlockPos();
        for(int dx=-FLAMINGO_SHORE;dx<=FLAMINGO_SHORE;dx++) for(int dz=-FLAMINGO_SHORE;dz<=FLAMINGO_SHORE;dz++)
            if(shallowBrine(level,m.set(pos.getX()+dx,under.getY(),pos.getZ()+dz))) return true;
        return false;
    }
    public static boolean inPupfish(LevelAccessor level,BlockPos pos) {
        var planet=planet(level);
        if(planet==null||!isWater(level,pos)) return false;
        if(biomeIs(level,pos,org.realisticworldgen.fabric.fauna.FaunaBiomes.OASIS)) return true;
        if(!biomeIs(level,pos,org.realisticworldgen.fabric.fauna.FaunaBiomes.HOT_SPRINGS)) return false;
        return org.realisticworldgen.planet.HotSprings.of(planet).bathing(pos.getX()+.5,pos.getZ()+.5,pos.getY());
    }
    private static boolean sandTop(BlockState state) {
        return state.is(Blocks.SAND)||state.is(Blocks.RED_SAND)||state.is(org.realisticworldgen.fabric.WorldgenContent.GYPSUM_SAND);
    }
    public static boolean inFennec(LevelAccessor level,BlockPos pos) {
        if(planet(level)==null||!freeCell(level,pos)||!sandTop(level.getBlockState(pos.below()))) return false;
        return biomeAny(level,pos,FENNEC_BIOMES);
    }
    public static boolean inDune(LevelAccessor level,BlockPos pos) {
        if(planet(level)==null||!freeCell(level,pos)||!sandTop(level.getBlockState(pos.below()))||!biomeAny(level,pos,DUNE_BIOMES)) return false;
        var heights=new double[DUNE_PROBES.length*4];
        var distance=new int[heights.length];
        int i=0;
        for(int d:DUNE_PROBES) for(int[] o:new int[][]{{1,0},{-1,0},{0,1},{0,-1}}) {
            heights[i]=Heights.free(level,net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE,pos.getX()+o[0]*d,pos.getZ()+o[1]*d);
            distance[i++]=d;
        }
        return dune(true,true,steepest(pos.getY(),heights,distance));
    }
    public static boolean inTepuiSummit(LevelAccessor level,BlockPos pos) {
        if(planet(level)==null||!biomeIs(level,pos,org.realisticworldgen.fabric.fauna.FaunaBiomes.TEPUI_SUMMIT)) return false;
        if(!freeCell(level,pos)) return false;
        var under=level.getBlockState(pos.below());
        return under.is(net.minecraft.tags.BlockTags.BASE_STONE_OVERWORLD)||under.is(org.realisticworldgen.fabric.TepuiContent.QUARTZITE)
                ||under.is(org.realisticworldgen.fabric.TepuiContent.CRUSTED_QUARTZITE);
    }
    public static boolean inFynbos(LevelAccessor level,BlockPos pos) {
        if(planet(level)==null||!freeCell(level,pos)||!biomeIs(level,pos,org.realisticworldgen.fabric.fauna.FaunaBiomes.FYNBOS)) return false;
        var under=level.getBlockState(pos.below());
        if(under.getBlock() instanceof org.realisticworldgen.fabric.FynbosPlantBlock||leaves(under)) return true;
        if(!under.isSolid()) return false;
        for(var side:net.minecraft.core.Direction.Plane.HORIZONTAL)
            if(level.getBlockState(pos.relative(side)).getBlock() instanceof org.realisticworldgen.fabric.FynbosPlantBlock) return true;
        return false;
    }
    public static boolean inSnowMonkey(LevelAccessor level,BlockPos pos) {
        var planet=planet(level);
        if(planet==null||!freeCell(level,pos)||!level.getBlockState(pos.below()).isSolid()) return false;
        if(!biomeIs(level,pos,org.realisticworldgen.fabric.fauna.FaunaBiomes.HOT_SPRINGS)&&!biomeIs(level,pos,org.realisticworldgen.fabric.fauna.FaunaBiomes.GEYSER_BASINS)) return false;
        double thermal=thermal(planet,pos.getX(),pos.getZ());
        return thermal>=MONKEY_COLDEST&&thermal<=MONKEY_WARMEST&&coldestDailyMeanC(planet,pos.getX(),pos.getZ())<org.realisticworldgen.planet.season.RabbitCoatRule.COLD_CELL_C;
    }
}
