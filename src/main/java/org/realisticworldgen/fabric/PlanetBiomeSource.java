package org.realisticworldgen.fabric;

import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.MapLike;
import com.mojang.serialization.RecordBuilder;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.*;
import org.realisticworldgen.planet.*;
import java.util.stream.Stream;
import java.util.*;

/** Registry-backed climate envelopes remain vanilla-compatible and datapack-extensible. */
public final class PlanetBiomeSource extends BiomeSource {
    /** The mod's own biomes a source can name, each read from and written to its own top-level field of the biome source's JSON,
     *  the fields every preset already names. A biome the source does not name is absent, and every claim for it is off. A new
     *  biome is one constant here, appended; nothing else in the codec changes.
     *
     *  They used to be a field each in the record builder, and DataFixerUpper's builder takes sixteen at most: R216's vent fields
     *  and R213's salt caves each took the seventeenth slot on their own branches by pairing the last two fields, which could not
     *  both merge. So they are one map codec now ({@link #NAMED_CODEC}), one slot in the builder however many there are. */
    public enum Named {
        GLOW_CAVES("glow_caves"),SALT_FLATS("salt_flats"),SUBTERRANEAN_RIVER("subterranean_river"),SODA_LAKES("soda_lakes"),
        NATRON_LAKES("natron_lakes"),SULFUR_FLATS("sulfur_flats"),SABKHA("sabkha"),BLUE_HOLES("blue_holes"),
        TRAVERTINE_TERRACES("travertine_terraces"),STONE_FORESTS("stone_forests"),CRYSTAL_CAVES("crystal_caves"),MERCURY_CAVES("mercury_caves"),
        LAVA_TUBES("lava_tubes"),BIOLUMINESCENT_BAYS("bioluminescent_bays"),HYDROTHERMAL_VENTS("hydrothermal_vents"),
        KELP_FORESTS("kelp_forests"),BRINE_POOLS("brine_pools"),SALT_CAVES("salt_caves"),RAINBOW_MOUNTAINS("rainbow_mountains"),OBSIDIAN_FLOWS("obsidian_flows"),PATTERNED_GROUND("patterned_ground"),HOT_SPRINGS("hot_springs"),MUD_VOLCANOES("mud_volcanoes"),PEAT_BOGS("peat_bogs"),TIANKENG("tiankeng"),GEYSER_BASINS("geyser_basins"),ANCHIALINE_CAVES("anchialine_caves"),GLACIERS("glaciers"),LIMNIC_GAS("limnic_gas"),YARDANGS("yardangs"),GYPSUM_DUNES("gypsum_dunes"),TEPUI_SUMMIT("tepui_summit"),TEPUI_WALL("tepui_wall"),TEPUI_TALUS("tepui_talus"),SLOT_CANYON("slot_canyon"),SALAR("salar"),PARAMO("paramo"),TOWER_KARST("tower_karst"),DROWNED_TOWER_KARST("drowned_tower_karst"),
        HYPERARID_DESERT("hyperarid_desert"),LOMAS("lomas"),
        FYNBOS("fynbos"),THERMOKARST("thermokarst"),PRAIRIE_POTHOLES("prairie_potholes"),
        OASIS("oasis"),ICE_SHELVES("ice_shelves"),
        VOLCANO("volcano"),CALDERA("caldera"),CRATER_LAKE("crater_lake"),
        GLACIAL_FLOUR_LAKES("glacial_flour_lakes"),BLOCK_FIELD("block_field"),STONY_DESERT("stony_desert"),
        DEEP_CAVE_LAKE("deep_cave_lake"),GLOWWORM_LAKE("glowworm_lake"),CASCADE_GORGE("cascade_gorge"),
        SUBTERRANEAN_DELTA("subterranean_delta"),
        /** Legacy data-pack slots. Bundled planets now use vanilla rivers for every water color. */
        MUDDY_RIVER("muddy_river"),CLEAR_RIVER("clear_river"),BLACKWATER_RIVER("blackwater_river"),MELTWATER_RIVER("meltwater_river"),
        TUFA_RIVER("tufa_river"),
        VOLCANIC_DEPTHS("volcanic_depths"),
        /** SB-0: the six surface biomes of SURFACE-BIOMES-SIX, registered with no claim yet (each rule lands as its own SB card). */
        DRY_VALLEYS("dry_valleys"),GALE_STEPPE("gale_steppe"),MALPAIS("malpais"),
        INLAND_DELTA("inland_delta"),HEATHER_MOOR("heather_moor"),BUBBLE_LAKES("bubble_lakes");
        /** The JSON field. */
        public final String field;
        Named(String field) {this.field=field;}
    }
    /** Every {@link Named} biome as an optional top-level field: read strictly (a named biome that does not resolve is an error, as
     *  {@code optionalFieldOf} reads it) and written only when present, in the enum's order. */
    static final MapCodec<Map<Named,Holder<Biome>>> NAMED_CODEC=new MapCodec<>() {
        @Override public <T> Stream<T> keys(DynamicOps<T> ops) {return Arrays.stream(Named.values()).map(n->ops.createString(n.field));}
        @Override public <T> DataResult<Map<Named,Holder<Biome>>> decode(DynamicOps<T> ops,MapLike<T> input) {
            var out=new EnumMap<Named,Holder<Biome>>(Named.class);
            for(var n:Named.values()) {
                T value=input.get(n.field);
                if(value==null) continue;
                var read=Biome.CODEC.parse(ops,value);
                if(read.error().isPresent()) return DataResult.error(()->"Biome source field "+n.field+": "+read.error().get().message());
                out.put(n,read.getOrThrow());
            }
            return DataResult.success(Collections.unmodifiableMap(out));
        }
        @Override public <T> RecordBuilder<T> encode(Map<Named,Holder<Biome>> input,DynamicOps<T> ops,RecordBuilder<T> prefix) {
            for(var n:Named.values()) {
                var holder=input.get(n);
                if(holder!=null) prefix.add(n.field,Biome.CODEC.encodeStart(ops,holder));
            }
            return prefix;
        }
    };
    private static final MapCodec<PlanetBiomeSource> FIELDS=RecordCodecBuilder.mapCodec(i->i.group(
            MultiNoiseBiomeSource.CODEC.forGetter((PlanetBiomeSource s)->s.delegate),
            BiomeRule.CODEC.listOf(0,128).optionalFieldOf("overrides",List.of()).forGetter(s->s.rules),
            NAMED_CODEC.forGetter(s->s.named),
            com.mojang.serialization.Codec.BOOL.optionalFieldOf("moor_delta_claims",false)
                    .forGetter(s->s.moorDeltaClaims),
            com.mojang.serialization.Codec.BOOL.optionalFieldOf("malpais_claims",false)
                    .forGetter(s->s.malpaisClaims),
            com.mojang.serialization.Codec.BOOL.optionalFieldOf("bubble_lake_claims",false)
                    .forGetter(s->s.bubbleLakeClaims),
            com.mojang.serialization.Codec.BOOL.optionalFieldOf("delta_shallows",false)
                    .forGetter(s->s.deltaShallows),
            com.mojang.serialization.Codec.BOOL.optionalFieldOf("steep_bank_rivers",false)
                    .forGetter(s->s.steepBankRivers)
    ).apply(i,PlanetBiomeSource::new));
    public static final MapCodec<PlanetBiomeSource> CODEC=LegacyBiomeReferences.reading(FIELDS);
    final MultiNoiseBiomeSource delegate;
    private final List<BiomeRule> rules;
    /** The named biomes, as read. The fields below are the views of it the claims read. */
    private final Map<Named,Holder<Biome>> named;
    private final Optional<Holder<Biome>> glowCaves;
    private final Optional<Holder<Biome>> saltFlats;
    private final Optional<Holder<Biome>> subterraneanRiver;
    private final Optional<Holder<Biome>> sodaLakes;
    /** R229. The hot soda lakes, Lake Natron's kind, whose red water is this biome's colour. Only with soda lakes: a
     *  source without them has no soda lake to split. */
    private final Optional<Holder<Biome>> natronLakes;
    /** R205. The sulfur and acid flats, on an arid basin's floor over geothermal heat. A source without them keeps its salt
     *  flats whole. */
    private final Optional<Holder<Biome>> sulfurFlats;
    /** R204. The sabkha, the salt flat moved to a hot arid shore. A source without it keeps its beaches. */
    private final Optional<Holder<Biome>> sabkha;
    /** R207. The blue holes cut into the shallow carbonate banks. A source without them keeps its banks whole: the generator
     *  cuts a hole only where its source can name the water. */
    private final Optional<Holder<Biome>> blueHoles;
    /** R206. The travertine terraces, stepped down a hillside by a hot carbonate spring. A source without them keeps the
     *  hillside's own biome. */
    private final Optional<Holder<Biome>> travertineTerraces;
    /** R208. The stone forests on wet, warm carbonate uplands. A source without them keeps its karst country as it was: the
     *  generator builds pinnacles only where its source can name the field. */
    private final Optional<Holder<Biome>> stoneForests;
    /** R209. The selenite crystal chambers, deep under hot gypsum-bearing districts. A source without them names no chamber:
     *  the generator cuts one only where its source can name it. */
    private final Optional<Holder<Biome>> crystalCaves;
    /** Enclosed mercury-bearing fault galleries under the existing cinnabar provinces. */
    private final Optional<Holder<Biome>> mercuryCaves;
    /** R211. The lava tubes of young basaltic shields. A source without them names no tube: the generator cuts one only where
     *  its source can name it. */
    private final Optional<Holder<Biome>> lavaTubes;
    /** VU-B2. The Volcanic Depths: the drained top of a live magma chamber, its dike fissures, fumarole chimney and the conduit gallery under a crater
     *  lava lake. A source without it names no hall: the chamber stays the MAGMA_CHAMBER system's plain cave, and the generator dresses nothing. */
    private final Optional<Holder<Biome>> volcanicDepths;
    /** R212. The bioluminescent bays: the water of warm, shallow, narrow-mouthed bays on sheltered coasts. A source without them
     *  keeps that water the ocean, mangrove or beach it was; the glow is drawn only where this biome is named. */
    private final Optional<Holder<Biome>> bioluminescentBays;
    /** R216. The hydrothermal vent fields on the spreading ridges. A source without them keeps the ridge's ocean floor bare: the
     *  generator builds a field only where its source can name it. */
    private final Optional<Holder<Biome>> hydrothermalVents;
    /** R215. The kelp forests: the water over the rocky, shallow, cold coasts where deep water wells up. A source without them
     *  keeps that water the ocean it was; the generator lays the forest's reef and kelp only where its source can name it. */
    private final Optional<Holder<Biome>> kelpForests;
    /** R217. The brine pools: the brine lying in salt-bearing hollows of the deep continental margins. A source without them keeps
     *  that sea floor as it was: the generator lays brine only where its source can name the pool. */
    private final Optional<Holder<Biome>> brinePools;
    /** R213. The halite salt caves under the salt flats and sabkha. A source without them names no salt cave: the generator cuts
     *  one only where its source can name it. */
    private final Optional<Holder<Biome>> saltCaves;
    /** R218. The rainbow mountains of folded red-bed country. A source without them names that ground as the climate or zoning
     *  names it; the hills and banded beds are the rock's, the model's and the surface pass's, and stand either way. */
    private final Optional<Holder<Biome>> rainbowMountains;
    /** R220. The obsidian flows of erupting silica-rich volcanic districts. A source without them keeps the flank as it was: the
     *  generator lays a flow only where its source can name it. */
    private final Optional<Holder<Biome>> obsidianFlows;
    /** R223. The patterned ground: the frost-sorted polygons, nets and stripes of a permafrost lowland, and the pingos standing
     *  in its drained lake beds. A source without it keeps that tundra the biome it had; the generator lays the network and
     *  builds a mound only where its source can name them. */
    private final Optional<Holder<Biome>> patternedGround;
    private final Optional<Holder<Biome>> thermokarst;
    private final Optional<Holder<Biome>> prairiePotholes;
    /** R231. The hot springs: clusters of hot mineral pools flooded into the ground's own hollows over geothermal heat. A source
     *  without them keeps that ground the biome it had; the decoration lays a spring only where its source can name it, so a
     *  planet whose preset omits them holds none. */
    private final Optional<Holder<Biome>> hotSprings;
    /** R224. The mud volcano fields of a squeezed, mud-filled basin. A source without them keeps that ground the biome it had;
     *  the generator builds cones and pools only where its source can name them. */
    private final Optional<Holder<Biome>> mudVolcanoes;
    /** R232. The peat bogs of wet, cool, base-poor, undrained country. A source without them keeps that ground the
     *  climate or the zoning names it; the generator lays peat only where its source can name the bog. */
    private final Optional<Holder<Biome>> peatBogs;
    /** R268. The tiankeng: the floor and walls of a giant collapse sinkhole over a cave river's chamber. A source without it
     *  names no pit: the generator cuts one only where its source can name it, so the karst plateau stands whole. */
    private final Optional<Holder<Biome>> tiankeng;
    /** R222. The geyser basins: the sinter floor of a hot, wet, silicic district. A source without them keeps that floor the
     *  biome the climate or the zoning gives it, and the decoration lays no sinter, pool or cone. */
    private final Optional<Holder<Biome>> geyserBasins;
    /** R275. The anchialine caves: the flooded storey of a karst coast, its fresh lens, its halocline and the salt water
     *  under it. A source without it builds none of them and the generator never asks the rule. */
    private final Optional<Holder<Biome>> anchialineCaves;
    /** R270. The valley glaciers: the ice filling a cold mountain valley, its moraines, the ground it has lately left
     *  and the meltwater off it. A source without them leaves that country the biome it had; the generator lays ice only
     *  where its source can name it. */
    private final Optional<Holder<Biome>> glaciers;
    /** R269. The gas ground: the hollows down-valley of a limnic lake where the heavy carbon dioxide lies. A source
     *  without it leaves that ground the biome it had and the gas is never placed at all, so nothing can be hurt by
     *  air a planet does not name. The LAKE is not claimed and never has been: R269 says the lake looks well. */
    private final Optional<Holder<Biome>> limnicGas;
    /** R387. The hyperarid desert: the dead ground of a coast where a cold upwelling current and a rain shadow meet, so
     *  that it effectively never rains on it -- pavement, salt crust and wind-cut rock with nothing growing anywhere. A
     *  source without it leaves that ground whatever desert or scrub the climate table gives it, with soil on it and
     *  plants in it, which is the one thing R387 says it must not have.
     *
     *  R388's lomas is the SAME coast read one band higher, which is why the two are named together: the green exists
     *  because the desert does. A source that names one and not the other is legitimate and each stands alone. */
    private final Optional<Holder<Biome>> hyperaridDesert;
    /** R386. The oasis: the pond where the water table reaches the surface in a desert, its salt rim
     *  and its green. A source without it builds no pond and lays no palm, and the ground stays the desert round it. */
    private final Optional<Holder<Biome>> oasis;
    /** R388. The lomas: the fog oasis band on that same coast, at exactly the height the coastal fog reaches. A source
     *  without it leaves the band the hyperarid desert or the stony shore it would otherwise be, with nothing on it. */
    private final Optional<Holder<Biome>> lomas;
    /** R271. The yardangs: the streamlined ridges and scoured corridors a steady wind cuts into the soft beds of a dry
     *  basin floor. A source without them leaves that basin the biome it had; the sampler still shapes the ground,
     *  because a landform is the terrain's and not the biome's, but nothing paints the ridges bare or lays the lag. */
    private final Optional<Holder<Biome>> yardangs;
    /** R272. The gypsum dunes: the white dune field downwind of a dried evaporite pan, and the crusted interdune flats
     *  between the dunes. A source without them keeps that ground the salt flat or desert it was. */
    private final Optional<Holder<Biome>> gypsumDunes;
    /** R381. The three bands of a tepui, each its own place and none of them reachable from the others: the bare crusted
     *  cap with its pools and its endemic plants; the wall of ledges, wet rock and falls; and the talus of house-sized
     *  blocks with forest between them. A source without them leaves the plateau, its face and its foot the biome the
     *  climate table gives the plain, which is what every version of this world before R381 did. */
    private final Optional<Holder<Biome>> tepuiSummit;
    private final Optional<Holder<Biome>> tepuiWall;
    private final Optional<Holder<Biome>> tepuiTalus;
    /** R440. A volcano's bare edifice, and a caldera's ring wall and floor. A source without them
     *  leaves that ground the biome its climate gives it: the terrain is the same either way. */
    private final Optional<Holder<Biome>> volcano,caldera;
    /** VO-18. The acid crater lake's biome (turquoise water, otherwise the volcano's). A source without it leaves the crater the volcano biome. */
    private final Optional<Holder<Biome>> craterLake;
    /** R383. The slot canyons: the flash-flood corridors cut into a dry sandstone bench, and the strip of bench either
     *  side of the cut. A source without them leaves that ground the desert it was; the generator still cuts nothing,
     *  because the canyon is carved into the chunk under this source's own gate. */
    private final Optional<Holder<Biome>> slotCanyon;
    /** R384. The salar: the levelled crust of a high arid basin whose lake evaporated. A source without it leaves that
     *  ground R229's salt flat -- the sampler still draws the pan to its datum, because a landform is the terrain's,
     *  but nothing lays the polygonal crust or the film over it. */
    private final Optional<Holder<Biome>> salar;
    /** R254. The páramo: the wet tropical grassland between the top of the montane forest and the snow, with its
     *  frailejones, its cushion bogs and its tarns. A source without it leaves that ground the montane meadow or
     *  windswept gravel the zoning gives it, and the decoration lays no stand. */
    private final Optional<Holder<Biome>> paramo;
    /** R382. The tower karst: the flat corrosion plain and the towers standing on it are ONE biome, because they are one
     *  landscape and a player walking from the paddy onto the foot of a peak has not left the place. Where the plain is
     *  drowned they are the other: the bay, its islands and the water between them, which is as different from the dry
     *  plain as a coast is from a field, and is the one distinction R382 draws. */
    private final Optional<Holder<Biome>> towerKarst;
    private final Optional<Holder<Biome>> drownedTowerKarst;
    /** R392. The fynbos: the Cape's fire shrubland on leached quartz sand in a summer-dry maritime climate. A source without
     *  it leaves that ground the scrub or savanna the zoning gives it, and the decoration lays no stand and no fire burns. */
    private final Optional<Holder<Biome>> fynbos;
    /** R395. The ice shelves: the floating plain where the polar ice flows out over a frozen sea, its hinge, its lakes, the
     *  apron up the coast behind it and the tabular bergs grounded off its front. A source without them leaves that sea the
     *  frozen ocean it was and that coast its tundra: the generator lays a shelf only where its source can name it. */
    private final Optional<Holder<Biome>> iceShelves;
    /** SURFACE-1. The glacial-flour lakes: the milky turquoise water of a lake the first still water a glacier's meltwater
     *  reaches, and the pale silt band of its bank. A source without them leaves those lakes the fresh river-water biome
     *  every other lake has, and the generator lays no flour. */
    private final Optional<Holder<Biome>> glacialFlourLakes;
    /** SURFACE-1. The block fields: the frost-shattered boulder seas of high, bare, hard-rock plateaus. A source without them
     *  leaves that ground the montane rock the zoning gives it, and the generator lays no rubble and no boulder. */
    private final Optional<Holder<Biome>> blockField;
    /** SURFACE-1. The stony desert: the bare floor between the dune seas, paved with dark polished stones over pale ground. A source
     *  without it leaves that ground the plain desert the zoning gives it, and the generator lays no pavement, wash or boulder. */
    private final Optional<Holder<Biome>> stonyDesert;
    /** SB-0. DryValleys: the Antarctic dry valleys: snow-free polar desert floors, wind-carved boulders, lakes sealed under blue ice. Named and present in every preset, claimed by no rule yet. */
    private final Optional<Holder<Biome>> dryValleys;
    /** SB-0. GaleSteppe: the wind-combed cool steppe of Patagonia: grass leaning one way, blowouts and lunettes. Named and present in every preset, claimed by no rule yet. */
    private final Optional<Holder<Biome>> galeSteppe;
    /** SB-MP1. Young basalt plains, a subset of the existing volcano biome. */
    private final Optional<Holder<Biome>> malpais;
    /** SB-0. InlandDelta: the Okavango: a river spreading over a dry closed basin, islands with salt hearts. */
    private final Optional<Holder<Biome>> inlandDelta;
    /** SB-0. HeatherMoor: Dartmoor and the Scottish uplands: heather over acid granite, tors, bracken, hill fog. */
    private final Optional<Holder<Biome>> heatherMoor;
    /** SB-BL1. Deep seasonal freshwater lakes with organic inputs. Older worlds already name the slot. */
    private final Optional<Holder<Biome>> bubbleLakes;
    /** RT-22. Whether this source names any water-colour river biome: a river quart asks for its reach's class only where it does. */
    private final boolean riverClasses;
    private final boolean caveRiverClaims;
    // Earlier saves already named both habitats. Only a new preset opts into the claims.
    private final boolean moorDeltaClaims;
    // A separate opt-in: r21 and r22 already placed moors and named malpais.
    private final boolean malpaisClaims;
    private final boolean bubbleLakeClaims;
    // Saved moor/delta presets previously claimed only dry banks.
    private final boolean deltaShallows;
    // Older generators keep their original river biome boundaries on unexplored banks.
    private final boolean steepBankRivers;
    private volatile PlanetModel model;
    public PlanetBiomeSource(MultiNoiseBiomeSource delegate,List<BiomeRule> rules) {
        this(delegate,rules,Map.of());
    }
    /** A source naming the given biomes of the mod's own. */
    public PlanetBiomeSource(MultiNoiseBiomeSource delegate,List<BiomeRule> rules,Map<Named,Holder<Biome>> named) {
        this(delegate,rules,named,false);
    }
    PlanetBiomeSource(MultiNoiseBiomeSource delegate,List<BiomeRule> rules,Map<Named,Holder<Biome>> named,boolean moorDeltaClaims) {
        this(delegate,rules,named,moorDeltaClaims,false,false,false,false);
    }
    private PlanetBiomeSource(MultiNoiseBiomeSource delegate,List<BiomeRule> rules,Map<Named,Holder<Biome>> named,
                              boolean moorDeltaClaims,boolean malpaisClaims,boolean bubbleLakeClaims,boolean deltaShallows,
                              boolean steepBankRivers) {
        this.steepBankRivers=steepBankRivers;
        this.deltaShallows=deltaShallows;
        this.bubbleLakeClaims=bubbleLakeClaims;
        this.malpaisClaims=malpaisClaims;
        this.moorDeltaClaims=moorDeltaClaims;
        habitatCache=moorDeltaClaims?new HabitatHit[4096]:null;
        this.delegate=delegate;this.rules=rules.stream().sorted(Comparator.comparingInt(BiomeRule::priority).reversed().thenComparing(BiomeRule::id)).toList();
        var copy=new EnumMap<Named,Holder<Biome>>(Named.class);copy.putAll(named);
        this.named=Collections.unmodifiableMap(copy);
        glowCaves=named(Named.GLOW_CAVES);
        saltFlats=named(Named.SALT_FLATS);
        subterraneanRiver=named(Named.SUBTERRANEAN_RIVER);
        caveRiverClaims=subterraneanRiver.isPresent()||glowCaves.isPresent()
                ||this.named.containsKey(Named.DEEP_CAVE_LAKE)||this.named.containsKey(Named.GLOWWORM_LAKE)
                ||this.named.containsKey(Named.CASCADE_GORGE)||this.named.containsKey(Named.SUBTERRANEAN_DELTA);
        sodaLakes=named(Named.SODA_LAKES);
        natronLakes=named(Named.NATRON_LAKES);
        sulfurFlats=named(Named.SULFUR_FLATS);
        sabkha=named(Named.SABKHA);
        blueHoles=named(Named.BLUE_HOLES);
        travertineTerraces=named(Named.TRAVERTINE_TERRACES);
        stoneForests=named(Named.STONE_FORESTS);
        crystalCaves=named(Named.CRYSTAL_CAVES);
        mercuryCaves=named(Named.MERCURY_CAVES);
        lavaTubes=named(Named.LAVA_TUBES);
        volcanicDepths=named(Named.VOLCANIC_DEPTHS);
        bioluminescentBays=named(Named.BIOLUMINESCENT_BAYS);
        hydrothermalVents=named(Named.HYDROTHERMAL_VENTS);
        kelpForests=named(Named.KELP_FORESTS);
        brinePools=named(Named.BRINE_POOLS);
        saltCaves=named(Named.SALT_CAVES);
        rainbowMountains=named(Named.RAINBOW_MOUNTAINS);
        obsidianFlows=named(Named.OBSIDIAN_FLOWS);
        patternedGround=named(Named.PATTERNED_GROUND);
        thermokarst=named(Named.THERMOKARST);
        prairiePotholes=named(Named.PRAIRIE_POTHOLES);
        hotSprings=named(Named.HOT_SPRINGS);
        mudVolcanoes=named(Named.MUD_VOLCANOES);
        peatBogs=named(Named.PEAT_BOGS);
        tiankeng=named(Named.TIANKENG);
        geyserBasins=named(Named.GEYSER_BASINS);
        anchialineCaves=named(Named.ANCHIALINE_CAVES);
        glaciers=named(Named.GLACIERS);
        limnicGas=named(Named.LIMNIC_GAS);
        yardangs=named(Named.YARDANGS);
        hyperaridDesert=named(Named.HYPERARID_DESERT);
        oasis=named(Named.OASIS);
        lomas=named(Named.LOMAS);
        gypsumDunes=named(Named.GYPSUM_DUNES);
        tepuiSummit=named(Named.TEPUI_SUMMIT);
        volcano=named(Named.VOLCANO);caldera=named(Named.CALDERA);craterLake=named(Named.CRATER_LAKE);
        tepuiWall=named(Named.TEPUI_WALL);
        tepuiTalus=named(Named.TEPUI_TALUS);
        slotCanyon=named(Named.SLOT_CANYON);
        salar=named(Named.SALAR);
        paramo=named(Named.PARAMO);
        towerKarst=named(Named.TOWER_KARST);
        drownedTowerKarst=named(Named.DROWNED_TOWER_KARST);
        fynbos=named(Named.FYNBOS);
        iceShelves=named(Named.ICE_SHELVES);
        glacialFlourLakes=named(Named.GLACIAL_FLOUR_LAKES);
        blockField=named(Named.BLOCK_FIELD);
        stonyDesert=named(Named.STONY_DESERT);
        dryValleys=named(Named.DRY_VALLEYS);
        galeSteppe=named(Named.GALE_STEPPE);
        malpais=named(Named.MALPAIS);
        inlandDelta=named(Named.INLAND_DELTA);
        heatherMoor=named(Named.HEATHER_MOOR);
        bubbleLakes=named(Named.BUBBLE_LAKES);
        riverClasses=RiverWaterClasses.BIOMES.stream().anyMatch(this.named::containsKey);
        var ids=new HashSet<String>();
        for(var rule:rules) if(!ids.add(rule.id())) throw new IllegalArgumentException("Duplicate climate rule: "+rule.id());
    }
    /** The named biome, if this source names it. */
    public Optional<Holder<Biome>> named(Named biome) {return Optional.ofNullable(named.get(biome));}
    public boolean has(Named biome) {return named.containsKey(biome);}
    public void bind(PlanetModel model) {
        if(this.model!=model) {
            // Quart keys contain coordinates only. Drop every terrain-derived answer
            // before publishing a different planet. The declared holders, climate
            // rules and delegate lookups belong to the saved source and stay fixed.
            if(habitatCache!=null) Arrays.fill(habitatCache,null);
            Arrays.fill(fynbosCache,null);
            Arrays.fill(paramoCache,null);
            Arrays.fill(tepuiCache,null);
            Arrays.fill(karstCache,null);
            Arrays.fill(volcanoCache,null);
            Arrays.fill(sabkhaCache,null);
            Arrays.fill(reachCache,null);
            Arrays.fill(zoneCache,null);
            Arrays.fill(shoreCache,null);
        }
        this.model=model;
    }
    public MultiNoiseBiomeSource baseClimateBiomes() { return delegate; }
    public PlanetBiomeSource unboundCopy() {return new PlanetBiomeSource(delegate,rules,named,moorDeltaClaims,malpaisClaims,bubbleLakeClaims,deltaShallows,steepBankRivers);}
    public boolean hasGlowCaves() {return glowCaves.isPresent()||named(Named.GLOWWORM_LAKE).isPresent();}
    public boolean hasSaltFlats() {return saltFlats.isPresent();}
    public boolean hasSubterraneanRiver() {return subterraneanRiver.isPresent();}
    public boolean hasSodaLakes() {return sodaLakes.isPresent();}
    public boolean hasNatronLakes() {return natronLakes.isPresent();}
    public boolean hasSulfurFlats() {return sulfurFlats.isPresent();}
    public boolean hasSabkha() {return sabkha.isPresent();}
    public boolean hasBlueHoles() {return blueHoles.isPresent();}
    public boolean hasTravertineTerraces() {return travertineTerraces.isPresent();}
    public boolean hasStoneForests() {return stoneForests.isPresent();}
    public boolean hasCrystalCaves() {return crystalCaves.isPresent();}
    public boolean hasMercuryCaves() {return mercuryCaves.isPresent();}
    public boolean hasLavaTubes() {return lavaTubes.isPresent();}
    public boolean hasVolcanicDepths() {return volcanicDepths.isPresent();}
    public boolean hasBioluminescentBays() {return bioluminescentBays.isPresent();}
    public boolean hasHydrothermalVents() {return hydrothermalVents.isPresent();}
    public boolean hasKelpForests() {return kelpForests.isPresent();}
    public boolean hasBrinePools() {return brinePools.isPresent();}
    public boolean hasSaltCaves() {return saltCaves.isPresent();}
    public boolean hasRainbowMountains() {return rainbowMountains.isPresent();}
    public boolean hasObsidianFlows() {return obsidianFlows.isPresent();}
    public boolean hasPatternedGround() {return patternedGround.isPresent();}
    public boolean hasThermokarst() {return thermokarst.isPresent();}
    public boolean hasPrairiePotholes() {return prairiePotholes.isPresent();}
    public boolean hasHotSprings() {return hotSprings.isPresent();}
    public boolean hasMudVolcanoes() {return mudVolcanoes.isPresent();}
    public boolean hasPeatBogs() {return peatBogs.isPresent();}
    public boolean hasTiankeng() {return tiankeng.isPresent();}
    public boolean hasGeyserBasins() {return geyserBasins.isPresent();}
    public boolean hasAnchialineCaves() {return anchialineCaves.isPresent();}
    public boolean hasGlaciers() {return glaciers.isPresent();}
    public boolean hasLimnicGas() {return limnicGas.isPresent();}
    public boolean hasYardangs() {return yardangs.isPresent();}
    /** R387. Whether this source names the hyperarid desert: the surface pass strips its ground only where it does. */
    public boolean hasHyperaridDesert() {return hyperaridDesert.isPresent();}
    /** R386. Whether this source names the oasis: the generator builds a pond and lays a stand only where it does. */
    public boolean hasOasis() {return oasis.isPresent();}
    /** R388. Whether this source names the lomas: the surface pass lays the band's thin soil and the decoration its
     *  stand only where it does. */
    public boolean hasLomas() {return lomas.isPresent();}
    public boolean hasGypsumDunes() {return gypsumDunes.isPresent();}
    public boolean hasParamo() {return paramo.isPresent();}
    /** R381. Whether this source names any of the tepui's three bands: the generator builds one only where it does. */
    public boolean hasTepui() {return tepuiSummit.isPresent()||tepuiWall.isPresent()||tepuiTalus.isPresent();}
    /** R440. Whether this source names any of the three volcano biomes. */
    public boolean hasVolcanoes() {return volcano.isPresent()||caldera.isPresent()||craterLake.isPresent();}
    public boolean hasSlotCanyon() {return slotCanyon.isPresent();}
    public boolean hasSalar() {return salar.isPresent();}
    /** R382. Whether this source names either tower karst biome: the generator carves and builds one only where it does. */
    public boolean hasTowerKarst() {return towerKarst.isPresent()||drownedTowerKarst.isPresent();}
    public boolean hasFynbos() {return fynbos.isPresent();}
    /** R395. Whether this source names the ice shelves: the generator lays a shelf only where it does. */
    public boolean hasIceShelves() {return iceShelves.isPresent();}
    /** SURFACE-1. Whether this source names the glacial-flour lakes: the generator lays the silt bed and bank only where it does. */
    public boolean hasGlacialFlourLakes() {return glacialFlourLakes.isPresent();}
    /** SURFACE-1. Whether this source names the block fields: the generator lays the rubble and boulders only where it does. */
    public boolean hasBlockField() {return blockField.isPresent();}
    /** SURFACE-1. Whether this source names the stony desert: the generator lays the pavement, washes and boulders only where it does. */
    public boolean hasStonyDesert() {return stonyDesert.isPresent();}
    /** SB-0. Whether this source names the dry valleys biome (no claim reads it before its SB rule card). */
    public boolean hasDryValleys() {return dryValleys.isPresent();}
    /** SB-0. Whether this source names the gale steppe biome (no claim reads it before its SB rule card). */
    public boolean hasGaleSteppe() {return galeSteppe.isPresent();}
    /** Whether this source names the malpais biome. */
    public boolean hasMalpais() {return malpais.isPresent();}
    boolean malpaisClaimsEnabled() {return malpaisClaims&&volcano.isPresent()&&hasMalpais();}
    /** The named slots also exist in older saves that predate surface selection. */
    boolean moorDeltaClaimsEnabled() {return moorDeltaClaims;}
    /** SB-0. Whether this source names the inland delta biome. */
    public boolean hasInlandDelta() {return inlandDelta.isPresent();}
    /** SB-0. Whether this source names the heather moor biome. */
    public boolean hasHeatherMoor() {return heatherMoor.isPresent();}
    /** The original presets already named the holder. Placement takes a separate opt-in. */
    boolean bubbleLakeClaimsEnabled() {return bubbleLakeClaims&&hasBubbleLakes();}
    public boolean hasBubbleLakes() {return bubbleLakes.isPresent();}
    @Override protected MapCodec<? extends BiomeSource> codec() { return CODEC; }
    @Override protected Stream<Holder<Biome>> collectPossibleBiomes() {
        return Stream.of(delegate.possibleBiomes().stream(),rules.stream().map(BiomeRule::biome),named.values().stream()).flatMap(s->s).distinct();
    }
    /** Vanilla places its river biomes by WEIRDNESS alone: every river entry in the Overworld parameter list
     *  sits in the "valleys" band, weirdness -0.05 to 0.05. Handed a smooth noise, that band is a broad
     *  meandering swathe covering several percent of the map with no relation to any water, which is what
     *  put river biome over dry grassland while the channels this model actually carves were assigned
     *  whatever land biome the noise picked — 0 of 1,353 above-sea channel columns carried it in a probe of
     *  generated chunks (SurfaceProbeFixture). Rivers are the model's to place, so the band is kept away from
     *  land entirely and a carved channel gets the river biome directly. */
    private static final float VALLEY_BAND=.06F;
    /** Vanilla's frozen band for biome temperature: at or below this a river freezes. The model's one line for moving water. */
    private static final double FROZEN_RIVER=Freezing.MOVING_WATER;
    /** Continentalness the climate table is handed over open sea: just inside vanilla's ocean slice, whose shallow
     *  edge is -0.19, so the table picks the ocean for the water's temperature and nothing from the coast slice. */
    static final double OPEN_SEA=-.2;
    /** At the stronghold search depth land can only have an apron, whose claim
     *  stops eight blocks below ground. Shelf, berg and seam can claim the whole
     *  water column, so test the exact centre used by IceShelves, never the corner. */
    static boolean iceShelfClaim(PlanetModel p,int x,int y,int z) {
        var shelves=IceShelves.of(p);
        if(y==2) {
            // No centre terrain reads outside candidate bins, including wrapped images.
            if(!shelves.touches(x&~15,z&~15)) return false;
            if(p.column(x,z).height()>p.config.seaLevel()) return false; // minimum sea level is 32
        }
        return shelves.claims(x,y,z);
    }

    /** Stronghold rings read quart Y=0. A remote hit on a tongue's coarse box would trace
     *  the whole valley even when the sample is far below every possible glacier part. */
    static boolean glacierClaim(PlanetModel p,int x,int y,int z) {
        var ice=Glaciers.of(p);
        if(y==2) {
            // Avoid fetching a centre column outside the exact layout boxes. The cheap bin
            // check also avoids allocating a list or set in ice-free parts of the map.
            if(!ice.touches(x&~15,z&~15)||ice.near(x,z,x,z).isEmpty()) return false;
            if(belowGlacier(y,p.config.seaLevel(),p.column(x,z).height())) return false;
        }
        return ice.claims(x,y,z);
    }

    // Glaciers.claims extends eight below the lower of floor and surface. Only
    // streams cut below centre ground (<=2.4). Bergs use sea instead, with
    // radius <=10, freeboard <=4 and draft <=4*2.4+1.5. Round both margins up.
    static boolean belowGlacier(int y,int sea,double ground) {
        return y<sea-20&&y<ground-11;
    }

    private volatile Holder<Biome> river,frozenRiver;
    private volatile boolean riversResolved;
    /** 26.3 (R267): a biome source hands out resolvers bound to a climate sampler. The planet's biomes are the model's and
     *  never read the sampler, so every resolver is this source's own lookup. */
    @Override public NoiseBiomeResolver createResolver(Climate.Sampler sampler) {return (x,y,z)->getNoiseBiome(x,y,z,sampler);}
    /** Vanilla's search for a biome over a square, which is how the stronghold rings are placed: 128 squares of 57 by 57
     *  quarts scattered over the planet, each read at its quart corners. Every such column in new ground computes a fine
     *  erosion tile, and the biome claims it goes on to ask wait on the landforms (PlanetModel.warmUp); so the ground under
     *  the square is read first, a column every 64 blocks and at the square's edges, which reaches every tile any column of
     *  it reads, while the landforms are still being built. R472 counts each search for the loading screen and marks where
     *  it landed. The search itself is vanilla's, unchanged. */
    @Override public com.mojang.datafixers.util.Pair<net.minecraft.core.BlockPos,Holder<Biome>> findBiomeHorizontal(int x,int y,int z,int radius,
            java.util.function.Predicate<Holder<Biome>> allowed,net.minecraft.util.RandomSource random,net.minecraft.world.level.levelgen.RandomState state) {
        var progress=LoadingProgress.strongholdSearch();
        PlanetModel p=model;
        if(p!=null) {
            int x0=(net.minecraft.core.QuartPos.fromBlock(x)-net.minecraft.core.QuartPos.fromBlock(radius))*4,x1=(net.minecraft.core.QuartPos.fromBlock(x)+net.minecraft.core.QuartPos.fromBlock(radius))*4+2;
            int z0=(net.minecraft.core.QuartPos.fromBlock(z)-net.minecraft.core.QuartPos.fromBlock(radius))*4,z1=(net.minecraft.core.QuartPos.fromBlock(z)+net.minecraft.core.QuartPos.fromBlock(radius))*4+2;
            var columns=new java.util.ArrayList<Long>();
            for(int bz=z0;;bz=Math.min(z1,bz+64)) {
                for(int bx=x0;;bx=Math.min(x1,bx+64)) {columns.add((long)bx<<32^(bz&0xFFFFFFFFL));if(bx==x1) break;}
                if(bz==z1) break;
            }
            p.prefetch(columns.stream().mapToLong(Long::longValue).toArray());
        }
        var found=super.findBiomeHorizontal(x,y,z,radius,allowed,random,state);
        LoadingProgress.strongholdPlaced(progress);
        return found;
    }
    /** The biome at quart coordinates. The sampler is unused, and may be null. */
    public Holder<Biome> getNoiseBiome(int x,int y,int z,Climate.Sampler sampler) {
        PlanetModel p=model;
        if(p==null) throw new IllegalStateException("Planet biome source queried before world seed initialization");
        var s=p.column(x*4,z*4);
        // R229. A soda or natron lake, shore band included, answers before anything else that could claim part of it. From
        // play: tiny patches of mangrove swamp spawned inside natron lakes, because the wetland claim below reads shallow
        // warm low-energy water and asked first. A hypersaline alkaline lake grows no mangroves, marsh or river biome in it:
        // one lake, one biome, with nothing seeded inside it.
        if(sodaLakes.isPresent()) {
            int lake=sodaLake(p,s,x*4,y*4,z*4);
            if(lake>=0) return natronLakes.isPresent()&&SodaLakes.of(p).hot(lake)?natronLakes.get():sodaLakes.get();
        }
        // SURFACE-1. A glacial-flour lake, its water and the pale silt band of its bank, read at the quart's own column as the soda
        // lake is and straight after it: both are a whole lake decided once, and the two cannot meet (a soda lake is a closed,
        // arid basin and a flour lake is a fresh one a glacier feeds, which GlacialLakes enforces by refusing a soda lake). BEFORE
        // the wetland and the river claims below, because a lake's open water is otherwise handed to the river biome whole, and
        // that is the one thing this lake must not be: its colour IS its biome. Bounded by its own rule to a lake the
        // model's glaciers feed, so nothing above or below can reach it; the cached bitset gate makes a quart away from every
        // flour lake cost one read.
        if(glacialFlourLakes.isPresent()&&y*4>=s.height()-8&&y*4<=(Double.isFinite(s.water())&&s.water()>s.height()?s.water():s.height())+32
                &&GlacialLakes.of(p).claimant(s,x*4,z*4)>=0) return glacialFlourLakes.get();
        // R212. A bioluminescent bay's water, before the wetland that fringes it: the bay is its water and the mangrove its shore,
        // so the mangrove keeps its ground and the water a block deep among its roots, and the bay takes the rest. Before the river
        // and the R227 shore as well, whose band under the waterline would otherwise name the bay's shallows a beach's; neither can
        // overlap it otherwise, since the bay's water is off every channel and every claim above sea level is dry ground. Bounded
        // by its own rule (BioBays), which answers nothing without a search anywhere but in a bay's clusters.
        if(bioluminescentBays.isPresent()&&bioluminescentBay(p,x,y,z)) return bioluminescentBays.get();
        // R395. An ice shelf, read at the quart's centre block as the blue hole is: the sea under the plain, the ice and the air
        // over it, the apron up the coast behind it and the bergs grounded off its front: over the sea the whole column, sky
        // included (IceShelves.claims says why -- the frozen ocean in the air over a shelf froze its lakes). HERE, before the
        // wetland and the river, because the apron is laid over a coastal
        // marsh, a lake and a river's last reach alike -- the ice sheet does not stop for them -- and what a player stands on
        // there is ice, not a marsh or a frozen river. After the soda lakes and the bioluminescent bays, which are warm and can
        // never share its ground. Before the kelp forest below as well, whose coldest edge (KelpForests.ICE_EDGE) reaches a
        // little way into the sea that freezes, where a forest under the ice would have no light to grow by; before the
        // blue holes, vents and brine pools, which are warm or forty metres down, never under a shelf's keel; before the
        // caves, the glaciers (whose calved rafts it has swallowed where it stands), the shore, the zoning and the climate
        // table, whose answer for it is the frozen ocean it floats on.
        if(iceShelves.isPresent()&&iceShelfClaim(p,x*4+2,y*4+2,z*4+2)) return iceShelves.get();
        // A wetland answers before the river does, and that order is the requirement rather than a detail:
        // the distributaries threading a delta plain and the channels through a marsh ARE the wetland, and
        // handing them to the river biome would leave a swamp that reads as dry ground with rivers in it,
        // which is exactly the failure R191 describes. It also has to come before the waterline test below,
        // because half of a wetland is under water.
        if(s.wetland()>=Wetlands.BIOME_BAR&&y*4>=s.height()-24) {
            Holder<Biome> marsh=zoned(p,x,z,s);
            if(marsh!=null) return marsh;
        }
        // Only near the surface: a river biome is a statement about the water a player sees, and a quart
        // metres under the bed is cave country whose biome the depth parameter already chooses.
        if(y*4>=s.height()-8&&y*4<=Math.max(s.height(),Double.isFinite(s.water())?s.water():s.height())+8) {
            boolean lake=lake(s,p.config.seaLevel());
            Holder<Biome> carved=carvedRiver(p,x,z,s,lake);
            // The generic lake fallback also catches elevated oasis ponds. Keep the pond's
            // own water color and fish list without taking a channel, frozen water or bank.
            if(lake&&carved!=null&&carved.is(Biomes.RIVER)&&oasis.isPresent()) {
                int cx=x*4+2,cz=z*4+2;
                var ponds=Oases.of(p);
                if(ponds.touches(cx,cz)&&ponds.pond(cx,cz)!=Integer.MIN_VALUE&&ponds.claims(cx,y*4+2,cz))
                    return oasis.get();
            }
            // Split only generic lake water, after the oasis and before returning the river fallback.
            if(lake&&bubbleLakeClaimsEnabled()&&carved!=null&&carved.is(Biomes.RIVER)
                    &&BubbleLakes.of(p).claims(p,s,x*4,z*4)) return bubbleLakes.get();
            // Only split ordinary channel water. Keep the main thread and the receiving lake.
            if(deltaShallows&&moorDeltaClaims&&inlandDelta.isPresent()&&!lake&&carved!=null&&carved.is(Biomes.RIVER)
                    &&MoorDeltaBiomes.shallows(p,x*4+2,y*4+2,z*4+2)) return inlandDelta.get();
            if(carved!=null) return carved;
        }
        double c=Noise.clamp((s.height()-p.config.seaLevel())/90-.15,-1,1);
        // R227. Open sea is ocean however shallow it is. Continentalness here is height over the sea, and the table's
        // coast slice starts 3.6 m under it, so the shallow water off a low coast read as COAST ground and came out as
        // whatever land biome that slice held: 40-46% of the sea surface less than three metres deep within 32 blocks
        // of the waterline was a tree-bearing biome on SMALL and LARGE, forest and jungle over open water, which the
        // biome zoom then leaned onto the beach. Read at the quart centre, as the shore claim is, and only in the band
        // zoning uses, so the cave biomes the depth parameter picks under the sea floor are untouched.
        int sea=p.config.seaLevel();
        boolean zoneBand=y*4>=s.height()-24;
        // A steep bank can put the north-west corner on land while the centre is
        // open water. Count only water that clears the actual rounded bed by a
        // block. Preserve the normal cave search below it and the wetland fringe.
        var middle=zoneBand||y*4>=sea-8?p.column(x*4+2,z*4+2):null;
        boolean flooded=middle!=null&&middle.wetland()<Wetlands.BIOME_BAR
                &&Double.isFinite(middle.water())&&middle.water()>=middle.top(sea)+1
                &&y*4+3>=middle.top(sea)&&y*4<=middle.water()+8;
        boolean marine=(zoneBand||flooded)&&Shores.sea(middle,sea);
        if(marine) c=Math.min(c,OPEN_SEA);
        float erosion=(float)Noise.clamp(.65-Math.abs(s.uplift())*.01,-1,1);
        float depth=marine&&flooded?0:(float)Noise.clamp((s.height()-y*4)/128,0,1.5);
        double rawWeirdness=Noise.value(p.seed+801,x*.001,0,z*.001);
        // Pushed just outside the valley band rather than rescaled, so the only quarts whose biome changes
        // are the ones that were landing in river biome; everywhere else keeps exactly the value it had.
        float weirdness=(float)(Math.abs(rawWeirdness)<VALLEY_BAND?Math.copySign(VALLEY_BAND,rawWeirdness>=0?1:-1):rawWeirdness);
        var target=Climate.target((float)s.temperature(),(float)(s.moisture()*2-1),(float)c,erosion,depth,weirdness);
        int priority=Integer.MIN_VALUE;double total=0;
        for(var rule:rules) if(rule.matches(target)) {
            if(priority==Integer.MIN_VALUE) priority=rule.priority();
            if(priority==rule.priority()) total+=rule.weight();
        }
        if(total>0) {
            double choice=(Noise.value(p.seed+911,x/48.0,0,z/48.0)*.5+.5)*total;
            for(var rule:rules) if(rule.priority()==priority&&rule.matches(target)) {
                choice-=rule.weight();if(choice<=0) return rule.biome();
            }
            throw new IllegalStateException("Climate rule weight selection lost precision");
        }
        // Below the datapack rules, which are an explicit instruction from whoever packaged the world and have to
        // keep winning, precedence runs from the specific to the general, and every claim is bounded by its own
        // rule so that none can reach into another's ground:
        //   1. soda lakes   - the arid closed basin where the lake model still stands water (R203), and the band of
        //                     dry ground around it the water has left, with its cone islands (R229)
        //      sulfur flats - R205: the part of an arid basin's dry floor where geothermal heat breaks out, a field sited per
        //                     basin (SulfurFlats). Salt flat ground, so it comes before the salt flat, which gives way to it
        //                     by rule, and after the soda lake, whose shore it gives way to
        //      salt flats   - a surface landform the model names outright: evaporite, unfrozen, dry and off-channel.
        //                     Where a soda lake's shore reaches onto one, the shore takes it: the flat gives way by
        //                     rule (SubBiomes.saltFlat with a position), so a column is one or the other or neither
        //      sabkha       - the salt flat's conditions moved to the sea's edge (R204): hot, arid, sheltered, gentle
        //                     ground within a few metres of sea level beside open sea, flooded only where that sea
        //                     reaches it. After the two basin biomes and bounded away from both by its own rule (no
        //                     salt flat column, no water above the sea), and away from wetlands, which answer first and
        //                     whose climate it excludes anyway. Before the shore: a sabkha IS its coast's shore, the
        //                     strip the sea works on a coast too sheltered to pile a beach, as a marsh takes its shore
        //      blue holes   - R207: the water of a collapse sinkhole in a shallow carbonate bank (BlueHoles), from just
        //                     under its floor to the air over the sea, and its water under a roof. Sea, so no claim above
        //                     can overlap it; before the caves, whose depth parameter would name its deep water a cave
        //      vent fields  - R216: the water over a hydrothermal vent field on a spreading ridge (HydrothermalVents), from
        //                     under its floor to over its tallest chimney, forty metres or more down; no claim above reaches it
        //      brine pools  - R217: the brine in a salt-bearing hollow of a deep continental margin (BrinePools), from just
        //                     under its floor to just over its surface, on a slope or rise deeper than any kelp forest, never
        //                     on a ridge, rift or divergent boundary, so disjoint from the vent fields; no claim above reaches it
        //   0. ice shelf    - R395: the plain the polar ice pushes out over a frozen, confined sea, its apron up the coast and the
        //                     bergs grounded off its front (IceShelves), the whole column over the sea; claimed with
        //                     the bays, before the wetland and the river, whose coastal ground its apron buries, and so before
        //                     the kelp forest too, whose coldest edge reaches into sea that freezes and which no shelf lets light into
        //      kelp forest  - R215: the water over a cold, rising, fertile, rocky shelf 3 to 32 m deep (KelpForests), from just
        //                     under its bed to the air over the sea. Open sea past the shore's surf, so nothing above can reach it
        //      travertine   - R206: a hot carbonate spring's terraced apron down a hillside (TravertineTerraces). Dry
        //                     sloping ground, so bounded away from the basins, the shore and the sea by its own rule
        //      geyser basin - R222: the sinter floor of a hot, wet, silicic district (GeyserBasins). Dry flat ground off
        //                     channels, so bounded away from the basins, the shore and the sea by its own rule as the
        //                     travertine is, and disjoint from the travertine by rock (silica against carbonate) and from
        //                     the sulfur flat by both rock and air (it refuses an evaporite cell and arid climate)
        //   0. bioluminescent bays - R212, before everything here and before the wetland and river claims above: the water of a
        //                     warm, shallow bay behind a narrow mouth (BioBays), a block deep among a mangrove's roots excepted, and
        //                     never a blue hole's shaft or a sabkha's flooded edge, which keep their own claims
        //   2. cave biomes - each bounded by its own rule, specific before general: the Subterranean River only on
        //                     a carved channel's water and banks, Luminescent Caves only in the carved passage above
        //                     that water, both only under a roof. Neither is a region, so neither can reach the
        //                     ground zoning claims except where a passage is actually cut into it. Crystal Caves (R209)
        //                     only inside a selenite chamber, its air, crystals and clusters, whose roof lies at least
        //                     CrystalCaves.ROOF_MIN under the ground and which is sited off every cave river. Lava Tubes
        //                     (R211) only in a tube's air over its rubble, LavaTubes.CLAIM_DEPTH under the column's own
        //                     ground, so the surface over a tube keeps its biome and a skylight's shaft stays the surface's. Salt
        //                     Caves (R213) only in a salt cave's air and brine under a salt flat or sabkha, SaltCaves.CLAIM_DEPTH
        //                     under the quart's ground and SaltCaves.ROOF_MIN under every column it opens, so never in the salt
        //                     flat's or sabkha's own band; sited clear of crystal chambers and off wetlands
        //      stone forest - R208: a pinnacle field on a wet, warm carbonate upland (StoneForests), from a little under its
        //                     ground to the air over its tallest pinnacles. After the caves, so a passage cut under a
        //                     field keeps its cave biome; before the shore and zoning, whose band it lies in. Dry land off
        //                     channels, lakes and wetlands, in a wet climate, so none of the claims above can reach it
        //      rainbow mountains - R218: the bare, banded hills of a folded red-bed province (RainbowMountains), from under the
        //                     ground to the air over it; beside the stone forest and for its reasons, dry, raised, off channels
        //      yardangs     - R271: the streamlined ridges and lag corridors a steady wind cuts into the soft beds of a dry
        //                     basin floor (Yardangs), after the rainbow mountains and disjoint from them by folding
        //      slot canyon  - R383: the flash-flood corridor cut into a dry, flat-lying sandstone bench (SlotCanyons),
        //                     straight after the yardangs and disjoint from them by the lake beds a yardang field needs
        //      salar        - R384: the levelled crust of a high arid basin whose lake evaporated (Salars), claimed with
        //                     the basin biomes and BEFORE the salt flat, whose floor it is the levelled part of
        //      gypsum dunes - R272: the white dune field a steady wind blows downwind off a dried evaporite pan
        //                     (GypsumDunes), claimed with the basin biomes above and BEFORE the salt flat, whose floor
        //                     its first dunes stand on
        //      mud volcanoes - R224: a field of mud cones, mounds and pools on the squeezed soft sediment of a compressional belt
        //      lomas        - R388: the green band on a hyperarid coast at the height the coastal fog reaches (Lomas),
        //                     after the páramo, because it is the second band on a hillside whose
        //                     edges are an atmospheric ceiling; before the shore, which would name its bare fringe a
        //                     stony shore, and clear of the beach by its own rule (nothing at or under Shores.BERM)
        //      oasis        - R386: the pond where the water table reaches a low point in a desert, its salt rim and its
        //                     green (Oases), with the dry-country landforms and before the dune fields and the hyperarid
        //                     desert it stands in
        //   3. shore       - the strip the waves work (R227): a beach or stony shore, both sides of the waterline
        //   3a. dunes      - vanilla's desert, wherever the wind has piled sand on a column (DesertDunes): after the shore
        //                     (R227) and every landform claim, before the hyperarid desert, because a moving dune is never
        //                     a pavement
        //   3b. hyperarid desert - R387: the dead ground of a cold upwelling coast in a rain shadow (Hyperarid). AFTER the
        //                     shore, so the bare face at the waterline stays the shore's, and after every landform claim
        //                     above, because it is the country BETWEEN them rather than one of them; before the zoning,
        //                     whose answer for it is a desert with soil and plants
        //   4. ecoregion    - the broad formation a player walks through near the surface
        //   5. the climate table's own answer
        // The order is not cosmetic, and both constraints were found when two branches met here. Salt flats must
        // come before zoning: SubBiomes.saltFlat requires ground above sea level, which is exactly the ground the
        // zoning band claims, so with zoning first a salt flat was never placed at all. A soda lake is held to the same
        // place for the same reason: its bed is above sea level and inside the zoning band. And the caves must come
        // before zoning too, more so now than when that was found: a cave river's passage runs under as little as
        // five blocks of roof near its mouth and its shaft, wholly inside the 24-block zoning band, and zoning first
        // would take every such stretch of passage for the forest or grassland over it.
        //
        // Zoning stays near the surface for its original reason: below that the depth parameter is choosing a
        // CAVE biome, and overriding it would paint lush caves and dripstone out of the world. Twenty-four blocks
        // is about where vanilla's own depth parameter starts handing out cave biomes on this climate table.
        // (Soda and natron lakes are claimed first of all, above; SodaLakes.hot splits the two, as R230's water effects read.)
        if(sulfurFlats.isPresent()&&sulfurSurface(p,s,x*4,y*4,z*4)) return sulfurFlats.get();
        // R272. A gypsum dune field's ground, read at the quart's centre block, and BEFORE the salt flat for the one
        // reason the order exists: a plume starts at its pan's downwind edge and its first dunes lie on the same
        // evaporite floor, so the salt flat would claim the ground the dunes are standing on. The dune field gives way
        // to the soda lake and the sulfur field above it, which are the pan's own water and its vent, and takes only
        // what it has actually buried in sand (GypsumDunes.CLAIM_SAND): a thin margin stays the salt flat or desert it
        // was, which is what puts an edge on the white where a player can find it.
        if(gypsumDunes.isPresent()&&GypsumDunes.of(p).claims(x*4+2,y*4+2,z*4+2)) return gypsumDunes.get();
        // R384. A salar's crust, BEFORE the salt flat and for the reason the order exists: both stand on the same dry
        // evaporite floor, and the salar is the one with something more to say about it -- the floor of a lake, drawn
        // to one datum, level to the block. The flat keeps every pan the salar does not take, and SubBiomes.saltFlat
        // asks this same rule so the two can never both claim a column.
        if(salar.isPresent()&&Salars.of(p).claims(x*4+2,y*4+2,z*4+2)) return salar.get();
        if(saltFlats.isPresent()&&saltSurface(p,s,x*4,y*4,z*4,sodaLakes.isPresent())&&(sulfurFlats.isEmpty()||!SulfurFlats.of(p).claims(s,x*4,z*4)))
            return saltFlats.get();
        // Held to the same place as the salt flat for the same reason, and one more: its flooded seaward edge is under the
        // sea, where the climate table would answer ocean and the shore claim a beach. Read at the quart's centre, the
        // column the shore claim reads, so where the two meet they judge the same column.
        if(sabkha.isPresent()&&y*4>=s.height()-8&&y*4<=Math.max(s.height(),p.config.seaLevel())+32&&sabkhaColumn(p,x,z))
            return sabkha.get();
        // R207. A blue hole's water, before the cave biomes and the shore, and at every depth of it: the climate table's
        // depth parameter reads the bank's surface, so a quart forty blocks down the shaft would otherwise be handed a cave
        // biome, dripstone caves or lush caves in open sea water. Read at the quart's centre block, as the cave river claim
        // is; bounded by its own rule to the carbonate bank's holes, which no other claim above can reach (every one is
        // land, or a wetland or river the siting keeps clear of).
        if(blueHoles.isPresent()&&BlueHoles.of(p).claims(x*4+2,y*4+2,z*4+2)) return blueHoles.get();
        // R216. A vent field's water, from a little under its floor to a little over its tallest crown, over the field's floor
        // outline and round its edifices (HydrothermalVents). Before the caves for the blue hole's reason, and at the quart's
        // centre block as the blue hole is read. Bounded by its own rule to deep water on a spreading ridge, forty metres or
        // more down, which no claim above reaches: every one is land, a wetland, a river, or a carbonate bank twenty metres
        // deep at most. The sea over the field keeps the ocean the climate table gives it.
        if(hydrothermalVents.isPresent()&&HydrothermalVents.of(p).claims(x*4+2,y*4+2,z*4+2)) return hydrothermalVents.get();
        // R217. A brine pool's brine, from just under its floor to just over its surface (BrinePools), at the quart's centre block
        // as the blue hole is read, and before the caves for its reason. The sea over the pool keeps the ocean the climate table
        // gives it. Bounded by its own rule to a salt-bearing slope or rise, every column of its window deeper than a kelp forest
        // grows (thirty-two metres), off every ridge, rift and divergent boundary cell, so no claim above reaches it, the vent
        // fields' never does, and the kelp forest's below never meets it.
        if(brinePools.isPresent()&&BrinePools.of(p).claims(x*4+2,y*4+2,z*4+2)) return brinePools.get();
        // R215. A kelp forest's water, from just under its bed to the air over the sea, read at the quart's centre column as the
        // shore claim reads. Before the shore, zoning and the climate table, which would name it ocean; after the blue holes,
        // whose warm banks it never reaches (its water is colder than any reef's), after the vent fields, forty metres or more
        // down where it is thirty-two at most, and after every claim above it, none of which can take open sea three metres deep
        // or more. Bounded under the sea floor, so the depth parameter's cave biomes under a
        // forest are untouched; never the shore's own three metres of surf (Shores.SHALLOW), which R255's rock pools share.
        if(kelpForests.isPresent()&&kelpForest(p,x,y,z)) return kelpForests.get();
        // R206. A hillside's ground, disjoint from everything above by its own rule (dry, off channel, clear of the shore
        // margin that holds the sabkha, never a salt flat, and on a slope where no basin floor or bank is), so its place
        // among them is only that it comes before the caves, shore and zoning for their reason: the apron is above sea
        // level in the zoning band. The band reaches from under the ground to over the tallest tread. At the quart's corner
        // column, as the sulfur flat is read, which the decoration reads too.
        if(travertineTerraces.isPresent()&&ventSurface(s,y*4,p.config.seaLevel())&&TravertineTerraces.of(p).claims(s,x*4,z*4))
            return travertineTerraces.get();
        // R231. A hot spring cluster's ground, in the travertine apron's own band and straight after it, because the two are the
        // same country read two ways and this is the one that gives: a spring is refused outright inside an apron's reach
        // (HotSprings), its rock is the carbonate the apron needs and the apron has not, and its ground is flatter than the
        // slope an apron is built on, so no column can satisfy both rules. Dry land off channels, wetlands, salt flats and the
        // shore margin, so nothing above reaches it either; before the caves, shore and zoning for the apron's reason. Read at
        // the quart's corner column, as the apron and the sulfur flat are, which the decoration reads too.
        // A diagonal rim can extend outside dry ground. Even that lip must reach a pool
        // above the four-block shore margin with at most two blocks of build.
        if(hotSprings.isPresent()&&s.height()>p.config.seaLevel()&&y*4>=s.height()-8&&y*4<=s.height()+24
                &&HotSprings.of(p).claims(x*4,z*4))
            return hotSprings.get();
        // R268. A tiankeng's inside, read at the quart's centre block as the stone forest and blue hole claims are: inside the
        // pit's own walls, from a little under its floor to a little over its rim, so the floor, the walls, the air between
        // them and the cave river crossing the floor are all one biome, and the plateau outside the outline is not. BEFORE
        // the cave biomes and the Subterranean River, which would otherwise take the stretch of passage the collapse has
        // opened to the sky (the river is still under a roof by its own rule, because the roof it lost is this pit); before
        // the shore, zoning and the climate table, whose answer for a hole in a karst plateau is whatever the plateau is.
        // Bounded by its own rule to a dry, level, carbonate plateau over a large cave passage, so no claim above reaches it.
        if(tiankeng.isPresent()&&Tiankengs.of(p).claims(x*4+2,y*4+2,z*4+2)) return tiankeng.get();
        // R222. A geyser basin's floor, in the travertine's own band and its own place among the claims, and for its reasons:
        // the sinter sheet stands above sea level inside the zoning band, so it must come before the caves, shore and zoning.
        // Read at the quart's corner column, as the sulfur flat and the travertine are, which the decoration reads too.
        if(geyserBasins.isPresent()&&ventSurface(s,y*4,p.config.seaLevel())&&GeyserBasins.of(p).claims(s,x*4,z*4))
            return geyserBasins.get();
        // R275. An anchialine cave's inside, read at the quart's centre block as the tiankeng and the blue hole claims are:
        // the cave's own void and the rock just round it, so the fresh lens, the halocline, the salt water under it, the
        // air in the domes over it, the walls and the floor are all one biome and the coast outside is not. BEFORE the cave
        // biomes and the Subterranean River, which would otherwise take the flooded storey the system has opened; before the
        // shore, the zoning and the climate table, whose answer for a flooded cave under a karst coast is whatever the coast
        // is. Bounded by its own rule to soluble rock near the sea, so no claim above reaches it.
        if(anchialineCaves.isPresent()&&AnchialineCaves.of(p).claims(x*4+2,y*4+2,z*4+2)) return anchialineCaves.get();
        var base=delegate.getNoiseBiome(target);
        var cave=selectCaveBiome(base,p,x*4,y*4,z*4,s);
        if(cave!=base) return cave;// selectCaveBiome hands back the same holder when no cave biome claims this quart
        // R382. A tower karst field, read at the quart's CENTRE column as the stone forest and the páramo are, and
        // remembered per quart for the páramo's reason. The PLAIN and the TOWERS standing on it are one biome,
        // because they are one landscape: a player walking off the paddy and onto the foot of a peak has not left the
        // place, and R382 names the plain as much as it names the towers. Where the plain is drowned they are the other
        // one, which is the single distinction the requirement draws -- a bay with islands in it is not a field with hills
        // in it, whatever the rock underneath says.
        //
        // AFTER the caves, so the foot caves and the phreatic storey this landform cuts for itself keep whatever cave
        // biome the depth parameter or a cave claim gives them: those passages are the planet's cave work meeting the
        // towers, which is what R382 asks for, and painting them tower karst would hide exactly the thing that is working.
        // BEFORE the stone forest, whose rule already refuses every column inside a field ({@link StoneForests#potential}
        // and its centre test), so the two agree whichever is asked; before the shore, the zoning and the climate table,
        // whose answer for a flat wet carbonate plain is a jungle or a swamp with nothing standing on it. The marine
        // claims further up -- the bio bays, the blue holes, the kelp forests, the vents and the brine pools -- keep their
        // ground where their own rules put them, which is right: each is bounded to something specific, and a drowned
        // karst bay that also satisfies one of them is that thing.
        if(hasTowerKarst()) {
            var field=towerKarstBiome(p,x,y,z);
            if(field!=null) return field;
        }
        // Stronghold searches ask at Y=0. These five claims use the quart centre and
        // require land above sea level. Allow a full 16 blocks below sea for their
        // lower bounds: up to seven blocks of thaw-basin relief plus eight for the
        // claim. Do not infer the centre's surface from the quart corner.
        boolean landBand=y*4+2>=p.config.seaLevel()-16;
        // R208. A stone forest's quart, read at its centre block as the blue hole and cave river claims are. The engine's zoom
        // then blends it with its neighbours; the build lays pinnacles by the rule, never by the zoomed biome.
        if(landBand&&stoneForests.isPresent()&&StoneForests.of(p).claims(x*4+2,y*4+2,z*4+2)) return stoneForests.get();
        // R218. A rainbow mountain province's surface, read at the quart's centre block as the stone forest is, for the same reasons
        // in the same place: after the caves, before the shore and zoning. Disjoint from the stone forest by rock (a clastic column
        // against a carbonate one), from the basins and the shore by its own rule (dry, off channels and wetlands, raised, never an
        // evaporite cell or a lake), and from badlands by stepped country, which a province excludes.
        if(rainbowMountains.isPresent()&&RainbowMountains.of(p).claims(x*4+2,y*4+2,z*4+2)) return rainbowMountains.get();
        // R271. A yardang field's ground, read at the quart's centre block as the rainbow mountains are and straight
        // after them, because the two are the same rock read two ways and this is the one that gives: a province needs
        // uplift past RainbowMountains.UPLIFT_LOW to fold its beds and a yardang field refuses any uplift at all past
        // that line, so no cell can satisfy both rules. Dry, flat, unfolded, arid basin floor off channels and
        // wetlands, never evaporite, so the basin claims above -- soda lake, sulfur field, salt flat, gypsum dunes --
        // can none of them reach it, the stone forests need wet carbonate.
        if(yardangs.isPresent()&&Yardangs.of(p).claims(x*4+2,y*4+2,z*4+2)) return yardangs.get();
        // R383. A slot canyon's corridor and the strip of bench either side of it, read at the quart's centre block and
        // after the yardangs, whose ground it can never share: a yardang field stands in the soft lake beds round a dry
        // pan and this rule refuses every cell one of those holds (SlotCanyons.potential). The canyon is cut into the
        // chunk rather than into the sampler's column, so the claim reads the cut's own geometry.
        if(slotCanyon.isPresent()&&SlotCanyons.of(p).claims(x*4+2,y*4+2,z*4+2)) return slotCanyon.get();
        // R386. An oasis's pond, its salt rim and its green, read at the quart's centre block as the slot canyon is, from eight
        // blocks under the ground to the tops of its palms. With the dry-country landforms and after the caves, so a cave
        // under a pond keeps its cave biome; BEFORE the dune claim and the hyperarid desert further down, because an oasis
        // stands IN one of those two -- a dune field or a stony desert -- and is the one place in it that is not that desert. Its own
        // rule keeps it off every channel, lake and evaporite pan (Oases), so no basin claim above can reach it.
        if(oasis.isPresent()&&Oases.of(p).claims(x*4+2,y*4+2,z*4+2)) return oasis.get();
        // R220. An obsidian flow's quart, read at its centre block as the stone forest is, from a little under the ground the lava
        // ran over to the air over its top. After the caves, so a passage under a flow keeps its cave biome; before the shore and
        // zoning, whose band it lies in. Dry volcanic upland off every channel, lake and shore, so no claim above can reach it.
        if(landBand&&obsidianFlows.isPresent()&&ObsidianFlows.of(p).claims(x*4+2,y*4+2,z*4+2)) return obsidianFlows.get();
        // R440. A volcano's bare edifice, a caldera's ring wall and floor, read at the quart's
        // CENTRE column as the tepui is and remembered per quart for its reason, from a little under that column's ground to
        // the air over a summit. STRAIGHT AFTER the obsidian flows, which are the volcano's sub-biome: a flow's tongue lies on
        // the flank of a silicic cone or the floor of a caldera and keeps its own biome there, and the edifice takes the rest
        // of the ground it has made. After the caves, so a passage or a lava tube under a cone keeps its cave biome; before
        // the paramo, the glaciers and the shore, which would name a volcano's flank by its climate or its
        // coast. Its own rule bounds it to the bare edifice.
        if(hasVolcanoes()) {
            var edifice=volcanoBiome(p,x,y,z);
            if(edifice!=null) return edifice;
        }
        // R381. A tepui's three bands, read at the quart's CENTRE column as the stone forest and the páramo are, from
        // a little under that column's own ground to the air over the cap -- so a cave under a tepui keeps the biome the
        // depth parameter or a cave claim gave it, and the air a player climbs into over the summit and the air a fall
        // blows out into down the wall both stay the tepui's. BEFORE the páramo, whose own rule refuses every tepui column
        // as well, so the two agree whichever is asked.
        // Bounded by its own rule to dry land well over the sea, off every channel and lake, so no claim above reaches it.
        if(hasTepui()) {
            var band=tepuiBand(p,x,y,z);
            if(band!=null) return band;
        }
        // R254. The páramo, over the forest's ceiling on a tropical cordillera (Paramos.head, the lower of the treeline and
        // the frost line). Read at the quart's CENTRE column, and remembered per quart, because the rule reads the
        // ecoregion (and so the treeline) and the engine asks every storey of a column the same horizontal question. The
        // claim reaches from eight blocks under that column's ground to the air over its tarn, so a cave beneath keeps the
        // biome the depth parameter gave it and the mist over the grass stays the páramo's.
        //
        // It comes BEFORE the peat bogs, and that order is deliberate: a páramo's cushion bog is part of the páramo and
        // is laid by the páramo's own stand, so the bog claim must not take it and name it something else. It comes
        // before the glaciers in the LIST and gives way to them in the RULE -- the one line below -- because the two
        // cannot be told apart by climate at all (a páramo stands in exactly the air a glacier accumulates in, over the
        // frost line; what makes a glacier is snow feed, a valley and flow), so the answer has to be stated rather than
        // left to whichever is asked first, and the answer is that the ice wins the ground it is lying on.
        if(paramo.isPresent()&&paramoQuart(p,x,y,z)
                &&(glaciers.isEmpty()||!glacierClaim(p,x*4+2,y*4+2,z*4+2))) return paramo.get();
        // R388. The lomas: the green band on a hyperarid coast at exactly the height the coastal fog reaches, read at the
        // quart's CENTRE block as the stone forest and the páramo are, from eight blocks under that column's own
        // ground up to the air over the fog's ceiling -- so a cave beneath keeps the biome the depth parameter gave it,
        // and the air a player stands in ON the band, which is the air the fog is in, stays the lomas's.
        //
        // Straight after the páramo, because it is the second of the same kind: a band on a
        // hillside whose edges are an atmospheric ceiling and not a contour, and the one that reads its ceiling from
        // the atmosphere lane's own coast fog (CoastalFog) rather than from a treeline or a frost line.
        //
        // BEFORE the shore, and that order is the requirement rather than a detail. A lomas stands on a coastal scarp
        // with no soil under most of it, which is exactly R227's stony shore, and a shore claim asked first would name
        // the one green band on the coast a bare rock face. What the shore KEEPS is the strip under the band: the rule
        // refuses every column at or below Shores.BERM, so the beach at the waterline is still a beach.
        //
        // Disjoint from everything above by its own rule: dry ground over the berm and under the fog's ceiling, off
        // channels, lakes and wetlands, never a salt flat's or a sabkha's column (the two evaporite claims whose own
        // band lies under this one), on a coast the model has made hyperarid.
        if(lomas.isPresent()&&Lomas.of(p).claims(x*4+2,y*4+2,z*4+2)) return lomas.get();
        // R223. Read the patterned ground at the quart centre after caves and before shore and zoning.
        // Core takes dry ground above sea + ABOVE_SEA, floors its height and extends six blocks down.
        // Use the centre Y only. The corner sample can be lower than the ground under the centre.
        if(patternedGround.isPresent()&&y*4+2>=p.config.seaLevel()+(int)PatternedGround.ABOVE_SEA-6
                &&PatternedReach.possible(p,x*4+2,z*4+2)&&PatternedGround.of(p).claims(x*4+2,y*4+2,z*4+2)) return patternedGround.get();
        // R394. The thermokarst's quart, read at its centre block as the patterned ground's is and IMMEDIATELY after
        // it, because the two are one country read at the two ends of one number and nothing may come between them.
        // R223 takes every column whose thermal coordinate is at or under PatternedGround.FROZEN_GONE and this takes
        // the ground warmer than that up to Thermokarst.THAW_GONE, so the line is shared, the two are adjacent, and no
        // column can satisfy both -- the order of these two lines is therefore documentation rather than arbitration.
        // Its own rule bounds it to dry, flat, ice-rich, wooded lowland off channels, lakes and wetlands, so no claim
        // above can reach it either.
        if(landBand&&thermokarst.isPresent()&&Thermokarst.of(p).claims(x*4+2,y*4+2,z*4+2)) return thermokarst.get();
        // R224. Mud volcanoes occupy mudstone basins in compressional belts.
        if(landBand&&mudVolcanoes.isPresent()&&MudVolcanoes.of(p).claims(x*4+2,y*4+2,z*4+2)) return mudVolcanoes.get();
        // R232. A peat bog's quart, read at its centre block as the stone forest is, from a little under the ground the
        // peat grew on to the air over its surface. After the caves, so a passage under a bog keeps its cave biome;
        // before the shore and the zoning, whose band it lies in. Its own rule puts it on dry land well clear of the
        // waterline, off every channel, and off every column the wetland field has already given to a swamp or a
        // mangrove (PeatBogs.ground), so no claim above can reach it and it can never take a marsh's ground: that
        // disjointness is the requirement and not a detail, because a bog and a swamp are opposite places -- one is fed
        // by rain and stands above the water table, the other sits in it.
        if(landBand&&peatBogs.isPresent()&&PeatBogs.of(p).claims(x*4+2,y*4+2,z*4+2)) return peatBogs.get();
        // R391. A pothole plain's quart, read at its centre block as the stone forest is, and straight AFTER the peat
        // bogs, because the bog is the one biome that could be confused with it and the answer is stated in both
        // rules rather than left to this order: a bog needs more regional rainfall than the ground can shed and a
        // prairie is capped under exactly that bar (PrairiePotholes.RAIN_CAP is PeatBogs.RAIN_BAR), so the two can
        // never claim one cell whichever is asked first. Disjoint from R223 and R394 by the thermal axis those three
        // rules cut into three consecutive stretches, and from every warm and arid claim above by needing ground the
        // ice sheet covered. Its own rule keeps it on dry land off channels, lakes and wetlands.
        if(prairiePotholes.isPresent()&&PrairiePotholes.of(p).claims(x*4+2,y*4+2,z*4+2)) return prairiePotholes.get();
        // R270. A glacier's quart, read at its centre block as the stone forest is, from a little under the ground the
        // ice lies on to the air over its surface: the ice, the moraines along and round it, the rock it has lately
        // bared and the meltwater off it. After the caves, so a passage under a tongue keeps its cave biome; before the
        // shore and the zoning, whose band a snout that reaches the sea lies in, and before the climate table, which
        // would name the ice whatever mountain formation is under it. Its own rule puts it on cold, snow-fed, steep
        // ground with a valley to flow down (Glaciers.potential), which no warm or arid claim above can reach, and
        // which the patterned ground's own FLAT LOWLAND clause keeps that biome out of. Where a tidewater front calves,
        // the claim reaches over the water in front of it, which is the one place it meets a sea claim: the kelp
        // forests are the only one that can be that cold, and a forest under a calving front loses its quart to the ice
        // -- which is the right way round, because the ice is what a player sees there.
        if(glaciers.isPresent()&&glacierClaim(p,x*4+2,y*4+2,z*4+2)) return glaciers.get();
        // R269. The gas ground of a limnic lake, read at the quart's centre block as the stone forest is: the hollow
        // floor the heavy carbon dioxide lies in, from a little under that ground to the top of the layer. After the
        // caves, so a passage under a gas pool keeps its cave biome; before the shore, the zoning and the climate
        // table, whose answer for a dead hollow is whatever the valley round it is -- and it is exactly that
        // difference a player is meant to see. Bounded by its own rule (LimnicLakes) to dry, nearly level ground
        // clear of every waterline, down the valley of a deep, enclosed, gas-charged crater lake, so no claim above
        // can reach it: the glaciers need cold steep snow-fed ground, the bogs wet undrained ground, the peat and
        // marsh claims standing water, and every basin claim an evaporite cell or a coast. The lake ITSELF is not
        // claimed -- R269 says the water looks well, and it does.
        // Read at the quart's BOTTOM, not its middle: a quart whose bottom lies under the gas surface is claimed, so
        // the biome covers the whole of the harmful air and up to three blocks of the clean air over it. The other
        // way round -- the quart's middle, which is how every other claim here is read -- the biome would stop up to
        // two blocks UNDER the surface, and R376's haze, which reads this biome, would leave the top of the layer
        // undrawn. The warning must always be the larger of the two.
        // Deep ring queries can otherwise start the whole lake layout. The band only selects
        // when to preflight: dry valleys below sea level still qualify. Use the exact centre
        // from LimnicLakes.look, also needed for fynbos below, never the corner sample s.
        var gasColumn=limnicGas.isPresent()&&!landBand?p.column(x*4+2,z*4+2):null;
        if(limnicGas.isPresent()&&(gasColumn==null||possibleLimnicGas(y*4,gasColumn.height(),gasColumn.water()))
                &&LimnicLakes.of(p).claims(x*4+2,y*4,z*4+2)) return limnicGas.get();
        // SURFACE-1. A block field's quart, read at its centre block as the stone forest is, from a little under the ground to a little
        // over the tallest boulder, and STRAIGHT AFTER the glaciers and the limnic gas: the bare plateau a block field covers lies
        // beside a glacier's ground and under its nival belt, and where the ice is lying the ice wins (the rule fades out over the
        // nival belt and the glacier claim is asked first, so a column is one or the other). Its own rule bounds it to dry land
        // off channels and lakes, high over the treeline, on hard shattering rock, plateau and snow-poor ground, which no
        // claim above can reach except the paramo (tropical, wet, and under the snow line, which this fades out under) and the
        // tepui (a quartzite cap, which asks first and refuses nothing here).
        if(blockField.isPresent()&&BlockFields.of(p).claims(x*4+2,y*4+2,z*4+2)) return blockField.get();
        // R392. A fynbos, read at the quart's CENTRE column and remembered per quart, from eight blocks under that
        // column's ground upward. Placed after every landform claim above -- each is something lying ON the ground, or a
        // place with its own rock -- and before the shore, the zoning and the climate table: it is what grows on a
        // particular ROCK (leached quartz sandstone) in a particular climate, and the zoning under it would name the
        // same ground scrub or savanna. Disjoint from the páramo
        // by climate (a semi-arid maritime band against a wet windward mountain) and by the treeline (it stops under
        // it), and from the wetlands, channels and water by its own dry-ground gate.
        if(fynbos.isPresent()) {
            var centre=gasColumn!=null?gasColumn:p.column(x*4+2,z*4+2);
            if(y*4>=centre.height()-8&&fynbosQuart(p,x,z)) return fynbos.get();
        }
        // R227. The shore before the zoning, and on BOTH sides of the waterline, which is why it also comes before
        // zoning's above-sea gate. Zoning had no shore to give, so it named the band the surface builder covers in
        // sand for the forest behind it, and that forest could root nowhere. And a shore claimed only on the land
        // side left the quarts just under the water to the climate table, whose answer there is as often a forest
        // as a beach — which the biome zoom then smeared back over the sand.
        if(zoneBand||marine) {
            Holder<Biome> shore=shore(p,x,z);
            if(shore!=null) return shore;
        }
        // Specific water, cave and shore claims have already had priority. Do
        // not let the dry corner's forest or desert overwrite the wet centre.
        if(flooded) {
            if(marine) return base;
            if(lake(middle,sea)) {
                var open=carvedRiver(p,x,z,middle,true);
                if(open!=null&&open.is(Biomes.RIVER)&&bubbleLakeClaimsEnabled()
                        &&BubbleLakes.of(p).claims(p,middle,x*4+2,z*4+2)) return bubbleLakes.get();
                if(open!=null) return open;
            }
            // The NW bank can put the entire early river vote out of vertical range.
            // Only restore the centre's vote in a quart intersecting actual channel water.
            if(steepBankRivers&&steepBankWater(y*4,s.height(),middle,sea)
                    &&wet(p,x*4+2,z*4+2,middle)&&!RiverTypes.standingWater(p,x*4+2,z*4+2,middle)) {
                var open=riverBiome(p,x,z,middle,false,0);
                if(open!=null) return open;
            }
        }

        if(DesertDunes.of(p).claims(x*4+2,y*4+2,z*4+2)) {
            Holder<Biome> desert=resolve(net.minecraft.world.level.biome.Biomes.DESERT);
            if(desert!=null) return desert;
        }
        if(hyperaridDesert.isPresent()&&Hyperarid.of(p).claims(x*4+2,y*4+2,z*4+2)) return hyperaridDesert.get();
        // SURFACE-1. The stony desert, read at the quart's centre block, straight after the dune claim and the hyperarid desert and for
        // the reason it comes there: it is the bare floor of the SAME desert country, whose sand is the dune claim's (a column carrying
        // any wind-blown sand is refused by the rule, so the two cannot meet however they are ordered) and whose dead coast is the
        // hyperarid desert's (refused by the rule wherever the hyperarid strength is above nothing). After every landform claim above,
        // each of which is a thing lying on the ground and several of which (the oasis, the salt and gypsum pans, the yardangs, the slot
        // canyons) the rule refuses outright by rock, by evaporite cell or by claim; before the zoning, whose answer for the same ground is
        // the plain desert with sand and soil on it, which is exactly what a hamada is not.
        if(stonyDesert.isPresent()&&StonyDesert.of(p).claims(x*4+2,y*4+2,z*4+2)) return stonyDesert.get();
        // SB-GS2. The gale steppe, read at the quart's centre block, before the moor and delta banks: it is the
        // cool grass plain the wind combs, which only the plain zoning would otherwise have claimed. After every landform claim above (a
        // thing lying on the ground is what it is wherever it stands), after the shore (R227), the wetland and river claims, and after the
        // dune sand, the hyperarid desert and the stony desert, which its own rule also refuses outright (the weight is 0 on blown sand, on
        // a hyperarid column, on a hamada, on a channel, on a wetland, on water and within 14 blocks of the sea), so a steppe quart cannot
        // be any of them however the order shifts. Before the zoning, whose answer here is the plain or forest it would be without the wind.
        if(galeSteppe.isPresent()&&GaleSteppe.of(p).claims(x*4+2,y*4+2,z*4+2)) return galeSteppe.get();
        // Preserve all named claims, water, shore, overrides and cave selections above.
        var habitat=moorOrDelta(p,x,y,z);
        if(habitat!=null) return habitat;
        if(s.height()>sea&&zoneBand) {
            Holder<Biome> zoned=zoned(p,x,z,s);
            if(zoned!=null) return zoned;
        }
        return base;
    }
    private record HabitatHit(long key,Holder<Biome> biome) {}
    private final HabitatHit[] habitatCache;

    Holder<Biome> moorOrDelta(PlanetModel p,int x,int y,int z) {
        if(!moorDeltaClaims||(heatherMoor.isEmpty()&&inlandDelta.isEmpty())) return null;
        int bx=x*4+2,bz=z*4+2;
        var s=p.column(bx,bz);
        int ground=s.top(p.config.seaLevel());
        if(y*4+2<ground-8||y*4+2>ground+12) return null;
        long key=(long)x<<32^(z&0xFFFFFFFFL);
        int slot=(int)(Noise.mix(key)&4095);
        var held=habitatCache[slot];
        if(held!=null&&held.key()==key) return held.biome();
        Holder<Biome> biome=null;
        if(inlandDelta.isPresent()&&MoorDeltaBiomes.delta(p,bx,bz,s)) biome=inlandDelta.get();
        else if(heatherMoor.isPresent()&&MoorDeltaBiomes.moor(p,bx,bz,s)) biome=heatherMoor.get();
        habitatCache[slot]=new HabitatHit(key,biome);
        return biome;
    }

    /** R215. Whether a quart is a kelp forest's water: its centre column is in a forest ({@link KelpForests#forest}), and the
     *  quart lies from eight blocks under that column's bed to 24 over the sea. */
    static boolean kelpForest(PlanetModel p,int x,int y,int z) {
        var c=p.column(x*4+2,z*4+2);
        return y*4>=c.height()-8&&y*4<=p.config.seaLevel()+24&&KelpForests.of(p).forest(c,x*4+2,z*4+2);
    }
    /** R392. Whether a quart's centre column is fynbos, remembered per quart the way the páramo is: the rule reads the
     *  lithology profile and the ecoregion at the column, and the engine asks every vertical quart of a column the same
     *  horizontal question. Same racy direct-mapped scheme. */
    private record PoorSoilHit(long key,boolean hit) {}
    private final PoorSoilHit[] fynbosCache=new PoorSoilHit[4096];
    boolean fynbosQuart(PlanetModel p,int x,int z) {
        long key=(long)x<<32^(z&0xFFFFFFFFL);
        int slot=(int)(Noise.mix(key^0xF17B0L)&4095);
        var held=fynbosCache[slot];
        if(held!=null&&held.key()==key) return held.hit();
        boolean hit=Fynbos.of(p).fynbos(x*4+2,z*4+2);
        fynbosCache[slot]=new PoorSoilHit(key,hit);
        return hit;
    }
    /** R254. Whether a quart is a páramo's, read at its centre column and remembered per quart: the rule reads the
     *  ecoregion (and so the treeline the forest's ceiling is built from)
     *  and four neighbouring columns for the hollow the late snow lies in, and the engine asks every vertical quart of a
     *  column the same horizontal question. Same racy direct-mapped scheme, where an entry whose key matches IS the
     *  answer; the vertical band is asked outside the cache, since only the horizontal part is expensive. */
    private record ParamoHit(long key,boolean hit) {}
    private final ParamoHit[] paramoCache=new ParamoHit[4096];
    boolean paramoQuart(PlanetModel p,int x,int y,int z) {
        var s=p.column(x*4+2,z*4+2);
        if(y*4<s.height()-8) return false;
        double water=s.water();
        if(y*4>(Double.isFinite(water)?Math.max(s.height(),water):s.height())+24) return false;
        long key=(long)x<<32^(z&0xFFFFFFFFL);
        int slot=(int)(Noise.mix(key^0x9A120L)&4095);
        ParamoHit held=paramoCache[slot];
        if(held!=null&&held.key()==key) return held.hit();
        boolean hit=Paramos.of(p).paramo(s,x*4+2,z*4+2);
        paramoCache[slot]=new ParamoHit(key,hit);
        return hit;
    }
    /** R381. Which of a tepui's three bands a quart stands in, or null. Remembered per quart the way the páramo is,
     *  because the rule reads the tepui's form at the column and the engine asks every vertical quart of a column the same
     *  horizontal question; same racy direct-mapped scheme, where an entry whose key matches IS the answer. */
    private record TepuiHit(long key,int band,int ground) {}
    private final TepuiHit[] tepuiCache=new TepuiHit[4096];
    Holder<Biome> tepuiBand(PlanetModel p,int x,int y,int z) {
        if(p.tepuis.tepuis().isEmpty()) return null;
        long key=(long)x<<32^(z&0xFFFFFFFFL);
        int slot=(int)(Noise.mix(key^0x7E70_1D00L)&4095);
        var held=tepuiCache[slot];
        if(held==null||held.key()!=key) {
            var place=p.tepuis.place(x*4+2,z*4+2);
            int ground=place.tepui()==null?0:(int)Math.floor(place.tepui().base()+place.above());
            held=new TepuiHit(key,place.band().ordinal(),ground);
            tepuiCache[slot]=held;
        }
        if(held.band()==Tepuis.Band.NONE.ordinal()) return null;
        // The air over the cap is the summit's and the air a fall falls through is the wall's, so the claim reaches to the
        // top of the tallest thing the tepui can put here plus the headroom a player climbs into.
        if(y*4<held.ground()-8||y*4>held.ground()+Tepuis.RISE_MAX+40) return null;
        var band=Tepuis.Band.values()[held.band()];
        var chosen=switch(band) {
            case SUMMIT->tepuiSummit;
            case WALL->tepuiWall;
            case TALUS->tepuiTalus;
            case NONE->Optional.<Holder<Biome>>empty();
        };
        // A source that names only some of the three leaves the rest as they were rather than borrowing a neighbour's.
        return chosen.orElse(null);
    }
    /** R382. Which tower karst biome a quart stands in, or null. Remembered per quart the way the tepui's bands are, and
     *  for the same reason: the rule reads the field's form at the column and the engine asks every vertical quart of a
     *  column the same horizontal question. Same racy direct-mapped scheme, where an entry whose key matches IS the answer.
     *
     *  The band reaches from a little under the column's OWN ground -- the plain's, or a tower's summit -- to the air a
     *  player climbs into over the tallest tower the field can hold, and, on a drowned field, up over the sea as well, so
     *  the water between the islands is the bay's and not the ocean's. */
    private record KarstHit(long key,int kind,int ground) {}
    private final KarstHit[] karstCache=new KarstHit[4096];
    Holder<Biome> towerKarstBiome(PlanetModel p,int x,int y,int z) {
        if(p.towerKarst.fields().isEmpty()) return null;
        long key=(long)x<<32^(z&0xFFFFFFFFL);
        int slot=(int)(Noise.mix(key^0x70_4E_4B_57L)&4095);
        var held=karstCache[slot];
        if(held==null||held.key()!=key) {
            var place=p.towerKarst.place(x*4+2,z*4+2);
            int kind=place.band()==TowerKarst.Band.NONE?0:place.field().drowned()?2:1;
            int ground=kind==0?0:(int)Math.floor(place.plain()+place.above());
            held=new KarstHit(key,kind,ground);
            karstCache[slot]=held;
        }
        if(held.kind()==0) return null;
        int floor=held.ground(),ceiling=Math.max(held.ground(),p.config.seaLevel());
        if(y*4<floor-8||y*4>ceiling+(int)TowerKarst.TOWER_MAX+40) return null;
        // A source that names only one of the two leaves the other as it was rather than borrowing its neighbour.
        return (held.kind()==2?drownedTowerKarst:towerKarst).orElse(null);
    }
    /** R440. Which volcano biome a quart stands in, or null. Remembered per quart like the tepui's band: the rule reads the
     *  edifice at the column and the engine asks every vertical quart of a column the same horizontal question. */
    /** VO-18. How far over its floor an acid crater's biome reaches, in blocks (the water of its lake and the haze over it). */
    private static final int ACID_AIR=110;
    private record VolcanoHit(long key,int claim,int ground,boolean acid,boolean plain) {}
    private final VolcanoHit[] volcanoCache=new VolcanoHit[4096];
    Holder<Biome> volcanoBiome(PlanetModel p,int x,int y,int z) {
        var volcanoes=p.volcanoes;
        if(volcanoes.edifices().isEmpty()) return null;
        int bx=x*4+2,bz=z*4+2;
        if(!volcanoes.reaches(p.grid.cellAt(bx,bz))) return null;
        long key=(long)x<<32^(z&0xFFFFFFFFL);
        int slot=(int)(Noise.mix(key^0x5EA7_7011L)&4095);
        var held=volcanoCache[slot];
        if(held==null||held.key()!=key) {
            var claim=volcanoes.claim(bx,bz);
            var sample=claim==Volcanoes.Claim.NONE?null:p.column(bx,bz);
            boolean acid=claim==Volcanoes.Claim.VOLCANO&&volcanoes.acidCrater(bx,bz);
            // Cache the horizontal split once for the whole column. Older sources never run the flow checks.
            boolean plain=claim==Volcanoes.Claim.VOLCANO&&!acid&&malpaisClaimsEnabled()
                    &&Malpais.claims(p,bx,bz,sample);
            held=new VolcanoHit(key,claim.ordinal(),sample==null?0:sample.top(p.config.seaLevel()),acid,plain);
            volcanoCache[slot]=held;
        }
        if(held.claim()==Volcanoes.Claim.NONE.ordinal()) return null;
        // From a little under the ground to the air over a crater and its lake.
        // An acid crater's water stands up to a rim's depth over its floor.
        if(y*4<held.ground()-8||y*4>held.ground()+(held.acid()?ACID_AIR:48)) return null;
        var chosen=switch(Volcanoes.Claim.values()[held.claim()]) {
            case VOLCANO->held.acid()&&craterLake.isPresent()?craterLake:held.plain()?malpais:volcano;
            case CALDERA->caldera;
            case NONE->Optional.<Holder<Biome>>empty();
        };
        return chosen.orElse(null);
    }
    /** R212. Whether a quart is a bioluminescent bay's water, read at its centre column as the blue hole claim is: the bay's own
     *  rule, less the one block of water among a mangrove's roots the wetland keeps as its fringe, and less anything a blue hole
     *  or a sabkha claims ({@link BioBays#claimsQuart}, which the census reads too). */
    boolean bioluminescentBay(PlanetModel p,int x,int y,int z) {
        return BioBays.of(p).claimsQuart(x,y,z,blueHoles.isPresent(),sabkha.isPresent());
    }

    // Necessary conditions only. LimnicLakes.claims still decides coverage and gas top.
    static boolean possibleLimnicGas(int bottom,double ground,double water) {
        return bottom>=(int)Math.floor(ground)-4&&!(Double.isFinite(water)&&water>ground);
    }

    static boolean saltSurface(PlanetModel.Sample sample,int y,int sea) {
        return y>=sample.height()-8&&y<=sample.height()+32&&SubBiomes.saltFlat(sample,sea);
    }
    /** R229. The salt flat, where a soda lake's shore does not take the ground first. A source without soda lakes has
     *  no shore to give way to, and keeps its salt flats as they were. */
    static boolean saltSurface(PlanetModel p,PlanetModel.Sample sample,int x,int y,int z,boolean soda) {
        return saltSurface(sample,y,p.config.seaLevel())&&(!soda||!SodaLakes.of(p).claims(sample,x,z));
    }
    /** R205. A sulfur flat's surface, in the salt flat's own band: from just under the ground to the air over its terraces
     *  and chimneys. */
    static boolean sulfurSurface(PlanetModel p,PlanetModel.Sample sample,int x,int y,int z) {
        return saltSurface(sample,y,p.config.seaLevel())&&SulfurFlats.of(p).claims(sample,x,z);
    }
    /** Both terraces and geyser basins require this same dry corner. Check before asking
     *  for either global inventory, especially during vanilla's Y=0 stronghold searches. */
    static boolean ventSurface(PlanetModel.Sample s,int y,int sea) {
        return y>=s.height()-8&&y<=s.height()+32&&Fumaroles.dryGround(sea,s.height(),s.water());
    }
    /** From just under the lake bed to the air over the water, measured up from the SURFACE rather than the bed: the
     *  water in arid basins is mostly deep (60 of 86 such SMALL samples lie under 13 m or more), and a band off the bed
     *  would hand the top of the water and the sky over it to whatever the climate table chose. And R229: the lake's
     *  dry ground, its shore band and cone islands, from just under the ground to the air over it, so the lake has a
     *  coast in its own biome rather than a grassland running to the waterline. Before the salt flat, which gives way
     *  to the shore by the same rule the decoration reads. */
    static boolean sodaSurface(PlanetModel p,PlanetModel.Sample sample,int x,int y,int z) {return sodaLake(p,sample,x,y,z)>=0;}
    /** The soda lake whose surface this is, by {@link #sodaSurface}'s bounds, or -1. */
    static int sodaLake(PlanetModel p,PlanetModel.Sample sample,int x,int y,int z) {
        if(y<sample.height()-8) return -1;
        if(y>(Double.isFinite(sample.water())&&sample.water()>sample.height()?sample.water():sample.height())+32) return -1;
        return SodaLakes.of(p).claimant(sample,x,z);
    }
    /** Whether the quart's centre column is sabkha, remembered per quart the way the ecoregion is: the engine asks every
     *  vertical quart of the surface band the same horizontal question, and a column that passes the cheap climate
     *  gates reads a ring of neighbouring columns to judge its slope. Same racy direct-mapped scheme as zoneCache. */
    private record SabkhaHit(long key,boolean hit) {}
    private final SabkhaHit[] sabkhaCache=new SabkhaHit[4096];
    private boolean sabkhaColumn(PlanetModel p,int x,int z) {
        long key=(long)x<<32^(z&0xFFFFFFFFL);
        int slot=(int)(Noise.mix(key^0x5AB6L)&4095);
        SabkhaHit held=sabkhaCache[slot];
        if(held!=null&&held.key()==key) return held.hit();
        boolean hit=SubBiomes.sabkha(p,p.column(x*4+2,z*4+2),x*4+2,z*4+2);
        sabkhaCache[slot]=new SabkhaHit(key,hit);
        return hit;
    }
    /** The biome of a carved cave river at a quart whose north-west-bottom block is (x, y, z), or null.
     *
     *  R201. Both claims are read off the carved geometry at the quart's CENTRE block, which is the block the engine's
     *  own biome zoom treats as the quart, and neither is a region: the Subterranean River covers a quart only where
     *  its centre is in the channel's water, just under it, or on the bank beside it, and Luminescent Caves only
     *  where the centre is in the passage above that water. Quarts tile the column four blocks at a time, so the
     *  quart holding the water surface always has its centre within two blocks of it and is the river's, and the
     *  one above it is the passage's. A quart of dry rock beside a passage has its centre outside both and is left
     *  to whatever the depth parameter chose. Open cuts and shafts are daylight, and are left to the surface. */
    Holder<Biome> caveRiverBiome(PlanetModel p,int x,int y,int z,PlanetModel.Sample s) {
        // Standalone and partial presets can lack every result below. Avoid indexing
        // river geometry during biome searches, including distant stronghold rings.
        if(!caveRiverClaims) return null;
        // A sub-biome names an authored water/air/one-block bank volume. No noise region invents its geometry.
        var habitat=RiverCaveHabitats.of(p).at(x+2,y+2,z+2);
        Named featureName=switch(habitat.type()) {
            case DEEP_LAKE->Named.DEEP_CAVE_LAKE;
            case GLOWWORM_LAKE->Named.GLOWWORM_LAKE;
            case CASCADE_GORGE->Named.CASCADE_GORGE;
            case SEDIMENT_DELTA->Named.SUBTERRANEAN_DELTA;
            default->null;
        };
        if(featureName!=null) {
            var feature=named(featureName);
            if(feature.isPresent()) return feature.get();
            if(habitat.type()==RiverCaveHabitats.Type.GLOWWORM_LAKE&&glowCaves.isPresent()) return glowCaves.get();
            if(subterraneanRiver.isPresent()) return subterraneanRiver.get();
        }
        if(subterraneanRiver.isEmpty()&&glowCaves.isEmpty()) return null;
        // A sealed flooded sump remains part of the river biome; its air pocket is not a glowworm habitat.
        if(habitat.type()==RiverCaveHabitats.Type.FLOODED_SUMP
                ||habitat.type()==RiverCaveHabitats.Type.ENTRENCHED_MEANDER) return subterraneanRiver.orElse(null);
        // The open pit mouth belongs to the surface; its sheltered lower pool remains a river environment.
        if(habitat.type()==RiverCaveHabitats.Type.ENTRANCE_PIT&&subterraneanRiver.isPresent()
                &&y+2<s.top(p.config.seaLevel())-4) return subterraneanRiver.get();
        var column=p.caveRivers().column(x+2,z+2);
        if(column==null) return null;
        if(subterraneanRiver.isPresent()&&column.river(y+2,y+2)) return subterraneanRiver.get();
        if(glowCaves.isPresent()&&column.passage(y+2,y+2)&&GlowCaves.climate(s.height(),s.temperature(),s.moisture(),p.config.seaLevel()))
            return glowCaves.get();
        return null;
    }

    /** A stronghold search (Y=0) need not build all crystal chambers in a district with
     *  no possible centre nearby. Leave other depths and uncommon layouts unchanged. */
    static final class CrystalSearch {
        // Per planet. A signed cell+1 stores key and answer in one atomic read. Races only evict.
        private final int[] recent=new int[512];
        private static final double[] WEIGHT=new double[19];
        static {
            for(int i=0;i<WEIGHT.length;i++)WEIGHT[i]=Math.exp(-i/4.5);
        }

        static boolean possible(PlanetModel p,int x,int z) {
            double width=p.config.cellWidth();
            if(width<64||p.config.topology()==PlanetConfig.Topology.CUBE)return true;
            var memo=p.derived(CrystalSearch.class);
            if(memo==null)memo=p.derive(CrystalSearch.class,new CrystalSearch());
            int cell=p.grid.cellAt(x,z),key=cell+1,slot=(int)Noise.mix(cell)&(memo.recent.length-1);
            int held=memo.recent[slot];
            if(Math.abs(held)==key)return held>0;
            // CrystalCaves.Chamber: at most 42 along the spine, 24 for the lobed width,
            // 13 for an alcove, 12 lean, 16 end shift and 8 padding. Including rounding,
            // the box stays within 120 blocks of its jittered source cell.
            boolean hit=nearby(p,cell,width>=128?1:2);
            memo.recent[slot]=hit?key:-key;
            return hit;
        }

        private static boolean nearby(PlanetModel p,int cell,int reach) {
            var grid=p.grid;
            for(int dz=-reach;dz<=reach;dz++)for(int dx=-reach;dx<=reach;dx++) {
                int at=grid.neighbor(cell,dx,dz);
                if(p.height(at)<=p.config.seaLevel()+1)continue;
                // CrystalCaves needs 25% of its 7x7 kernel (13.648... total).
                // Round down to allow borderline sites. Keep repeated edge offsets.
                double mass=0;
                for(int j=-3;j<=3;j++)for(int i=-3;i<=3;i++)
                    if(p.sediment(grid.neighbor(at,i,j))==Sediment.EVAPORITE.ordinal())mass+=WEIGHT[i*i+j*j];
                if(mass>=3.4&&p.fumaroles.district(grid.face(at),grid.u(at),grid.v(at))>=0)return true;
            }
            return false;
        }
    }

    Holder<Biome> selectCaveBiome(Holder<Biome> base,PlanetModel p,int x,int y,int z,PlanetModel.Sample s) {
        // The cave tier. Only the carved cave rivers claim here now; a quart they do not claim keeps the biome the
        // climate table chose for it.
        var river=caveRiverBiome(p,x,y,z,s);
        if(river!=null) return river;
        // R209. Inside a crystal chamber, read at the quart's centre block as the cave river claim is. Bounded twice under the
        // surface: the claim holds only ROOF_MIN under the lowest ground over the chamber, and here only as far under this
        // column's own ground, so it can never name a quart the surface bands above could.
        if(crystalCaves.isPresent()&&y+2<=s.height()-CrystalCaves.ROOF_MIN
                &&(y!=0||CrystalSearch.possible(p,x+2,z+2))&&CrystalCaves.of(p).claims(x+2,y+2,z+2)) return crystalCaves.get();
        // R211. In a lava tube, read at the quart's centre block. Bounded under the surface twice, as the crystal chamber is: here
        // against this quart's corner column, and in the claim against the centre column's own ground, both CLAIM_DEPTH down,
        // so the quart holding the ground over a tube, or the open shaft of a skylight, is never named a cave. Sited off every
        // cave river's course and every water the generator fills, so the river claim above never meets it.
        if(lavaTubes.isPresent()&&y+2<=s.height()-LavaTubes.CLAIM_DEPTH
                &&(y!=0||TubeSearch.possible(p,x+2,z+2))&&LavaTubes.of(p).claims(x+2,y+2,z+2)) return lavaTubes.get();
        // VU-B2 (VOLCANIC-UNDERWORLD D1.2). Inside a Volcanic Depths hall, fissure, chimney or gallery (and its 3-block shell), read at the quart's centre
        // block. Behind two cheap gates, in this order: the quart must lie VolcanicDepths.CLAIM_DEPTH under its corner column's own ground, and an edifice
        // that can hold a hall must lie within reach, so a surface query (the spawn search, /locate biome) never plans a body. Directly after the lava
        // tubes: the earlier systems own their own cells, and the hall's roof stands ROOF_MIN under the lowest ground, so the two never meet.
        if(volcanicDepths.isPresent()&&volcanicDepthsClaim(y,s.height(),()->VolcanicDepths.mayTouch(p,x+2,z+2),()->VolcanicDepths.of(p).claims(x+2,y+2,z+2))) return volcanicDepths.get();
        // R213. In a salt cave's air and brine, read at the quart's centre block. Bounded under the surface twice: the siting holds
        // every roof SaltCaves.ROOF_MIN under the ground over it, and here the quart must lie CLAIM_DEPTH under its corner column's
        // own ground, so its top block is ten under the ground and the salt flat and sabkha bands above (eight down) never meet it.
        // Sited off wetlands, whose band reaches deeper, and clear of every crystal chamber; never over the selenite heat.
        // SaltCaves.grow requires ground >= sea-1 and base+bottom >= ground-DEPTH_MAX+5
        // at every sampled point. Its lowest bottom gets two 4-block margins and SHELL
        // in Cave.minY. Allow another block for rounding. Deeper ring searches need not
        // wait for the global salt layout, but low sea levels can still reach Y=2.
        if(saltCaves.isPresent()&&y+2<=s.height()-SaltCaves.CLAIM_DEPTH
                &&y+2>=p.config.seaLevel()-SaltCaves.DEPTH_MAX-SaltCaves.SHELL-5
                &&SaltCaves.of(p).claims(x+2,y+2,z+2)) return saltCaves.get();
        // Built after every other authored cave and selected after their named biomes for the same reason: an overlap keeps
        // the established cave's identity, while the final block preflight preserves its cells.
        if(mercuryCaves.isPresent()&&y+2<=s.height()-MercuryCaves.ROOF_MIN&&MercuryCaves.of(p).claims(x+2,y+2,z+2)) return mercuryCaves.get();
        return base;
    }
    /** A stronghold ring can be thousands of blocks from the nearest possible vent.
     *  Index the coarse boxes once per planet without tracing a flow or sampling terrain. */
    static final class TubeSearch {
        private static final int BIN=512;
        private final long[] bins;

        TubeSearch(List<Volcanoes.Edifice> edifices) {
            var keys=java.util.stream.LongStream.builder();
            for(var e:edifices) {
                if(e.kind()==Volcanoes.Kind.SHIELD) {
                    if(e.youth()<LavaTubes.SHIELD_YOUTH) continue;
                } else if(e.kind()!=Volcanoes.Kind.FIELD||e.youth()<LavaTubes.FIELD_YOUTH) continue;
                // LavaTubes picks within half the radius and probes +/-18 per axis.
                // LavaTubes.near rejects outside 1800+8+7*4+SHELL+16 from the vent.
                // Include rounding at both the vent and the network bounds, then pad.
                double reach=e.radius()*.5+1900;
                int x0=(int)Math.floor((e.x()-reach)/BIN),x1=(int)Math.floor((e.x()+reach)/BIN);
                int z0=(int)Math.floor((e.z()-reach)/BIN),z1=(int)Math.floor((e.z()+reach)/BIN);
                for(int z=z0;z<=z1;z++) for(int x=x0;x<=x1;x++) keys.add(key(x,z));
            }
            bins=keys.build().toArray();
            Arrays.sort(bins);
        }

        private static long key(int x,int z) {return (long)x<<32^(z&0xffffffffL);}
        boolean contains(int x,int z) {
            return Arrays.binarySearch(bins,key(Math.floorDiv(x,BIN),Math.floorDiv(z,BIN)))>=0;
        }

        static boolean possible(PlanetModel p,int x,int z) {
            var search=p.derived(TubeSearch.class);
            if(search==null) search=p.derive(TubeSearch.class,new TubeSearch(p.volcanoes.edifices()));
            return search.contains(x,z);
        }
    }

    /** The Volcanic Depths claim of a quart (its corner column's ground {@code height}, its lowest block {@code y}): the depth gate first, then the
     *  cheap reach gate, then the model, each asked only when the one before holds. Pure, so the order is tested without a planet. */
    static boolean volcanicDepthsClaim(int y,double height,java.util.function.BooleanSupplier mayTouch,java.util.function.BooleanSupplier claims) {
        return y+2<=height-VolcanicDepths.CLAIM_DEPTH&&mayTouch.getAsBoolean()&&claims.getAsBoolean();
    }
    static boolean steepBankWater(int bottom,double corner,PlanetModel.Sample centre,int sea) {
        return bottom<corner-8&&centre.water()>sea&&centre.water()==centre.riverWater()
                &&!Double.isFinite(centre.fallingWater())&&centre.channelDistance()<1
                &&bottom<=centre.water()&&bottom+3>centre.top(sea);
    }

    /** The river biome if this quart is mostly a carved channel with water in it, or a lake's water, else null.
     *
     *  A quart is four blocks across and many carved streams are narrower, so its centre alone misses a narrow
     *  stream along much of its length; but ANY corner is too generous, because it hands the river biome to a
     *  whole quart of dry bank on both sides of every channel — measured at 6.9% of dry land in generated
     *  chunks. The centre, or two of the four corners, keeps narrow streams without painting their banks. The
     *  samples are adjacent columns the chunk reads anyway, so they come from the shared column cache.
     *
     *  BASE LEVEL: a lake's open water is fresh water too, and takes the same biome (frozen where a river would freeze).
     *  Only the channel's core was named before, so every lake a river did not fill kept the land biome round it --
     *  56.7 million of 61.5 million lake-water columns on MEDIUM at seed 847 -- and a lake read from play as the jungle
     *  flooded ("it stays as a sparse jungle biome"). Vanilla has no lake biome; its lakes are river water. Soda and
     *  natron lakes are claimed before this and keep their own biomes, and a wetland's pools keep the wetland's. */
    private Holder<Biome> carvedRiver(PlanetModel p,int x,int z,PlanetModel.Sample origin,boolean lake) {
        int first=lake?-1:riverVote(i->{
            var d=QUART_COLUMNS[i];
            int bx=x*4+d[0],bz=z*4+d[1];
            // getNoiseBiome has already sampled the north-west corner.
            return wet(p,bx,bz,i==1?origin:p.column(bx,bz));
        });
        if(!lake&&first<0) return null;
        return riverBiome(p,x,z,origin,lake,first);
    }

    private Holder<Biome> riverBiome(PlanetModel p,int x,int z,PlanetModel.Sample origin,boolean lake,int first) {
        resolveRivers();
        // RT-22. The water-colour class of the reach this quart lies in. A lake keeps the plain river biome. Asked only where it can
        // matter: a source that names a class biome, or a quart at the frozen line (a GEOTHERMAL reach is never frozen).
        boolean below=origin.temperature()<=FROZEN_RIVER;
        var reach=RiverWaterClasses.Reach.NONE;
        if(!lake&&(riverClasses||(below&&frozenRiver!=null))) reach=reachOfQuart(p,x,z,first);
        return riverFor(reach,below,()->{
            // R214. Where a fall runs below a river the winter freezes, the water at its brink stays open: a frozen river there would
            // have vanilla freeze the still water feeding the curtain (as a feature and on random ticks) and drain the fall dry. Read
            // at the quart's centre and corners, since a block takes its biome from the quarts round it.
            var frozen=FrozenFalls.of(p);
            if(frozen.openBrink(x*4+2,z*4+2)) return true;
            for(int dz=0;dz<=4;dz+=4) for(int dx=0;dx<=4;dx+=4) if(frozen.openBrink(x*4+dx,z*4+dz)) return true;
            return false;
        });
    }
    private void resolveRivers() {
        if(riversResolved) return;
        // Resolved from the wrapped source's own biome set, so a datapack that removes vanilla rivers from
        // the Overworld falls back to ordinary climate selection instead of failing.
        for(var biome:delegate.possibleBiomes()) {
            if(biome.is(Biomes.RIVER)) river=biome;
            else if(biome.is(Biomes.FROZEN_RIVER)) frozenRiver=biome;
        }
        riversResolved=true;
    }
    /** RT-22. Which river biome a channel quart takes, given its reach and whether its temperature is at or below the frozen line.
     *  The class biome of the reach (the plain river where it has none or the source names none); the frozen river below the line,
     *  except on a GEOTHERMAL reach, whose non-frozen return comes BEFORE the frozen line, and at a fall's open brink (asked last, as
     *  it is the dearer test). Package-private so the order is testable without a planet. */
    Holder<Biome> riverFor(RiverWaterClasses.Reach reach,boolean below,java.util.function.BooleanSupplier openBrink) {
        resolveRivers();
        Holder<Biome> open=river;
        var classed=RiverWaterClasses.biomeOf(reach.water());
        if(classed!=null&&named.containsKey(classed)) open=named.get(classed);
        if(!below||frozenRiver==null) return open;
        if(reach.geothermal()) return open;
        if(openBrink.getAsBoolean()) return open;
        return frozenRiver;
    }
    /** RT-22. The reach under a river quart, found at its first wet column (the centre, then the corners {@link #carvedRiver} tests) and
     *  remembered: the engine asks a quart once per storey. */
    private record Reached(long key,RiverWaterClasses.Reach reach) {}
    private static final int[][] QUART_COLUMNS={{2,2},{0,0},{3,0},{0,3},{3,3}};
    /** Return the first wet column in the original reach order, or -1 if the quart is dry.
     *  The centre suffices alone. Otherwise stop on the second wet corner or the third dry one.
     *  A new column can require a full terrain sample during the stronghold search. */
    static int riverVote(java.util.function.IntPredicate wet) {
        if(wet.test(0)) return 0;
        int first=-1;
        for(int i=1;i<QUART_COLUMNS.length;i++) {
            if(first<0&&i==QUART_COLUMNS.length-1) break;
            if(wet.test(i)) {
                if(first>=0) return first;
                first=i;
            }
        }
        return -1;
    }
    private final Reached[] reachCache=new Reached[4096];
    private RiverWaterClasses.Reach reachOfQuart(PlanetModel p,int x,int z,int first) {
        long key=(long)x<<32^(z&0xFFFFFFFFL);
        int slot=(int)(Noise.mix(key^0x7E2C4A1L)&4095);
        Reached held=reachCache[slot];
        if(held!=null&&held.key()==key) return held.reach();
        var d=QUART_COLUMNS[first];
        var reach=RiverWaterClasses.reachAt(p,x*4+d[0],z*4+d[1]);
        reachCache[slot]=new Reached(key,reach);
        return reach;
    }
    /** A corner is wet where a channel's water stands in it. RR-8a (3.9): not a RILL, which is a block or two wide and would paint RIVER
     *  stripes; the rill is the explicit tag in the column's owner slot (not a flow threshold, which would also drop thread columns). */
    private static boolean wet(PlanetModel p,int blockX,int blockZ,PlanetModel.Sample column) {
        if(!(column.channelDistance()<1&&Double.isFinite(column.water()))) return false;
        return !(p.riverForm.headwaters()&&org.realisticworldgen.planet.riverform.RiverFeatures.isRill(p.channelOwner(blockX,blockZ)));
    }
    /** BASE LEVEL: a lake's open water -- water standing over the ground above the sea, which off a channel's core only a
     *  lake stands (the sea's is at its own level, and a salar's pan has none). Read at the quart's OWN column, the one the
     *  claims round this already have, rather than at its centre and corners as a narrow channel is: a lake is broad, and a
     *  quart whose own ground is a salt flat beside one is a salt flat (SodaLakeBlockTests). */
    private static boolean lake(PlanetModel.Sample column,int sea) {
        double water=column.water();
        return Double.isFinite(water)&&water>sea&&water>column.height()&&column.channelDistance()>=1;
    }

    // ---- Ecoregions: the formation a player walks through ----
    /** One region per quart, remembered. The engine asks for a biome once per quart per vertical quart, so a
     *  24-storey column asks the same horizontal question two dozen times; the region is a pure function of
     *  (x,z) so the repeats are free once the first is done. Direct-mapped and racy on purpose: a reader
     *  either finds an entry whose key matches, which is the answer, or it does not and computes it. The
     *  entry is a record with final fields, so a reference published through a plain array store carries
     *  fully initialised contents. */
    private record Zoned(long key,Ecoregions.Region region) {}
    private final Zoned[] zoneCache=new Zoned[4096];
    private Ecoregions.Region region(PlanetModel p,int x,int z,PlanetModel.Sample s) {
        long key=(long)x<<32^(z&0xFFFFFFFFL);
        int slot=(int)(Noise.mix(key)&4095);
        Zoned held=zoneCache[slot];
        if(held!=null&&held.key()==key) return held.region();
        var region=p.ecoregions().at(x*4,z*4,s);
        zoneCache[slot]=new Zoned(key,region);
        return region;
    }
    private volatile Map<ResourceKey<Biome>,Holder<Biome>> byKey;
    /** Resolved from the wrapped source's own biome set rather than from a registry, for the same reason the
     *  river lookup is: a datapack that drops a vanilla biome from the Overworld must fall back to ordinary
     *  climate selection instead of failing, and a biome this source can return that the source does not
     *  DECLARE is a crash at world load. Everything returned here came out of possibleBiomes(). */
    private Holder<Biome> resolve(ResourceKey<Biome> key) {
        Map<ResourceKey<Biome>,Holder<Biome>> map=byKey;
        if(map==null) {
            map=new HashMap<>();
            for(var biome:delegate.possibleBiomes()) {
                var k=biome.unwrapKey();
                if(k.isPresent()) map.putIfAbsent(k.get(),biome);
            }
            byKey=map;
        }
        return map.get(key);
    }
    /** The shore at a quart, read at its CENTRE column — the block the engine's biome zoom treats as the quart, as the
     *  cave river claim does — and remembered the way the ecoregion is, because the shore rule reads a lattice of
     *  neighbouring columns and the engine asks a column the same horizontal question once per storey. */
    private record Shore(long key,Shores.Kind kind) {}
    private final Shore[] shoreCache=new Shore[4096];
    Shores.Kind shoreKind(PlanetModel p,int x,int z) {
        long key=(long)x<<32^(z&0xFFFFFFFFL);
        int slot=(int)(Noise.mix(key^0x5A0E5L)&4095);
        Shore held=shoreCache[slot];
        if(held!=null&&held.key()==key) return held.kind();
        var kind=Shores.at(p,x*4+2,z*4+2);
        shoreCache[slot]=new Shore(key,kind);
        return kind;
    }
    private Holder<Biome> shore(PlanetModel p,int x,int z) {
        var kind=shoreKind(p,x,z);
        if(kind==Shores.Kind.NONE) return null;
        return resolve(EcoregionBiomes.shore(kind));
    }
    private Holder<Biome> zoned(PlanetModel p,int x,int z,PlanetModel.Sample s) {
        var key=EcoregionBiomes.of(region(p,x,z,s));
        return key==null?null:resolve(key);
    }
}
