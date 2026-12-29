package org.realisticworldgen.fabric;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.SharedConstants;
import net.minecraft.core.*;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.RegistryOps;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Util;
import net.minecraft.world.level.*;
import net.minecraft.world.level.biome.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.*;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.levelgen.*;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunctions;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.material.MaterialRuleContext;
import net.minecraft.world.level.levelgen.material.rule.MaterialRule;
import net.minecraft.world.level.levelgen.material.rule.RuleEvaluator;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.synth.NormalNoise;
import org.jspecify.annotations.Nullable;
import org.realisticworldgen.planet.*;
import java.util.BitSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/** Selectable generator: composes Minecraft's pipeline with the seed-bound planetary density. */
public final class PlanetChunkGenerator extends ChunkGenerator {
    // Keep the options flat in generator JSON. The outer codec is already at DFU's 16-field limit.
    record MineralBeds(boolean rare,boolean bauxite,boolean onyx,boolean geodes,boolean lowlandRocks,boolean rootedVentifacts,boolean kaolin,Optional<Boolean> pocketSetting) {
        // An absent setting can accept a separate world owner opt-in. Preserve explicit false.
        boolean greisenPockets() {return pocketSetting.orElse(false);}
        MineralBeds(boolean rare,boolean bauxite,boolean onyx,boolean geodes,boolean rocks,boolean rooted,boolean kaolin,boolean pockets) {
            this(rare,bauxite,onyx,geodes,rocks,rooted,kaolin,pockets?Optional.of(true):Optional.empty());
        }
        MineralBeds(boolean rare,boolean bauxite,boolean onyx,boolean geodes) {
            this(rare,bauxite,onyx,geodes,false,false,false,false);
        }
        static final MapCodec<MineralBeds> CODEC=RecordCodecBuilder.mapCodec(i->i.group(
                com.mojang.serialization.Codec.BOOL.optionalFieldOf("rare_host_beds",false).forGetter(MineralBeds::rare),
                com.mojang.serialization.Codec.BOOL.optionalFieldOf("bauxite_crusts",false).forGetter(MineralBeds::bauxite),
                com.mojang.serialization.Codec.BOOL.optionalFieldOf("cave_onyx",false).forGetter(MineralBeds::onyx),
                com.mojang.serialization.Codec.BOOL.optionalFieldOf("micro_geodes",false).forGetter(MineralBeds::geodes),
                // Missing in a saved generator means no new river rocks, even in its unexplored chunks.
                com.mojang.serialization.Codec.BOOL.optionalFieldOf("lowland_river_rocks",false).forGetter(MineralBeds::lowlandRocks),
                // Keep the old outcrop silhouettes on saved planets, including unexplored chunks.
                com.mojang.serialization.Codec.BOOL.optionalFieldOf("rooted_ventifacts",false).forGetter(MineralBeds::rootedVentifacts),
                // Neither old saves nor their unexplored chunks opt in.
                com.mojang.serialization.Codec.BOOL.optionalFieldOf("kaolin_pockets",false).forGetter(MineralBeds::kaolin),
                com.mojang.serialization.Codec.BOOL.optionalFieldOf("greisen_pockets").forGetter(MineralBeds::pocketSetting)
        ).apply(i,MineralBeds::new));
    }

    // Preserve the existing flat key and use the same codec slot for the inlet choice.
    record ShoreBeds(boolean raised,boolean inlets) {
        static final MapCodec<ShoreBeds> CODEC=RecordCodecBuilder.mapCodec(i->i.group(
                com.mojang.serialization.Codec.BOOL.optionalFieldOf("raised_shores",false).forGetter(ShoreBeds::raised),
                com.mojang.serialization.Codec.BOOL.optionalFieldOf("soda_inlet_beds",false).forGetter(ShoreBeds::inlets)
        ).apply(i,ShoreBeds::new));

        // Only a new planet leaving the Small/Medium grids loses the preset opt-in.
        // Existing custom worlds can legitimately have saved true on any grid.
        ShoreBeds forCreation(PlanetConfig source,PlanetConfig target) {
            return inlets&&inletGrid(source)&&!inletGrid(target) ? new ShoreBeds(raised,false) : this;
        }

        private static boolean inletGrid(PlanetConfig config) {
            var small=PlanetConfig.Size.SMALL;
            var medium=PlanetConfig.Size.MEDIUM;
            return config.topology()==PlanetConfig.Topology.BOUNDED
                    &&((config.side()==small.side&&config.resolution()==small.resolution)
                    ||(config.side()==medium.side&&config.resolution()==medium.resolution));
        }
    }

    public static final MapCodec<PlanetChunkGenerator> CODEC=RecordCodecBuilder.mapCodec(i->i.group(
            ConfigCodec.CODEC.fieldOf("planet").forGetter(g->g.config),
            PlanetBiomeSource.CODEC.fieldOf("biome_source").forGetter(g->g.planetBiomes),
            NoiseGeneratorSettings.CODEC.fieldOf("settings").forGetter(g->g.baseSettings),
            com.mojang.serialization.Codec.BOOL.optionalFieldOf("sub_biomes",false).forGetter(g->g.subBiomes),
            com.mojang.serialization.Codec.BOOL.optionalFieldOf("rock_strata",false).forGetter(g->g.rockStrata),
            com.mojang.serialization.Codec.BOOL.optionalFieldOf("glow_cave_details",false).forGetter(g->g.glowCaveDetails),
            // Like rock_strata, opt in per preset. Missing on a saved planet means original relief forever.
            com.mojang.serialization.Codec.BOOL.optionalFieldOf("gale_steppe_rims",false).forGetter(g->g.galeSteppeRims),
            com.mojang.serialization.Codec.BOOL.optionalFieldOf("old_growth_snags",false).forGetter(g->g.oldGrowthSnags),
            // A corrected bed next to a saved deep column would create another underwater wall.
            com.mojang.serialization.Codec.BOOL.optionalFieldOf("alpine_lake_beds",false).forGetter(g->g.alpineLakeBeds),
            // Absence is the legacy coast, including saves that already opt into alpine lake beds.
            com.mojang.serialization.Codec.BOOL.optionalFieldOf("coastal_karst",false).forGetter(g->g.coastalKarst),
            // Missing on an old generator means keep the original calving fronts.
            com.mojang.serialization.Codec.BOOL.optionalFieldOf("bounded_ice_fronts",false).forGetter(g->g.boundedIceFronts),
            // Old and custom generators without this field retain the original marine relief.
            com.mojang.serialization.Codec.BOOL.optionalFieldOf("tapered_sea_stacks",false).forGetter(g->g.taperedSeaStacks),
            ShoreBeds.CODEC.forGetter(g->g.shoreBeds),
            // Existing saves must not chart newly sited deposits in already generated chunks.
            MineralBeds.CODEC.forGetter(g->g.mineralBeds),
            RegistryOps.<NormalNoise,PlanetChunkGenerator>retrieveGetter(Registries.NOISE),
            // R244: the caves are built from vanilla's registered cave functions (PlanetCaves), not from its final density.
            RegistryOps.<DensityFunction,PlanetChunkGenerator>retrieveGetter(Registries.DENSITY_FUNCTION)
    ).apply(i,PlanetChunkGenerator::new));
    /** The planet's vertical column. Doubled from vanilla's 384 because the tallest fold belts and landmarks
     *  were reaching MAX_TERRAIN_Y and being flattened by the clamp. Both values must be multiples of 16 and
     *  must equal the min_y and height of the realistic_worldgen:planet dimension type, or Minecraft clips
     *  generated chunks against the level height. */
    public static final int WORLD_MIN_Y=-64,WORLD_HEIGHT=768;
    /** R244 and R440. How many unsupported shells the surface pass will clear off one column before it gives up and takes
     *  what is there: a noise cave that comes up under the ground leaves one or two, and a bound keeps a column over a
     *  deep cave system from being stripped block by block. */
    static final int FOUNDER=4;
    /** The waterline vanilla's icebergs stand on in a planet (PlanetIcebergMixin): the first layer of air over the sea,
     *  which is what vanilla means by a sea level -- a planet's sea is water to its sea level itself. */
    public int icebergWaterline() {return vanillaIcebergWaterline?getSeaLevel():getSeaLevel()+1;}
    /** World smoke only: the iceberg exercise lays its BEFORE bergs on vanilla's waterline, as they were laid. */
    public static volatile boolean vanillaIcebergWaterline=false;
    /** Deepest a dry hollow below sea level may be flooded by the block-level rule in fillSurfaceWater. The model
     *  cuts land at most a few metres below the waterline, and the density interpolation adds a few more. */
    private static final int SURFACE_FLOOD_DEPTH=12;
    /** [rivers] How far over and under a reach's water plane the ground is still the bank it works, in blocks: the strip a
     *  stream floods and undercuts, which is made of what it carries. Above it is the valley's side. */
    private static final int BANK_RISE=3,BANK_DROP=2;
    /** How far above sea level the flood rule starts reading a column's blocks: past the largest measured gap
     *  between the model's height and the generated top block. */
    private static final int SURFACE_SCAN=8;
    /** How thick the bedded COVER is, in blocks: how far below the ground the lithology sequence is painted
     *  before the column is left to the undifferentiated basement vanilla's stone and deepslate already are.
     *  A real cover sequence is exactly this — bedded rock over a basement that is not bedded — so the bound
     *  is a statement rather than only a budget. It is also a budget: this loop touches 256 columns a chunk,
     *  and R126's chunk-generation figure is already 0.93x vanilla with no headroom to spend on rock a player
     *  cannot see. Deep cave walls below the cover are therefore vanilla stone and deepslate, which is the
     *  one part of R176's "wherever rock is exposed" this does not reach; it is recorded rather than hidden. */
    private static final int COVER=40;
    /** R215. Blocks of a kelp forest's reef laid bare as rock at the least, whatever sediment the bed would have held. */
    /** R271 and R272. Metres of ridge or dune over a column before the carvers are held off it: under this the form is
     *  a swell in the ground that a cave can pass under as it passes under any other ground. */
    private static final double CARVE_SHIELD=3;
    /** R272. Blocks of the pan's own gypsum crust laid under a dune and on an interdune flat. */
    private static final int GYPSUM_BED=3;
    private static final int REEF_SKIN=3;
    /** R387. Blocks of salt-cemented crust in a hyperarid hollow: halite at the top and the gypsum it grew out of under
     *  it, and no deeper, because this salt has come UP through the ground rather than been laid down in a lake --
     *  which is the difference between this and a salar's floor (Salars.CRUST). */
    private static final int DESERT_CRUST=2;
    /** R387. Blocks of dune sand laid where a dune field stands on the hyperarid desert. */
    private static final int DUNE_BED=4;
    /** R388. Blocks of the thin soil the densest stands of a lomas have made under themselves: a grass top and one of
     *  dirt and no more. A fog oasis is not a meadow -- what is under the flush is a few centimetres of root mat over
     *  the same bare grit the rest of the coast is, and a soil profile as deep as a forest's would say it rained. */
    private static final int LOMAS_SOIL=2;
    public final PlanetConfig config;
    /** R226: the raw-to-real chunk mapping of a seamless CUBE planet; null on every other topology. */
    public final org.realisticworldgen.planet.CubeSeams cubeSeams;
    private final boolean subBiomes;
    private final boolean rockStrata;
    private final boolean glowCaveDetails;
    private final boolean galeSteppeRims;
    private final boolean oldGrowthSnags;
    private final boolean alpineLakeBeds;
    private final boolean coastalKarst;
    private final boolean boundedIceFronts;
    private final boolean taperedSeaStacks;
    private final ShoreBeds shoreBeds;
    private final MineralBeds mineralBeds;
    private final PlanetBiomeSource planetBiomes;
    private final Holder<NoiseGeneratorSettings> baseSettings;
    private final HolderGetter<NormalNoise> noises;
    private final HolderGetter<DensityFunction> functions;
    private volatile Runtime runtime;
    /** Reinitializing a generator publishes a new runtime. Keep its lazy surfaces
     *  with that runtime so a late worker can only populate its own planet's caches. */
    static final class SurfaceDetails {
        private final PlanetModel model;
        private volatile Sands sands;
        private volatile RiverHeadDecoration heads;

        SurfaceDetails(PlanetModel model) {this.model=model;}

        Sands sands() {
            var built=sands;
            if(built==null) sands=built=Sands.of(model);
            return built;
        }

        RiverHeadDecoration riverHeads() {
            var built=heads;
            if(built==null) {
                synchronized(this) {
                    built=heads;
                    if(built==null) heads=built=new RiverHeadDecoration(model);
                }
            }
            return built;
        }
    }
    private java.nio.file.Path manifestPath;
    /** The first structures can start before the planet's background jobs are finished.
     *  Once both demand and landforms exist, give the mandatory hypogene pass a head start.
     *  No chunk is captured, and neither the status chain nor the server waits on this future.
     *  HypogeneCaves.of still owns publication, waits, failure propagation and lazy retry. */
    static final class HypogenePreparation {
        private final java.util.concurrent.atomic.AtomicBoolean requested=new java.util.concurrent.atomic.AtomicBoolean();
        private final CompletableFuture<Void> landforms;
        private final Runnable prepare;
        private final java.util.concurrent.Executor executor;

        HypogenePreparation(CompletableFuture<Void> landforms,Runnable prepare,java.util.concurrent.Executor executor) {
            this.landforms=landforms;
            this.prepare=prepare;
            this.executor=executor;
        }

        void request() {
            if(requested.get()||!requested.compareAndSet(false,true))return;
            landforms.thenRunAsync(prepare,executor).whenComplete((ignored,error)->{
                if(error!=null)RealisticWorldgen.LOGGER.warn("Hypogene preparation unavailable, retaining on-demand generation",error);
            });
        }
    }

    private record Runtime(PlanetModel model,NoiseBasedChunkGenerator delegate,NoiseGeneratorSettings settings,RandomState random,
                           WorldgenMaterials materials,NoiseExtent extent,Aquifer.FluidPicker fluids,SurfaceDetails surface,HypogenePreparation hypogene,
                           java.util.function.Supplier<FlankMarginCaves> flankMargin,
                           java.util.function.Supplier<RockArches> rockArches,PocketAccess pockets) {}
    public PlanetChunkGenerator(PlanetConfig config,PlanetBiomeSource biomes,Holder<NoiseGeneratorSettings> settings,
                                HolderGetter<NormalNoise> noises,HolderGetter<DensityFunction> functions) {
        this(config,biomes,settings,false,noises,functions);
    }
    public PlanetChunkGenerator(PlanetConfig config,PlanetBiomeSource biomes,Holder<NoiseGeneratorSettings> settings,
                                boolean subBiomes,HolderGetter<NormalNoise> noises,HolderGetter<DensityFunction> functions) {
        this(config,biomes,settings,subBiomes,false,noises,functions);
    }
    public PlanetChunkGenerator(PlanetConfig config,PlanetBiomeSource biomes,Holder<NoiseGeneratorSettings> settings,
                                boolean subBiomes,boolean rockStrata,HolderGetter<NormalNoise> noises,HolderGetter<DensityFunction> functions) {
        this(config,biomes,settings,subBiomes,rockStrata,false,noises,functions);
    }
    public PlanetChunkGenerator(PlanetConfig config,PlanetBiomeSource biomes,Holder<NoiseGeneratorSettings> settings,
                                boolean subBiomes,boolean rockStrata,boolean glowCaveDetails,HolderGetter<NormalNoise> noises,
                                HolderGetter<DensityFunction> functions) {
        this(config,biomes,settings,subBiomes,rockStrata,glowCaveDetails,false,false,false,false,false,false,new ShoreBeds(false,false),new MineralBeds(false,false,false,false),noises,functions);
    }
    private PlanetChunkGenerator(PlanetConfig config,PlanetBiomeSource biomes,Holder<NoiseGeneratorSettings> settings,
                                 boolean subBiomes,boolean rockStrata,boolean glowCaveDetails,boolean galeSteppeRims,boolean oldGrowthSnags,boolean alpineLakeBeds,boolean coastalKarst,boolean boundedIceFronts,boolean taperedSeaStacks,ShoreBeds shoreBeds,MineralBeds mineralBeds,
                                 HolderGetter<NormalNoise> noises,HolderGetter<DensityFunction> functions) {
        // The planet's biome source hands out vanilla's own biomes as well as this mod's: their ore features come out here (OreFeatureFilter).
        super(biomes,OreFeatureFilter.of());this.config=config;this.planetBiomes=biomes;
        this.cubeSeams=null;
        this.subBiomes=subBiomes;
        this.rockStrata=rockStrata;
        this.glowCaveDetails=glowCaveDetails;
        this.galeSteppeRims=galeSteppeRims;
        this.oldGrowthSnags=oldGrowthSnags;
        this.alpineLakeBeds=alpineLakeBeds;
        this.coastalKarst=coastalKarst;
        this.boundedIceFronts=boundedIceFronts;
        this.taperedSeaStacks=taperedSeaStacks;
        this.shoreBeds=shoreBeds;
        this.mineralBeds=mineralBeds;
        this.baseSettings=settings;this.noises=noises;this.functions=functions;
        if (config.topology() != PlanetConfig.Topology.BOUNDED) {
            throw new IllegalArgumentException("This release only supports bounded planets.");
        }
    }
    @Override protected MapCodec<? extends ChunkGenerator> codec() { return CODEC; }
    public void setManifestPath(java.nio.file.Path path) {
        if(runtime!=null) throw new IllegalStateException("Planet storage must be configured before generation");
        manifestPath=path;
    }
    @Override public ChunkGeneratorStructureState createState(HolderLookup<StructureSet> structures,RandomState random,long seed) {
        // Referenced registries are not bound while world presets decode. Validate at seed setup.
        var original=baseSettings.value();
        // The referenced vanilla settings are still the source of the noise router, surface rule and aquifer
        // noises; only the vertical extent is replaced below. Validating them here keeps a datapack from
        // handing us a Nether or End router and calling it a planet.
        if(original.noiseSettings().minY()!=-64||original.noiseSettings().height()!=384)
            throw new IllegalArgumentException("Planet terrain builds on the standard Overworld noise settings");
        if(!original.defaultFluid().is(Blocks.WATER))
            throw new IllegalArgumentException("Planet oceans require water as the default fluid");
        PlanetModel model;boolean existingWorld=manifestPath!=null&&java.nio.file.Files.exists(manifestPath);
        PlanetModel.diagnostics=RealisticWorldgen.LOGGER::info;
        // R472: the loading screen's record of this world's creation, handed to the model as its progress consumer, so the
        // model's stages and its coarse fields reach the screen as they are built. It logs exactly what the model logged.
        var progress=PlanetProgress.open(config,RealisticWorldgen.LOGGER::info);
        try {
            model=manifestPath==null ? new PlanetModel(seed,config,progress,alpineLakeBeds,coastalKarst,taperedSeaStacks,shoreBeds.raised()) :
                    PlanetSnapshot.loadOrCreate(manifestPath,seed,config,progress,alpineLakeBeds,coastalKarst,taperedSeaStacks,shoreBeds.raised());
        } catch(java.io.IOException e) {throw new java.io.UncheckedIOException("Cannot load planet; refusing to change saved terrain",e);}
        IceShelves.configureFront(model,boundedIceFronts);
        SodaLakes.configureInletBeds(model,shoreBeds.inlets());
        Deposits.configureRareBeds(model,mineralBeds.rare());
        LoadingProgress.planetReady(progress,model);
        if(original.aquifers().isEmpty())
            throw new IllegalArgumentException("Planet terrain needs the Overworld's aquifers");
        planetBiomes.bind(model);
        // What the sampler reads lazily, here and now; then every landform the biome claims and the generator build lazily,
        // side by side on their own threads, rather than one after another behind the first chunk that asks for each.
        model.prepareSampler();
        var landforms=model.warmUp();
        NoiseRouter r=original.noiseRouter();
        // R244: vanilla's cave functions hung from the planet's surface, not vanilla's final density (PlanetCaves).
        // 26.3 (R267): the engine no longer adds structure beards to the final density itself; vanilla's own final_density
        // ends in + beardifier, so the planet's does too, or villages and trial chambers would lose their terrain adaptation.
        var density=DensityFunctions.add(new PlanetDensity(model,PlanetDensity.Field.SOLID,PlanetCaves.build(model,functions,noises,topY())),
                DensityFunctions.beardifier());
        var height=new PlanetDensity(model,PlanetDensity.Field.HEIGHT,null);
        // 26.3 moved the preliminary surface level out of the router into two places: the aquifers' surface level, read at
        // quart corners exactly as the router's was, and the router's chunk surface level for the material rules, which is
        // that same field interpolated over 16-block cells, as the 26.2 surface system interpolated it for itself.
        var router=new NoiseRouter(
                new PlanetDensity(model,PlanetDensity.Field.TEMPERATURE,null),
                new PlanetDensity(model,PlanetDensity.Field.MOISTURE,null),
                new PlanetDensity(model,PlanetDensity.Field.CONTINENTS,null),r.erosion(),r.depth(),r.ridges(),
                DensityFunctions.linearUpscale(height,16,1),density);
        // The aquifers keep vanilla's barrier, floodedness, spread and lava noises and its deep-dark exclusion (vanilla's
        // erosion and depth, which the planet's router also keeps); only the surface they measure from is the planet's.
        var vanillaAquifers=original.aquifers().get();
        var aquifers=new Aquifer.Config(vanillaAquifers.barrierNoise(),vanillaAquifers.fluidLevelFloodednessNoise(),
                vanillaAquifers.fluidLevelSpreadNoise(),vanillaAquifers.lavaNoise(),vanillaAquifers.exclusion(),height);
        // Mountains had grown into the ceiling: the tallest landmarks and fold belts all topped out at
        // exactly MAX_TERRAIN_Y and the clamp flattened them. The planet therefore runs a taller column than
        // vanilla, and this MUST match the realistic_worldgen dimension type or Minecraft clips generated
        // chunks against the level height and silently loses everything above it.
        var tall=NoiseSettings.create(WORLD_MIN_Y,WORLD_HEIGHT);
        // Ore veins are no longer a flag here: 26.3 lays them in the Overworld material rule this borrows, and the rule is taken
        // without them (OreVeinFilter): the ore is the deposits'.
        var settings=new NoiseGeneratorSettings(tall,original.defaultFluid(),router,
                OreVeinFilter.without(original.materialRule()),original.spawnTarget(),config.seaLevel(),false,Optional.of(aquifers),false,
                NoiseGeneratorSettings.DebugFunctions.EMPTY);
        var state=new RandomState(noises,seed,settings.useLegacyRandomSource(),router,
                new VerticalAnchor.Context(tall.minY(),tall.height(),settings.seaLevel()));
        var materials=new WorldgenMaterials(rockStrata);
        try {materials.verifyOrCreate(manifestPath,existingWorld);}catch(java.io.IOException e) {throw new java.io.UncheckedIOException("Cannot change saved worldgen materials",e);}
        var delegate=new NoiseBasedChunkGenerator(planetBiomes,Holder.direct(settings));
        // Rebuild immutable optical sources on both new worlds and saved-world reloads. Packet ticks never derive them.
        BlueGrottos.of(model);
        // A loaded beach can be panned before a single new column generates after a restart.
        // Keep the first planetary sand transport pass off the interaction tick.
        Sands.of(model);
        runtime=new Runtime(model,delegate,settings,state,materials,new NoiseExtent(model,config.seaLevel()),
                createFluidPicker(settings),new SurfaceDetails(model),new HypogenePreparation(landforms,
                        ()->HypogeneCaves.of(model),java.util.concurrent.ForkJoinPool.commonPool()),
                // Core canonicalizes each layout after scanning the planet. Share each first scan
                // across chunk workers in this runtime. A failed supplier remains retryable.
                com.google.common.base.Suppliers.memoize(()->FlankMarginCaves.of(model)),
                com.google.common.base.Suppliers.memoize(()->RockArches.of(model)),
                PocketAccess.open(manifestPath,existingWorld,mineralBeds.pocketSetting()));
        var structureState=super.createState(structures,state,seed);
        LoadingProgress.strongholds(progress,structureState);
        return structureState;
    }
    /** NoiseBasedChunkGenerator's global fluid: lava below Y -54, the sea's fluid below sea level, air above. */
    private static Aquifer.FluidPicker createFluidPicker(NoiseGeneratorSettings settings) {
        var lava=new Aquifer.FluidStatus(-54,Blocks.LAVA.defaultBlockState());
        int sea=settings.seaLevel();
        var water=new Aquifer.FluidStatus(sea,settings.defaultFluid());
        var empty=new Aquifer.FluidStatus(DimensionType.MIN_Y*2,Blocks.AIR.defaultBlockState());
        return (x,y,z)->SharedConstants.DEBUG_DISABLE_FLUID_GENERATION?empty:y<Math.min(-54,sea)?lava:water;
    }
    private Runtime ready() {
        Runtime result=runtime;if(result==null) throw new IllegalStateException("Planet generator used before world seed initialization");return result;
    }
    public PlanetModel model() { return ready().model; }
    PocketAccess pocketAccess() {return ready().pockets;}

    public CompletableFuture<ChunkAccess> trackPocketChunk(CompletableFuture<Optional<net.minecraft.nbt.CompoundTag>> read,
                                                            CompletableFuture<ChunkAccess> loaded) {
        var active=runtime;
        return active==null?loaded:active.pockets.track(read,loaded);
    }
    public PlanetChunkGenerator withConfig(PlanetConfig replacement) {
        return copyWith(replacement,shoreBeds);
    }

    /** Only for Customize in Create World. Loading and ordinary copies keep the saved choice. */
    public PlanetChunkGenerator withCreationConfig(PlanetConfig replacement) {
        return copyWith(replacement,shoreBeds.forCreation(config,replacement));
    }

    private PlanetChunkGenerator copyWith(PlanetConfig replacement,ShoreBeds beds) {
        return new PlanetChunkGenerator(replacement,planetBiomes.unboundCopy(),baseSettings,subBiomes,rockStrata,glowCaveDetails,galeSteppeRims,oldGrowthSnags,alpineLakeBeds,coastalKarst,boundedIceFronts,taperedSeaStacks,beds,mineralBeds,noises,functions);
    }
    /** As NoiseBasedChunkGenerator decorates its biomes: old-chunk blending, then below-zero retrogeneration. */
    @Override protected NoiseBiomeResolver decorateBiomeResolver(Blender blender,ProtoChunk chunk,NoiseBiomeResolver resolver) {
        return RetroGen.getBiomeResolver(blender.getBiomeResolver(resolver),chunk);
    }
    private final MoorTors moorTors=new MoorTors();

    /** 26.3 (R267) made the noise fill, the surface and the carvers one chunk status, TERRAIN, and one generator call.
     *  NoiseBasedChunkGenerator runs the three back to back inside one noise chunk; the planet runs the same three steps in
     *  that same noise chunk with its own work between them exactly where the NOISE, SURFACE and CARVERS statuses used to
     *  put it on 26.2: the fill, then the surface water and the cave carving ({@link #fillSurfaceWater}); vanilla's material
     *  rules, then the planet's own surface pass ({@link #buildSurface}); the carver shields, the carvers, and the carved
     *  water settled ({@link #applyCarvers}). All of it on the planet's RandomState, never the level's placeholder. */
    @Override public CompletableFuture<ChunkAccess> buildTerrain(ChunkAccess chunk,Blender blender,RandomState random,StructureManager structures,
                                                              @Nullable WorldGenRegion carverBiomeRegion,Set<Holder<Biome>> possibleBiomes) {
        var r=ready();
        r.hypogene.request(); // Also covers disabled structures and partially generated chunks.
        return CompletableFuture.supplyAsync(()->{
            var pos=chunk.getPos();
            var volume=new DensityVolume(16,WORLD_HEIGHT,16,pos.getMinBlockX(),WORLD_MIN_Y,pos.getMinBlockZ());
            var fields=net.minecraft.util.context.ContextMap.builder()
                    .set(Beardifier.CONTEXT_KEY,Beardifier.forStructuresInChunk(structures,pos));
            if(!blender.isEmpty()) {
                var blend=blender.blendOffsetAndFactor(volume);
                fields.set(Blender.CONTEXT_KEY,blender).set(Blender.ALPHA_KEY,blend.createAlphaSampler())
                        .set(Blender.OFFSET_KEY,blend.createOffsetSampler());
            }
            try(var noise=new NoiseChunk(r.random,volume,fields.build(),r.settings.noiseRouter().finalDensity(),
                    r.settings.aquifers().orElse(null),r.fluids)) {
                fill(chunk,noise,r.extent.fillHeight(chunk,blender));
                fillSurfaceWater(chunk);
                buildSurface(chunk,noise,possibleBiomes,r);
                // R386. An oasis's pond, its bed, its rim and the salt on it, laid with the ground: after the surface pass, so
                // what it lays is not painted over, and before the carvers, which are shielded from it.
                if(planetBiomes.has(PlanetBiomeSource.Named.OASIS)) buildOases(chunk,r);
                applyCarvers(chunk,noise,blender,carverBiomeRegion,r);
                // The ore: every deposit reaching this chunk, in the rock it belongs in, over the carved ground (Deposits).
                buildDeposits(chunk,r);
                // SB-HM3. Set the rock on the finished, carved terrain before vegetation.
                if(blender.isEmpty()&&planetBiomes.hasHeatherMoor())
                    moorTors.place(r.model,planetBiomes,chunk,r.materials()::lithology);
            }
            return chunk;
        },Util.backgroundExecutor().forName("buildTerrain"));
    }
    /** Fill the column {@link NoiseExtent} proves is all this chunk's fill can place. */
    private void fill(ChunkAccess chunk,NoiseChunk noise,int height) {
        var full=noise.volume();
        var volume=height==full.sizeY()?full:new DensityVolume(16,height,16,full.minBlockX(),full.minBlockY(),full.minBlockZ());
        var sections=new java.util.HashSet<LevelChunkSection>();
        for(int index=chunk.getSectionIndex(volume.maxBlockY());index>=chunk.getSectionIndex(volume.minBlockY());index--) {
            var section=chunk.getSection(index);section.acquire();sections.add(section);
        }
        try {
            var oceanFloor=chunk.getOrCreateHeightmapUnprimed(Heightmap.Types.OCEAN_FLOOR_WG);
            var worldSurface=chunk.getOrCreateHeightmapUnprimed(Heightmap.Types.WORLD_SURFACE_WG);
            var pos=new BlockPos.MutableBlockPos();
            // NoiseChunk now owns the density buffer. Read its columns once, retaining our bounded fill.
            for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
                var column=noise.prepareColumn(x,z);
                for(int y=Math.min(column.topIndexY(),height-1);y>=0;y--) {
                    var state=column.getBlockForIndex(y);
                    if(state==NoiseColumn.AIR) continue;
                    if(state==NoiseColumn.SOLID) state=Blocks.STONE.defaultBlockState();
                    int by=column.blockY(y);
                    chunk.getSection(chunk.getSectionIndex(by)).setBlockState(x,SectionPos.sectionRelative(by),z,state,false);
                    oceanFloor.update(x,by,z,state);worldSurface.update(x,by,z,state);
                    if(column.scheduleFluidUpdateForIndex(y))
                        chunk.markPosForPostProcessing(pos.set(volume.blockX(x),by,volume.blockZ(z)));
                }
            }
        } finally {
            for(var section:sections) section.release();
        }
    }
    private ChunkAccess fillSurfaceWater(ChunkAccess chunk) {
        var pos=new BlockPos.MutableBlockPos();
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int bx=chunk.getPos().getMinBlockX()+x,bz=chunk.getPos().getMinBlockZ()+z;
            // RT-8: ripples lower a sand bed's troughs one block, a spring creek's head pool is lowered into the ground and watered.
            var decorRead=RiverDecorPainters.read(model(),model().column(bx,bz),bx,bz);
            // RT-23: the plunge pool of a hanging-valley fall, a trough floor's kettle, a lava flow cut back to the channel (lowering only).
            var rareRead=RareValleyPainters.read(model(),decorRead.sample(),bx,bz);
            var s=rareRead.sample();
            // The noise pipeline interpolates density over four-block cells. Narrow
            // levees and vertical lips need their exact column envelope to hold water.
            //
            // R196. The second half of that test used to be riverWater>seaLevel alone, and the LAST reach of a
            // river is graded to exactly sea level — so the one stretch of every river that never got its exact
            // envelope was the stretch that meets the sea. The interpolated density then left whatever it liked
            // in the channel there, and the two floods that could have cleaned it up both declined: this pass
            // because the gate excluded it, and the block-level flood below because it only fills ABOVE the top
            // solid block, and a block standing AT the waterline is not below it. Measured in a generated world
            // on seed 847: five of eight marine mouths were sealed off from the sea, every wall a column the
            // model itself calls water — sand, basalt, tuff and terracotta at Y61 to Y63 across the channel
            // core. That is the "end of a river encapsulated by blocks" reported from play.
            //
            // So a column the model fills with water is enforced too, whatever its grade is called. The dry
            // banks and levees of an above-sea reach keep the old test and are unchanged.
            if(s.channelBuilt(config.seaLevel())||decorRead.rebuild()||rareRead.rebuild()) {
                int bed=(int)Math.floor(s.height());
                int top=Math.min(topY(),Math.max(Heights.top(chunk,Heightmap.Types.WORLD_SURFACE_WG,x,z),
                        Double.isFinite(s.water())?(int)s.water():bed));
                for(int y=Math.max(getMinY()+6,bed-12);y<=top;y++) {
                    pos.set(bx,y,bz);var old=chunk.getBlockState(pos);
                    if(y<=bed) {
                        if(old.isAir()||!old.getFluidState().isEmpty())chunk.setBlockState(pos,Blocks.STONE.defaultBlockState());
                    } else if(!old.isAir())chunk.setBlockState(pos,Blocks.AIR.defaultBlockState());
                }
            }
            // Ground the BLOCKS leave below sea level is flooded, whatever the model reported. The model floods
            // every column it samples at or below the waterline, but the blocks come from density interpolated
            // over 4×8-block cells, and in generated chunks the top block sat up to two levels under the model's
            // height — model 64.33, block Y62, dry — which on low coastal ground is a dry pit below the sea. So
            // the column's own blocks are read, not the model and not a heightmap (which is not reliably current
            // at this point in generation, and was the first version's mistake), and not merely "is Y63 air",
            // which would flood a cave crossing Y63 inside a mountain. Bounded in depth: anything deeper than a
            // shallow hollow is a feature the model owns and has already watered.
            if(s.height()<config.seaLevel()+SURFACE_SCAN) {
                int top=Integer.MIN_VALUE;
                for(int y=config.seaLevel()+SURFACE_SCAN;y>=config.seaLevel()-SURFACE_FLOOD_DEPTH;y--)
                    if(!chunk.getBlockState(pos.set(bx,y,bz)).isAir()) {top=y;break;}
                // Everything between that first solid block and the waterline is air by construction.
                if(top!=Integer.MIN_VALUE&&top<config.seaLevel())
                    for(int y=top+1;y<=config.seaLevel();y++) chunk.setBlockState(pos.set(bx,y,bz),Blocks.WATER.defaultBlockState());
            }
            if(!Double.isFinite(s.water())) {
                // R214: a frozen fall's ice can stand over the dry rock beside its pool.
                layFall(chunk,pos,bx,bz);
                continue;
            }
            // Aquifer noise can choose air even in a shallow planetary ocean. The continuous
            // surface-water graph, including its marine outlets, owns every above-bed water column.
            for(int y=(int)Math.floor(s.height())+1;y<=s.water()&&y<getMinY()+getGenDepth();y++) {
                pos.set(bx,y,bz);
                boolean falling=Double.isFinite(s.fallingWater())&&y>s.riverWater();
                var present=chunk.getBlockState(pos);
                if(present.isAir()||falling&&present.is(Blocks.WATER)) {
                    chunk.setBlockState(pos,Blocks.WATER.defaultBlockState().setValue(net.minecraft.world.level.block.LiquidBlock.LEVEL,falling?8:0));
                    if(falling)chunk.getFluidTicks().schedule(new net.minecraft.world.ticks.ScheduledTick<>(
                            net.minecraft.world.level.material.Fluids.WATER,pos.immutable(),0,0));
                }
            }
            layFall(chunk,pos,bx,bz);
        }
        // The cave systems carve in the registry's order (CaveRegistry#CARVE_ORDER), which is the order they always did.
        for(var type:CaveRegistry.CARVE_ORDER) carve(type,chunk);
        settleWaterEdges(chunk,true);
        Heightmap.primeHeightmaps(chunk,java.util.Set.of(Heightmap.Types.OCEAN_FLOOR_WG,Heightmap.Types.WORLD_SURFACE_WG));
        return chunk;
    }
    /** THE WATER THE MODEL LAYS, SETTLED AT ITS EDGES, so that nothing about a river, a lake or the sea as generated
     *  changes the moment a fluid tick reaches it. Two edges, both read from the model's own water at the four columns
     *  round each column of this chunk -- the same answer from whichever chunk asks -- and this column's own blocks:
     *  <ul>
     *  <li>THE BANK. A dry column beside water whose ground stands under that water's top block is built up to it. The
     *      bank rule already lifts a channel's own banks over its water; where it does not reach -- a confluence, where a
     *      column is one reach's bank and the next reach's water stands higher, the fade toward the sea, a lake shore the
     *      grade left a block short -- the river stood against the air over its bank and the fluid engine ran it out
     *      across the bank: the world smoke found it running into the forest beside SMALL's first big river.</li>
     *  <li>THE RISER. A river falls in whole-block steps, and at every step the upper tread's water stands beside the air
     *      over the lower tread's. The fluid engine answers that by running a block of thin flowing water out over the
     *      lower tread, falling to it where the step is deeper than one block, and then nothing more: water over water
     *      never spreads. So that is what is laid here. At a diagonal inside corner vanilla would turn the riffle into a
     *      new source and climb the bank; {@link RiverRiserFlow} keeps only those exact authored riser cells flowing, rather
     *      than building the old full-block stone sill across them.</li>
     *  </ul> */
    private void settleWaterEdges(ChunkAccess chunk,boolean banks) {
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        var runtime=ready();var model=runtime.model();
        int side=18;int[] tops=new int[side*side];boolean any=false;
        for(int j=0;j<side;j++) for(int i=0;i<side;i++) {
            tops[j*side+i]=org.realisticworldgen.planet.BeaverColonies.stream(model.column(minX-1+i,minZ-1+j));
            any|=tops[j*side+i]!=Integer.MIN_VALUE;
        }
        if(!any) return;
        var pos=new BlockPos.MutableBlockPos();
        int[][] sides={{1,0},{-1,0},{0,1},{0,-1}};
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int own=tops[(z+1)*side+x+1],need=Integer.MIN_VALUE;
            for(int[] d:sides) need=Math.max(need,tops[(z+1+d[1])*side+x+1+d[0]]);
            if(need==Integer.MIN_VALUE||need<=own||need>=topY()) continue;
            int bx=minX+x,bz=minZ+z;
            if(own==Integer.MIN_VALUE) {
                if(!banks) continue;
                // THE BANK: the column's own top solid block, from the water's height down, and built up from it.
                int solid=Integer.MIN_VALUE;
                for(int y=need;y>need-BANK_REACH;y--) {
                    var state=chunk.getBlockState(pos.set(bx,y,bz));
                    if(!state.isAir()&&state.getFluidState().isEmpty()&&!state.canBeReplaced()) {solid=y;break;}
                }
                if(solid==Integer.MIN_VALUE||solid>=need) continue;
                // This is a below-water containment bank, never an above-water rim. Give its core the column's real
                // substrate now; buildSurface later grades its visible top into the reach's own one-to-two-block alluvium.
                // The former generic stone stayed visible down the face as a straight outline where a river changed level.
                var profile=model.lithology.profile(bx,bz);var province=rockStrata?model.geology.at(bx,bz):null;
                var marble=Deposits.of(model).marbleColumn(bx,bz,need,profile);
                for(int y=solid+1;y<=need;y++) chunk.setBlockState(pos.set(bx,y,bz),runtime.materials().lithology(
                        profile.at(y),province,rockStrata&&RockFamily.expandedBed(profile,y),marble,model.seed,bx,y,bz));
                continue;
            }
            // THE RISER: falling water down to this column's own, and a block of thin flowing water at the step's top. Laid
            // LAST, after every pass that builds over a river (settleRisers), and only into the air over this column's own
            // water as it was laid: laid with the banks, the riffle stood where a glacier's ice then went over the river,
            // and water the ice does not replace was left running under it (SMALL's first glacier: 73 faces where there had
            // been none); and a frozen fall lays ice there, and air under its lip, which a riffle ran into and then down
            // over the frozen pool's snow (SMALL's first frozen fall).
            if(banks) continue;
            if(!chunk.getFluidState(pos.set(bx,own,bz)).isSourceOfType(net.minecraft.world.level.material.Fluids.WATER)) continue;
            // R418. A diagonal step has an inside corner with two upper sources beside its riffle. Vanilla normally turns
            // that corner into another source and walks the water sideways up the bank. The old repair replaced the whole
            // wet column with a conspicuous stone post. Keep the natural thin/falling riser here; RiverRiserFlow rejects
            // source conversion only where this same immutable water profile proves the modeled step.
            for(int y=own+1;y<=need;y++) {
                if(!chunk.getBlockState(pos.set(bx,y,bz)).isAir()) break;
                chunk.setBlockState(pos,Blocks.WATER.defaultBlockState().setValue(net.minecraft.world.level.block.LiquidBlock.LEVEL,y<need?8:1));
                chunk.getFluidTicks().schedule(new net.minecraft.world.ticks.ScheduledTick<>(
                        net.minecraft.world.level.material.Fluids.WATER,pos.immutable(),0,0));
            }
        }
    }
    /** How far under the water beside it a bank's own ground is looked for: further down is a cliff or a cave, and is
     *  not built up out of nothing. */
    private static final int BANK_REACH=6;
    /** R242: the curtain's top laid as the water it settles to, and the recess behind a tall fall; R214: a frozen fall's ice
     *  and snow in place of its water (FallBlocks). A code below zero leaves the block the ordinary rule laid. */
    private void layFall(ChunkAccess chunk,BlockPos.MutableBlockPos pos,int bx,int bz) {
        var fall=FallBlocks.of(model(),bx,bz);
        if(fall==null) return;
        for(int y=Math.max(getMinY()+6,fall.lo());y<=Math.min(topY(),fall.hi());y++) {
            int code=fall.at(y);
            if(code<0) continue;
            pos.set(bx,y,bz);var old=chunk.getBlockState(pos);
            BlockState state=switch(code) {
                case FallBlocks.AIR -> Blocks.AIR.defaultBlockState();
                case FallBlocks.ROCK -> old.isAir()||!old.getFluidState().isEmpty()?Blocks.STONE.defaultBlockState():old;
                case FallBlocks.SOURCE -> Blocks.WATER.defaultBlockState();
                case FallBlocks.FALL -> Blocks.WATER.defaultBlockState().setValue(net.minecraft.world.level.block.LiquidBlock.LEVEL,8);
                case FallBlocks.ICE -> Blocks.ICE.defaultBlockState();
                case FallBlocks.PACKED_ICE -> Blocks.PACKED_ICE.defaultBlockState();
                case FallBlocks.BLUE_ICE -> Blocks.BLUE_ICE.defaultBlockState();
                case FallBlocks.SNOW_BLOCK -> Blocks.SNOW_BLOCK.defaultBlockState();
                case FallBlocks.POWDER_SNOW -> Blocks.POWDER_SNOW.defaultBlockState();
                default -> code>FallBlocks.SNOW
                        ?Blocks.SNOW.defaultBlockState().setValue(net.minecraft.world.level.block.SnowLayerBlock.LAYERS,Math.clamp(code-FallBlocks.SNOW,1,8))
                        :Blocks.WATER.defaultBlockState().setValue(net.minecraft.world.level.block.LiquidBlock.LEVEL,8-(code-FallBlocks.FLOW));
            };
            if(state!=old) chunk.setBlockState(pos,state);
            if(code==FallBlocks.FALL||FallBlocks.water(code)&&code>FallBlocks.FLOW) chunk.getFluidTicks().schedule(new net.minecraft.world.ticks.ScheduledTick<>(
                    net.minecraft.world.level.material.Fluids.WATER,pos.immutable(),0,0));
        }
    }
    /** One cave system's carve into the chunk, for the registry's order: each is gated by whether this source names its biome,
     *  as it was when the calls stood in a row, and by the registry's own {@code touches} where it has one. */
    private void carve(CaveRegistry.Type type,ChunkAccess chunk) {
        switch(type) {
            case BLUE_HOLE -> {if(planetBiomes.hasBlueHoles()) carveBlueHoles(chunk);}
            case BRINE_POOL -> {if(planetBiomes.hasBrinePools()) carveBrinePools(chunk);}
            case CAVE_RIVER -> carveCaveRivers(chunk);
            case RIVER_CAVERN -> carveRiverCaverns(chunk);
            case RIVER_CASCADE -> carveRiverCascades(chunk);
            case RIVER_SUMP_AIR_BELL -> carveRiverSumpAirBells(chunk);
            case RIVER_ENTRENCHED_MEANDER -> carveRiverEntrenchedMeanders(chunk);
            case LOST_WORLD -> carveLostWorlds(chunk);
            case TIANKENG -> {if(planetBiomes.hasTiankeng()) carveTiankeng(chunk);}
            case SOLVER -> carveSolver(chunk);
            case INTERLEVEL_AVEN -> carveInterlevelAvens(chunk);
            case TOWER_KARST -> {if(planetBiomes.hasTowerKarst()) carveTowerKarst(chunk);}
            case ANCHIALINE -> {if(planetBiomes.hasAnchialineCaves()) carveAnchialine(chunk);}
            case CRYSTAL_CAVE -> {if(planetBiomes.hasCrystalCaves()) carveCrystalCaves(chunk);}
            case MERCURY_CAVE -> {if(planetBiomes.hasMercuryCaves()) carveMercuryCaves(chunk);}
            case SALT_CAVE -> {if(planetBiomes.hasSaltCaves()) carveSaltCaves(chunk);}
            case SLOT_CANYON -> {if(planetBiomes.hasSlotCanyon()) carveSlotCanyons(chunk);}
            case TALUS_CAVE -> carveMechanical(chunk,MechanicalCaves.Type.TALUS,type);
            case CREVICE_CAVE -> carveMechanical(chunk,MechanicalCaves.Type.CREVICE,type);
            case SANDSTONE_CAVE -> carveSandstoneCaves(chunk);
            case HYPOGENE_CAVE -> carveHypogeneCaves(chunk);
            case TRAVERTINE_CAVE -> carveTravertineCaves(chunk);
            case ROCK_ARCH -> carveRockArches(chunk);
            case SEA_CAVE -> carveSeaCaves(chunk);
            case SEA_CAVE_EXTENSION -> carveSeaCaveExtensions(chunk);
            case FLANK_MARGIN_CAVE -> carveFlankMarginCaves(chunk);
            default -> throw new IllegalStateException(type+" has no carve stage");
        }
    }
    /** Whether the registry says a system reaches the chunk whose north-west block is (minX, minZ). */
    private boolean reaches(CaveRegistry.Type type,int minX,int minZ) {return CaveRegistry.of(ready().model).touches(type,minX,minZ);}
    /** R198. Cuts the cave rivers into the chunk: {@link CaveRivers.Column#at} decides every block and this only
     *  turns its codes into block states, so the offline probes read the same rule.
     *
     *  After the surface water, not before, and that order is load-bearing. The river pass above rewrites every
     *  column within two and a half channel widths of a surface channel to the model's exact envelope, filling air
     *  below the bed with rock -- which is precisely the ground a resurgence has to cut through to reach the river
     *  it pours into. Run first, the mouth of every cave river was filled back in by the river it was graded to.
     *  The carve never touches a column the model holds water in, so nothing here can move a surface river.
     *
     *  Rock laid to hold water in, and the walls of the passage, are painted from the region's stratigraphy (R199):
     *  the passage is limestone because the column it is cut in is, and below the surface builder's cover band the
     *  walls would otherwise be vanilla's undifferentiated stone. */
    private void carveCaveRivers(ChunkAccess chunk) {
        var r=ready();var caves=r.model.caveRivers();var pos=new BlockPos.MutableBlockPos();
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int bx=minX+x,bz=minZ+z;
            var column=caves.column(bx,bz);
            if(column==null||!column.carves()) continue;
            Lithology.Profile profile=null;Geology.Province province=null;Deposits.MarbleColumn marble=null;
            for(int y=Math.max(getMinY()+6,column.minY),top=Math.min(topY(),column.maxY);y<=top;y++) {
                var code=column.at(y);
                if(code==CaveRivers.Block.KEEP) continue;
                pos.set(bx,y,bz);var old=chunk.getBlockState(pos);
                switch(code) {
                    case AIR -> {if(!old.isAir()) chunk.setBlockState(pos,Blocks.AIR.defaultBlockState());}
                    case WATER -> {if(!old.is(Blocks.WATER)||!old.getFluidState().isSource()) chunk.setBlockState(pos,Blocks.WATER.defaultBlockState());}
                    case FALLING -> {
                        chunk.setBlockState(pos,Blocks.WATER.defaultBlockState().setValue(net.minecraft.world.level.block.LiquidBlock.LEVEL,8));
                        chunk.getFluidTicks().schedule(new net.minecraft.world.ticks.ScheduledTick<>(net.minecraft.world.level.material.Fluids.WATER,pos.immutable(),0,0));
                    }
                    case RIM -> chunk.setBlockState(pos,Blocks.CALCITE.defaultBlockState());
                    case CLAY -> chunk.setBlockState(pos,Blocks.CLAY.defaultBlockState());
                    case GRAVEL -> chunk.setBlockState(pos,Blocks.GRAVEL.defaultBlockState());
                    case SEAL,WALL -> {
                        boolean open=old.isAir()||!old.getFluidState().isEmpty();
                        boolean stone=old.is(net.minecraft.tags.BlockTags.BASE_STONE_OVERWORLD);
                        if(code==CaveRivers.Block.WALL&&old.isAir()||!open&&!stone) continue;
                        if(profile==null) {profile=r.model.lithology.profile(bx,bz);province=rockStrata?r.model.geology.at(bx,bz):null;marble=Deposits.of(r.model).marbleColumn(bx,bz);}
                        var rock=r.materials.lithology(profile.at(y),province,rockStrata&&RockFamily.expandedBed(profile,y),marble,r.model.seed,bx,y,bz);
                        if(rock!=old) chunk.setBlockState(pos,rock);
                    }
                    default -> {}
                }
            }
        }
    }
    private void carveRiverCaverns(ChunkAccess chunk) {
        var r=ready();var features=RiverCaveFeatures.of(r.model);
        int x0=chunk.getPos().getMinBlockX(),z0=chunk.getPos().getMinBlockZ();
        if(!features.touches(x0,z0)) return;
        var pos=new BlockPos.MutableBlockPos();var rock=rock(r,pos);
        RiverCaveFeatureBlocks.carve(features,x0,z0,getMinY()+6,topY(),rock::at,(x,y,z)->false,new RiverCaveFeatureBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {
                chunk.setBlockState(pos.set(x,y,z),state);
                if(state.is(Blocks.WATER)&&!state.getFluidState().isSource())
                    chunk.getFluidTicks().schedule(new net.minecraft.world.ticks.ScheduledTick<>(net.minecraft.world.level.material.Fluids.WATER,pos.immutable(),0,0));
            }
        });
        RiverCaveDeltaBlocks.place(RiverCaveDeltas.of(r.model),x0,z0,getMinY()+6,topY(),(x,y,z)->false,new RiverCaveDeltaBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {chunk.setBlockState(pos.set(x,y,z),state);}
        });
    }
    /** PLAN-subsurface L5. Carves the speleogenesis solver's passages into the chunk ({@link SolverBlocks#carve}): the air of every passage the
     *  solver drew through it, its water from the head, an entrance at each opening and the rim and seals that keep water off air. After the
     *  surface water and earlier geological caves (the passages may overlap them, with seals against their air), before the surface pass, so the
     *  pass finds an entrance's floor as its ground. River caverns carve after this pass and own intersections, including their shell.
     *  The chunk gate is {@link SolverCarve#touches}; a chunk no passage reaches costs a bin lookup. */
    private void carveSolver(ChunkAccess chunk) {
        var r=ready();var carve=SolverCarve.of(r.model);
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        if(!carve.touches(minX,minZ)) return;
        var pos=new BlockPos.MutableBlockPos();
        var rock=rock(r,pos);
        SolverBlocks.carve(carve,minX,minZ,getMinY()+6,topY(),rock::at,new SolverBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {chunk.setBlockState(pos.set(x,y,z),state);}
        });
    }

    /** Later carve/build ownership is resolved once per chunk, including solid rims as well as hollow cells. */
    private java.util.List<CaveRegistry.System> laterCaves(CaveRegistry registry,CaveRegistry.Type current,int minX,int minZ) {
        var later=new java.util.ArrayList<CaveRegistry.System>();boolean after=false;
        for(var system:registry.systems()) {
            var type=system.type();
            if(type==current) {after=true;continue;}
            if(!after) continue;
            if((type==CaveRegistry.Type.LAVA_TUBE||type==CaveRegistry.Type.LAVA_INFLATION||type==CaveRegistry.Type.LAVA_COLLAPSE_PIT)&&!planetBiomes.hasLavaTubes()) continue;
            if(type==CaveRegistry.Type.GLACIER_CAVE&&(!planetBiomes.hasGlaciers()
                    ||GlacierReach.nearby(registry.model(),minX,minZ)==null)) continue;
            if(type==CaveRegistry.Type.STEAM_CAVE&&!planetBiomes.hasGeyserBasins()) continue;
            if(system.measurable()&&system.touches(minX,minZ)) later.add(system);
        }
        return later;
    }
    private static boolean ownedBy(java.util.List<CaveRegistry.System> systems,int x,int y,int z) {
        for(var system:systems) if(system.owns(x,y,z)) return true;
        return false;
    }
    private void carveSandstoneCaves(ChunkAccess chunk) {
        var r=ready();var caves=SandstoneCaves.of(r.model);
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        if(!caves.touches(minX,minZ)) return;
        var earlier=new java.util.ArrayList<CaveRegistry.System>();var registry=CaveRegistry.of(r.model);
        for(var type:CaveRegistry.CARVE_ORDER) {
            if(type==CaveRegistry.Type.SANDSTONE_CAVE) break;
            var system=registry.system(type);if(system.measurable()&&system.touches(minX,minZ)) earlier.add(system);
        }
        var pos=new BlockPos.MutableBlockPos();var rock=rock(r,pos);
        SandstoneCaveBlocks.carve(caves,minX,minZ,getMinY()+6,topY(),rock::at,
                (x,y,z)->{for(var system:earlier) if(system.hollow(x,y,z)) return true;return false;},new SandstoneCaveBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {chunk.setBlockState(pos.set(x,y,z),state);}
        });
    }

    private void carveRockArches(ChunkAccess chunk) {
        var r=ready();var caves=r.rockArches.get();
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        if(!caves.touches(minX,minZ)) return;
        var earlier=new java.util.ArrayList<CaveRegistry.System>();var registry=CaveRegistry.of(r.model);
        for(var type:CaveRegistry.CARVE_ORDER) {
            if(type==CaveRegistry.Type.ROCK_ARCH) break;
            var system=registry.system(type);if(system.measurable()&&system.touches(minX,minZ)) earlier.add(system);
        }
        var pos=new BlockPos.MutableBlockPos();var rock=rock(r,pos);
        RockArchBlocks.carve(caves,minX,minZ,getMinY()+6,topY(),rock::at,
                (x,y,z)->{for(var system:earlier) if(system.hollow(x,y,z)) return true;return false;},new RockArchBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {chunk.setBlockState(pos.set(x,y,z),state);}
        });
    }

    private void carveSeaCaves(ChunkAccess chunk) {
        var r=ready();var caves=SeaCaves.of(r.model);
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        if(!caves.touches(minX,minZ)) return;
        var pos=new BlockPos.MutableBlockPos();var rock=rock(r,pos);
        SeaCaveBlocks.carve(caves,minX,minZ,getMinY()+6,topY(),rock::at,new SeaCaveBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {chunk.setBlockState(pos.set(x,y,z),state);}
        });
    }

    private void carveSeaCaveExtensions(ChunkAccess chunk) {
        var r=ready();var caves=SeaCaveExtensions.of(r.model);
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        if(!caves.touches(minX,minZ)) return;
        var pos=new BlockPos.MutableBlockPos();var rock=rock(r,pos);
        SeaCaveExtensionBlocks.carve(caves,minX,minZ,getMinY()+6,topY(),rock::at,(x,y,z)->false,
                new SeaCaveExtensionBlocks.Store() {
                    @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
                    @Override public void set(int x,int y,int z,BlockState state) {chunk.setBlockState(pos.set(x,y,z),state);}
                });
    }

    private void carveFlankMarginCaves(ChunkAccess chunk) {
        var r=ready();var caves=r.flankMargin.get();
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        if(!caves.touches(minX,minZ)) return;
        var pos=new BlockPos.MutableBlockPos();var rock=rock(r,pos);
        FlankMarginCaveBlocks.carve(caves,minX,minZ,getMinY()+6,topY(),rock::at,new FlankMarginCaveBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {chunk.setBlockState(pos.set(x,y,z),state);}
        });
    }

    private void buildGlacierCaves(ChunkAccess chunk,Runtime r) {
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        var ice=GlacierReach.nearby(r.model,minX,minZ);
        if(ice==null||!ice.caves().touches(minX,minZ)&&!ice.branches().touches(minX,minZ)) return;
        var pos=new BlockPos.MutableBlockPos();var rock=rock(r,pos);
        GlacierCaveBlocks.carveComposite(ice.caves(),ice.branches(),minX,minZ,getMinY()+6,topY(),rock::at,new GlacierCaveBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {chunk.setBlockState(pos.set(x,y,z),state);}
        },(x,y,z)->false);
    }

    private void carveHypogeneCaves(ChunkAccess chunk) {
        var r=ready();var caves=HypogeneCaves.of(r.model);
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        if(!caves.touches(minX,minZ)) return;
        var pos=new BlockPos.MutableBlockPos();var rock=rock(r,pos);
        HypogeneCaveBlocks.carve(caves,minX,minZ,getMinY()+6,topY(),rock::at,new HypogeneCaveBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {chunk.setBlockState(pos.set(x,y,z),state);}
        });
    }

    private void carveTravertineCaves(ChunkAccess chunk) {
        var r=ready();var caves=TravertineCaves.of(r.model);
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        if(!caves.touches(minX,minZ)) return;
        var pos=new BlockPos.MutableBlockPos();var rock=rock(r,pos);
        TravertineCaveBlocks.carve(caves,minX,minZ,getMinY()+6,topY(),rock::at,new TravertineCaveBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {chunk.setBlockState(pos.set(x,y,z),state);}
        },(x,y,z)->false);
    }

    // Registry touches uses Core's exact local proposals until the full cave index exists. Do not
    // build the planet-wide index merely to reject an empty chunk on its first terrain pass.
    private static CaveRegistry.Type mechanicalType(MechanicalCaves.Type family) {
        return switch(family) {
            case TALUS -> CaveRegistry.Type.TALUS_CAVE;
            case CREVICE -> CaveRegistry.Type.CREVICE_CAVE;
        };
    }

    /** forEachShielded also protects a wall in this chunk when the void is across a face.
     *  Only cardinal neighbours can contribute a cell from its one-block shell. */
    static boolean mechanicalShieldReaches(CaveRegistry.System system,int x,int z) {
        return system.touches(x,z)||system.touches(x-16,z)||system.touches(x+16,z)
                ||system.touches(x,z-16)||system.touches(x,z+16);
    }

    private void carveMechanical(ChunkAccess chunk,MechanicalCaves.Type family,CaveRegistry.Type type) {
        var r=ready();var registry=CaveRegistry.of(r.model);
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        if(!registry.touches(type,minX,minZ)) return;
        var caves=MechanicalCaves.of(r.model);var earlier=new java.util.ArrayList<CaveRegistry.System>();
        for(var before:CaveRegistry.CARVE_ORDER) {
            if(before==type) break;
            var system=registry.system(before);if(system.measurable()&&system.touches(minX,minZ)) earlier.add(system);
        }
        var pos=new BlockPos.MutableBlockPos();var rock=rock(r,pos);
        MechanicalCaveBlocks.carve(caves,family,minX,minZ,getMinY()+6,topY(),rock::at,
                (x,y,z)->{for(var system:earlier) if(system.hollow(x,y,z)) return true;return false;},new MechanicalCaveBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {chunk.setBlockState(pos.set(x,y,z),state);}
        });
    }
    /** R209. Lays the crystal chambers into the chunk ({@link CrystalCaveBlocks#carve}) from each chamber's precomputed codes:
     *  its air, its selenite and clusters, and round it fluid turned to rock and stone repainted as the host rock, painted from
     *  the region's stratigraphy as the cave rivers' walls are. After the surface water and the cave rivers, which a chamber is
     *  sited clear of, and before the heightmaps are primed. A chunk no chamber's box reaches costs one bin lookup. */
    private void carveCrystalCaves(ChunkAccess chunk) {
        var r=ready();var caves=CrystalCaves.of(r.model);
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        if(!reaches(CaveRegistry.Type.CRYSTAL_CAVE,minX,minZ)) return;
        var pos=new BlockPos.MutableBlockPos();
        var rock=new CrystalCaveBlocks.Rock() {
            int x=Integer.MIN_VALUE,z;Lithology.Profile profile;Geology.Province province;Deposits.MarbleColumn marble;
            @Override public BlockState at(int bx,int y,int bz) {
                if(bx!=x||bz!=z) {x=bx;z=bz;profile=r.model.lithology.profile(bx,bz);province=rockStrata?r.model.geology.at(bx,bz):null;marble=Deposits.of(r.model).marbleColumn(bx,bz);}
                return r.materials.lithology(profile.at(y),province,rockStrata&&RockFamily.expandedBed(profile,y),marble,r.model.seed,bx,y,bz);
            }
        };
        CrystalCaveBlocks.carve(caves,minX,minZ,getMinY()+6,topY(),rock,new CrystalCaveBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {chunk.setBlockState(pos.set(x,y,z),state);}
        });
    }
    /** Lays the cinnabar/redstone shell and the preflighted, supported mercury basin of each authored gallery. */
    private void carveMercuryCaves(ChunkAccess chunk) {
        var caves=MercuryCaves.of(ready().model);
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        if(!reaches(CaveRegistry.Type.MERCURY_CAVE,minX,minZ))return;
        var pos=new BlockPos.MutableBlockPos();
        MercuryCaveDecoration.carve(caves,minX,minZ,getMinY()+6,topY(),new MercuryCaveDecoration.Store() {
            @Override public BlockState get(int x,int y,int z){return chunk.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state){chunk.setBlockState(pos.set(x,y,z),state);}
        });
    }
    /** R213. Lays the salt caves into the chunk ({@link SaltCaveBlocks#carve}) from each cave's precomputed codes: its air and brine;
     *  round it, the bedded salt laid over whatever the world had, a noise cave's air left open; the floor's crust, the pools' rims,
     *  flowstone, breakdown, stalactites and crystals. After the surface water, the cave rivers, the crystal chambers and the ice
     *  caves, all of which the siting keeps clear, and before the heightmaps are primed. A chunk no cave's box reaches costs one
     *  bin lookup. */
    private void carveSaltCaves(ChunkAccess chunk) {
        var r=ready();var caves=SaltCaves.of(r.model);
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        if(!reaches(CaveRegistry.Type.SALT_CAVE,minX,minZ)) return;
        var pos=new BlockPos.MutableBlockPos();
        SaltCaveBlocks.carve(caves,minX,minZ,getMinY()+6,topY(),new SaltCaveBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {chunk.setBlockState(pos.set(x,y,z),state);}
        });
    }
    /** R207. Cuts the blue holes into the chunk ({@link BlueHoleBlocks#carve}): water in the hole and rock round it wherever
     *  the fill left air, fluid or loose sediment over the water, so the hole holds its water. After the surface water, like
     *  the cave rivers, and before the heightmaps are primed, so the surface pass finds the hole's floor as its ground. */
    private void carveBlueHoles(ChunkAccess chunk) {
        var r=ready();var pos=new BlockPos.MutableBlockPos();
        BlueHoleBlocks.carve(BlueHoles.of(r.model),chunk.getPos().getMinBlockX(),chunk.getPos().getMinBlockZ(),getMinY()+6,topY(),
                config.seaLevel(),Blocks.STONE.defaultBlockState(),store(chunk,pos));
    }
    /** R217. Lays the brine pools into the chunk ({@link BrinePoolBlocks#carve}): the collapse bowl cut into the sea floor, brine
     *  to its surface, and rock laid on the first blocks of shore wherever the fill left the ground under that surface. After
     *  the surface water and before the heightmaps are primed, so the surface pass finds the bowl's floor under the brine (which
     *  blocks no motion) and lays the sea floor's sediment on it. A chunk no pool's window reaches costs one bin lookup. */
    private void carveBrinePools(ChunkAccess chunk) {
        var r=ready();var pos=new BlockPos.MutableBlockPos();
        BrinePoolBlocks.carve(BrinePools.of(r.model),chunk.getPos().getMinBlockX(),chunk.getPos().getMinBlockZ(),getMinY()+6,topY(),
                config.seaLevel(),Blocks.STONE.defaultBlockState(),new BrinePoolBlocks.Store() {
                    @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
                    @Override public void set(int x,int y,int z,BlockState state) {chunk.setBlockState(pos.set(x,y,z),state);}
                });
    }
    /** R217. Dresses the brine pools' shores after the surface pass ({@link BrinePoolBlocks#dress}): carbonate or halite crust
     *  on the sediment the pass laid, halite on a saturated pool's floor, and seep mussels at the brine's edge. */
    private void dressBrinePools(ChunkAccess chunk) {
        var r=ready();var pos=new BlockPos.MutableBlockPos();
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        BrinePoolBlocks.dress(BrinePools.of(r.model),minX,minZ,getMinY()+6,topY(),
                (bx,bz)->Heights.top(chunk,Heightmap.Types.OCEAN_FLOOR_WG,bx-minX,bz-minZ),new BrinePoolBlocks.Store() {
                    @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
                    @Override public void set(int x,int y,int z,BlockState state) {chunk.setBlockState(pos.set(x,y,z),state);}
                });
    }
    /** R207. Dresses the blue holes after the surface pass ({@link BlueHoleBlocks#dress}). The wall is the carbonate platform
     *  the hole was dissolved into, bedded limestone and calcite on the region's own beds; the floor and ledges take the
     *  sediment the surface pass lays on the bank round the hole, with its R228 sand. The palette reads a column's profile and
     *  sediment once, not per block. */
    private void dressBlueHoles(ChunkAccess chunk,Runtime r) {
        var pos=new BlockPos.MutableBlockPos();int sea=config.seaLevel();long seed=r.model.seed;
        var palette=new BlueHoleBlocks.Palette() {
            int x=Integer.MIN_VALUE,z;Lithology.Profile profile;Geology.Province province;Deposits.MarbleColumn marble;BlockState floor;
            private void at(int bx,int bz) {
                if(bx==x&&bz==z) return;
                x=bx;z=bz;profile=r.model.lithology.profile(bx,bz);province=rockStrata?r.model.geology.at(bx,bz):null;
                marble=Deposits.of(r.model).marbleColumn(bx,bz);floor=null;
            }
            @Override public BlockState wall(int bx,int y,int bz) {
                at(bx,bz);
                // Blue holes prescribe a carbonate wall, but the contact override still needs the original actual bed.
                return r.materials.lithology(Lithology.Unit.LIMESTONE,province,rockStrata&&BlueHoles.limestoneBed(seed,profile,y),
                        marble!=null&&marble.marbleAt(y)?marble:null,seed,bx,y,bz);
            }
            @Override public BlockState floor(int bx,int y,int bz) {
                at(bx,bz);
                if(floor==null) {
                    var s=r.model.column(bx,bz);
                    floor=r.materials.sediment(Shores.sediment(r.model,bx,bz,s),profile.at(y),province,rockStrata&&RockFamily.expandedBed(profile,y),seed,bx,y,bz);
                    if(floor.is(Blocks.SAND)) floor=WorldgenContent.sand(GroundCover.sand(r.surface.sands(),sea,bx,bz,s)).defaultBlockState();
                }
                return floor;
            }
        };
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        BlueHoleBlocks.dress(BlueHoles.of(r.model),seed,minX,minZ,getMinY()+6,topY(),
                (bx,bz)->Heights.top(chunk,Heightmap.Types.OCEAN_FLOOR_WG,bx-minX,bz-minZ),palette,store(chunk,pos));
    }
    /** R208. Builds the stone forests after the surface pass ({@link StoneForestBlocks#build}): pinnacles from the ground the
     *  pass left, rooted in rock where it laid soil, slots cut down to a soil floor with ferns, moss and vines. The rock is the
     *  region's own beds painted as the surface pass paints them (R177), under a grey weathered rind. After the pass, not
     *  before, so the soil and strata it lays round the field are the ones the build meets; before the carvers and features,
     *  which the mask and the heightmaps then see. The palette reads a column's profile once, not per block. */
    private void buildStoneForests(ChunkAccess chunk,Runtime r) {
        var pos=new BlockPos.MutableBlockPos();long seed=r.model.seed;
        var palette=new StoneForestBlocks.Palette() {
            int x=Integer.MIN_VALUE,z;Lithology.Profile profile;Geology.Province province;Deposits.MarbleColumn marble;
            @Override public BlockState rock(int bx,int y,int bz) {
                if(bx!=x||bz!=z) {x=bx;z=bz;profile=r.model.lithology.profile(bx,bz);province=rockStrata?r.model.geology.at(bx,bz):null;marble=Deposits.of(r.model).marbleColumn(bx,bz);}
                return r.materials.lithology(profile.at(y),province,rockStrata&&RockFamily.expandedBed(profile,y),marble,seed,bx,y,bz);
            }
        };
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        var store=new StoneForestBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {chunk.setBlockState(pos.set(x,y,z),state);}
        };
        StoneForestBlocks.build(StoneForests.of(r.model),minX,minZ,getMinY()+6,topY(),
                (bx,bz)->Heights.top(chunk,Heightmap.Types.OCEAN_FLOOR_WG,bx-minX,bz-minZ),palette,store);
    }
    /** R223. Lays the patterned ground and its pingos after the surface pass ({@link PatternedGroundBlocks#build}): the
     *  mounds first, then the frost network over the ground round them, the snow drifted into its troughs and the sedge on
     *  what the snow leaves bare. After the pass for the stone forests' reason, before the carvers (masked under every
     *  mound) and the features. A chunk no field reaches costs one bin lookup. */
    private void buildPatternedGround(ChunkAccess chunk,Runtime r) {
        var pos=new BlockPos.MutableBlockPos();
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        if(!PatternedReach.possible(r.model,minX,minZ)) return;
        PatternedGroundBlocks.build(PatternedGround.of(r.model),r.model.seed,minX,minZ,getMinY()+6,topY(),
                (bx,bz)->Heights.top(chunk,Heightmap.Types.OCEAN_FLOOR_WG,bx-minX,bz-minZ),new PatternedGroundBlocks.Store() {
                    @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
                    @Override public void set(int x,int y,int z,BlockState state) {chunk.setBlockState(pos.set(x,y,z),state);}
                });
    }
    /** R394. Lays the thermokarst after the surface pass ({@link ThermokarstBlocks#build}): the settled ground, the
     *  alases with their mud floors and thaw lakes, the collapsing banks and the open ice faces in them, and the
     *  drunken forest standing over the lot. After the pass, so the thaw turns over the soil the pass laid rather than
     *  being dressed by it; before the carvers, which are masked over every column it builds and every tree it stands,
     *  and before the features, which then see its surface as the ground. A chunk no field reaches costs one bin
     *  lookup. */
    private void buildThermokarst(ChunkAccess chunk,Runtime r) {
        var karst=Thermokarst.of(r.model);
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        if(!karst.touches(minX,minZ)) return;
        var pos=new BlockPos.MutableBlockPos();
        ThermokarstBlocks.build(karst,r.model.seed,minX,minZ,getMinY()+6,topY(),
                (bx,bz)->Heights.top(chunk,Heightmap.Types.OCEAN_FLOOR_WG,bx-minX,bz-minZ),new ThermokarstBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {chunk.setBlockState(pos.set(x,y,z),state);}
        });
    }
    /** R391. Lays the prairie potholes after the surface pass ({@link PrairiePotholeBlocks#build}): the knob-and-kettle
     *  swell of the drift, the kettle hollows cut into it, the mud floors, the water at the year's mean, the bulrush
     *  ring round each pond, the prairie over the rest and the erratics standing on it. After the pass, before the
     *  carvers, which are masked over every column it builds, and before the features. A chunk no field reaches costs
     *  one bin lookup. */
    private void buildPrairiePotholes(ChunkAccess chunk,Runtime r) {
        var potholes=PrairiePotholes.of(r.model);
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        if(!potholes.touches(minX,minZ)) return;
        var pos=new BlockPos.MutableBlockPos();
        PrairiePotholeBlocks.build(potholes,r.model.seed,minX,minZ,getMinY()+6,topY(),
                (bx,bz)->Heights.top(chunk,Heightmap.Types.OCEAN_FLOOR_WG,bx-minX,bz-minZ),new PrairiePotholeBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {chunk.setBlockState(pos.set(x,y,z),state);}
        });
    }
    /** R274. Lays the termite mounds after the surface pass ({@link TermiteMoundBlocks#build}): the spires from the
     *  finished ground up to their own level crests, the comb in the base of the big ones, and the richer soil and the
     *  taller grass of the apron round their feet. After the pass for the stone forests' reason, before the carvers
     *  (masked under every mound) and the features.
     *
     *  There is NO biome gate on it, unlike every other landform here, and that is R274's own instruction: the mounds
     *  are "placed inside the existing hot dry grassland and savanna biomes rather than as a biome of its own", so
     *  there is no {@code hasX()} to ask. What keeps the other ninety-odd per cent of a planet free of it instead is
     *  {@link TermiteMounds#touches}, which is a handful of coarse-cell array reads and no column at all. */
    private void buildTermiteMounds(ChunkAccess chunk,Runtime r) {
        var pos=new BlockPos.MutableBlockPos();
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        TermiteMoundBlocks.build(TermiteMounds.of(r.model),r.model.seed,minX,minZ,getMinY()+6,topY(),
                (bx,bz)->Heights.top(chunk,Heightmap.Types.OCEAN_FLOOR_WG,bx-minX,bz-minZ),new TermiteMoundBlocks.Store() {
                    @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
                    @Override public void set(int x,int y,int z,BlockState state) {chunk.setBlockState(pos.set(x,y,z),state);}
                    // TM-5. A chunk still being generated makes no block entity of its own for a block set into it (as the
                    // beaver lodge's, buildBeaverColonies), so the nest's is made here with its starting count of 3, a
                    // constant, and goes into the world with the chunk. No random, no neighbour, no order.
                    @Override public void nest(int x,int y,int z,net.minecraft.core.Direction facing) {
                        var at=new BlockPos(x,y,z);
                        chunk.setBlockState(at,WorldgenContent.TERMITE_NEST.defaultBlockState().setValue(TermiteNestBlock.FACING,facing));
                        chunk.setBlockEntity(new TermiteNestBlockEntity(at,chunk.getBlockState(at)));
                    }
                });
    }
    /** R224. Builds the mud volcano fields after the surface pass ({@link MudVolcanoBlocks#build}): the field's ground dressed
     *  in dried crust, mud and clay, the cones, mounds and pools laid from the ground up, the mud standing in every crater and
     *  the tongues draped down the flanks. After the pass for the stone forests' reason, before the carvers (masked under
     *  every edifice) and the features. A chunk no field reaches costs one bin lookup. */
    private void buildMudVolcanoes(ChunkAccess chunk,Runtime r) {
        var pos=new BlockPos.MutableBlockPos();
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        MudVolcanoBlocks.build(MudVolcanoes.of(r.model),r.model.seed,minX,minZ,getMinY()+6,topY(),
                (bx,bz)->Heights.top(chunk,Heightmap.Types.OCEAN_FLOOR_WG,bx-minX,bz-minZ),new MudVolcanoBlocks.Store() {
                    @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
                    @Override public void set(int x,int y,int z,BlockState state) {chunk.setBlockState(pos.set(x,y,z),state);}
                });
    }
    /** R268. Cuts the tiankeng into the chunk ({@link TiankengBlocks#carve}): the pit's air over its breakdown floor, and rock
     *  round the whole of it wherever the fill left fluid or a void, so no aquifer pocket pours out of a wall a hundred blocks
     *  over the floor.
     *
     *  AFTER the cave rivers, not before, and that order is load-bearing: the river's own carve lays its water, its bed and the
     *  rock that holds them, and the pit is the roof over that passage taken away. Run first, the river would have sealed the
     *  pit's floor back over its own stream. The river's WALL code never fills air, so nothing it does afterwards could refill
     *  the pit either way; the pit's own carve leaves the channel alone by rule ({@link Tiankengs.Column#carve}).
     *
     *  Rock laid round the pit, and the breakdown of its floor, is painted from the region's stratigraphy as the cave rivers'
     *  walls are (R199): a tiankeng stands in carbonate, and its wall is that carbonate bed by bed. */
    private void carveTiankeng(ChunkAccess chunk) {
        var r=ready();var pits=Tiankengs.of(r.model);
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        if(!reaches(CaveRegistry.Type.TIANKENG,minX,minZ)) return;
        var pos=new BlockPos.MutableBlockPos();
        TiankengBlocks.carve(pits,minX,minZ,getMinY()+6,topY(),
                (bx,bz)->r.model.column(bx,bz).top(config.seaLevel()),rock(r,pos),tiankengStore(chunk,pos));
    }
    /** R268. Dresses the tiankeng after the surface pass ({@link TiankengBlocks#dress}): the bedded rock of the wall and the
     *  hanging garden on it, the cover over the breakdown floor, and the fall off the rim. After the pass, so the cover it lays
     *  on the floor is not stripped by a rule reading the plateau's own soil depth a hundred blocks above it, and before the
     *  carvers and the features, which plant the floor's forest on what this leaves. */
    private void dressTiankeng(ChunkAccess chunk,Runtime r) {
        var pits=Tiankengs.of(r.model);
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        if(!reaches(CaveRegistry.Type.TIANKENG,minX,minZ)) return;
        var pos=new BlockPos.MutableBlockPos();
        TiankengBlocks.dress(pits,minX,minZ,getMinY()+6,topY(),
                (bx,bz)->r.model.column(bx,bz).top(config.seaLevel()),rock(r,pos),tiankengStore(chunk,pos));
    }
    /** R383. Cuts the slot canyons into the chunk ({@link SlotCanyonBlocks#carve}): the corridor's air over its graded
     *  floor, the chockstones wedged across it, and rock round the whole of it wherever the fill left fluid or a void,
     *  so no aquifer pocket pours out of a wall twenty blocks over the bed.
     *
     *  AFTER the cave rivers and the tiankeng, for their reason: everything that lays its own water and its own bed
     *  runs first, and the cut is the roof over the bench taken away. A chunk no canyon reaches costs one cell lookup
     *  per corner. */
    private void carveSlotCanyons(ChunkAccess chunk) {
        var r=ready();var canyons=SlotCanyons.of(r.model);
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        if(!canyons.touches(minX,minZ)) return;
        var pos=new BlockPos.MutableBlockPos();
        SlotCanyonBlocks.carve(canyons,minX,minZ,getMinY()+6,topY(),slotRock(r,pos),slotStore(chunk,pos));
    }
    /** R383. Dresses the slot canyons after the surface pass ({@link SlotCanyonBlocks#dress}): the washed sand over the
     *  gravel of the floor, the polished band the floods reach up the wall, and the plunge pool at the foot of a
     *  chamber. After the pass, so the sand it lays on a floor twenty blocks down is not stripped by a rule reading the
     *  bench's own soil depth, and before the carvers and the features. */
    private void dressSlotCanyons(ChunkAccess chunk,Runtime r) {
        var canyons=SlotCanyons.of(r.model);
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        if(!canyons.touches(minX,minZ)) return;
        var pos=new BlockPos.MutableBlockPos();
        SlotCanyonBlocks.dress(canyons,minX,minZ,getMinY()+6,topY(),slotUnit(r),slotStore(chunk,pos));
    }
    private SlotCanyonBlocks.Rock slotRock(Runtime r,BlockPos.MutableBlockPos pos) {
        return new SlotCanyonBlocks.Rock() {
            int x=Integer.MIN_VALUE,z;Lithology.Profile profile;Geology.Province province;Deposits.MarbleColumn marble;
            @Override public BlockState at(int bx,int y,int bz) {
                if(bx!=x||bz!=z) {x=bx;z=bz;profile=r.model.lithology.profile(bx,bz);province=rockStrata?r.model.geology.at(bx,bz):null;marble=Deposits.of(r.model).marbleColumn(bx,bz);}
                return r.materials.lithology(profile.at(y),province,rockStrata&&RockFamily.expandedBed(profile,y),marble,r.model.seed,bx,y,bz);
            }
        };
    }
    private SlotCanyonBlocks.Unit slotUnit(Runtime r) {
        return new SlotCanyonBlocks.Unit() {
            int x=Integer.MIN_VALUE,z;Lithology.Profile profile;
            @Override public Lithology.Unit at(int bx,int y,int bz) {
                if(bx!=x||bz!=z) {x=bx;z=bz;profile=r.model.lithology.profile(bx,bz);}
                return profile.at(y);
            }
        };
    }
    private static SlotCanyonBlocks.Store slotStore(ChunkAccess chunk,BlockPos.MutableBlockPos pos) {
        return new SlotCanyonBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {chunk.setBlockState(pos.set(x,y,z),state);}
        };
    }
    /** R275. Cuts the anchialine caves into the chunk ({@link AnchialineBlocks#carve}): the flooded storey of a karst coast,
     *  its fresh lens, the halocline under it, the salt water under that, the air in the domes over the water, and rock
     *  sealed round the whole of it wherever the fill left a void or an aquifer's fluid.
     *
     *  AFTER the cave rivers and the tiankeng, and after the surface water the coast's own fill laid, because a system's
     *  water level IS the sea's and the two have to be the same water: run before the fill, the coastal flood would have
     *  poured into the chamber through its own roof. Its walls are painted from the region's stratigraphy as the cave
     *  rivers' are (R199): an anchialine cave stands in carbonate and its walls are that carbonate bed by bed. */
    private void carveAnchialine(ChunkAccess chunk) {
        var r=ready();var caves=AnchialineCaves.of(r.model);
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        if(!reaches(CaveRegistry.Type.ANCHIALINE,minX,minZ)) return;
        var pos=new BlockPos.MutableBlockPos();
        AnchialineBlocks.carve(caves,minX,minZ,getMinY()+6,topY(),
                (bx,bz)->(int)Math.floor(r.model.column(bx,bz).height()),anchialineRock(r,pos),anchialineStore(chunk,pos));
    }
    /** R275. Dresses the anchialine caves after the surface pass ({@link AnchialineBlocks#dress}): the bedded limestone of
     *  the walls, the silt, flowstone and breakdown of the floors, the drowned dripstone hanging in the fresh water, the
     *  root curtains that come down to it out of the air, and the vines, moss and glow lichen where a cenote lets daylight
     *  in. After the pass, so the silt it lays on the floor is not stripped by a rule reading the soil depth of the ground
     *  forty blocks over it, and before the carvers and the features. */
    private void dressAnchialine(ChunkAccess chunk,Runtime r) {
        var caves=AnchialineCaves.of(r.model);
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        if(!reaches(CaveRegistry.Type.ANCHIALINE,minX,minZ)) return;
        var pos=new BlockPos.MutableBlockPos();
        AnchialineBlocks.dress(caves,minX,minZ,getMinY()+6,topY(),
                (bx,bz)->(int)Math.floor(r.model.column(bx,bz).height()),anchialineRock(r,pos),anchialineStore(chunk,pos));
    }
    private AnchialineBlocks.Rock anchialineRock(Runtime r,BlockPos.MutableBlockPos pos) {
        return new AnchialineBlocks.Rock() {
            int x=Integer.MIN_VALUE,z;Lithology.Profile profile;Geology.Province province;Deposits.MarbleColumn marble;
            @Override public BlockState at(int bx,int y,int bz) {
                if(bx!=x||bz!=z) {x=bx;z=bz;profile=r.model.lithology.profile(bx,bz);province=rockStrata?r.model.geology.at(bx,bz):null;marble=Deposits.of(r.model).marbleColumn(bx,bz);}
                return r.materials.lithology(profile.at(y),province,rockStrata&&RockFamily.expandedBed(profile,y),marble,r.model.seed,bx,y,bz);
            }
        };
    }
    private static AnchialineBlocks.Store anchialineStore(ChunkAccess chunk,BlockPos.MutableBlockPos pos) {
        return new AnchialineBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {chunk.setBlockState(pos.set(x,y,z),state);}
        };
    }
    /** R382. Cuts the tower karst into the chunk ({@link TowerKarstBlocks#carve}): the undercut eaten into a tower's foot
     *  at the water level and the cave storey dissolved along that same level under the plain. Run with the other cave
     *  carves and before the surface pass, so the surface pass then dresses the floor of a passage the way it dresses any
     *  other ground, and so the ordinary carvers -- which are NOT masked over a tower -- meet it afterwards. That is the
     *  point: R382 asks for towers honeycombed with caves, and the planet's own cave work is what honeycombs them. */
    private void carveTowerKarst(ChunkAccess chunk) {
        var r=ready();var pos=new BlockPos.MutableBlockPos();
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        TowerKarstBlocks.carve(r.model.towerKarst,minX,minZ,getMinY()+6,topY(),new TowerKarstBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {chunk.setBlockState(pos.set(x,y,z),state);}
        });
    }
    /** R382. Dresses the tower karst after the surface pass ({@link TowerKarstBlocks#build}): the black algal band at the
     *  waterline, the soil stripped back off the sheer faces the pass would otherwise have turfed, the silt and clay of the
     *  wet hollows of the plain, the water standing in them, and the vines, lichen and dripstone. After the pass for the
     *  stone forests' reason -- the pass lays the ground and this replaces what it laid where the rule says otherwise. */
    private void buildTowerKarst(ChunkAccess chunk,Runtime r) {
        var pos=new BlockPos.MutableBlockPos();
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        TowerKarstBlocks.build(r.model.towerKarst,minX,minZ,getMinY()+6,topY(),
                (bx,bz)->Heights.top(chunk,Heightmap.Types.OCEAN_FLOOR_WG,bx-minX,bz-minZ),rock(r,pos),
                new TowerKarstBlocks.Store() {
                    @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
                    @Override public void set(int x,int y,int z,BlockState state) {chunk.setBlockState(pos.set(x,y,z),state);}
                });
    }
    private TiankengBlocks.Rock rock(Runtime r,BlockPos.MutableBlockPos pos) {
        return new TiankengBlocks.Rock() {
            int x=Integer.MIN_VALUE,z;Lithology.Profile profile;Geology.Province province;Deposits.MarbleColumn marble;
            @Override public BlockState at(int bx,int y,int bz) {
                if(bx!=x||bz!=z) {x=bx;z=bz;profile=r.model.lithology.profile(bx,bz);province=rockStrata?r.model.geology.at(bx,bz):null;marble=Deposits.of(r.model).marbleColumn(bx,bz);}
                return r.materials.lithology(profile.at(y),province,rockStrata&&RockFamily.expandedBed(profile,y),marble,r.model.seed,bx,y,bz);
            }
        };
    }
    private static TiankengBlocks.Store tiankengStore(ChunkAccess chunk,BlockPos.MutableBlockPos pos) {
        return new TiankengBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {chunk.setBlockState(pos.set(x,y,z),state);}
            @Override public void flow(int x,int y,int z) {
                chunk.getFluidTicks().schedule(new net.minecraft.world.ticks.ScheduledTick<>(
                        net.minecraft.world.level.material.Fluids.WATER,new BlockPos(x,y,z),0,0));
            }
        };
    }
    /** R270. Lays a valley glacier after the surface pass ({@link GlacierBlocks#build}): the ice over the ground it
     *  fills, the crevasses and the snout cave cut out of it, the moraines heaped beside and round it, the rock it has
     *  scoured bare with its erratics on it, the meltwater and the calved rafts. After the pass for the stone forests'
     *  reason, before the carvers (masked under every tongue) and the features. A chunk no tongue reaches costs one bin
     *  lookup. */
    private void buildGlaciers(ChunkAccess chunk,Runtime r) {
        var pos=new BlockPos.MutableBlockPos();
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        GlacierBlocks.build(Glaciers.of(r.model),r.model.seed,minX,minZ,getMinY()+6,topY(),
                (bx,bz)->Heights.top(chunk,Heightmap.Types.OCEAN_FLOOR_WG,bx-minX,bz-minZ),
                (bx,bz)->{var s=r.model.column(bx,bz);return Double.isFinite(s.water())&&s.water()>s.height()?(int)Math.floor(s.water()):Integer.MIN_VALUE;},
                (unit,bx,by,bz)->r.materials.lithology(unit,r.model.seed,bx,by,bz),new GlacierBlocks.Store() {
                    @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
                    @Override public void set(int x,int y,int z,BlockState state) {chunk.setBlockState(pos.set(x,y,z),state);}
                });
    }
    /** SURFACE-1. Lays the glacial-flour lakes' ground after the surface pass and after the glaciers whose meltwater feeds them
     *  ({@link GlacialLakeBlocks#build}): the silt bed under the water and the pale band of the bank. Every column's answer is the
     *  planet model's, so a chunk lays the same blocks whichever neighbour was generated first. A chunk no flour lake reaches
     *  costs five bitset reads. */
    private void buildGlacialLakes(ChunkAccess chunk,Runtime r) {
        var lakes=GlacialLakes.of(r.model);
        if(lakes.count()==0) return;
        var pos=new BlockPos.MutableBlockPos();
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        GlacialLakeBlocks.build(r.model,lakes,minX,minZ,getMinY()+6,topY(),
                (bx,bz)->Heights.top(chunk,Heightmap.Types.OCEAN_FLOOR_WG,bx-minX,bz-minZ),new GlacialLakeBlocks.Store() {
                    @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
                    @Override public void set(int x,int y,int z,BlockState state) {chunk.setBlockState(pos.set(x,y,z),state);}
                });
    }
    /** SURFACE-1. Lays the block fields after the surface pass and after the glaciers ({@link BlockFieldBlocks#build}): the broken-rock floor of
     *  every claimed column and the angular boulders standing on it, each a pure function of the planet and its lattice cell, so a chunk
     *  lays the same blocks whichever neighbour was generated first. A chunk no field reaches costs five reads of the cell array. */
    private void buildBlockFields(ChunkAccess chunk,Runtime r) {
        var fields=BlockFields.of(r.model);
        if(fields.cells()==0) return;
        var pos=new BlockPos.MutableBlockPos();long seed=r.model.seed;
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        var palette=new BlockFieldBlocks.Palette() {
            int x=Integer.MIN_VALUE,z;Lithology.Profile profile;
            Lithology.Profile at(int bx,int bz) {if(bx!=x||bz!=z) {x=bx;z=bz;profile=r.model.lithology.profile(bx,bz);}return profile;}
            @Override public Lithology.Unit unit(int bx,int bz) {return at(bx,bz).at(r.model.column(bx,bz).height()-4);}
            @Override public BlockState rock(Lithology.Unit unit,int bx,int y,int bz) {return r.materials.lithology(unit,seed,bx,y,bz);}
            @Override public BlockState gravel(Lithology.Unit unit) {
                var family=RockFamily.of(unit,Geology.Province.CRATON);
                return family==null?Blocks.GRAVEL.defaultBlockState():RockContent.gravel(family).defaultBlockState();
            }
        };
        BlockFieldBlocks.build(r.model,fields,minX,minZ,getMinY()+6,topY(),
                (bx,bz)->Heights.top(chunk,Heightmap.Types.OCEAN_FLOOR_WG,bx-minX,bz-minZ),palette,new BlockFieldBlocks.Store() {
                    @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
                    @Override public void set(int x,int y,int z,BlockState state) {chunk.setBlockState(pos.set(x,y,z),state);}
                });
    }
    /** SURFACE-1. Lays the stony desert after the surface pass ({@link StonyDesertBlocks#build}): the pavement of dark stones over pale ground,
     *  the dry washes cut a block into it, and the wind-faceted boulders. Every decision is a pure function of the planet and the coordinates,
     *  so a chunk lays the same blocks whichever neighbour was generated first. A chunk the desert cannot reach costs five reads of the cell array. */
    private void buildStonyDesert(ChunkAccess chunk,Runtime r) {
        var desert=StonyDesert.of(r.model);
        if(desert.cells()==0) return;
        var pos=new BlockPos.MutableBlockPos();long seed=r.model.seed;
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        var palette=new StonyDesertBlocks.Palette() {
            int x=Integer.MIN_VALUE,z;Lithology.Profile profile;
            Lithology.Profile at(int bx,int bz) {if(bx!=x||bz!=z) {x=bx;z=bz;profile=r.model.lithology.profile(bx,bz);}return profile;}
            @Override public Lithology.Unit unit(int bx,int bz) {return at(bx,bz).at(r.model.column(bx,bz).height()-4);}
            @Override public BlockState rock(Lithology.Unit unit,int bx,int y,int bz) {return r.materials.lithology(unit,seed,bx,y,bz);}
            @Override public BlockState gravel(Lithology.Unit unit) {
                var family=RockFamily.of(unit,Geology.Province.CRATON);
                return family==null?Blocks.GRAVEL.defaultBlockState():RockContent.gravel(family).defaultBlockState();
            }
        };
        StonyDesertBlocks.build(r.model,desert,minX,minZ,getMinY()+6,topY(),
                (bx,bz)->Heights.top(chunk,Heightmap.Types.OCEAN_FLOOR_WG,bx-minX,bz-minZ),palette,new StonyDesertBlocks.Store() {
                    @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
                    @Override public void set(int x,int y,int z,BlockState state) {chunk.setBlockState(pos.set(x,y,z),state);}
                },mineralBeds.rootedVentifacts());
    }
    /** SB-GS2. Lays the gale steppe after the surface pass ({@link GaleSteppeBlocks#build}): the grass combed the way the planet's wind blows,
     *  the blowouts dug into the ground with their sand lunettes on the downwind rim, and the bushes in the lunettes' lee. A column is the
     *  steppe's only where the chunk's own biome there IS gale_steppe (so no claim above it is ever overlaid), and every decision is a pure
     *  function of the planet and the coordinates. A chunk the steppe cannot reach costs five reads of the cell array. */
    private void buildGaleSteppe(ChunkAccess chunk,Runtime r) {
        var gale=GaleSteppe.of(r.model);
        if(gale.cells()==0) return;
        var pos=new BlockPos.MutableBlockPos();
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        java.util.function.IntBinaryOperator ground=(bx,bz)->Heights.top(chunk,Heightmap.Types.OCEAN_FLOOR_WG,bx-minX,bz-minZ);
        GaleSteppeBlocks.build(r.model,gale,minX,minZ,getMinY()+6,topY(),ground,
                new GaleSteppeBlocks.Claim() {
                    private boolean steppe(Holder<Biome> biome) {
                        return biome.unwrapKey().map(k->k.identifier().getPath().equals("gale_steppe")).orElse(false);
                    }
                    @Override public boolean at(int x,int z) {
                        return steppe(chunk.getBiome(x,ground.applyAsInt(x,z),z));
                    }
                    @Override public boolean tapered() {return galeSteppeRims;}
                    private BiomeManager zoom;
                    @Override public boolean shape(int x,int z) {
                        if(zoom==null) {
                            var quarts=new java.util.HashMap<Long,Holder<Biome>>();
                            zoom=new BiomeManager((qx,qy,qz)->quarts.computeIfAbsent(BlockPos.asLong(qx,qy,qz),
                                    key->planetBiomes.getNoiseBiome(qx,qy,qz,null)),BiomeManager.obfuscateSeed(r.model.seed));
                        }
                        int y=(int)Math.floor(r.model.column(x,z).height()+.5);
                        return GaleSteppeBlocks.inBand(y,h->steppe(zoom.getBiome(x,h,z)));
                    }
                },
                new GaleSteppeBlocks.Store() {
                    @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
                    @Override public void set(int x,int y,int z,BlockState state) {chunk.setBlockState(pos.set(x,y,z),state);}
                });
    }
    /** R395. Lays an ice shelf after the surface pass and after the glaciers whose seaward end it is
     *  ({@link IceShelfBlocks#build}): the plain from its keel or the sea bed to its firn, the tidal cracks and the lakes
     *  cut into it, the apron up the coast behind it, and the grounded bergs off its front. Before the carvers (masked under every column it lays) and the
     *  features. A chunk no shelf reaches costs one bin lookup. */
    private void buildIceShelves(ChunkAccess chunk,Runtime r) {
        var pos=new BlockPos.MutableBlockPos();
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        IceShelfBlocks.build(IceShelves.of(r.model),minX,minZ,getMinY()+6,topY(),config.seaLevel(),
                (bx,bz)->Heights.top(chunk,Heightmap.Types.OCEAN_FLOOR_WG,bx-minX,bz-minZ),new IceShelfBlocks.Store() {
                    @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
                    @Override public void set(int x,int y,int z,BlockState state) {chunk.setBlockState(pos.set(x,y,z),state);}
                });
    }
    private static BlueHoleBlocks.Store store(ChunkAccess chunk,BlockPos.MutableBlockPos pos) {
        return new BlueHoleBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {chunk.setBlockState(pos.set(x,y,z),state);}
        };
    }
    /** Vanilla's material rules over the chunk, on the stone the fill left only (see {@link DefaultBlockOnly}). */
    private void vanillaSurface(ChunkAccess chunk,NoiseChunk noise,Set<Holder<Biome>> possibleBiomes,Runtime r) {
        if(SharedConstants.debugVoidTerrain(chunk.getPos())||SharedConstants.DEBUG_DISABLE_SURFACE) return;
        // 26.4 normally combines fill and material selection. Reconstruct the depth inputs AFTER
        // authored channels are placed, keeping their clay, calcite, cave shells and water intact.
        var system=r.random.materialSystem();
        var context=new MaterialRuleContext(system,r.random,noise.volume(),noise.cachingSamplers(),chunk,possibleBiomes);
        var stone=Blocks.STONE.defaultBlockState();
        var rule=new DefaultBlockOnly(r.settings.materialRule().value(),chunk,stone,r.model).compile(context);
        var pos=new BlockPos.MutableBlockPos();
        int[] tops=new int[256];
        for(int z=0;z<16;z++) for(int x=0;x<16;x++)
            tops[x+16*z]=Heights.top(chunk,Heightmap.Types.WORLD_SURFACE_WG,x,z);
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int bx=chunk.getPos().getBlockX(x),bz=chunk.getPos().getBlockZ(z),top=tops[x+16*z];
            var biome=chunk.getBiome(bx,top+1,bz);
            var column=new NoiseColumn(chunk.getMinY(),chunk.getHeight());
            for(int y=top;y>=chunk.getMinY();y--) {
                var block=chunk.getBlockState(pos.set(bx,y,bz));
                if(block.isAir()) continue;
                if(block.getFluidState().isEmpty()) column.setSolid(y);
                else column.setFluid(y,block);
            }
            if(biome.is(Biomes.ERODED_BADLANDS)) {
                system.surfaceExtensions().extendErodedBadlands(column,bx,bz);
                for(int y=column.topBlockY();y>top;y--) if(column.isSolid(y)) chunk.setBlockState(pos.set(bx,y,bz),stone);
            }
            context.updateXZ(bx,bz,tops[Math.min(x+1,15)+16*z]-tops[Math.max(x-1,0)+16*z],
                    tops[x+16*Math.min(z+1,15)]-tops[x+16*Math.max(z-1,0)]);
            int above=0,water=Integer.MIN_VALUE,bottom=Integer.MAX_VALUE;
            for(int i=column.topIndexY();i>=0;i--) {
                var block=column.getBlockForIndex(i);
                if(block==NoiseColumn.AIR) {above=0;water=Integer.MIN_VALUE;continue;}
                int y=column.blockY(i);
                if(block!=NoiseColumn.SOLID) {if(water==Integer.MIN_VALUE) water=y+1;continue;}
                if(i<=bottom) bottom=column.getCeilingBelowIndex(i);
                context.updateY(++above,i-bottom+1,water,y);
                var selected=rule.tryApply(bx,y,bz);
                if(selected!=null&&selected!=stone) {
                    chunk.setBlockState(pos.set(bx,y,bz),selected);
                    if(!selected.getFluidState().isEmpty()) chunk.markPosForPostProcessing(pos);
                }
            }
            if(biome.is(Biomes.FROZEN_OCEAN)||biome.is(Biomes.DEEP_FROZEN_OCEAN)) {
                system.surfaceExtensions().extendFrozenOcean(context.getMinSurfaceLevel(),biome.value(),new FrozenOceanColumn(getSeaLevel(),top) {
                    public BlockState getBlock(int y) {return chunk.getBlockState(pos.set(bx,y,bz));}
                    @Override void place(int y,BlockState state) {
                        if(chunk.getHeightAccessorForGeneration().isOutsideBuildHeight(y)) return;
                        chunk.setBlockState(pos.set(bx,y,bz),state);
                        if(!state.getFluidState().isEmpty()) chunk.markPosForPostProcessing(pos);
                    }
                },bx,bz,top+1);
            }
        }
    }
    /** 26.3's material system offers its rules every solid block of a column; 26.2's surface system offered them only the
     *  default block, stone, which is what the noise fill writes. Between the fill and the surface this generator lays its
     *  own blocks -- the rock under river beds, cave rivers' calcite rims, clay and walls, crystal caves, blue hole
     *  shells, waterfall recesses -- and the Overworld's rules would otherwise grass a cave floor, turn selenite to
     *  deepslate and run ore veins through them. So the rules are asked only where the block is still the default block,
     *  as they were on 26.2. Everything else the rules read (depths from the surface, water above) is unchanged. */
    private record DefaultBlockOnly(MaterialRule rule,ChunkAccess chunk,BlockState defaultBlock,PlanetModel model) implements MaterialRule {
        @Override public RuleEvaluator compile(MaterialRuleContext context) {
            var inner=rule.compile(context);var pos=new BlockPos.MutableBlockPos();
            var covers=new MountainCover.Result[256];var visited=new boolean[256];var bottom=new int[256];
            return (x,y,z)-> {
                // Frozen falls and other pre-surface features never enter the filter.
                if(chunk.getBlockState(pos.set(x,y,z))!=defaultBlock)return null;
                var selected=inner.tryApply(x,y,z);
                if(selected!=null&&selected.is(Blocks.WATER)&&context.stoneDepthAbove()==1)
                    return GroundCover.waterOnFloor(context.getBiome(),defaultBlock,selected,context.waterHeight()!=Integer.MIN_VALUE);
                // A cliff can reach deep enough to overlap an Ice Caves band. The mountain
                // snow filter must never turn the vanilla cave's packed ice back into stone.
                if(!GroundCover.frozenSurface(selected)||context.getBiome().is(Biomes.ICE_CAVES))return selected;
                int slot=(x&15)+16*(z&15);
                if(!visited[slot]) {
                    visited[slot]=true;var s=model.column(x,z);
                    var face=model.grid.facePoint(x,z);
                    if(MountainCover.eligible(s.height(),model.config.seaLevel(),model.reliefAt(face.face(),face.u(),face.v()),
                            s.water(),s.channelDistance(),s.sand())) {
                        double w=model.column(x-4,z).height(),e=model.column(x+4,z).height();
                        double n=model.column(x,z-4).height(),so=model.column(x,z+4).height();
                        double slope=MountainCover.slope(w,e,n,so),c4=(w+e+n+so)/4-s.height();
                        double c8=(model.column(x-8,z).height()+model.column(x+8,z).height()
                                +model.column(x,z-8).height()+model.column(x,z+8).height())/4-s.height();
                        covers[slot]=Surfaces.mountainCover(model,s,x,z,slope,c4,c8);
                        // Match the later exposed-face reach, rather than leaving frozen material lower on a cliff.
                        bottom[slot]=(int)Math.floor(Math.min(s.height(),Math.min(Math.min(w,e),Math.min(n,so))))-COVER;
                    }
                }
                return y>=bottom[slot]?GroundCover.mountainFrozen(selected,covers[slot],defaultBlock):selected;
            };
        }
        @Override public MapCodec<? extends MaterialRule> codec() {throw new UnsupportedOperationException("Runtime-only material rule");}
    }
    private void buildSurface(ChunkAccess chunk,NoiseChunk noise,Set<Holder<Biome>> possibleBiomes,Runtime r) {
        vanillaSurface(chunk,noise,possibleBiomes,r);
        var pos=new BlockPos.MutableBlockPos();
        int sea=config.seaLevel();
        // One-entry memo of the last block state this pass classified. Classifying costs a tag-set probe, and a
        // column read downwards is long runs of one state — stone under stone under stone — so after the first
        // block of a run the answer is a reference compare. Block states are canonical singletons, so identity
        // IS equality here. Flight Recorder put the tag probes (TypedInstance.is) at 18.5% of this pass.
        BlockState classified=null;boolean wasStone=false,wasSoil=false;
        // R215. The kelp forests' reef, where this source names forests at all.
        var kelp=planetBiomes.hasKelpForests()?KelpForests.of(r.model):null;
        // R271 and R272. The two wind rules, where this source names them: the sampler has already shaped the ridges and
        // piled the dunes, and these decide what the ground they made is MADE OF. A chunk outside every field pays one
        // cell lookup a column for each.
        var yardangs=planetBiomes.hasYardangs()?Yardangs.of(r.model):null;
        var gypsum=planetBiomes.hasGypsumDunes()?GypsumDunes.of(r.model):null;
        // R384. The salar's crust, where this source names one: the sampler has already drawn the pan to its datum, and
        // this decides what the level ground it left is MADE OF.
        var salars=planetBiomes.hasSalar()?Salars.of(r.model):null;
        // R387 and R388. The two coastal-desert rules, where this source names them. The desert decides what the dead
        // ground is made of -- pavement, salt crust or the bare rock its ventifact ribs stand out of -- and the lomas
        // decides the one strip of that coast where enough fog has fallen for long enough to have made a thin soil.
        var hyperarid=planetBiomes.hasHyperaridDesert()?Hyperarid.of(r.model):null;
        var lomas=planetBiomes.hasLomas()?Lomas.of(r.model):null;
        var stands=lomas==null?null:new LomasStands(lomas);
        // R392. The poor-soil biome, where this source names it: what the ground of a fynbos is MADE OF, which is the
        // point of the biome.
        var fynbos=planetBiomes.hasFynbos()?Fynbos.of(r.model):null;
        // R440. The volcanoes, where this source names them: what a bare edifice is made of -- cinder, ash and
        // tuff, lava, pumice, the sulfur round a fumarole -- over the volcanic rock its lithology already is.
        var volcanoes=planetBiomes.hasVolcanoes()?r.model.volcanoes:null;
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int bx=chunk.getPos().getMinBlockX()+x,bz=chunk.getPos().getMinBlockZ()+z;
            // RT-8: ripple troughs, spring-head pools, sinter banks and aufeis read the model's surface water directly.
            var decorRead=RiverDecorPainters.read(r.model,r.model.column(bx,bz),bx,bz);
            // RT-23: the rare valley forms read the column after the decor family.
            var rareRead=RareValleyPainters.read(r.model,decorRead.sample(),bx,bz);var s=rareRead.sample();
            // THE GROUND IS WHAT STANDS ON SOMETHING (R244, R440). Where a noise cave comes up under the ground the
            // density can leave a skin ONE BLOCK thick hanging over the void, and that skin is what OCEAN_FLOOR_WG calls
            // the column's top. Two things go wrong at once and only the first is visible: the skin reads as a block
            // floating in the open, and this pass, which counts its depth DOWN FROM THE TOP, paints the ground onto the
            // skin and lays nothing at all on the real ground below it. Found on a volcano (SMALL at -6028, -3820:
            // andesite at 367, air 362..366, breccia at 361, air 358..360, the edifice at 357) and then measured over
            // every saved column of two whole planets (`gradlew savedChunks -PsavedArgs="shells <world>"`): 3,581 of
            // 1,084,928 on SMALL and 5,651 of 1,337,600 on MEDIUM, one column in every 250 to 300, on every rock and in
            // every landform, and more than three quarters of them leaving the real ground four or more blocks down
            // unpainted. MEDIUM at -17, -204 is the ordinary case: one grass block at 102, air 97..101, and the ground
            // it should have been laid on bare limestone at 96.
            //
            // WHAT MAY NOT FOUNDER, and why none of it can reach this rule. The test is deliberately narrow -- a top
            // block with air DIRECTLY above and DIRECTLY below it -- so anything two blocks thick stands: an overhang,
            // a natural bridge, a karst arch, a tepui's lip, a cliff's brow. Ice over water stands, because what is
            // under it is water and not air; so does every sea floor, for the same reason at the top. And the rest is
            // timing. This is the THIRD thing that happens to a chunk, after the noise and its water and before
            // everything else, so when it runs the chunk holds nothing but the density function's own blocks: a lava
            // tube's roof and its skylights are cut later in this same pass, an oasis's pond after that, the carvers
            // after that, and the trees, the villages, the ice and every other decoration long after. A village's
            // planks and a palm's fronds hang over air all the time and are never candidates, because they do not exist
            // yet. That leaves exactly one kind of block for the rule to see, which is the one it is for.
            //
            // Bounded at FOUNDER tries so a column over a deep cave system is not stripped block by block.
            for(int n=0;n<FOUNDER;n++) {
                int t=Heights.top(chunk,Heightmap.Types.OCEAN_FLOOR_WG,x,z);
                if(t<=getMinY()+7||t>=topY()) break;
                if(!chunk.getBlockState(pos.set(bx,t-1,bz)).isAir()) break;
                // Air above too: a skin under the sea has water on it, and opening that would let the sea into the bed.
                if(!chunk.getBlockState(pos.set(bx,t+1,bz)).isAir()) break;
                var shell=chunk.getBlockState(pos.set(bx,t,bz));
                if(shell.isAir()||!shell.getFluidState().isEmpty()) break;
                chunk.setBlockState(pos.set(bx,t,bz),Blocks.AIR.defaultBlockState());
            }
            int y=Heights.top(chunk,Heightmap.Types.OCEAN_FLOOR_WG,x,z);
            double west=r.model.column(bx-4,bz).height(),east=r.model.column(bx+4,bz).height();
            double north=r.model.column(bx,bz-4).height(),south=r.model.column(bx,bz+4).height();
            // Flat inside the margin and under water, as it always was: the swash planes that ground whatever the
            // four samples either side of it say, so a forest behind the beach on a low bank keeps its soil.
            double slope=Fumaroles.dryGround(sea,s.height(),s.water())?Math.max(Math.abs(east-west),Math.abs(south-north))/8:0;
            // R227. Whether dry ground inside the berm margin is laid with sediment turns on the biome, read ZOOMED at
            // the ground — the one vanilla's surface rule and the tree features read — so the sand and the beach share
            // one edge. Looked up only inside the margin, the only ground where it can change the answer.
            // R228 reads it a little higher too: the zoom carries a shore biome up the bank past the berm, where vanilla's
            // surface rule has laid its beach sand and this pass would otherwise leave it plain.
            boolean dry=!Double.isFinite(s.water());
            Holder<Biome> biome=GroundCover.margin(sea,s.height(),s.water())||dry&&s.height()<=sea+Fumaroles.SHORE_MARGIN+GroundCover.FRINGE&&s.height()>sea
                    ?chunk.getBiome(bx,y,bz):null;
            boolean wet=GroundCover.sedimented(sea,s.height(),s.water(),biome);
            boolean fringe=GroundCover.fringe(sea,s.height(),s.water(),biome);
            // Sediment THICKNESS is a continuous quantity, so it comes from the interpolated cover field and
            // not from the rounded cell: per cell, the integer block count stepped on every cell wall and
            // printed the coarse grid across the sea bed. The dither is the same idea one level down — a
            // bilinear field is continuous but its integer contours are not, and an undithered ceil() still
            // draws a clean curve where the cells meet. Half a step of block-scale noise breaks the contour
            // into a ragged edge without moving the average thickness anywhere.
            double cover=r.model.sedimentCover(bx,bz)*2
                    +.45*Noise.value(r.model.seed^0x2D7A31E9L,bx/9.0,0,bz/9.0);
            int deposited=wet?Math.clamp((int)Math.ceil(cover),1,5):0;
            // R215. A kelp forest's reef: bare rock where its outcrops are, so the kelp's holdfasts stand on rock and the sand
            // lies in the channels between. No sediment is laid there, and the loose ground under it is painted as the column's
            // own rock down through what the sediment would have been, and a block or two further, as a scoured bed is.
            boolean reefRock=kelp!=null&&wet&&kelp.candidate(s)&&kelp.rockFloor(s,bx,bz);
            int reefSkin=reefRock?Math.max(deposited,REEF_SKIN):0;
            int soiled=GroundCover.soilBlocks(wet,slope,s.temperature(),s.moisture(),s.uplift(),r.model.seed,bx,bz);
            boolean stonyGround=true;
            // R176 and R177. One profile per column — the region's stratigraphic sequence with its bed
            // thickness and dip — and the unit at each block is then arithmetic on its height, so a face
            // shows the sequence in order and the face beside it shows the same sequence at the same dip.
            var profile=r.model.lithology.profile(bx,bz);var marble=Deposits.of(r.model).marbleColumn(bx,bz,s.top(sea),profile);
            // R440. A bare volcano keeps no soil: its ground is what it erupted.
            var volcanic=volcanoes==null||wet||!volcanoes.reaches(r.model.grid.cellAt(bx,bz))?null:volcanoes.ground(bx,bz);
            // A kipuka, the hill a lava plain flowed round, keeps its soil.
            if(volcanic!=null) volcanic=volcanic.withDry(s.moisture()<VolcanoColumn.DRY_MOISTURE);
            // VX-10 (the hook VO-23 left unwired, so the ice caps the fumarole ice caves hang under exist): the snow and ice a high cone keeps.
            if(volcanic!=null) volcanic=volcanoes.snowCoverAt(r.model,volcanic,bx,bz,s);
            if(volcanic!=null&&(volcanic.top()==Volcanoes.Cover.AA||volcanic.top()==Volcanoes.Cover.PAHOEHOE)&&r.model.kipuka(bx,bz)) volcanic=null;
            // VO-18 (2.4). The dry shore of an acid crater lake is crusted with vanilla sulfur.
            if(volcanic!=null&&volcanic.chimney()==0&&volcanoes.acidShore(r.model.grid.cellAt(bx,bz),bx,bz,s.top(sea),r.model::craterFreeHeight))
                volcanic=new Volcanoes.Ground(Volcanoes.Cover.SULFUR,Volcanoes.Cover.ASH,2,0);
            if(volcanic!=null) {soiled=0;stonyGround=false;}
            var volcanicGround=volcanic==null?null:VolcanoColumn.beneathCover(volcanic);
            boolean laidVolcanicSurface=false;
            // R392. A fynbos keeps what soil it has, but that soil is leached grey podzol and bleached quartz sand over
            // coarse grit, and never a grass block.
            boolean shrubland=fynbos!=null&&!wet&&soiled>0&&fynbos.fynbos(s,bx,bz);
            if(shrubland) stonyGround=false;
            // R218. A rainbow mountain province's painter for this column, or null. Where the province is strong its soft red
            // beds are bare (R239's arid badland of soft sediment): no soil is kept, and vanilla's grass and dirt are repainted
            // as the beds under them.
            var rainbow=r.model.rainbowMountains().painter(bx,bz);
            if(rainbow!=null&&rainbow.bare()&&!wet&&s.channelDistance()>=1) soiled=0;
            // R271. A yardang field is bare by definition: a wind that is cutting mudstone into ridges is not leaving
            // soil on them, and the corridors between them are the lag it could not lift. R272 likewise: a dune of
            // blown gypsum has no soil under it and its interdune flat is crust.
            var ridge=yardangs==null||wet||s.channelDistance()<1?null:yardangs.cover(bx,bz);
            var white=gypsum==null||wet||s.channelDistance()<1?null:gypsum.cover(bx,bz);
            // R384. No channel clause: the pan is drawn after the channel grades and buries the bed of anything that
            // crossed it, so a small channel distance here is a wash the salar has ENDED and not a river on the crust.
            var crust=salars==null||wet?null:salars.cover(bx,bz,s.height());
            // R387. The hyperarid desert's ground, and the whole of what makes it that: NO SOIL, anywhere, ever. Soil is
            // rock broken down by water and warmth over time (Soil), and on ground that gets no water at all there is
            // nothing to break the rock down -- so what a player walks on is the rock itself, the lag left on top of it,
            // and the salt grown through it, and never a grass block. The climate term in Soil already thins it here;
            // this takes the last of it away, which is the difference between a very dry desert and a dead one.
            var dead=hyperarid==null||wet||s.channelDistance()<1?null:hyperarid.cover(bx,bz);
            // R388. The lomas's thin soil: only in the CORE of the band, where the stand is dense enough to have made
            // one under itself, and asked from the stands' own rule so the green and the ground it grows out of share
            // one edge. Outside the core the band is bare ground with rootless plants lying on it, which is the point.
            boolean fogSoil=stands!=null&&!wet&&s.channelDistance()>=1&&stands.soil(s,bx,bz);
            if(ridge!=null||white!=null||crust!=null) {soiled=0;stonyGround=false;}
            if(dead!=null&&!fogSoil) {soiled=0;stonyGround=false;}
            // Where the band's own soil holds, it wins over the desert's bare ground, and they share one edge: the
            // stand made the soil, so the green and the ground under it begin and end together.
            if(fogSoil) {dead=null;soiled=Math.max(soiled,LOMAS_SOIL);stonyGround=false;}
            // R388. And everywhere ELSE on the band -- its grey fringe and the grit between its soil patches -- no soil
            // at all, because nothing but the fog waters it and the only thing that lives on it has no roots. Without
            // this the regolith every gentle column keeps (Soil) grew grass across the whole band edge to edge, and the
            // patches the stand is broken into existed only in the report's own picture of it.
            else if(stands!=null&&!wet&&lomas.lomas(s,bx,bz)) {soiled=0;stonyGround=false;}
            // R385. The wind's sand, where the sampler laid its aeolian layer on this column (Sample.sand) and no rule above
            // has made the ground something else: it covers whatever the ground under it was, so it is asked of the
            // surface rule ahead of every gate that rule's other classes stand behind -- a buried channel is sand, and the
            // soil a fynbos or a footslope would have kept is under the dune. The hyperarid desert lays its own (below).
            boolean sanded=dry&&!wet&&ridge==null&&white==null&&crust==null&&dead==null&&!fogSoil&&Surfaces.sanded(s);
            if(sanded) {shrubland=false;soiled=0;}
            // R272. How deep the blown sand lies here, in blocks: what the sampler raised, so the sand the surface pass
            // lays and the sand the terrain stands on are the same number.
            int blown=white==GypsumDunes.Cover.DUNE?Math.max(1,(int)Math.round(gypsum.sand(bx,bz))):0;
            // R411. What the rest of the dry ground is made of, from what the landscape evolution left on it and from its
            // own shape: scree aprons where talus lies, stony colluvium round them, deeper soil in concave footslopes,
            // bare rock on the stripped convex crests of steep ground, deep alluvial soil (or a dry fan's gravel) where
            // the rivers laid sediment. Asked only of ground no other rule above has claimed.
            // R385 and R386 are the rule's first two answers (Surfaces.classify): the wind's sand, and an oasis's green.
            var surface=Surfaces.Kind.NONE;
            MountainCover.Result mountain=null;
            if(sanded||dry&&!wet&&stonyGround&&!shrubland&&!fogSoil&&(rainbow==null||!rainbow.bare())
                    &&s.channelDistance()>=1&&Fumaroles.dryGround(sea,s.height(),s.water())) {
                double concave4=(west+east+north+south)/4-s.height();
                double concave8=(r.model.column(bx-8,bz).height()+r.model.column(bx+8,bz).height()+r.model.column(bx,bz-8).height()
                        +r.model.column(bx,bz+8).height())/4-s.height();
                surface=Surfaces.classify(r.model,s,bx,bz,slope,concave4,concave8);
                if(surface!=Surfaces.Kind.SAND&&surface!=Surfaces.Kind.OASIS
                        &&surface!=Surfaces.Kind.ALLUVIUM&&surface!=Surfaces.Kind.FAN)
                    mountain=Surfaces.mountainCover(r.model,s,bx,bz,MountainCover.slope(west,east,north,south),concave4,concave8);
            }

            boolean riverBank=dry&&!wet&&s.channelDistance()<RiverNetwork.BANK_REACH&&s.riverWater()>sea
                    &&s.height()<=s.riverWater()+BANK_RISE&&s.height()>=s.riverWater()-BANK_DROP;
            int scree=0,sandDepth=0,greenSoil=0;
            switch(surface) {
                case SCREE->{soiled=0;scree=Surfaces.SCREE_DEPTH;}
                case FAN->{soiled=0;scree=1;}
                case BEDROCK->soiled=0;
                case COLLUVIUM->soiled=Math.min(soiled,2);
                case FOOT->soiled=Math.max(soiled,Surfaces.FOOT_SOIL);
                case ALLUVIUM->soiled=Math.max(soiled,Surfaces.ALLUVIUM_SOIL);
                case SAND->{soiled=0;sandDepth=Surfaces.sandDepth(s);}
                case OASIS->{soiled=0;greenSoil=Surfaces.OASIS_SOIL;}
                default->{}
            }
            if(mountain!=null) {
                soiled=mountain.soilBlocks();
                scree=mountain.ground()==MountainCover.Kind.STONY&&soiled==0?Surfaces.SCREE_DEPTH:0;
            }
            // R385. Where the hyperarid desert's own cover is its dune sand, the sand goes down through the whole dune too.
            if(dead==Hyperarid.Cover.SAND) sandDepth=Math.max(DUNE_BED,Surfaces.sandDepth(s));
            // R271. The lag: one or two blocks of coarse gravel on a corridor floor, dithered so the two do not tile.
            int lag=ridge==Yardangs.Cover.CORRIDOR
                    ?(Noise.value(r.model.seed^0x7A1D1A6L,bx/6.0,0,bz/6.0)>.15?2:1):0;
            // R239. Thin stony soil short of a bare face in country roots do not bind: coarse dirt for grass.
            boolean stony=mountain!=null?mountain.ground()==MountainCover.Kind.STONY:
                    stonyGround&&soiled>0&&(surface==Surfaces.Kind.COLLUVIUM
                    ||surface!=Surfaces.Kind.FOOT&&surface!=Surfaces.Kind.ALLUVIUM&&Soil.stony(slope,s.temperature(),s.moisture(),s.uplift(),r.model.seed,bx,bz));
            var province=rockStrata?r.model.geology.at(bx,bz):null;
            // The sampler already gives a rapid its irregular, bed-grounded boulder relief and keeps the fastest thread
            // clear. Paint that exact relief as native rock, with clustered cobble and gravel between it. This changes no
            // water or terrain cell and can therefore never recreate the full-width stone sill removed from the riser.
            var rapidBed=s.rapid()>0&&s.channelDistance()<1?RiverRapidBeds.at(r.model,bx,bz,s):RiverRapidBeds.Cover.NONE;
            // The whole deposit inherits its substrate, not a different gravel at every sediment layer.
            var gravelSource=profile.at(y-deposited);
            boolean gravelExpanded=rockStrata&&RockFamily.expandedBed(profile,y-deposited);
            // How far the ground beside this column falls away. Rock is only visible where something has cut
            // down to it, so the depth worth painting is set by the FACE this column presents rather than by
            // a fixed band under its own surface: on flat ground that is COVER and nothing more, and at the
            // lip of a cliff it is the whole height of the cliff, which is the one place a fixed band gets
            // visibly wrong — lithology on the top forty blocks of a face and vanilla grey under it. The four
            // heights are the ones the slope above already needed, so this costs no extra sampling.
            int drop=(int)Math.max(0,s.height()-Math.min(Math.min(west,east),Math.min(north,south)));
            // R385: and at least through the wind's sand, which is sand to the dune's foot however tall the dune is.
            int reach=Math.min(Math.max(COVER+drop,sandDepth),y-getMinY()-1);
            // Starts false so soil is only ever deepened UNDER soil that is already there. Starting it true
            // would let the rule put dirt on top of a face vanilla had correctly left as bare stone, which is
            // the opposite of what R187 is for.
            boolean soilAbove=false;
            // The class the sediment branch lays, found on its first block: a braided or coarse-bedded channel lays its
            // bed, and a shore lays what the surf sorted there (R167, R227).
            Sediment laidClass=null;BlockState sandLaid=null;RiverBedPainters.Column bedColumn=null;
            // [rivers] Blocks of the bank's own alluvium: one, or two where the dither says, so the strip is not one even skin.
            int bankCover=riverBank?1+(Noise.value(r.model.seed^0xBA57L,bx/7.0,0,bz/7.0)>.15?1:0):0;
            // RT-5. Blocks of pothole cut into a GORGE bed: the bed branch below reaches that deep even where the sediment is thinner.
            int gorgeCut=wet?GorgeBedPainters.cutDepth(r.model,s,bx,bz):0;
            int decorLayers=RiverDecorPainters.layers(decorRead);
            // RT-23: a glacial erratic stands on the dry floor of an underfit trough stream; the ground under it is painted as ever.
            if(rareRead.stack()>0&&y+rareRead.stack()<topY()) for(int e=1;e<=rareRead.stack();e++) {
                pos.set(bx,y+e,bz);
                if(chunk.getBlockState(pos).isAir()) chunk.setBlockState(pos,RareValleyPainters.erraticBlock(r.model.seed,bx,y+e,bz));
            }
            BlockState shrubTop=shrubland?(fynbos.bleached(bx,bz)?Blocks.SAND:Blocks.PODZOL).defaultBlockState():null;
            for(int depth=0;depth<reach;depth++) {
                pos.set(bx,y-depth,bz);var old=chunk.getBlockState(pos);
                if(old!=classified) {
                    classified=old;
                    wasStone=old.is(net.minecraft.tags.BlockTags.BASE_STONE_OVERWORLD);
                    // The dirt family only. Sand, gravel and mud are TRANSPORTED sediment, not soil: a beach and
                    // a dune are not thin-soiled ground and must not be stripped to bedrock by a soil rule.
                    // Guarded by !wasStone, which costs nothing and is not a new rule: no block is both base
                    // stone and one of the dirt family, so the two tag probes are only ever paid off the hot path.
                    // Both tags, because 26.x moved grass, podzol and mycelium out of #dirt into #grass_blocks.
                    wasSoil=!wasStone&&(old.is(net.minecraft.tags.BlockTags.DIRT)||old.is(net.minecraft.tags.BlockTags.GRASS_BLOCKS));
                }
                boolean baseStone=wasStone,soilBlock=wasSoil;
                var mountainSoil=GroundCover.mountainSoil(old,baseStone,soilAbove,depth,mountain);
                // The sediment test is asked INSIDE the wet branch rather than hoisted into a local: on land
                // wet is false and the two tag lookups it costs bought nothing. Same terms, same order, and
                // none of them has a side effect, so the answer is unchanged where it is still asked. Soil is
                // wasSoil, the whole dirt family: #dirt alone stopped holding a grass block in 26.x, so sediment
                // "over everything" skipped every grass top and the soil rule below turned it to bedrock (R227).
                // R272. The gypsum: blown sand down to the depth the sampler piled, then the pan's own crust under it,
                // and on an interdune flat the crust alone, which is what a player walks on between two dunes. Laid
                // over whatever vanilla's surface rule put here, because none of it belongs on a gypsum field.
                // R384. The salar: the polygonal plate at the top -- halite inside a plate, the whiter gypsum along the
                // seam the brine is still growing into -- then the halite crust under it and the basin's gypsum beds
                // under that. Laid over whatever vanilla's surface rule put here, because none of it belongs on a pan.
                // R440. The volcano's own ground, laid over whatever vanilla's surface rule put here, to the depth it runs;
                // the edifice's lithology (its lava pile or its ash-and-andesite beds) is painted under it below.
                // RT-8. The pool floor, sinter bank and aufeis sheet retain their own materials.
                if(decorRead.kind()!=RiverDecorPainters.Kind.NONE&&depth<decorLayers&&(baseStone||soilBlock||old.is(net.minecraft.tags.BlockTags.SAND)
                        ||old.is(Blocks.GRAVEL)||old.is(Blocks.CLAY)||old.is(Blocks.TERRACOTTA)||old.is(Blocks.SANDSTONE)||old.is(Blocks.SNOW_BLOCK)
                        ||old.is(Blocks.POWDER_SNOW))) {
                    soilAbove=false;
                    var laidDecor=RiverDecorPainters.lay(decorRead.kind(),r.model.seed,bx,y-depth,bz,depth,decorRead.aux());
                    if(laidDecor!=null&&laidDecor!=old) chunk.setBlockState(pos,laidDecor);
                }
                // RT-23. The pool floor, kettle floor, wet moss and basalt bank of the rare valley forms.
                else if(rareRead.kind()!=RareValleyPainters.Kind.NONE&&depth<rareRead.layers()&&(baseStone||soilBlock||old.is(net.minecraft.tags.BlockTags.SAND)
                        ||old.is(Blocks.GRAVEL)||old.is(Blocks.CLAY)||old.is(Blocks.TERRACOTTA)||old.is(Blocks.SANDSTONE)||old.is(Blocks.SNOW_BLOCK))) {
                    soilAbove=false;
                    var laidRare=RareValleyPainters.lay(rareRead.kind(),r.model.seed,bx,y-depth,bz,depth);
                    if(laidRare!=null&&laidRare!=old) chunk.setBlockState(pos,laidRare);
                }
                else if(volcanic!=null&&depth<volcanic.depth()&&(baseStone||soilBlock||old.is(net.minecraft.tags.BlockTags.SAND)
                        ||old.is(Blocks.GRAVEL)||old.is(Blocks.CLAY))) {
                    soilAbove=false;
                    // VO-16b. One function says which block (VolcanoColumn); loose cinder over a cave's air is welded there.
                    if(depth==0)laidVolcanicSurface=true;
                    var laid=VolcanoColumn.lay(volcanicGround,depth,r.model.seed,bx,y-depth,bz,chunk.getBlockState(pos.set(bx,y-depth-1,bz)));
                    pos.set(bx,y-depth,bz);
                    if(laid!=old) chunk.setBlockState(pos,laid);
                }
                // R392. The poor sandy soil: podzol or bleached sand on top and coarse grit under it, as deep as the soil
                // the column keeps, over the quartz sandstone it weathered from.
                else if(shrubland&&depth<soiled&&(soilBlock||old.is(net.minecraft.tags.BlockTags.SAND)||baseStone&&soilAbove)) {
                    soilAbove=true;
                    var laid=depth==0?shrubTop:Blocks.COARSE_DIRT.defaultBlockState();
                    if(laid!=old) chunk.setBlockState(pos,laid);
                }
                else if(crust!=null&&depth<Salars.CRUST+Salars.GYPSUM_BED) {
                    soilAbove=false;
                    var laid=depth==0?(crust==Salars.Cover.PLATE?WorldgenContent.HALITE:WorldgenContent.GYPSUM).defaultBlockState()
                            :depth<Salars.CRUST?WorldgenContent.HALITE.defaultBlockState()
                            :WorldgenContent.GYPSUM.defaultBlockState();
                    if(laid!=old) chunk.setBlockState(pos,laid);
                }
                else if(white!=null&&depth<blown+GYPSUM_BED) {
                    soilAbove=false;
                    var laid=depth<blown?WorldgenContent.GYPSUM_SAND.defaultBlockState():WorldgenContent.GYPSUM.defaultBlockState();
                    if(laid!=old) chunk.setBlockState(pos,laid);
                }
                // R387. The hyperarid desert's two made surfaces, over whatever vanilla's rule left here, because none of
                // it belongs on ground this dry. The PAVEMENT is one stone thick and no more -- that is what a desert
                // pavement IS, a single close-packed layer of clasts over the silt the wind could not lift -- so a
                // second block of it would be a quarry floor and not a pavement. The CRUST is halite grown through the
                // fines with the basin's gypsum under it, two blocks at most, because the salt here comes up through
                // the ground rather than being laid down in a lake. ROCK takes no branch: it is the country's own
                // lithology, which the branch below paints, with the soil that would have covered it gone.
                else if(dead==Hyperarid.Cover.PAVEMENT&&depth<1&&(baseStone||soilBlock
                        ||old.is(net.minecraft.tags.BlockTags.SAND)||old.is(Blocks.GRAVEL)||old.is(Blocks.CLAY))) {
                    soilAbove=false;
                    if(AtacamaContent.DESERT_PAVEMENT.defaultBlockState()!=old) chunk.setBlockState(pos,AtacamaContent.DESERT_PAVEMENT.defaultBlockState());
                }
                // The dune field's own sand where it stands on this desert, and the wind-blown sand wherever else the
                // sampler laid it: the region's sand, as the shore lays it, down through the dune the sampler piled --
                // a dune is sand to its foot, not a skin on rock.
                else if(depth<sandDepth&&(baseStone||soilBlock||old.is(net.minecraft.tags.BlockTags.SAND)||old.is(Blocks.GRAVEL)
                        ||old.is(Blocks.CLAY)||old.is(Blocks.TERRACOTTA)||old.is(Blocks.SANDSTONE))) {
                    soilAbove=false;
                    if(sandLaid==null) sandLaid=WorldgenContent.sand(GroundCover.sand(r.surface.sands(),sea,bx,bz,s)).defaultBlockState();
                    if(sandLaid!=old) chunk.setBlockState(pos,sandLaid);
                }
                // R386. An oasis's green: soil the water table keeps damp, a grass top over dirt, laid over whatever the
                // desert's surface rule left there.
                else if(depth<greenSoil&&(baseStone||soilBlock||old.is(net.minecraft.tags.BlockTags.SAND)||old.is(Blocks.GRAVEL)
                        ||old.is(Blocks.CLAY)||old.is(Blocks.SANDSTONE))) {
                    soilAbove=true;
                    var laid=(depth==0?Blocks.GRASS_BLOCK:Blocks.DIRT).defaultBlockState();
                    if(laid!=old) chunk.setBlockState(pos,laid);
                }
                else if(dead==Hyperarid.Cover.CRUST&&depth<DESERT_CRUST&&(baseStone||soilBlock
                        ||old.is(net.minecraft.tags.BlockTags.SAND)||old.is(Blocks.GRAVEL)||old.is(Blocks.CLAY))) {
                    soilAbove=false;
                    var laid=depth==0&&hyperarid.halite(bx,bz)?WorldgenContent.HALITE.defaultBlockState()
                            :WorldgenContent.GYPSUM.defaultBlockState();
                    if(laid!=old) chunk.setBlockState(pos,laid);
                }
                // R271. The corridor's lag: the coarse gravel the wind could not lift, of the rock it was cut from, with
                // the occasional larger clast lying on it. The RIDGE takes no branch of its own -- it is the soft rock
                // itself, which the lithology branch below paints, and the soil that would have covered it is gone.
                else if(ridge==Yardangs.Cover.CORRIDOR&&depth<lag&&(baseStone||soilBlock
                        ||old.is(net.minecraft.tags.BlockTags.SAND)||old.is(Blocks.GRAVEL)||old.is(Blocks.CLAY))) {
                    soilAbove=false;
                    var laid=depth==0&&Noise.value(r.model.seed^0x7A1DC1A57L,bx/2.3,0,bz/2.3)>.62
                            ?r.materials.lithology(profile.at(y-depth),province,gravelExpanded,marble,r.model.seed,bx,y-depth,bz)
                            :r.materials.sediment(Sediment.GRAVEL,gravelSource,province,gravelExpanded,r.model.seed,bx,y-depth,bz);
                    if(laid!=old) chunk.setBlockState(pos,laid);
                }
                // R411. A scree apron: the gravel of the rock it fell from, a clast of that rock here and there on top; a dry
                // fan's surface the same, one block deep.
                // Gravel falls: never over a cave that opens just under the surface.
                else if(depth<scree&&(baseStone||soilBlock||old.is(net.minecraft.tags.BlockTags.SAND)||old.is(Blocks.GRAVEL)
                        ||old.is(Blocks.CLAY))&&!chunk.getBlockState(pos.below()).isAir()) {
                    soilAbove=false;
                    var laid=depth==0&&surface==Surfaces.Kind.SCREE&&Surfaces.clast(r.model.seed,bx,bz)
                            ?r.materials.lithology(profile.at(y-depth),province,gravelExpanded,marble,r.model.seed,bx,y-depth,bz)
                            :r.materials.sediment(Sediment.GRAVEL,gravelSource,province,gravelExpanded,r.model.seed,bx,y-depth,bz);
                    if(laid!=old) chunk.setBlockState(pos,laid);
                }
                else if(depth<reefSkin&&(baseStone||soilBlock||old.is(net.minecraft.tags.BlockTags.SAND)
                        ||old.is(Blocks.GRAVEL)||old.is(Blocks.CLAY)||old.is(Blocks.TERRACOTTA)||old.is(Blocks.SANDSTONE))) {
                    soilAbove=false;
                    var rock=r.materials.lithology(profile.at(y-depth),province,rockStrata&&RockFamily.expandedBed(profile,y-depth),marble,r.model.seed,bx,y-depth,bz);
                    if(rock!=old) chunk.setBlockState(pos,rock);
                }
                else if(wet&&!reefRock&&depth<Math.max(deposited,gorgeCut)&&(baseStone||soilBlock||old.is(net.minecraft.tags.BlockTags.SAND)
                        ||old.is(Blocks.GRAVEL)||old.is(Blocks.CLAY)||old.is(Blocks.TERRACOTTA))) {
                    // [rivers] The bed block comes from the RT-4 dispatch (RiverBedPainters): the painter of the column's river type, the
                    // legacy bed (LegacyBedPainter: a rapid exposes the rock it cannot move, quiet beds take the transported sediment) by default.
                    if(bedColumn==null) bedColumn=new RiverBedPainters.Column(r.model,r.materials,s,bx,bz,sea,profile,province,rockStrata,marble,
                            gravelSource,gravelExpanded,rapidBed,r.surface::sands);
                    bedColumn.laidClass=laidClass;bedColumn.sandLaid=sandLaid;bedColumn.y=y-depth;bedColumn.depth=depth;
                    BlockState laid=RiverBedPainters.paint(bedColumn);
                    laidClass=bedColumn.laidClass;sandLaid=bedColumn.sandLaid;
                    if(laid!=old) chunk.setBlockState(pos,laid);
                }
                // [rivers] The bank's own alluvium, where the column would otherwise be bare rock (riverBank above).
                else if(riverBank&&soiled==0&&scree==0&&depth<bankCover&&(baseStone||soilBlock||old.is(net.minecraft.tags.BlockTags.SAND)
                        ||old.is(Blocks.GRAVEL)||old.is(Blocks.CLAY)||old.is(Blocks.TERRACOTTA))) {
                    soilAbove=false;
                    if(laidClass==null) laidClass=LegacyBedPainter.bankSediment(r.model,bx,bz,s);
                    var laid=r.materials.sediment(laidClass,gravelSource,province,gravelExpanded,r.model.seed,bx,y-depth,bz);
                    if(laid.is(Blocks.SAND)) {
                        if(sandLaid==null) sandLaid=WorldgenContent.sand(GroundCover.sand(r.surface.sands(),sea,bx,bz,s)).defaultBlockState();
                        laid=sandLaid;
                    }
                    if(laid!=old) chunk.setBlockState(pos,laid);
                }
                // R228. The vanilla beach sand above the berm, laid as the shore's own sand; sandstone beneath is left.
                else if(fringe&&old.is(Blocks.SAND)) {
                    if(sandLaid==null) sandLaid=WorldgenContent.sand(GroundCover.sand(r.surface.sands(),sea,bx,bz,s)).defaultBlockState();
                    if(sandLaid!=old) chunk.setBlockState(pos,sandLaid);
                }
                else if(mountainSoil!=null) {
                    soilAbove=true;
                    chunk.setBlockState(pos,mountainSoil);
                }
                else if(depth<soiled&&soilBlock) {
                    soilAbove=true;
                    if(depth==0&&stony&&old.is(Blocks.GRASS_BLOCK)) chunk.setBlockState(pos,Blocks.COARSE_DIRT.defaultBlockState());
                }
                // Vanilla's surface rule stops at three or four blocks of dirt however deep the soil should
                // be, so the deep end of R187 has to be built rather than merely permitted. Only under soil
                // that is already there, which is what keeps it out of a desert: sand is not soil, so a dune
                // never grows dirt underneath itself.
                else if(depth<soiled&&baseStone&&soilAbove) chunk.setBlockState(pos,Blocks.DIRT.defaultBlockState());
                else if(baseStone||soilBlock) {
                    soilAbove=false;
                    // R218. A band of the rainbow mountains where the province paints this bed, keyed on the bed itself.
                    var band=rainbow==null?null:rainbow.at(profile,y-depth);
                    var rock=band!=null?r.materials.rainbow(band,r.model.seed,bx,y-depth,bz)
                            :r.materials.lithology(profile.at(y-depth),province,rockStrata&&RockFamily.expandedBed(profile,y-depth),marble,r.model.seed,bx,y-depth,bz);
                    // With legacy palettes, GNEISS is vanilla's plain stone in eight of eighteen columns,
                    // and DEEPSLATE is what vanilla has already put below Y 0, so a sixth or so of this pass was
                    // writing a block over itself. Each of those cost a palette lock, a getAndSet and the
                    // heightmap updates behind ChunkAccess.setBlockState, which Flight Recorder put at 30.7% of
                    // the pass. Skipping a write whose result is the block already there cannot move terrain.
                    if(rock!=old) chunk.setBlockState(pos,rock);
                }
                else {
                    soilAbove=false;
                    // R246. Vanilla lays sandstone under the sand of every beach, snowy ones included; outside hot, arid
                    // country that bed is the region's grey rock, as a sandstone bed of the lithology would be.
                    if(old.getBlock()==Blocks.SANDSTONE&&!profile.hot(y-depth))
                        chunk.setBlockState(pos,r.materials.lithology(Lithology.Unit.GREYWACKE,r.model.seed,bx,y-depth,bz));
                }
            }
            // R272. A pedestal: the sand a plant's roots held together while the wind took the flat around it away, with
            // the plant still on top. Built UP from the ground the pass just laid, block on block, so nothing of it
            // stands on air, and only on a flat or a thin margin, never on a dune that is still growing.
            // R384. What stands ON the crust: the pressure ridge where two plates are buckling against each other, and
            // the film of water the wet pans hold. One block and no more, and the ridge is never drowned by it -- a
            // ridge stands just out of the sheet, which is what the white lines on a wet salar are.
            if(crust!=null) {
                if(crust==Salars.Cover.RIDGE) chunk.setBlockState(pos.set(bx,y+1,bz),WorldgenContent.GYPSUM.defaultBlockState());
                // The film only on the pan's own floor: not on a bank settleWaterEdges built up beside a river crossing the
                // pan, where a sheet a block deep stood on the bank's top with air on three sides of it.
                else if(salars.wet(bx,bz)&&y<=s.top(sea)) chunk.setBlockState(pos.set(bx,y+1,bz),Blocks.WATER.defaultBlockState());
            }
            // R387. The wind-cut rock: a ventifact rib of the country's OWN stone, standing out of the pavement round it.
            // Built UP from the ground this pass has just laid, block on block at THIS column, so no block of a rib can
            // ever be left standing on air and a chunk lays exactly the part of a rib that falls inside it (R168). It
            // lies along the same Winds heading R271's yardangs lie along, scattered a little about it, so the two
            // agree about the wind that made them: a yardang is a ridge cut out of soft lake beds in a closed basin,
            // and this is a hard rock the same wind has cut back to a keel on ground that is not a basin at all.
            if(dead!=null&&dead!=Hyperarid.Cover.CRUST&&dead!=Hyperarid.Cover.SAND) {
                int rib=hyperarid.ribHeight(bx,bz);
                var profileRock=r.materials.lithology(profile.at(y),province,rockStrata&&RockFamily.expandedBed(profile,y),marble,r.model.seed,bx,y,bz);
                for(int i=1;i<=rib;i++) chunk.setBlockState(pos.set(bx,y+i,bz),profileRock);
            }
            // VX-7. Regional ash beds: on a steep dry face far from every cone's own ground (a gorge wall, a scarp, a sea cliff) the fallout of the
            // stratovolcanoes and calderas of the region lies as thin pale marker beds in the country's rock (AshBeds, laid by VolcanoColumn.ashBed).
            if(volcanic==null&&volcanoes!=null&&slope>Volcanoes.STEEP) {
                var fall=volcanoes.ashFall(bx,bz);
                double warp=fall==null?0:AshBeds.warp(fall,bx,bz);
                if(fall!=null) for(int depth=0;depth<reach;depth++) {
                    var bed=AshBeds.bedAt(fall,y-depth,warp);
                    if(bed==null) continue;
                    var laid=VolcanoColumn.ashBed(bed,chunk.getBlockState(pos.set(bx,y-depth,bz)),chunk.getBlockState(pos.set(bx,y-depth-1,bz)));
                    if(laid!=null) chunk.setBlockState(pos.set(bx,y-depth,bz),laid);
                }
            }
            // R440. A lava lake in the pit of the youngest shields: molten rock from the pit's floor up to the level its rim
            // holds it at, which is under the rim's lowest point, so every column round the pool stands a block over it and
            // holds it in; the floor under it and the shore a block or two over it are its glowing crust.
            boolean molten=false;
            if(volcanic!=null) {
                double lava=volcanoes.lavaLevel(r.model.grid.cellAt(bx,bz),bx,bz,r.model::craterFreeHeight);
                if(Double.isFinite(lava)) {
                    // VO-18 (2.4). The pool's basin is dug to its floor, a few blocks under the level, in hot rock: ground over the level is taken out, and
                    // the lava (all sources, one level) stands in a closed rock basin whose shore band is built up to the level below.
                    int level=(int)Math.floor(lava);
                    int floorY=Math.min(y,(int)Math.floor(volcanoes.lavaFloor(r.model.grid.cellAt(bx,bz),bx,bz,r.model::craterFreeHeight)));
                    molten=true;
                    chunk.setBlockState(pos.set(bx,floorY,bz),Blocks.MAGMA_BLOCK.defaultBlockState());
                    for(int yy=floorY+1;yy<=level;yy++) chunk.setBlockState(pos.set(bx,yy,bz),Blocks.LAVA.defaultBlockState());
                    for(int yy=level+1;yy<=y;yy++) chunk.setBlockState(pos.set(bx,yy,bz),Blocks.AIR.defaultBlockState());
                } else {
                    // VO-18. The shore band round the pool is built up to the pool's level in hot rock, so it is a closed basin and the lava finds no free cell.
                    double shore=volcanoes.lavaShore(r.model.grid.cellAt(bx,bz),bx,bz,r.model::craterFreeHeight);
                    if(Double.isFinite(shore)) {
                        int level=(int)Math.floor(shore);
                        for(int yy=y;yy<=level;yy++) chunk.setBlockState(pos.set(bx,yy,bz),Blocks.MAGMA_BLOCK.defaultBlockState());
                    }
                }
            }
            // R440. A fumarole's chimney: sulfur built up block on block from the ground this pass just laid, at this column
            // only, with its orifice of potent sulfur on top, which the client's steam leaves from. Never in a lava lake.
            if(volcanic!=null&&volcanic.chimney()>0&&!molten) {
                // VO-18. Magma in the mouth (the vent's ground block), sulfur up the chimney (potent on a rich vent), the potent-sulfur orifice on top.
                var stack=VolcanoColumn.ventStack(volcanic,volcanic.top()==Volcanoes.Cover.POTENT_SULFUR);
                for(int i=0;i<stack.length;i++) chunk.setBlockState(pos.set(bx,y+i,bz),stack[i]);
            } else if(volcanic!=null&&!molten&&VolcanoColumn.rimSpike(volcanic,r.model.seed,bx,bz)) {
                // VO-18. A pointed sulfur spike standing on the crust about a mouth (never on the orifice, which the steam is read from).
                chunk.setBlockState(pos.set(bx,y+1,bz),VolcanoColumn.spike());
            } else if(laidVolcanicSurface&&!molten&&volcanic.snow()!=null&&!volcanic.snow().ice()&&y+1<topY()
                    &&chunk.getBlockState(pos.set(bx,y+1,bz)).isAir()) {
                var host=chunk.getBlockState(pos.set(bx,y,bz));
                if(!SurfaceSnowBlock.refusesSnow(host)&&host.isFaceSturdy(chunk,pos,Direction.UP))
                    chunk.setBlockState(pos.set(bx,y+1,bz),VolcanoColumn.capBlock(volcanic.snow(),0,bx,bz));
            }
            if(white!=null) {
                int stand=gypsum.pedestal(bx,bz);
                for(int i=1;i<=stand;i++) chunk.setBlockState(pos.set(bx,y+i,bz),WorldgenContent.GYPSUM_SAND.defaultBlockState());
                if(stand>0) chunk.setBlockState(pos.set(bx,y+stand+1,bz),Blocks.DEAD_BUSH.defaultBlockState());
            }
            // The sulfur crust over voids was laid here, on the same 37-block noise pockets as the withdrawn ashen barrens
            // (SubBiomeDecoration): with noise caves within 96 blocks under almost any column of volcanic ground, the "vent"
            // test passed across whole pockets and painted them yellow, including over grass. Withdrawn with the barrens
            // until hot ground is tied to the vents that heat it.
        }
        if(planetBiomes.hasBlueHoles()) dressBlueHoles(chunk,r);
        if(planetBiomes.hasBrinePools()) dressBrinePools(chunk);
        if(planetBiomes.hasStoneForests()) buildStoneForests(chunk,r);
        if(planetBiomes.hasObsidianFlows()) buildObsidianFlows(chunk,r);
        if(planetBiomes.hasPatternedGround()) buildPatternedGround(chunk,r);
        if(planetBiomes.hasThermokarst()) buildThermokarst(chunk,r);
        if(planetBiomes.hasPrairiePotholes()) buildPrairiePotholes(chunk,r);
        buildTermiteMounds(chunk,r);
        AnimalHabitats.current().buildMarmotColonies(chunk,r.model);
        if(planetBiomes.hasGlaciers()) buildGlaciers(chunk,r);
        if(planetBiomes.hasGlacialFlourLakes()) buildGlacialLakes(chunk,r);
        if(planetBiomes.hasBlockField()) buildBlockFields(chunk,r);
        if(planetBiomes.hasStonyDesert()) buildStonyDesert(chunk,r);
        if(planetBiomes.hasGaleSteppe()) buildGaleSteppe(chunk,r);
        if(planetBiomes.hasMudVolcanoes()) buildMudVolcanoes(chunk,r);
        if(planetBiomes.hasPeatBogs()) buildPeatBogs(chunk,r);
        AnimalHabitats.current().buildBeaverColonies(chunk,r.model,this);
        AnimalHabitats.current().buildOtterHolts(chunk,r.model,this);
        if(planetBiomes.hasIceShelves()) buildIceShelves(chunk,r);
        if(planetBiomes.hasTepui()) buildTepuis(chunk,r);
        if(planetBiomes.hasTowerKarst()) buildTowerKarst(chunk,r);
        if(planetBiomes.hasTiankeng()) dressTiankeng(chunk,r);
        if(planetBiomes.hasSlotCanyon()) dressSlotCanyons(chunk,r);
        if(planetBiomes.hasAnchialineCaves()) dressAnchialine(chunk,r);
        if(planetBiomes.hasLavaTubes()) {
            buildLavaTubes(chunk,r);
            buildVolcanicCaves(chunk,r,VolcanicCaves.Type.INFLATION);
            buildVolcanicCaves(chunk,r,VolcanicCaves.Type.COLLAPSE_PIT);
        }
        if(planetBiomes.hasVolcanoes()) buildMagmaChambers(chunk,r);
        if(planetBiomes.hasHydrothermalVents()) buildVents(chunk);
        settleRisers(chunk);
        if(planetBiomes.hasGeyserBasins()) buildSteamCaves(chunk,r);
        if(planetBiomes.hasGlaciers()) buildGlacierCaves(chunk,r);
        if(planetBiomes.hasVolcanoes()) buildFumaroleIceCaves(chunk,r);
        if(planetBiomes.hasVolcanoes()&&planetBiomes.hasVolcanicDepths()) buildVolcanicDepths(chunk,r);
    }
    /** VU-B3. The Volcanic Depths dressing of the magma chambers' halls, fissures, chimney and gallery, laid right after the chambers' own blocks and the other BUILD systems
     *  it must not touch (CaveRegistry#BUILD_ORDER): code to block, chunk-local, reads only the model and this chunk. */
    private void buildVolcanicDepths(ChunkAccess chunk,Runtime r) {
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        if(!VolcanicDepths.mayTouch(r.model,minX,minZ)) return;
        var near=VolcanicDepths.of(r.model).nearChunk(minX,minZ);
        if(near.isEmpty()) return;
        var pos=new BlockPos.MutableBlockPos();
        VolcanicDepthsBlocks.build(near,minX,minZ,getMinY()+6,topY(),foreignOfMagma(r),new VolcanicDepthsBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {chunk.setBlockState(pos.set(x,y,z),state);}
            @Override public void lavaTick(int x,int y,int z) {
                chunk.getFluidTicks().schedule(new net.minecraft.world.ticks.ScheduledTick<>(net.minecraft.world.level.material.Fluids.LAVA,new BlockPos(x,y,z),0,0));
            }
        });
    }
    /** VC-4. The magma chambers under the active and dormant volcanoes, laid after the lava tubes and before the steam caves (BUILD stage): a lava lake sealed
     *  on every side under a glowing roof, a winding conduit up to a plug under the crater. The seal is written whatever the noise caves and aquifers left in
     *  its place; a lava cell with another cave family's void beside it becomes basalt (the pool shrinks). Reads only the model. */
    private void buildMagmaChambers(ChunkAccess chunk,Runtime r) {
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        var chambers=r.model.magmaChambers();
        if(!chambers.mayTouch(minX,minZ)||!chambers.touches(minX,minZ)) return;
        var pos=new BlockPos.MutableBlockPos();
        MagmaChamberBlocks.carve(chambers,minX,minZ,getMinY()+6,topY(),foreignOfMagma(r),new MagmaChamberBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {chunk.setBlockState(pos.set(x,y,z),state);}
        });
    }
    /** After the features: the chamber's air is air, its pool lava and its seal solid again wherever a spring, a lichen or a late aquifer changed them. */
    private void settleMagmaChambers(WorldGenLevel level,ChunkAccess chunk) {
        var r=ready();var chambers=r.model.magmaChambers();
        int cx=chunk.getPos().x(),cz=chunk.getPos().z();var pos=new BlockPos.MutableBlockPos();
        var store=new MagmaChamberBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return level.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {level.setBlock(pos.set(x,y,z),state,2);}
        };
        var foreign=foreignOfMagma(r);
        // VU-B3: the Volcanic Depths dress the hall after the carve; the settle leaves every cell they own as they laid it
        MagmaChamberBlocks.Foreign dressed=(x,y,z)->planetBiomes.hasVolcanicDepths()&&VolcanicDepths.mayTouch(r.model,x,z)&&VolcanicDepths.of(r.model).owns(x,y,z);
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
            if((dx!=0||dz!=0)&&!level.hasChunk(cx+dx,cz+dz)) continue;
            int x0=(cx+dx)*16,z0=(cz+dz)*16;
            if(!chambers.mayTouch(x0,z0)||!chambers.touches(x0,z0)) continue;
            MagmaChamberBlocks.settle(chambers,x0,z0,getMinY()+6,topY(),foreign,dressed,store);
        }
    }
    /** The voids of every other cave family, by chunk: a pure function of the model (never of the blocks), so a chunk and its neighbour agree on a shared border. */
    private MagmaChamberBlocks.Foreign foreignOfMagma(Runtime r) {
        var registry=CaveRegistry.of(r.model);
        var cache=new java.util.HashMap<Long,java.util.List<CaveRegistry.System>>();
        return (x,y,z)->{
            int x0=Math.floorDiv(x,16)*16,z0=Math.floorDiv(z,16)*16;
            var near=cache.computeIfAbsent(CaveRegistry.chunk(x0>>4,z0>>4),k->{
                var list=new java.util.ArrayList<CaveRegistry.System>();
                for(var system:registry.systems()) {
                    var type=system.type();
                    // VU-B3: the Volcanic Depths are the chamber's own hall dressed (they claim its air), never another family's void
                    if(type==CaveRegistry.Type.MAGMA_CHAMBER||type==CaveRegistry.Type.VOLCANIC_DEPTHS||type==CaveRegistry.Type.BACKGROUND_POROSITY||!system.measurable()) continue;
                    if((type==CaveRegistry.Type.LAVA_TUBE||type==CaveRegistry.Type.LAVA_INFLATION||type==CaveRegistry.Type.LAVA_COLLAPSE_PIT)&&!planetBiomes.hasLavaTubes()) continue;
                    if(type==CaveRegistry.Type.GLACIER_CAVE&&(!planetBiomes.hasGlaciers()
                            ||GlacierReach.nearby(r.model,x0,z0)==null)) continue;
                    if(type==CaveRegistry.Type.STEAM_CAVE&&!planetBiomes.hasGeyserBasins()) continue;
                    if(system.touches(x0,z0)) list.add(system);
                }
                return java.util.List.copyOf(list);
            });
            for(var system:near) if(system.claims(x,y,z)) return true;
            return false;
        };
    }
    /** VX-10. The steam-warmed galleries under the ice cap of a large cone, cut after the cap is laid (BUILD stage). */
    private void buildFumaroleIceCaves(ChunkAccess chunk,Runtime r) {
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        if(!FumaroleIceCaves.mayTouch(r.model,minX,minZ)) return;
        var caves=FumaroleIceCaves.of(r.model);
        if(!caves.touches(minX,minZ)) return;
        var pos=new BlockPos.MutableBlockPos();
        FumaroleIceCaveBlocks.carve(caves,minX,minZ,getMinY()+6,topY(),new FumaroleIceCaveBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {chunk.setBlockState(pos.set(x,y,z),state);}
        });
    }
    /** The rivers' risers settled, after everything that builds over a river ({@link #settleWaterEdges}). */
    private void settleRisers(ChunkAccess chunk) {settleWaterEdges(chunk,false);}
    /** R386. AN OASIS'S WATER, AS TERRAIN ({@link org.realisticworldgen.planet.Oases}): the pond at its one level, the bed under
     *  it, the rim that holds it and the salt the water leaves on that rim, laid with the ground and never afterwards, as
     *  R390's flooded forest taught -- the water is the generator's own, nothing places it over a finished chunk, nothing
     *  moves it and it cannot run.
     *
     *  Every pond column is given its EXACT bed: the model's own top block, never higher than a block under the water, with
     *  everything over it to the water's level turned to water and everything over that to air, and the ground under it
     *  sealed solid for six blocks so no void the noise left can drain it. Every column the pond's rule says must hold it
     *  -- the rim, and any column beside a pond column -- is built UP, over air, fluid and loose plants only, to the water's
     *  level at least, so no water block ever has air or lower water beside it. The rim is wet mud, crusted with halite
     *  where the water evaporates ({@link org.realisticworldgen.planet.Oases#salt}), with a salt pile standing on the crust
     *  here and there. Everything read here is the model's, so any chunk order lays the same pond. */
    private void buildOases(ChunkAccess chunk,Runtime r) {
        var oases=r.model.oases();
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        if(!oases.touches(minX+8,minZ+8)) return;
        var pos=new BlockPos.MutableBlockPos();
        int bottom=getMinY()+6,top=topY(),sea=config.seaLevel();
        var water=Blocks.WATER.defaultBlockState();var air=Blocks.AIR.defaultBlockState();
        var mud=Blocks.MUD.defaultBlockState();var halite=WorldgenContent.HALITE.defaultBlockState();
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int bx=minX+x,bz=minZ+z;
            int level=oases.pond(bx,bz),rim=level==Integer.MIN_VALUE?oases.rim(bx,bz):Integer.MIN_VALUE;
            if(level==Integer.MIN_VALUE&&rim==Integer.MIN_VALUE) continue;
            var s=r.model.column(bx,bz);
            var sand=WorldgenContent.sand(GroundCover.sand(r.surface.sands(),sea,bx,bz,s)).defaultBlockState();
            int was=Math.max(Heights.top(chunk,Heightmap.Types.OCEAN_FLOOR_WG,x,z),Heights.top(chunk,Heightmap.Types.WORLD_SURFACE_WG,x,z));
            if(level!=Integer.MIN_VALUE) {
                int floor=Math.min(s.top(sea),level-1);
                if(floor<bottom+6||level>=top-1) continue;
                for(int y=floor-6;y<=floor;y++) {
                    var state=chunk.getBlockState(pos.set(bx,y,bz));
                    if(state.isAir()||!state.getFluidState().isEmpty()||state.canBeReplaced()) chunk.setBlockState(pos,y>=floor-1?mud:sand);
                    else if(y>=floor-1) chunk.setBlockState(pos,mud);
                }
                for(int y=floor+1;y<=Math.min(top,Math.max(was,level));y++) {
                    var want=y<=level?water:air;
                    if(chunk.getBlockState(pos.set(bx,y,bz))!=want) chunk.setBlockState(pos,want);
                }
                continue;
            }
            // A column that holds the water in: built up to its level at least, and sealed under that.
            int ground=Math.min(was,top-2);
            int held=Math.max(ground,rim);
            if(held<bottom+6) continue;
            for(int y=held-6;y<=held;y++) {
                var state=chunk.getBlockState(pos.set(bx,y,bz));
                if(state.isAir()||!state.getFluidState().isEmpty()||state.canBeReplaced()) chunk.setBlockState(pos,y==held?mud:sand);
            }
            // Its top: salt where the water evaporates, wet mud where it does not, both only at the water's own height --
            // a rim standing higher than the water is the ground round the hollow and keeps what the surface pass gave it.
            if(held<=rim+1) {
                boolean crust=oases.salt(bx,bz);
                chunk.setBlockState(pos.set(bx,held,bz),crust?halite:mud);
                if(crust&&chunk.getBlockState(pos.set(bx,held+1,bz)).isAir()
                        &&Math.floorMod(org.realisticworldgen.planet.Noise.mix(r.model.seed^0x5A17L^((long)bx<<32^bz)),7)==0)
                    chunk.setBlockState(pos,WorldgenContent.SALT_PILE.defaultBlockState());
            }
        }
    }
    /** R381. Builds the tepuis after the surface pass ({@link TepuiBlocks#build}): the cap's quartzite under its black
     *  crust, the pools the summit's own drainage stands in and the plants round them, the ledges of the wall and their
     *  ferns, the house-sized blocks of the talus with the forest floor between them, and the falls off the rim. After the
     *  pass, not before, so the tepui's own rock replaces whatever soil the pass laid on it rather than being dressed by
     *  it; before the carvers, which are masked over every column it builds, and before the features, which see its top as
     *  the ground. A chunk no tepui reaches costs one bin lookup. */
    private void buildTepuis(ChunkAccess chunk,Runtime r) {
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        if(!r.model.tepuis.touches(minX,minZ)) return;
        var pos=new BlockPos.MutableBlockPos();
        TepuiBlocks.build(r.model.tepuis,minX,minZ,getMinY()+6,topY(),
                (bx,bz)->Heights.top(chunk,Heightmap.Types.OCEAN_FLOOR_WG,bx-minX,bz-minZ),new TepuiBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {chunk.setBlockState(pos.set(x,y,z),state);}
        });
    }
    /** R220. Builds the obsidian flows after the surface pass ({@link ObsidianFlowBlocks#build}): the flow's body of glass and
     *  banded glass under its jumbled pumice carapace, the pressure ridges and spines that stand out of it, and the talus of
     *  glass, pumice and breccia aproned round its foot. After the pass, not before, so the flow buries the soil the pass laid
     *  on the ground it ran over instead of being dressed by it; before the carvers, which are masked over every column it
     *  builds, and before the features, which see its top as the ground. A chunk no flow reaches costs one bin lookup. */
    private void buildObsidianFlows(ChunkAccess chunk,Runtime r) {
        var flows=ObsidianFlows.of(r.model);
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        if(!flows.touches(minX,minZ)) return;
        var pos=new BlockPos.MutableBlockPos();
        ObsidianFlowBlocks.build(flows,r.model.seed,minX,minZ,getMinY()+6,topY(),
                (bx,bz)->Heights.top(chunk,Heightmap.Types.OCEAN_FLOOR_WG,bx-minX,bz-minZ),new ObsidianFlowBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {chunk.setBlockState(pos.set(x,y,z),state);}
        });
    }
    /** R232. Builds the peat bogs after the surface pass ({@link PeatBogBlocks#build}): the peat body, the sphagnum
     *  lawn, red hummocks and bare hags over it, the still pools on a raised bog's crest, the cotton grass, the bog oak
     *  and suspicious peat buried in it, and the stunted trees on its margin. After the pass, so the peat buries the
     *  soil the pass laid on the ground the bog grew over; before the carvers, which are masked over every column it
     *  builds, and before the features, which see its surface as the ground. A chunk no bog reaches costs one bin
     *  lookup. */
    private void buildPeatBogs(ChunkAccess chunk,Runtime r) {
        var bogs=PeatBogs.of(r.model);
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        if(!bogs.touches(minX,minZ)) return;
        var pos=new BlockPos.MutableBlockPos();
        PeatBogBlocks.build(bogs,r.model.seed,minX,minZ,getMinY()+6,topY(),
                (bx,bz)->Heights.top(chunk,Heightmap.Types.OCEAN_FLOOR_WG,bx-minX,bz-minZ),new PeatBogBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {chunk.setBlockState(pos.set(x,y,z),state);}
            @Override public void brushable(int x,int y,int z,long seed) {
                Brushables.seed(chunk,new BlockPos(x,y,z),PeatBogBlocks.FINDS,seed);
            }
        });
    }
    /** THE ORE (docs/PLAN-ore.md). Every deposit reaching the chunk ({@link Deposits}), laid by {@link DepositBlocks} after the
     *  carvers. The last pass may raise quartzite at exposed vein tips, clear of structure chunks. It
     *  reads only this chunk's own blocks and the planet model, so the world is the same whichever chunk was made first. This
     *  replaces every vanilla ore feature, which the biome files no longer list. */
    private void buildDeposits(ChunkAccess chunk,Runtime r) {
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        var pos=new BlockPos.MutableBlockPos();
        boolean pockets=r.pockets.allow(chunk);
        DepositBlocks.lay(r.model,Deposits.of(r.model),minX,minZ,Deposits.FLOOR,
                (bx,bz)->Heights.top(chunk,Heightmap.Types.OCEAN_FLOOR_WG,bx-minX,bz-minZ),new DepositBlocks.Store() {
            @Override public boolean kaolinPockets() {return mineralBeds.kaolin();}
            @Override public boolean greisenPockets() {
                return pockets&&chunk.getAllReferences().isEmpty()&&chunk.getAllStarts().isEmpty();
            }
            @Override public boolean bauxiteCrusts() {return mineralBeds.bauxite();}
            @Override public boolean openForRib(int x,int y,int z) {
                return chunk.getAllReferences().isEmpty()&&chunk.getAllStarts().isEmpty()
                        &&chunk.isInsideBuildHeight(y+3)
                        &&Heights.top(chunk,Heightmap.Types.WORLD_SURFACE_WG,x-minX,z-minZ)==y;
            }
            @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {chunk.setBlockState(pos.set(x,y,z),state);}
            @Override public void brushable(int x,int y,int z,long seed,net.minecraft.resources.ResourceKey<net.minecraft.world.level.storage.loot.LootTable> table) {
                Brushables.seed(chunk,new BlockPos(x,y,z),table,seed);
            }
        });
    }
    /** R216. Builds the hydrothermal vent fields ({@link VentBlocks#build}): fresh basalt, sulfide rubble and bacterial mat over
     *  the floor, sulfide mounds, chimneys with their orifices, and tube worms. After the surface pass, so the floor it lays is
     *  the top of the sediment the pass laid and not buried under it; before the carvers, which are masked under every column it
     *  builds, and before the features. A chunk no field reaches costs one bin lookup. */
    private void buildVents(ChunkAccess chunk) {
        var r=ready();var pos=new BlockPos.MutableBlockPos();
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        VentBlocks.build(HydrothermalVents.of(r.model),minX,minZ,getMinY()+6,topY(),
                (bx,bz)->Heights.top(chunk,Heightmap.Types.OCEAN_FLOOR_WG,bx-minX,bz-minZ),new VentBlocks.Store() {
                    @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
                    @Override public void set(int x,int y,int z,BlockState state) {chunk.setBlockState(pos.set(x,y,z),state);}
                });
    }
    /** R211. Lays the lava tubes into the chunk ({@link LavaTubeBlocks#carve}) from its precomputed codes: the bore, its glazed
     *  lining and flow floor, basalt round it where fluid or loose ground would reach the air, the breakdown and daylight
     *  growth under each skylight, and the lavacicles. After the surface pass, so a skylight's shaft cuts down through the
     *  soil the pass laid and the pass never takes a tube's floor or rubble for ground to cover; before the carvers, which
     *  are masked over every coded block. A chunk no tube reaches costs one bin lookup. */
    private void buildVolcanicCaves(ChunkAccess chunk,Runtime r,VolcanicCaves.Type family) {
        var caves=VolcanicCaves.of(r.model);
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        if(!caves.touches(family,minX,minZ)) return;
        var pos=new BlockPos.MutableBlockPos();var rock=rock(r,pos);
        VolcanicCaveBlocks.carve(caves,family,minX,minZ,getMinY()+6,topY(),rock::at,
                (x,y,z)->r.model.lavaTubes().code(x,y,z)==LavaTubes.Block.AIR
                        ||family==VolcanicCaves.Type.COLLAPSE_PIT&&caves.code(VolcanicCaves.Type.INFLATION,x,y,z)==VolcanicCaves.Block.AIR,new VolcanicCaveBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {chunk.setBlockState(pos.set(x,y,z),state);}
        });
    }

    private void carveLostWorlds(ChunkAccess chunk) {
        var r=ready();int x=chunk.getPos().getMinBlockX(),z=chunk.getPos().getMinBlockZ();
        var worlds=LostWorlds.of(r.model);if(worlds.nearChunk(x,z).isEmpty())return;
        var pos=new BlockPos.MutableBlockPos();var rock=rock(r,pos);
        LostWorldBlocks.place(worlds,LostWorldVegetation.of(r.model),x,z,getMinY()+6,topY(),rock::at,(a,b,c)->false,new LostWorldBlocks.Store() {
            @Override public BlockState get(int a,int b,int c){return chunk.getBlockState(pos.set(a,b,c));}
            @Override public void set(int a,int b,int c,BlockState state){chunk.setBlockState(pos.set(a,b,c),state);}
        },false);
    }

    private void carveInterlevelAvens(ChunkAccess chunk) {
        var r=ready();var caves=InterlevelAvens.of(r.model);
        int x0=chunk.getPos().getMinBlockX(),z0=chunk.getPos().getMinBlockZ();
        if(caves.bodiesNear(x0,z0).isEmpty())return;
        var pos=new BlockPos.MutableBlockPos();var rock=rock(r,pos);
        InterlevelAvenBlocks.carve(caves,x0,z0,getMinY()+6,topY(),rock::at,(x,y,z)->false,new InterlevelAvenBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {chunk.setBlockState(pos.set(x,y,z),state);}
        });
    }
    private void carveRiverEntrenchedMeanders(ChunkAccess chunk) {
        var r=ready();var caves=RiverEntrenchedMeanders.of(r.model);
        int x0=chunk.getPos().getMinBlockX(),z0=chunk.getPos().getMinBlockZ();
        if(caves.bodiesNear(x0,z0).isEmpty())return;
        var pos=new BlockPos.MutableBlockPos();var rock=rock(r,pos);
        RiverEntrenchedMeanderBlocks.carve(caves,x0,z0,getMinY()+6,topY(),rock::at,(x,y,z)->false,new RiverEntrenchedMeanderBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {chunk.setBlockState(pos.set(x,y,z),state);}
        });
    }
    private void carveRiverSumpAirBells(ChunkAccess chunk) {
        var r=ready();var caves=RiverSumpAirBells.of(r.model);
        int x0=chunk.getPos().getMinBlockX(),z0=chunk.getPos().getMinBlockZ();
        if(caves.bodiesNear(x0,z0).isEmpty())return;
        var pos=new BlockPos.MutableBlockPos();var rock=rock(r,pos);
        RiverSumpAirBellBlocks.carve(caves,x0,z0,getMinY()+6,topY(),rock::at,(x,y,z)->false,new RiverSumpAirBellBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {chunk.setBlockState(pos.set(x,y,z),state);}
        });
    }
    private void carveRiverCascades(ChunkAccess chunk) {
        var r=ready();var caves=RiverCaveCascades.of(r.model);
        int x0=chunk.getPos().getMinBlockX(),z0=chunk.getPos().getMinBlockZ();
        if(caves.bodiesNear(x0,z0).isEmpty())return;
        var pos=new BlockPos.MutableBlockPos();var rock=rock(r,pos);
        RiverCaveCascadeBlocks.carve(caves,x0,z0,getMinY()+6,topY(),rock::at,(x,y,z)->false,new RiverCaveCascadeBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {
                chunk.setBlockState(pos.set(x,y,z),state);
                if(state.is(Blocks.WATER)&&!state.getFluidState().isSource())
                    chunk.getFluidTicks().schedule(new net.minecraft.world.ticks.ScheduledTick<>(net.minecraft.world.level.material.Fluids.WATER,pos.immutable(),0,0));
            }
        });
    }
    // Match CaveRegistry's steam gate. Asking for the index first validates every
    // steam conduit on the planet, even for chunks far from any possible geyser.
    static @Nullable SteamCaves steamAt(PlanetModel model,int minX,int minZ) {
        if(!SteamCaves.mayTouch(model,minX,minZ)) return null;
        var caves=SteamCaves.of(model);
        return caves.touches(minX,minZ)?caves:null;
    }
    private void buildSteamCaves(ChunkAccess chunk,Runtime r) {
        int x0=chunk.getPos().getMinBlockX(),z0=chunk.getPos().getMinBlockZ();
        var caves=steamAt(r.model,x0,z0);
        if(caves==null)return;
        var pos=new BlockPos.MutableBlockPos();var rock=rock(r,pos);
        SteamCaveBlocks.carve(caves,x0,z0,getMinY()+6,topY(),rock::at,(x,y,z)->false,new SteamCaveBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {chunk.setBlockState(pos.set(x,y,z),state);}
        });
    }
    private void buildLavaTubes(ChunkAccess chunk,Runtime r) {
        var tubes=LavaTubes.of(r.model);
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        if(!reaches(CaveRegistry.Type.LAVA_TUBE,minX,minZ)) return;
        var pos=new BlockPos.MutableBlockPos();
        LavaTubeBlocks.carve(tubes,r.model.seed,minX,minZ,getMinY()+6,topY(),new LavaTubeBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {chunk.setBlockState(pos.set(x,y,z),state);}
        });
    }
    /** The carvers, with the planet's shields held clear of them and the water they cut settled afterwards.
     *
     *  26.2's carvers replaced blocks as they went and skipped any block already set in the chunk's carving mask, so the
     *  planet shielded its rivers, lakes and cave features by setting those blocks in the mask before they ran. 26.3's
     *  carvers only mark the mask, and a second pass replaces every marked block, so a pre-set bit would now carve the very
     *  block it was meant to protect. The shields are therefore a set of their own, and the replacement pass is told to pass
     *  over them exactly as it is told to pass over old chunks' blending margins. Otherwise this is NoiseBasedChunkGenerator's
     *  generateCarvers and applyCarvingMask, step for step. */
    private void applyCarvers(ChunkAccess chunk,NoiseChunk noise,Blender blender,@Nullable WorldGenRegion carverBiomeRegion,Runtime r) {
        if(SharedConstants.DEBUG_DISABLE_CARVERS||SharedConstants.debugVoidTerrain(chunk.getPos())) return;
        var shield=new CarverWater.Shield(chunk.getMinY());
        {
            long planet=r.model.seed;
            var blue=planetBiomes.hasBlueHoles()&&reaches(CaveRegistry.Type.BLUE_HOLE,chunk.getPos().getMinBlockX(),chunk.getPos().getMinBlockZ())?BlueHoles.of(r.model):null;
            var brine=planetBiomes.hasBrinePools()&&reaches(CaveRegistry.Type.BRINE_POOL,chunk.getPos().getMinBlockX(),chunk.getPos().getMinBlockZ())?BrinePools.of(r.model):null;
            var forest=planetBiomes.hasStoneForests()&&StoneForests.of(r.model).touches(chunk.getPos().getMinBlockX(),chunk.getPos().getMinBlockZ())?StoneForests.of(r.model):null;
            // R232. The peat bogs reaching this chunk, or null: a carver through a bog would drain it.
            var bog=planetBiomes.hasPeatBogs()&&PeatBogs.of(r.model).touches(chunk.getPos().getMinBlockX(),chunk.getPos().getMinBlockZ())?PeatBogs.of(r.model):null;
            // R275. The anchialine rule, where this source names one and a system reaches this chunk.
            var anchialine=planetBiomes.hasAnchialineCaves()&&reaches(CaveRegistry.Type.ANCHIALINE,chunk.getPos().getMinBlockX(),chunk.getPos().getMinBlockZ())?AnchialineCaves.of(r.model):null;
            // R268. The tiankeng rule, where this source names one and a pit reaches this chunk.
            var keng=planetBiomes.hasTiankeng()&&reaches(CaveRegistry.Type.TIANKENG,chunk.getPos().getMinBlockX(),chunk.getPos().getMinBlockZ())?Tiankengs.of(r.model):null;
            // R381. Every column a tepui builds: a carver through a cap opens the pools on it and drains them, and one
            // through the wall takes a slab out of a face that is holding two hundred blocks of rock up.
            if(planetBiomes.hasTepui()) {
                int cx0=chunk.getPos().getMinBlockX(),cz0=chunk.getPos().getMinBlockZ();
                var tepuis=r.model.tepuis;
                if(tepuis.touches(cx0,cz0)) for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
                    var column=tepuis.column(cx0+x,cz0+z);
                    if(column==null) continue;
                    for(int y=Math.max(getMinY()+6,Math.min(column.ground-org.realisticworldgen.planet.TepuiGround.ROCK_DEPTH-2,column.lowest()-1));
                        y<=Math.min(topY(),column.ceiling()+2);y++) shield.set(x,y,z);
                }
            }
            // R440. Every column of a volcano's own ground: the cinder, ash, pumice and blocky lava the surface pass
            // laid are what the edifice erupted, lying on its flank a few blocks deep, and a carver opening the ground under
            // them leaves them hanging over the hole -- eleven blocks of andesite on SMALL's stratovolcano and two of basalt
            // at a rift vent, in the world smoke. Held from the cover's own floor to the top of a fumarole's chimney.
            if(planetBiomes.hasVolcanoes()) {
                int cx0=chunk.getPos().getMinBlockX(),cz0=chunk.getPos().getMinBlockZ();
                var edifices=r.model.volcanoes;
                for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
                    int bx=cx0+x,bz=cz0+z;
                    if(!edifices.reaches(r.model.grid.cellAt(bx,bz))) continue;
                    var made=edifices.ground(bx,bz);
                    if(made==null) continue;
                    int top=Heights.top(chunk,Heightmap.Types.OCEAN_FLOOR_WG,x,z);
                    for(int y=Math.max(getMinY()+6,top-made.depth()-2);y<=Math.min(topY(),top+made.chimney()+1);y++) shield.set(x,y,z);
                }
            }
            // R220. The obsidian flows reaching this chunk, or null.
            var glass=planetBiomes.hasObsidianFlows()&&ObsidianFlows.of(r.model).touches(chunk.getPos().getMinBlockX(),chunk.getPos().getMinBlockZ())?ObsidianFlows.of(r.model):null;
            // R223. Every pingo reaching this chunk: a carver through a mound guts the bed it lifted and drops its ice lens.
            if(planetBiomes.hasPatternedGround()&&PatternedReach.possible(r.model,chunk.getPos().getMinBlockX(),chunk.getPos().getMinBlockZ())) {
                int cx0=chunk.getPos().getMinBlockX(),cz0=chunk.getPos().getMinBlockZ();
                for(var mound:PatternedGround.of(r.model).near(cx0,cz0,cx0+15,cz0+15))
                    for(int z=Math.max(0,mound.minZ()-cz0);z<=Math.min(15,mound.maxZ()-cz0);z++) for(int x=Math.max(0,mound.minX()-cx0);x<=Math.min(15,mound.maxX()-cx0);x++)
                        for(int y=Math.max(getMinY()+6,mound.base()-6);y<=Math.min(topY(),mound.top()+2);y++) shield.set(x,y,z);
            }
            // R394. Every leaning tree reaching this chunk, and the ground its field has settled: a carver through the
            // foot of a tilted trunk leaves it hanging in the air at forty degrees, which is both impossible and the
            // silhouette R168 forbids; one through a bank drains the thaw lake behind it.
            if(planetBiomes.hasThermokarst()) {
                int cx0=chunk.getPos().getMinBlockX(),cz0=chunk.getPos().getMinBlockZ();
                var karst=Thermokarst.of(r.model);
                if(karst.touches(cx0,cz0)) {
                    for(var tree:karst.trees(cx0,cz0,cx0+15,cz0+15))
                        for(int z=Math.max(0,tree.minZ()-cz0);z<=Math.min(15,tree.maxZ()-cz0);z++)
                            for(int x=Math.max(0,tree.minX()-cx0);x<=Math.min(15,tree.maxX()-cx0);x++)
                                for(int y=Math.max(getMinY()+6,tree.base()-4);y<=Math.min(topY(),tree.top()+2);y++) shield.set(x,y,z);
                    for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
                        var g=karst.ground(cx0+x,cz0+z);
                        if(g==null) continue;
                        int top=Math.max(g.top(),g.water()==Integer.MIN_VALUE?g.top():g.water());
                        for(int y=Math.max(getMinY()+6,Math.min(g.surface(),g.top())-8);y<=Math.min(topY(),top+2);y++) shield.set(x,y,z);
                    }
                }
            }
            // R391. Every pothole's basin, its water and the drift under it: a carver through the floor of a kettle
            // drains it into the cave it opens, and a kettle that does not hold water is not a pothole.
            if(planetBiomes.hasPrairiePotholes()) {
                int cx0=chunk.getPos().getMinBlockX(),cz0=chunk.getPos().getMinBlockZ();
                var potholes=PrairiePotholes.of(r.model);
                if(potholes.touches(cx0,cz0)) for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
                    var g=potholes.ground(cx0+x,cz0+z);
                    if(g==null) continue;
                    int top=Math.max(g.top(),g.water()==Integer.MIN_VALUE?g.top():g.water());
                    for(int y=Math.max(getMinY()+6,Math.min(g.surface(),g.top())-8);y<=Math.min(topY(),top+3);y++) shield.set(x,y,z);
                }
            }
            // R274. Every termite mound reaching this chunk: a carver through the foot of a spire leaves a clay chimney
            // standing on air, which is both impossible and the exact silhouette R168 forbids.
            {
                int cx0=chunk.getPos().getMinBlockX(),cz0=chunk.getPos().getMinBlockZ();
                var mounds=TermiteMounds.of(r.model);
                if(mounds.touches(cx0,cz0)) for(var m:mounds.near(cx0,cz0,cx0+15,cz0+15))
                    for(int z=Math.max(0,m.minZ()-cz0);z<=Math.min(15,m.maxZ()-cz0);z++)
                        for(int x=Math.max(0,m.minX()-cx0);x<=Math.min(15,m.maxX()-cx0);x++)
                            for(int y=Math.max(getMinY()+6,m.base()-4);y<=Math.min(topY(),m.top()+1);y++) shield.set(x,y,z);
            }
            // R365. The bank a holt is cut into: a carver through it would leave the holt standing on air.
            if(AnimalHabitats.enabled()) {
                int cx0=chunk.getPos().getMinBlockX(),cz0=chunk.getPos().getMinBlockZ();
                var holtRule=org.realisticworldgen.planet.OtterHolts.of(r.model);
                if(holtRule.touches(cx0,cz0)) for(var holt:holtRule.near(cx0,cz0,cx0+15,cz0+15)) {
                    int x=holt.x()-cx0,z=holt.z()-cz0;
                    if(x<0||x>15||z<0||z>15) continue;
                    for(int y=Math.max(getMinY()+6,holt.y()-3);y<=Math.min(topY(),holt.bankTop()+1);y++) shield.set(x,y,z);
                }
            }
            // R301. Every column of a beaver colony the world starts with: a carver through a pond's floor or its rim
            // drains it, and one through the dam takes a course out of the wall holding it.
            if(AnimalHabitats.enabled()) {
                int cx0=chunk.getPos().getMinBlockX(),cz0=chunk.getPos().getMinBlockZ();
                var colonyRule=org.realisticworldgen.planet.BeaverColonies.of(r.model);
                if(colonyRule.touches(cx0,cz0)) for(var colony:colonyRule.near(cx0,cz0,cx0+15,cz0+15))
                    for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
                        var cell=colony.at(cx0+x,cz0+z);
                        if(cell==null) continue;
                        for(int y=Math.max(getMinY()+6,cell.seal()-2);y<=Math.min(topY(),colony.crest+4);y++) shield.set(x,y,z);
                    }
            }
            // R224. Every mud edifice reaching this chunk: a carver through a cone opens its flank and drains its crater.
            if(planetBiomes.hasMudVolcanoes()) {
                int cx0=chunk.getPos().getMinBlockX(),cz0=chunk.getPos().getMinBlockZ();
                for(var v:MudVolcanoes.of(r.model).near(cx0,cz0,cx0+15,cz0+15))
                    for(int z=Math.max(0,v.minZ()-cz0);z<=Math.min(15,v.maxZ()-cz0);z++) for(int x=Math.max(0,v.minX()-cx0);x<=Math.min(15,v.maxX()-cx0);x++)
                        for(int y=Math.max(getMinY()+6,v.base()-10);y<=Math.min(topY(),v.top());y++) shield.set(x,y,z);
            }
            // R386. An oasis's pond and every column holding it in: a carver through the bed drains the water into the cave
            // it opens, and one through the rim lets it out sideways.
            if(planetBiomes.has(PlanetBiomeSource.Named.OASIS)) {
                int cx0=chunk.getPos().getMinBlockX(),cz0=chunk.getPos().getMinBlockZ();
                var oases=r.model.oases();
                if(oases.touches(cx0+8,cz0+8)) for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
                    int bx=cx0+x,bz=cz0+z;
                    int level=Math.max(oases.pond(bx,bz),oases.rim(bx,bz));
                    if(level==Integer.MIN_VALUE) continue;
                    for(int y=Math.max(getMinY()+6,level-12);y<=Math.min(topY(),level+2);y++) shield.set(x,y,z);
                }
            }
            // R270. Every column a glacier takes: a carver through a tongue guts the ice and drops what is over it.
            if(planetBiomes.hasGlaciers()) {
                int cx0=chunk.getPos().getMinBlockX(),cz0=chunk.getPos().getMinBlockZ();
                var ice=Glaciers.of(r.model);
                if(ice.touches(cx0,cz0)) for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
                    var a=ice.at(cx0+x,cz0+z);
                    if(a==null) continue;
                    for(int y=Math.max(getMinY()+6,(int)a.floor()-4);y<=Math.min(topY(),(int)a.surface()+2);y++) shield.set(x,y,z);
                }
            }
            // SURFACE-1. The flour lake's bed and bank must hold its water, and the block field's boulders and the stony desert's
            // ventifacts must stand on ground. Carvers run after all three are laid; shield the shallow foundation and everything
            // the current heightmap says they stand up through, or a cave can drain a flour lake or leave a boulder floating.
            {
                int cx0=chunk.getPos().getMinBlockX(),cz0=chunk.getPos().getMinBlockZ();
                var flour=planetBiomes.hasGlacialFlourLakes()?GlacialLakes.of(r.model):null;
                var blocks=planetBiomes.hasBlockField()?BlockFields.of(r.model):null;
                var stony=planetBiomes.hasStonyDesert()?StonyDesert.of(r.model):null;
                for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
                    int bx=cx0+x,bz=cz0+z;var sample=r.model.column(bx,bz);
                    boolean lake=flour!=null&&flour.claimant(sample,bx,bz)>=0;
                    boolean field=blocks!=null&&blocks.weight(sample,bx,bz)>0;
                    boolean desert=stony!=null&&stony.weight(sample,bx,bz)>0;
                    if(!lake&&!field&&!desert) continue;
                    int ground=(int)Math.floor(sample.height()+.5);
                    int top=Heights.top(chunk,Heightmap.Types.OCEAN_FLOOR_WG,x,z);
                    if(lake&&Double.isFinite(sample.water())) top=Math.max(top,(int)Math.floor(sample.water()));
                    for(int y=Math.max(getMinY()+6,ground-6);y<=Math.min(topY(),top+2);y++) shield.set(x,y,z);
                }
            }
            // R395. Every column an ice shelf lays: a carver through the plain or a berg leaves a slab of ice roofed over a
            // void, and one through a grounded keel's bed opens the sea into the cave it cuts.
            if(planetBiomes.hasIceShelves()) {
                int cx0=chunk.getPos().getMinBlockX(),cz0=chunk.getPos().getMinBlockZ();
                var shelves=IceShelves.of(r.model);
                if(shelves.touches(cx0,cz0)) for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
                    var a=shelves.at(cx0+x,cz0+z);
                    if(a==null) {
                        // The sea bed off the front and round a berg too: a carver cutting a pocket under its sand left a
                        // lid, and the shelf's cold biome freezing the sea over it dropped the lid and ran the water
                        // (MEDIUM's nearest shelf, 33 blocks; none in the same square without the shelf).
                        if(!shelves.skirts(cx0+x,cz0+z)) continue;
                        int ground=Heights.top(chunk,Heightmap.Types.OCEAN_FLOOR_WG,x,z);
                        for(int y=Math.max(getMinY()+6,ground-14);y<=Math.min(topY(),Math.max(ground,config.seaLevel())+2);y++) shield.set(x,y,z);
                        continue;
                    }
                    // The model's ground, not the heightmap's: by now the heightmap's top is the ice itself.
                    for(int y=Math.max(getMinY()+6,(int)Math.floor(Math.min(a.ground(),a.keel()))-6);y<=Math.min(topY(),a.top()+2);y++) shield.set(x,y,z);
                }
            }
            // R271 and R272. The two wind rules, where this source names them: a carver through a yardang ridge guts a
            // streamlined hill of soft rock and leaves it roofed over air, and one through a gypsum dune opens a void
            // under thirty thousand tonnes of loose sand. Both are the sampler's own terrain, so the shield is read off
            // the column rather than off a list: the ridge or the dune body, and a few blocks of the floor under it.
            var ridges=planetBiomes.hasYardangs()?Yardangs.of(r.model):null;
            var whiteSand=planetBiomes.hasGypsumDunes()?GypsumDunes.of(r.model):null;
            if(ridges!=null||whiteSand!=null) {
                int cx0=chunk.getPos().getMinBlockX(),cz0=chunk.getPos().getMinBlockZ();
                boolean anyRidge=ridges!=null&&ridges.nearCell(r.model.grid.cellAt(cx0+8,cz0+8));
                boolean anySand=whiteSand!=null&&whiteSand.nearCell(r.model.grid.cellAt(cx0+8,cz0+8));
                if(anyRidge||anySand) for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
                    int bx=cx0+x,bz=cz0+z;
                    double body=0;
                    if(anyRidge) body=Math.max(body,ridges.lift(bx,bz));
                    if(anySand) body=Math.max(body,whiteSand.sand(bx,bz));
                    if(body<CARVE_SHIELD) continue;
                    int ground=Heights.top(chunk,Heightmap.Types.OCEAN_FLOOR_WG,x,z);
                    for(int y=Math.max(getMinY()+6,(int)(ground-body)-6);y<=Math.min(topY(),ground+2);y++) shield.set(x,y,z);
                }
            }
            // The wind's sand, wherever the sampler laid it (Sample.sand): a carver through a dune opens a void under
            // loose sand. The dune body and a few blocks of the ground under it.
            {
                int cx0=chunk.getPos().getMinBlockX(),cz0=chunk.getPos().getMinBlockZ();
                var dunes=r.model.dunes();var grid=r.model.grid;
                if(dunes.nearCell(grid.cellAt(cx0,cz0))||dunes.nearCell(grid.cellAt(cx0+15,cz0))
                        ||dunes.nearCell(grid.cellAt(cx0,cz0+15))||dunes.nearCell(grid.cellAt(cx0+15,cz0+15)))
                    for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
                        double sand=r.model.column(cx0+x,cz0+z).sand();
                        if(sand<CARVE_SHIELD) continue;
                        int ground=Heights.top(chunk,Heightmap.Types.OCEAN_FLOOR_WG,x,z);
                        for(int y=Math.max(getMinY()+6,(int)(ground-sand)-6);y<=Math.min(topY(),ground+2);y++) shield.set(x,y,z);
                    }
            }
            // R383. A carver through a slot canyon guts the wall between a corridor and the next bend along and leaves
            // the bench roofed over a hole; a carver under a pan's crust opens a void under a dead-level salt sheet and
            // takes the level out of it. Both are read off the column rather than off a list.
            if(planetBiomes.hasSlotCanyon()) {
                var canyons=SlotCanyons.of(r.model);
                int cx0=chunk.getPos().getMinBlockX(),cz0=chunk.getPos().getMinBlockZ();
                if(canyons.touches(cx0,cz0)) for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
                    var c=canyons.column(cx0+x,cz0+z);
                    if(c==null) continue;
                    for(int y=Math.max(getMinY()+6,c.floorY-6);y<=Math.min(topY(),c.rimY+2);y++) shield.set(x,y,z);
                }
            }
            if(planetBiomes.hasSalar()) {
                var pans=Salars.of(r.model);
                int cx0=chunk.getPos().getMinBlockX(),cz0=chunk.getPos().getMinBlockZ();
                if(pans.nearCell(r.model.grid.cellAt(cx0+8,cz0+8))) for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
                    int bx=cx0+x,bz=cz0+z;
                    int ground=Heights.top(chunk,Heightmap.Types.OCEAN_FLOOR_WG,x,z);
                    if(pans.cover(bx,bz,ground)==null) continue;
                    for(int y=Math.max(getMinY()+6,ground-10);y<=Math.min(topY(),ground+2);y++) shield.set(x,y,z);
                }
            }
            // R216. The vent fields reaching this chunk, or null.
            var ventFields=planetBiomes.hasHydrothermalVents()?HydrothermalVents.of(r.model).near(chunk.getPos().getMinBlockX(),chunk.getPos().getMinBlockZ(),chunk.getPos().getMinBlockX()+15,chunk.getPos().getMinBlockZ()+15):java.util.List.<HydrothermalVents.Field>of();
            if(ventFields.isEmpty()) ventFields=null;
            // R209. A crystal chamber's every coded block: a carver through it would slice its beams and open its shell.
            var chambers=planetBiomes.hasCrystalCaves()?CrystalCaves.of(r.model).in(chunk.getPos().getMinBlockX(),chunk.getPos().getMinBlockZ()):java.util.List.<CrystalCaves.Chamber>of();
            for(var chamber:chambers) {
                int x0=Math.max(0,chamber.minX-chunk.getPos().getMinBlockX()),x1=Math.min(15,chamber.maxX-chunk.getPos().getMinBlockX());
                int z0=Math.max(0,chamber.minZ-chunk.getPos().getMinBlockZ()),z1=Math.min(15,chamber.maxZ-chunk.getPos().getMinBlockZ());
                for(int z=z0;z<=z1;z++) for(int x=x0;x<=x1;x++) for(int y=Math.max(getMinY()+6,chamber.minY);y<=Math.min(topY(),chamber.maxY);y++)
                    if(chamber.code(chunk.getPos().getMinBlockX()+x,y,chunk.getPos().getMinBlockZ()+z)!=CrystalCaves.Block.KEEP) shield.set(x,y,z);
            }
            // R213. A salt cave's every coded block: a carver through a pool's rim or the rock under it drains the brine into the cave
            // it opens, and one through the rock behind a stalactite or a crystal leaves it hanging on air.
            var saltCaves=planetBiomes.hasSaltCaves()?SaltCaves.of(r.model).in(chunk.getPos().getMinBlockX(),chunk.getPos().getMinBlockZ()):java.util.List.<SaltCaves.Cave>of();
            for(var cave:saltCaves) {
                var volume=cave.volume();
                int x0=Math.max(0,cave.minX-chunk.getPos().getMinBlockX()),x1=Math.min(15,cave.maxX-chunk.getPos().getMinBlockX());
                int z0=Math.max(0,cave.minZ-chunk.getPos().getMinBlockZ()),z1=Math.min(15,cave.maxZ-chunk.getPos().getMinBlockZ());
                for(int z=z0;z<=z1;z++) for(int x=x0;x<=x1;x++) for(int y=Math.max(getMinY()+6,cave.minY);y<=Math.min(topY(),cave.maxY);y++)
                    if(volume.code(chunk.getPos().getMinBlockX()+x,y,chunk.getPos().getMinBlockZ()+z)!=SaltCaves.Block.KEEP) shield.set(x,y,z);
            }
            // Protect the new host-driven cavities and their seals from later vanilla carvers.
            {
                int cx0=chunk.getPos().getMinBlockX(),cz0=chunk.getPos().getMinBlockZ();
                var registry=CaveRegistry.of(r.model);
                for(var family:MechanicalCaves.Type.values()) {
                    if(!mechanicalShieldReaches(registry.system(mechanicalType(family)),cx0,cz0)) continue;
                    MechanicalCaves.of(r.model).forEachShielded(family,cx0,cz0,(x,y,z)->{
                        if(y>=getMinY()+6&&y<=topY()) shield.set(x-cx0,y,z-cz0);
                    });
                }
                SandstoneCaves.of(r.model).forEachShielded(cx0,cz0,(x,y,z)->{
                    if(y>=getMinY()+6&&y<=topY()) shield.set(x-cx0,y,z-cz0);
                });
                HypogeneCaves.of(r.model).forEachShielded(cx0,cz0,(x,y,z)->{
                    if(y>=getMinY()+6&&y<=topY()) shield.set(x-cx0,y,z-cz0);
                });
                TravertineCaves.of(r.model).forEachShielded(cx0,cz0,(x,y,z)->{
                    if(y>=getMinY()+6&&y<=topY()) shield.set(x-cx0,y,z-cz0);
                });
                r.rockArches.get().forEachShielded(cx0,cz0,(x,y,z)->{
                    if(y>=getMinY()+6&&y<=topY()) shield.set(x-cx0,y,z-cz0);
                });
                SeaCaves.of(r.model).forEachShielded(cx0,cz0,(x,y,z)->{
                    if(y>=getMinY()+6&&y<=topY()) shield.set(x-cx0,y,z-cz0);
                });
                SeaCaveExtensions.of(r.model).forEachShielded(cx0,cz0,(x,y,z)->{
                    if(y>=getMinY()+6&&y<=topY()) shield.set(x-cx0,y,z-cz0);
                });
                r.flankMargin.get().forEachShielded(cx0,cz0,(x,y,z)->{
                    if(y>=getMinY()+6&&y<=topY()) shield.set(x-cx0,y,z-cz0);
                });
                RiverCaveFeatures.of(r.model).forEachShielded(cx0,cz0,(x,y,z)->{
                    if(y>=getMinY()+6&&y<=topY()) shield.set(x-cx0,y,z-cz0);
                });
                InterlevelAvens.of(r.model).forEachShielded(cx0,cz0,(x,y,z)->{
                    if(y>=getMinY()+6&&y<=topY()) shield.set(x-cx0,y,z-cz0);
                });
                RiverCaveCascades.of(r.model).forEachShielded(cx0,cz0,(x,y,z)->{
                    if(y>=getMinY()+6&&y<=topY()) shield.set(x-cx0,y,z-cz0);
                });
                RiverSumpAirBells.of(r.model).forEachShielded(cx0,cz0,(x,y,z)->{
                    if(y>=getMinY()+6&&y<=topY()) shield.set(x-cx0,y,z-cz0);
                });
                RiverEntrenchedMeanders.of(r.model).forEachShielded(cx0,cz0,(x,y,z)->{
                    if(y>=getMinY()+6&&y<=topY()) shield.set(x-cx0,y,z-cz0);
                });
                if(planetBiomes.hasLavaTubes()) for(var family:VolcanicCaves.Type.values())
                    VolcanicCaves.of(r.model).forEachShielded(family,cx0,cz0,(x,y,z)->{
                        if(y>=getMinY()+6&&y<=topY()) shield.set(x-cx0,y,z-cz0);
                    });
                if(planetBiomes.hasGlaciers()) {
                    var conduits=GlacierReach.nearby(r.model,cx0,cz0);
                    if(conduits!=null) {
                        GlacierCaves.Shield mark=(x,y,z)->{
                            if(y>=getMinY()+6&&y<=topY()) shield.set(x-cx0,y,z-cz0);
                        };
                        conduits.caves().forEachShielded(cx0,cz0,mark);
                        conduits.branches().forEachShielded(cx0,cz0,mark);
                    }
                }
                var steam=planetBiomes.hasGeyserBasins()?steamAt(r.model,cx0,cz0):null;
                if(steam!=null) steam.forEachShielded(cx0,cz0,(x,y,z)->{
                    if(y>=getMinY()+6&&y<=topY()) shield.set(x-cx0,y,z-cz0);
                });
                // VC-4. Every coded block of a magma chamber (its air, pool, seal, shell, plug and conduit lining): a carver through the seal would open the lava lake.
                if(planetBiomes.hasVolcanoes()&&r.model.magmaChambers().mayTouch(cx0,cz0)) for(var body:r.model.magmaChambers().nearChunk(cx0,cz0)) {
                    var codes=body.codes(cx0,cz0);
                    if(!codes.empty()) for(int z=0;z<16;z++) for(int x=0;x<16;x++) for(int y=Math.max(getMinY()+6,codes.minY);y<=Math.min(topY(),codes.maxY);y++)
                        if(codes.at(cx0+x,y,cz0+z)!=MagmaChambers.Code.KEEP) shield.set(x,y,z);
                }
                if(planetBiomes.hasVolcanoes()&&FumaroleIceCaves.mayTouch(r.model,cx0,cz0)) FumaroleIceCaves.of(r.model).forEachShielded(cx0,cz0,(x,y,z)->{
                    if(y>=getMinY()+6&&y<=topY()) shield.set(x-cx0,y,z-cz0);
                });
            }
            // PLAN-subsurface L5. The solver's carved cells, and the cells beside, over and under them: a vanilla carver through the wall of a
            // flooded passage opens the water to the air of the cave it cuts, and one through its roof drops the rock into the passage.
            {
                int cx0=chunk.getPos().getMinBlockX(),cz0=chunk.getPos().getMinBlockZ();
                var solverCarve=SolverCarve.of(r.model);
                if(solverCarve.touches(cx0,cz0)) {
                    var volume=solverCarve.volume(cx0,cz0);
                    if(volume!=null) volume.forEachShielded((x,y,z)->{if(y>=getMinY()+6&&y<=topY()) shield.set(x,y,z);});
                }
            }
            // R211. A lava tube's every coded block: a carver through its lining opens the glaze to the rock behind, and one
            // through the shell lets an aquifer's water or a ravine's lava reach the bore.
            if(planetBiomes.hasLavaTubes()) {
                var codes=LavaTubes.of(r.model).codes(chunk.getPos().getMinBlockX(),chunk.getPos().getMinBlockZ());
                if(!codes.empty())
                    for(int z=0;z<16;z++) for(int x=0;x<16;x++) for(int y=Math.max(getMinY()+6,codes.minY);y<=Math.min(topY(),codes.maxY);y++)
                        if(codes.at(chunk.getPos().getMinBlockX()+x,y,chunk.getPos().getMinBlockZ()+z)!=LavaTubes.Block.KEEP) shield.set(x,y,z);
            }
            for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
                int bx=chunk.getPos().getMinBlockX()+x,bz=chunk.getPos().getMinBlockZ()+z;
                var s=r.model.column(bx,bz);
                // R168: the envelope held clear of the carvers is an irregular sleeve, not a tube of constant
                // radius around the centreline. ChannelCarve's field only ever ADDS to the constants this used
                // to carry, so every column that was shielded still is, and the cave mouths that used to be
                // sheared off along one smooth cylindrical surface now break off at different distances at
                // different heights.
                // Standing water and the guaranteed core skip the field entirely, so the noise is only paid in
                // the fringe band the field actually decides.
                boolean held=Double.isFinite(s.water())&&s.water()>config.seaLevel();
                if((s.channelDistance()<ChannelCarve.CORE+ChannelCarve.SWELL||held)&&s.height()>config.seaLevel()-8) {
                    boolean always=held||s.channelDistance()<ChannelCarve.CORE;
                    int top=Math.min(topY(),(int)(Math.max(s.height(),Math.max(s.riverWater(),s.water()))+ChannelCarve.roofRise(planet,bx,bz)));
                    for(int y=Math.max(getMinY()+6,(int)Math.floor(s.height())-ChannelCarve.floorDrop(planet,bx,bz));y<=top;y++)
                        if(always||s.channelDistance()<ChannelCarve.reach(planet,bx,y,bz)) shield.set(x,y,z);
                }
                // A hollow flooded by the block-level rule above is water the model does not know about, so the
                // test above cannot protect it; shield its bed too, or a carver opens the floor and drains it.
                // Limited to ground the model placed at or near the waterline, so the open sea keeps its vanilla
                // ravines; only the low coast where blocks and model can disagree is shielded.
                int floor=Heights.top(chunk,Heightmap.Types.OCEAN_FLOOR_WG,x,z);
                if(s.height()>=config.seaLevel()-1&&floor<config.seaLevel()&&floor>=config.seaLevel()-SURFACE_FLOOD_DEPTH)
                    for(int y=Math.max(getMinY()+6,floor-ChannelCarve.floorDrop(planet,bx,bz));y<=config.seaLevel()+ChannelCarve.roofRise(planet,bx,bz);y++) shield.set(x,y,z);
                // A cave river's whole envelope, its containment ring included: a carver cutting through the ring
                // below the waterline drains the river into the cave it opened.
                var cave=r.model.caveRivers().column(bx,bz);
                if(cave!=null&&cave.carves())
                    for(int y=Math.max(getMinY()+6,cave.minY-1);y<=Math.min(topY(),cave.maxY+1);y++) shield.set(x,y,z);
                // R268. A tiankeng's air, its breakdown floor and the rock sealed round the whole of it: a carver through the
                // wall opens a hole a hundred blocks over the floor and lets an aquifer pour out of it, and one through the
                // floor drops the collapse pile into the cave under it.
                var pit=keng==null?null:keng.column(bx,bz);
                if(pit!=null)
                    for(int y=Math.max(getMinY()+6,pit.minY);y<=Math.min(topY(),pit.maxY);y++) shield.set(x,y,z);
                // R275. An anchialine cave's water, the air over it and the rock sealed round the whole of it: a carver through
                // that rock drains the fresh lens into the void it opens, and one through the floor drops the salt water out
                // from under the halocline -- either way the layer the biome exists for is gone.
                var flooded=anchialine==null?null:anchialine.column(bx,bz);
                if(flooded!=null)
                    for(int y=Math.max(getMinY()+6,flooded.minY);y<=Math.min(topY(),flooded.maxY);y++) shield.set(x,y,z);
                // R207. A blue hole's water and the rock laid round it: a carver through that rock drains the hole into the cave
                // it opens, or floods the cave from the sea.
                var hole=blue==null?null:blue.column(bx,bz);
                if(hole!=null)
                    for(int y=Math.max(getMinY()+6,hole.minY);y<=Math.min(topY(),hole.maxY);y++) if(hole.hole(y)||hole.shell(y)) shield.set(x,y,z);
                // R217. A brine pool's brine, its bowl and the shore sealed round it: a carver through the floor drains the brine into
                // the cave it opens, and one through the shore lets the sea in under it.
                var pool=brine==null?null:brine.column(bx,bz);
                if(pool!=null) {
                    int ground=Heights.top(chunk,Heightmap.Types.OCEAN_FLOOR_WG,x,z);
                    for(int y=Math.max(getMinY()+6,Math.min(ground,pool.pool.deepest)-6);y<=Math.min(topY(),Math.max(ground,pool.pool.surface)+2);y++) shield.set(x,y,z);
                }
                // R208. A stone forest's pinnacles and the ground under them and its slots: a canyon carver through the foot of a
                // pinnacle leaves its blade standing on air, and one through a slot's floor drops its soil into the cave.
                var pillar=forest==null?null:forest.column(bx,bz);
                if(pillar!=null&&(pillar.pinnacle||pillar.slot))
                    for(int y=Math.max(getMinY()+6,Math.min(pillar.floor,pillar.ground)-6);y<=Math.min(topY(),pillar.top);y++) shield.set(x,y,z);
                // R220. An obsidian flow's body, its talus and the ground under both: a carver through the foot of a front leaves
                // thirty metres of glass standing on air, and one through the ridged top opens a hole nothing could have made.
                var flow=glass==null?null:glass.column(bx,bz);
                if(flow!=null)
                    for(int y=Math.max(getMinY()+6,flow.ground-6);y<=Math.min(topY(),flow.top);y++) shield.set(x,y,z);
                // R232. A peat bog's body, its pools and the ground under both: a carver through the base of the peat drains the
                // whole deposit into the cave it opens, which is the one thing that would stop a bog being a bog.
                var peat=bog==null?null:bog.column(bx,bz);
                if(peat!=null)
                    for(int y=Math.max(getMinY()+6,peat.ground-6);y<=Math.min(topY(),Math.max(peat.top,peat.pool()?peat.water:peat.top)+2);y++) shield.set(x,y,z);
                // R216. A vent field's ground under its mounds, chimneys, mats and worms, and the water they stand in: a carver through
                // the floor leaves a chimney standing on air.
                var ventRocks=ventFields==null?null:HydrothermalVents.column(ventFields,bx,bz,floor);
                if(ventRocks!=null)
                    for(int y=Math.max(getMinY()+6,floor-6);y<=Math.min(topY(),floor+ventRocks.length);y++) shield.set(x,y,z);
            }
        }
        var resolver=biomeSource.createUncachedResolver(r.random);
        var random=new WorldgenRandom(new LegacyRandomSource(RandomSupport.generateUniqueSeed()));
        var pos=chunk.getPos();
        var context=VerticalAnchor.Context.from(this,chunk.getHeightAccessorForGeneration());
        int protectedBlocksOnTop=chunk.isUpgrading()?0:7;
        var mask=new CarvingMask(context.minY()+1,context.maxY()-protectedBlocksOnTop);
        // PLAN-subsurface 11b: the columns of this chunk the rock lets the caves' carvers cut (null: all of them, as before).
        var rock=RockCaves.of(r.model);boolean[] allowed=null;
        if(!RockCaves.OFF) {
            allowed=new boolean[256];boolean all=true;
            for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
                allowed[x|z<<4]=rock.permits(pos.getMinBlockX()+x,pos.getMinBlockZ()+z);
                all&=allowed[x|z<<4];
            }
            if(all) allowed=null;
        }
        for(int dx=-8;dx<=8;dx++) for(int dz=-8;dz<=8;dz++) {
            var source=new ChunkPos(pos.x()+dx,pos.z()+dz);
            var settings=carverBiomeRegion!=null
                    ?carverBiomeRegion.getChunk(source.x(),source.z()).carverBiome(()->carverSettings(resolver,source))
                    :carverSettings(resolver,source);
            int index=0;
            for(var carver:settings.getCarvers()) {
                random.setLargeFeatureSeed(r.random.seed()+index,source.x(),source.z());
                if(carver.value().isStartChunk(random)) {
                    // PLAN-subsurface 11b: the rock decides whether a carver starts and where it may cut (RockCaves). The canyon is a surface
                    // form and follows the terrain's own ravines; the caves follow the rock. The stream of the carver's own random is the
                    // same for the carvers that are kept, since the decision is a hash of the start chunk, not a draw from it.
                    boolean canyon=isCanyon(carver);
                    double sx=source.getMinBlockX()+8,sz=source.getMinBlockZ()+8;
                    double keep=canyon?rock.canyonKeep(sx,sz):rock.keep(sx,sz);
                    if(keep<1&&Noise.unit(r.model.seed^0x0CA5E7A1B2L^((long)source.x()*0x9E3779B97F4A7C15L)^((long)source.z()*0xC2B2AE3D27D4EB4FL)^(index*0x165667B19E3779F9L))>=keep) {index++;continue;}
                    carver.value().carve(context,random,pos,source,canyon||allowed==null?mask:new RockCarverOutput(mask,allowed));
                }
                index++;
            }
        }
        if(mask.isEmpty()) return;
        var blending=blender.getCarvingFilter();
        CarvingMask.Filter filter=(x,y,z)->!shield.get(x,y,z)&&(blending==null||blending.test(x,y,z));
        // R245. What the carvers cut out of water is water again, and what they open under water floods (CarverWater). Only
        // the blocks the carvers themselves marked and were allowed to replace count as carved.
        var water=CarverWater.before(chunk);
        var carved=CarverWater.carved(chunk,mask,filter);
        applyCarvingMask(chunk,mask,r,noise,filter);
        CarverWater.after(chunk,water,carved);
    }
    /** Whether a carver is vanilla's canyon (the ravine), the one carver that is a surface form. */
    private static boolean isCanyon(Holder<?> carver) {
        return carver.unwrapKey().map(k->k.identifier().getPath().equals("canyon")).orElse(false);
    }
    /** The mask a cave carver writes to: a cell is marked only in a column the rock lets a cave cut. */
    record RockCarverOutput(CarvingMask mask,boolean[] allowed) implements net.minecraft.world.level.chunk.CarverOutput {
        @Override public void carve(int x,int y,int z) {if(allowed[(x&15)|(z&15)<<4]) mask.carve(x,y,z);}
        @Override public int minY() {return mask.minY();}
        @Override public int maxY() {return mask.maxY();}
    }
    private BiomeGenerationSettings carverSettings(NoiseBiomeResolver resolver,ChunkPos source) {
        return getBiomeGenerationSettings(resolver.getNoiseBiome(QuartPos.fromBlock(source.getMinBlockX()),0,QuartPos.fromBlock(source.getMinBlockZ())));
    }
    /** After the planet's material pass, each marked block the filter allows and bedrock does not refuse becomes what
     *  the aquifer holds there, and grass exposed over dirt has the dirt re-covered by the material rules. */
    private void applyCarvingMask(ChunkAccess chunk,CarvingMask mask,Runtime r,NoiseChunk noise,CarvingMask.Filter filter) {
        var chunkPos=chunk.getPos();var blockPos=new BlockPos.MutableBlockPos();var helperPos=new BlockPos.MutableBlockPos();
        var aquifer=noise.aquifer();
        var context=new MaterialRuleContext(r.random.materialSystem(),r.random,noise.volume(),noise.cachingSamplers(),chunk,null);
        var rule=r.settings.materialRule().value().compile(context);
        CarverWater.visitRuns(mask,(x,z,bottomY,topY)->{
            boolean hasGrass=false;
            int worldX=chunkPos.getBlockX(x),worldZ=chunkPos.getBlockZ(z);
            for(int worldY=topY;worldY>=bottomY;worldY--) {
                if(!filter.test(x,worldY,z)) continue;
                blockPos.set(worldX,worldY,worldZ);
                var blockState=chunk.getBlockState(blockPos);
                if(blockState.is(BlockTags.UNCARVABLE)) continue;
                if(blockState.is(Blocks.GRASS_BLOCK)||blockState.is(Blocks.MYCELIUM)) hasGrass=true;
                var state=aquifer.computeSubstance(worldX,worldY,worldZ,0.0);
                if(state==null) continue;
                chunk.setBlockState(blockPos,state);
                if(aquifer.shouldScheduleFluidUpdate()&&!state.getFluidState().isEmpty()) chunk.markPosForPostProcessing(blockPos);
                if(hasGrass) {
                    helperPos.setWithOffset(blockPos,Direction.DOWN);
                    if(chunk.getBlockState(helperPos).is(Blocks.DIRT)) {
                        context.updateXZ(worldX,worldZ,0,0);
                        context.updateY(1,1,state.getFluidState().isEmpty()?Integer.MIN_VALUE:worldY+1,worldY-1);
                        var top=rule.tryApply(worldX,worldY-1,worldZ);
                        if(top!=null&&top.is(Blocks.WATER))
                            top=GroundCover.waterOnFloor(context.getBiome(),chunk.getBlockState(helperPos),top,!state.getFluidState().isEmpty());
                        if(top!=null) {
                            chunk.setBlockState(helperPos,top);
                            if(!top.getFluidState().isEmpty()) chunk.markPosForPostProcessing(helperPos);
                        }
                    }
                }
            }
        });
    }
    @Override public void applyBiomeDecoration(WorldGenLevel level,ChunkAccess chunk,StructureManager structures) {
        try(var canopyCapture=SeasonalCanopyWriteCapture.begin(model().fingerprint())) {
        // LB-4. The land boulders, FIRST: vanilla vegetation, the top-layer freeze and every later pass then see the boulder as ground (BOULDERS.md 5.2).
        var wrenLedges=LandBoulderBlocks.place(level,chunk,structures,model(),ready().materials());
        // Accents run after all vanilla features so decoration ordering cannot erase them.
        super.applyBiomeDecoration(level,chunk,structures);placeLandmarkColumns(level,chunk);
        var decorationGround=DecoDecoration.groundOf(level,chunk,structures);
        placeSprayAccents(level,chunk,decorationGround);placeRiverHeads(level,chunk,structures);// RR-10
        if(subBiomes) SubBiomeDecoration.place(level,chunk,model(),structures);
        if(planetBiomes.hasGlowCaves()) GlowCaveDecoration.place(level,chunk,model(),structures,glowCaveDetails);
        // R212. After the mangroves have laid their roots, the oysters on them.
        if(planetBiomes.hasBioluminescentBays()) BioBayDecoration.place(level,chunk,model());
        // R319. The whale falls the model sited on the deep floor under the whales' own roads. It runs before the kelp
        // and after the sub-biomes for no reason but tidiness: a fall is laid in deep water, where nothing else this
        // generator lays can reach, so nothing can be laid through it and it can be laid through nothing.
        WhaleFallDecoration.place(level,chunk,model());
        // R215. The kelp forests' plants on the reef the surface pass bared, and vanilla's kelp out of reef-warm water.
        if(planetBiomes.hasKelpForests()) KelpForestDecoration.place(level,chunk,model());
        // R254. The páramo's stand — its frailejones, its tussock grass and its cushion bog — over the ground the surface
        // pass left, after every vanilla feature: the biome's own features plant nothing here,
        // so nothing of the mountain's ordinary cover is laid through it.
        if(planetBiomes.hasParamo()) ParamoDecoration.place(level,chunk,model());
        // R303. The hollows and the dead standing trunks of an old wood, cut into the trees every feature above has just
        // grown -- after the trees, necessarily, and before the gas below, which kills a wood rather than ageing it.
        // BV-6. Before the hollows: a tree near a beaver colony's water that is to fall (vanilla's own fallen tree in its place) takes no hollow.
        AnimalHabitats.current().fellTrees(level,chunk,model(),this);
        TreeHollowDecoration.place(level,chunk,model(),subBiomes&&oldGrowthSnags);
        BirdNestDecoration.place(level,chunk,model());// BN-13
        for(var ledge:wrenLedges) ledge.place(level,model(),BirdNestDecoration::exists);
        // R388. The lomas's stand -- its rootless tillandsias on bare ground and the herb flush on the thin soil under
        // the densest of them -- over the ground the surface pass left, after every vanilla feature, as the páramo's
        // is. The biome's own features plant nothing, so the only green on this coast is the green this lays.
        if(planetBiomes.hasLomas()) LomasDecoration.place(level,chunk,model());
        // R392. The fynbos's stand at the age each fire patch is, over the podzol and sand the surface pass left, after
        // every vanilla feature for the páramo's reason: the biome plants nothing of its own, so nothing is laid through it.
        if(planetBiomes.hasFynbos()) FynbosDecoration.place(level,chunk,model());
        // R386. An oasis's stand -- the date palms, the green under them and the reeds at the water -- over the soil the
        // surface pass laid and round the pond the chunk generator laid with the ground, after every vanilla feature for
        // the páramo's reason. It places no water and takes none away.
        if(planetBiomes.hasOasis()) OasisDecoration.place(level,chunk,model());
        // R479-R485. The dry and cold blocks -- fulgurites, desert varnish, penitentes, frost flowers, brinicles,
        // stromatolites and coquina -- each on the ground its cause left, after every feature and the freeze.
        DryColdDecoration.place(level,chunk,model(),planetBiomes);
        // DECO-BLOCKS. The decoration frame: rock moss and river algae on the river's real stone, then the shore, pebble,
        // branch and lichen placers (empty until their cards land), in a fixed order, hash-driven and chunk-local.
        DecoDecoration.place(decorationGround,chunk,model());
        // VO-20. The rewards of a volcano that are earned by looking: peridotite nodules in fresh basalt, gold in the bleached rock under a dormant
        // arc volcano, amethyst geodes in old basalt. Underground and in the flow column; replaces solid rock only.
        if(planetBiomes.hasVolcanoes()) VolcanicOres.place(level,chunk,model(),structures);
        // VO-17b. What comes back to a volcano by the age of its ground (lichen, moss, fireweed, ferns, saplings, ash soil) and the dead snags of fresh ash in forest country: before the gas below, which kills what is planted on a pool's floor.
        if(planetBiomes.hasVolcanoes()) VolcanoDecoration.place(level,chunk,model(),structures);
        // VO-19. The dead ground of a volcano's carbon dioxide pool and the reward inside it: no plant on the pool floor, sulfur in patches, potent sulfur and sulfur
        // spikes only where the air costs a bar of breath (c >= .3), bone piles as the animal clue. After every feature, which have just planted the floor.
        if(planetBiomes.hasVolcanoes()) VolcanicGasGround.place(level,chunk,model(),structures);
        // R269. The dead ground under a limnic lake's gas, LAST of all: it has to kill the flowers, grass and
        // saplings every vanilla feature above has just laid, including the ones seeded across the border from the
        // living biome next door, rather than be laid under them.
        if(planetBiomes.hasLimnicGas()) dressLimnicGas(chunk);
        // PLAN-subsurface L5 and G. The solver's caves dressed from their own conditions (CaveDressing): speleothems, flowstone, rubble, moss and roots, frost. After every
        // feature, so it sees what vanilla laid there and never lays on it, and before the settle, which puts right anything it or a feature did to the water.
        dressSolverCaves(level,chunk);
        settleMechanical(level,chunk);
        settleSandstoneCaves(level,chunk);
        settleHypogeneCaves(level,chunk);
        settleTravertineCaves(level,chunk);
        settleRockArches(level,chunk);
        settleSeaCaves(level,chunk);
        settleSeaCaveExtensions(level,chunk);
        settleFlankMarginCaves(level,chunk);
        // Restore solver cells before the later glacier conduits and their ice shells.
        settleSolver(level,chunk);
        settleInterlevelAvens(level,chunk);
        settleRiverCaverns(level,chunk);
        settleRiverCascades(level,chunk);
        settleRiverSumpAirBells(level,chunk);
        settleRiverEntrenchedMeanders(level,chunk);
        if(planetBiomes.hasLavaTubes()) {
            settleVolcanicCaves(level,chunk,VolcanicCaves.Type.INFLATION,CaveRegistry.Type.LAVA_INFLATION);
            settleVolcanicCaves(level,chunk,VolcanicCaves.Type.COLLAPSE_PIT,CaveRegistry.Type.LAVA_COLLAPSE_PIT);
        }
        if(planetBiomes.hasVolcanoes()) settleMagmaChambers(level,chunk);
        if(planetBiomes.hasGeyserBasins()) settleSteamCaves(level,chunk);
        if(planetBiomes.hasGlaciers()) settleGlacierCaves(level,chunk);
        settleLostWorlds(level,chunk);
        placeHallOfGiants(level,chunk);
        if(mineralBeds.geodes()) MicroGeodeBlocks.place(chunk,model(),planetBiomes.hasLavaTubes());
        // Only the final ice roofs and cave mouths can tell us where there is headroom.
        IcicleDecoration.place(decorationGround,model(),chunk.getPos().getMinBlockX(),chunk.getPos().getMinBlockZ());
        // Final underground mutation, after vanilla features and every authored cave settle. Its complete chunk slice is
        // preflighted against the blocks now present, so no later repair can puncture an enclosed mercury basin.
        if(planetBiomes.hasMercuryCaves()) carveMercuryCaves(chunk);
        // Loose specimens fit only in open water left after all seabed and cave decoration.
        ManganeseFields.place(chunk,model());
        // The actual bed, habitat and structure bounds and finished water cover must all agree.
        if(mineralBeds.lowlandRocks()) LowlandRiverRocks.place(decorationGround,model(),chunk.getPos().getMinBlockX(),chunk.getPos().getMinBlockZ());
        ownGeneratedSurfaceSnow(chunk,WorldgenContent.SURFACE_SNOW.defaultBlockState());
        }
    }
    /** Tag exposed natural snow only while the chunk is being generated. Player-placed vanilla snow keeps its own
     *  block identity, so a later weather catch-up can thaw the natural cover without touching a player's construction.
     *  Cave snow and permanent snow/ice masses remain their feature's blocks. */
    static void ownGeneratedSurfaceSnow(ChunkAccess chunk,BlockState ownedSnow) {
        var pos=new BlockPos.MutableBlockPos();int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        for(int z=0;z<16;z++)for(int x=0;x<16;x++) {
            // TERRAIN snapshots WORLD_SURFACE_WG before trees and the vanilla snow pass.
            // Only WORLD_SURFACE tracks their writes during decoration.
            int exposed=Heights.top(chunk,Heightmap.Types.WORLD_SURFACE,x,z);
            int floor=Heights.top(chunk,Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,x,z);
            for(int n=0;n<3;n++) {
                int y=n==0?exposed:n==1?floor:floor+1;
                if(n>0&&y==exposed)continue;
                pos.set(minX+x,y,minZ+z);
                var state=chunk.getBlockState(pos);
                if(state.is(Blocks.SNOW))chunk.setBlockState(pos,ownedSnow
                        .setValue(net.minecraft.world.level.block.SnowLayerBlock.LAYERS,
                                state.getValue(net.minecraft.world.level.block.SnowLayerBlock.LAYERS)));
            }
        }
    }
    /** Restore the accepted collapse after surface features, then place its reserved native forest. */
    private void settleLostWorlds(WorldGenLevel level,ChunkAccess chunk) {
        var r=ready();int x=chunk.getPos().getMinBlockX(),z=chunk.getPos().getMinBlockZ();
        var worlds=LostWorlds.of(r.model);if(worlds.nearChunk(x,z).isEmpty())return;
        var pos=new BlockPos.MutableBlockPos();var rock=rock(r,pos);
        var later=laterCaves(CaveRegistry.of(r.model),CaveRegistry.Type.LOST_WORLD,x,z);
        LostWorldBlocks.place(worlds,LostWorldVegetation.of(r.model),x,z,getMinY()+6,topY(),rock::at,
                (a,b,c)->ownedBy(later,a,b,c),new LostWorldBlocks.Store() {
            @Override public BlockState get(int a,int b,int c){return chunk.getBlockState(pos.set(a,b,c));}
            @Override public void set(int a,int b,int c,BlockState state){CaveEdgeRepair.set(level,pos,a,b,c,state);}
        },true);
    }

    /** Complete flat calcite chains use the settled room and yield to all later cave owners. */
    private void placeHallOfGiants(WorldGenLevel level,ChunkAccess chunk) {
        var r=ready();int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        if(!SolverCarve.of(r.model).touches(minX,minZ)) return;
        var halls=org.realisticworldgen.planet.HallOfGiants.of(r.model);
        if(halls.nearChunk(minX,minZ).isEmpty()) return;
        var later=laterCaves(CaveRegistry.of(r.model),CaveRegistry.Type.SOLVER,minX,minZ);
        var pos=new BlockPos.MutableBlockPos();
        HallOfGiantsBlocks.place(halls,minX,minZ,getMinY()+6,topY(),(x,y,z)->ownedBy(later,x,y,z),new HallOfGiantsBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return level.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {level.setBlock(pos.set(x,y,z),state,2);}
        },state->state.getFluidState().isEmpty()&&state.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE,BlockPos.ZERO));
    }
    /** PLAN-subsurface L5 and G. Dresses the chunk's carved caves ({@link CaveDressing}): reads this chunk's own blocks and the planet model, writes this chunk's columns only. A chunk no
     *  passage reaches costs the carve's gate (a bin lookup). */
    private void dressSolverCaves(WorldGenLevel level,ChunkAccess chunk) {
        var r=ready();var carve=SolverCarve.of(r.model);
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        if(!carve.touches(minX,minZ)) return;
        var halls=org.realisticworldgen.planet.HallOfGiants.of(r.model).nearChunk(minX,minZ);
        var lost=LostWorlds.of(r.model).nearChunk(minX,minZ);
        CaveDressing.Reserve reserve=halls.isEmpty()&&lost.isEmpty()?CaveDressing.NO_RESERVE:(x,y,z)->{
            for(var hall:halls) if(hall.claims(x,y,z)||hall.reserved(x,y,z)) return true;
            for(var body:lost) if(body.claims(x,y,z)||body.reserved(x,y,z)) return true;
            return false;
        };
        var pos=new BlockPos.MutableBlockPos();
        CaveDressing.dress(carve,org.realisticworldgen.planet.CaveEnvironment.of(r.model),minX,minZ,getMinY()+6,topY(),reserve,new CaveDressing.Store() {
            @Override public boolean caveOnyx() {return mineralBeds.onyx();}
            @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {level.setBlock(pos.set(x,y,z),state,2);}
        },CaveDressing.GAME_KINDS);
    }
    /** Preserve earlier dry junctions while repairing dry cave walls. Later solver volumes own their
     * intersections, including their water and rims; a dry repair must never erase those cells. */
    private void settleMechanical(WorldGenLevel level,ChunkAccess chunk) {
        var r=ready();var registry=CaveRegistry.of(r.model);
        int cx=chunk.getPos().x(),cz=chunk.getPos().z();var pos=new BlockPos.MutableBlockPos();var rock=rock(r,pos);
        var store=new MechanicalCaveBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return level.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {CaveEdgeRepair.set(level,pos,x,y,z,state);}
        };
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
            if((dx!=0||dz!=0)&&!level.hasChunk(cx+dx,cz+dz)) continue;
            int x0=(cx+dx)*16,z0=(cz+dz)*16;
            for(var family:MechanicalCaves.Type.values()) {
                var current=mechanicalType(family);
                if(!registry.touches(current,x0,z0)) continue;
                var caves=MechanicalCaves.of(r.model);
                var later=laterCaves(registry,current,x0,z0);
                var earlier=new java.util.ArrayList<CaveRegistry.System>();
                for(var type:CaveRegistry.CARVE_ORDER) {
                    if(type==current) break;
                    var system=registry.system(type);if(system.measurable()&&system.touches(x0,z0)) earlier.add(system);
                }
                MechanicalCaveBlocks.Skip skip=(x,y,z)->{
                    if(ownedBy(later,x,y,z)) return true;
                    if(!store.get(x,y,z).getFluidState().isEmpty()) return false;
                    for(var system:earlier) if(system.hollow(x,y,z)) return true;
                    return false;
                };
                MechanicalCaveBlocks.settle(caves,family,x0,z0,getMinY()+6,topY(),rock::at,store,skip);
            }
        }
    }
    /** Repair each sandstone shelter after decoration, preserving earlier dry junctions and later owned volumes. */
    private void settleSandstoneCaves(WorldGenLevel level,ChunkAccess chunk) {
        var r=ready();var caves=SandstoneCaves.of(r.model);var registry=CaveRegistry.of(r.model);
        int cx=chunk.getPos().x(),cz=chunk.getPos().z();var pos=new BlockPos.MutableBlockPos();var rock=rock(r,pos);
        var store=new SandstoneCaveBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return level.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {level.setBlock(pos.set(x,y,z),state,2);}
        };
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
            if((dx!=0||dz!=0)&&!level.hasChunk(cx+dx,cz+dz)) continue;
            int x0=(cx+dx)*16,z0=(cz+dz)*16;
            if(!caves.touches(x0,z0)) continue;
            var later=laterCaves(registry,CaveRegistry.Type.SANDSTONE_CAVE,x0,z0);
            var earlier=new java.util.ArrayList<CaveRegistry.System>();
            for(var type:CaveRegistry.CARVE_ORDER) {
                if(type==CaveRegistry.Type.SANDSTONE_CAVE) break;
                var system=registry.system(type);if(system.measurable()&&system.touches(x0,z0)) earlier.add(system);
            }
            SandstoneCaveBlocks.Skip skip=(x,y,z)->{
                if(ownedBy(later,x,y,z)) return true;
                if(!store.get(x,y,z).getFluidState().isEmpty()) return false;
                for(var system:earlier) if(system.hollow(x,y,z)) return true;
                return false;
            };
            SandstoneCaveBlocks.settle(caves,x0,z0,getMinY()+6,topY(),rock::at,store,skip);
        }
    }

    private void settleHypogeneCaves(WorldGenLevel level,ChunkAccess chunk) {
        var r=ready();var caves=HypogeneCaves.of(r.model);var registry=CaveRegistry.of(r.model);
        int cx=chunk.getPos().x(),cz=chunk.getPos().z();var pos=new BlockPos.MutableBlockPos();var rock=rock(r,pos);
        var store=new HypogeneCaveBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return level.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {level.setBlock(pos.set(x,y,z),state,2);}
        };
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
            if((dx!=0||dz!=0)&&!level.hasChunk(cx+dx,cz+dz)) continue;
            int x0=(cx+dx)*16,z0=(cz+dz)*16;
            if(!caves.touches(x0,z0)) continue;
            var later=laterCaves(registry,CaveRegistry.Type.HYPOGENE_CAVE,x0,z0);
            HypogeneCaveBlocks.Skip skip=(x,y,z)->ownedBy(later,x,y,z);
            HypogeneCaveBlocks.settle(caves,x0,z0,getMinY()+6,topY(),rock::at,store,skip);
        }
    }

    private void settleTravertineCaves(WorldGenLevel level,ChunkAccess chunk) {
        var r=ready();var caves=TravertineCaves.of(r.model);var registry=CaveRegistry.of(r.model);
        int cx=chunk.getPos().x(),cz=chunk.getPos().z();var pos=new BlockPos.MutableBlockPos();var rock=rock(r,pos);
        var store=new TravertineCaveBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return level.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {level.setBlock(pos.set(x,y,z),state,2);}
        };
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
            if((dx!=0||dz!=0)&&!level.hasChunk(cx+dx,cz+dz)) continue;
            int x0=(cx+dx)*16,z0=(cz+dz)*16;
            if(!caves.touches(x0,z0)) continue;
            var later=laterCaves(registry,CaveRegistry.Type.TRAVERTINE_CAVE,x0,z0);
            TravertineCaveBlocks.Skip skip=(x,y,z)->ownedBy(later,x,y,z);
            TravertineCaveBlocks.settle(caves,x0,z0,getMinY()+6,topY(),rock::at,store,skip);
        }
    }

    private void settleRockArches(WorldGenLevel level,ChunkAccess chunk) {
        var r=ready();var caves=r.rockArches.get();var registry=CaveRegistry.of(r.model);
        int cx=chunk.getPos().x(),cz=chunk.getPos().z();var pos=new BlockPos.MutableBlockPos();var rock=rock(r,pos);
        var store=new RockArchBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return level.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {level.setBlock(pos.set(x,y,z),state,2);}
        };
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
            if((dx!=0||dz!=0)&&!level.hasChunk(cx+dx,cz+dz)) continue;
            int x0=(cx+dx)*16,z0=(cz+dz)*16;
            if(!caves.touches(x0,z0)) continue;
            var later=laterCaves(registry,CaveRegistry.Type.ROCK_ARCH,x0,z0);
            var earlier=new java.util.ArrayList<CaveRegistry.System>();
            for(var type:CaveRegistry.CARVE_ORDER) {
                if(type==CaveRegistry.Type.ROCK_ARCH) break;
                var system=registry.system(type);if(system.measurable()&&system.touches(x0,z0)) earlier.add(system);
            }
            RockArchBlocks.Skip skip=(x,y,z)->{
                if(ownedBy(later,x,y,z)) return true;
                if(!store.get(x,y,z).getFluidState().isEmpty()) return false;
                for(var system:earlier) if(system.hollow(x,y,z)) return true;
                return false;
            };
            RockArchBlocks.settle(caves,x0,z0,getMinY()+6,topY(),rock::at,store,skip);
        }
    }

    private void settleSeaCaves(WorldGenLevel level,ChunkAccess chunk) {
        var r=ready();var caves=SeaCaves.of(r.model);var registry=CaveRegistry.of(r.model);
        int cx=chunk.getPos().x(),cz=chunk.getPos().z();var pos=new BlockPos.MutableBlockPos();var rock=rock(r,pos);
        var store=new SeaCaveBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return level.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {CaveEdgeRepair.set(level,pos,x,y,z,state);}
        };
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
            if((dx!=0||dz!=0)&&!level.hasChunk(cx+dx,cz+dz)) continue;
            int x0=(cx+dx)*16,z0=(cz+dz)*16;
            if(!caves.touches(x0,z0)) continue;
            var later=laterCaves(registry,CaveRegistry.Type.SEA_CAVE,x0,z0);
            SeaCaveBlocks.settle(caves,x0,z0,getMinY()+6,topY(),rock::at,store,(x,y,z)->ownedBy(later,x,y,z));
        }
    }

    private void settleSeaCaveExtensions(WorldGenLevel level,ChunkAccess chunk) {
        var r=ready();var caves=SeaCaveExtensions.of(r.model);var registry=CaveRegistry.of(r.model);
        int cx=chunk.getPos().x(),cz=chunk.getPos().z();var pos=new BlockPos.MutableBlockPos();var rock=rock(r,pos);
        var store=new SeaCaveExtensionBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return level.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {CaveEdgeRepair.set(level,pos,x,y,z,state);}
        };
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
            if((dx!=0||dz!=0)&&!level.hasChunk(cx+dx,cz+dz)) continue;
            int x0=(cx+dx)*16,z0=(cz+dz)*16;
            if(!caves.touches(x0,z0)) continue;
            var later=laterCaves(registry,CaveRegistry.Type.SEA_CAVE_EXTENSION,x0,z0);
            SeaCaveExtensionBlocks.settle(caves,x0,z0,getMinY()+6,topY(),rock::at,
                    (x,y,z)->ownedBy(later,x,y,z),store);
        }
    }

    private void settleFlankMarginCaves(WorldGenLevel level,ChunkAccess chunk) {
        var r=ready();var caves=r.flankMargin.get();var registry=CaveRegistry.of(r.model);
        int cx=chunk.getPos().x(),cz=chunk.getPos().z();var pos=new BlockPos.MutableBlockPos();var rock=rock(r,pos);
        var store=new FlankMarginCaveBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return level.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {CaveEdgeRepair.set(level,pos,x,y,z,state);}
        };
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
            if((dx!=0||dz!=0)&&!level.hasChunk(cx+dx,cz+dz)) continue;
            int x0=(cx+dx)*16,z0=(cz+dz)*16;
            if(!caves.touches(x0,z0)) continue;
            var later=laterCaves(registry,CaveRegistry.Type.FLANK_MARGIN_CAVE,x0,z0);
            FlankMarginCaveBlocks.settle(caves,x0,z0,getMinY()+6,topY(),rock::at,store,(x,y,z)->ownedBy(later,x,y,z));
        }
    }

    private void settleRiverCaverns(WorldGenLevel level,ChunkAccess chunk) {
        var r=ready();var features=RiverCaveFeatures.of(r.model);
        int x0=chunk.getPos().getMinBlockX(),z0=chunk.getPos().getMinBlockZ();
        if(!features.touches(x0,z0)) return;
        var pos=new BlockPos.MutableBlockPos();var rock=rock(r,pos);
        var later=laterCaves(CaveRegistry.of(r.model),CaveRegistry.Type.RIVER_CAVERN,x0,z0);
        var deltas=RiverCaveDeltas.of(r.model);
        RiverCaveFeatureBlocks.settle(features,x0,z0,getMinY()+6,topY(),rock::at,
                (x,y,z)->ownedBy(later,x,y,z)||deltas.code(x,y,z)==RiverCaveDeltas.Block.SEDIMENT,new RiverCaveFeatureBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return level.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {
                CaveEdgeRepair.set(level,pos,x,y,z,state);
                if(state.is(Blocks.WATER)&&!state.getFluidState().isSource())
                    level.scheduleTick(pos.immutable(),net.minecraft.world.level.material.Fluids.WATER,1);
            }
        });
        RiverCaveDeltaBlocks.place(deltas,x0,z0,getMinY()+6,topY(),(x,y,z)->ownedBy(later,x,y,z),new RiverCaveDeltaBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return level.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {level.setBlock(pos.set(x,y,z),state,2);}
        });
    }
    private void settleInterlevelAvens(WorldGenLevel level,ChunkAccess chunk) {
        var r=ready();var caves=InterlevelAvens.of(r.model);var registry=CaveRegistry.of(r.model);
        int cx=chunk.getPos().x(),cz=chunk.getPos().z();var pos=new BlockPos.MutableBlockPos();var rock=rock(r,pos);
        var store=new InterlevelAvenBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return level.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {CaveEdgeRepair.set(level,pos,x,y,z,state);}
        };
        for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++) {
            if((dx!=0||dz!=0)&&!level.hasChunk(cx+dx,cz+dz))continue;
            int x0=(cx+dx)*16,z0=(cz+dz)*16;
            if(caves.bodiesNear(x0,z0).isEmpty())continue;
            var later=laterCaves(registry,CaveRegistry.Type.INTERLEVEL_AVEN,x0,z0);
            InterlevelAvenBlocks.settle(caves,x0,z0,getMinY()+6,topY(),rock::at,(x,y,z)->ownedBy(later,x,y,z),store);
        }
    }
    private void settleRiverEntrenchedMeanders(WorldGenLevel level,ChunkAccess chunk) {
        var r=ready();var caves=RiverEntrenchedMeanders.of(r.model);var registry=CaveRegistry.of(r.model);
        int cx=chunk.getPos().x(),cz=chunk.getPos().z();var pos=new BlockPos.MutableBlockPos();var rock=rock(r,pos);
        var store=new RiverEntrenchedMeanderBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return level.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {CaveEdgeRepair.set(level,pos,x,y,z,state);}
        };
        for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++) {
            if((dx!=0||dz!=0)&&!level.hasChunk(cx+dx,cz+dz))continue;
            int x0=(cx+dx)*16,z0=(cz+dz)*16;
            if(caves.bodiesNear(x0,z0).isEmpty())continue;
            var later=laterCaves(registry,CaveRegistry.Type.RIVER_ENTRENCHED_MEANDER,x0,z0);
            RiverEntrenchedMeanderBlocks.settle(caves,x0,z0,getMinY()+6,topY(),rock::at,(x,y,z)->ownedBy(later,x,y,z),store);
        }
    }
    private void settleRiverSumpAirBells(WorldGenLevel level,ChunkAccess chunk) {
        var r=ready();var caves=RiverSumpAirBells.of(r.model);var registry=CaveRegistry.of(r.model);
        int cx=chunk.getPos().x(),cz=chunk.getPos().z();var pos=new BlockPos.MutableBlockPos();var rock=rock(r,pos);
        var store=new RiverSumpAirBellBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return level.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {CaveEdgeRepair.set(level,pos,x,y,z,state);}
        };
        for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++) {
            if((dx!=0||dz!=0)&&!level.hasChunk(cx+dx,cz+dz))continue;
            int x0=(cx+dx)*16,z0=(cz+dz)*16;
            if(caves.bodiesNear(x0,z0).isEmpty())continue;
            var later=laterCaves(registry,CaveRegistry.Type.RIVER_SUMP_AIR_BELL,x0,z0);
            RiverSumpAirBellBlocks.settle(caves,x0,z0,getMinY()+6,topY(),rock::at,(x,y,z)->ownedBy(later,x,y,z),store);
        }
    }
    private void settleRiverCascades(WorldGenLevel level,ChunkAccess chunk) {
        var r=ready();var caves=RiverCaveCascades.of(r.model);var registry=CaveRegistry.of(r.model);
        int cx=chunk.getPos().x(),cz=chunk.getPos().z();var pos=new BlockPos.MutableBlockPos();var rock=rock(r,pos);
        var store=new RiverCaveCascadeBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return level.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {
                CaveEdgeRepair.set(level,pos,x,y,z,state);
                if(state.is(Blocks.WATER)&&!state.getFluidState().isSource())
                    level.scheduleTick(pos.immutable(),net.minecraft.world.level.material.Fluids.WATER,1);
            }
        };
        for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++) {
            if((dx!=0||dz!=0)&&!level.hasChunk(cx+dx,cz+dz))continue;
            int x0=(cx+dx)*16,z0=(cz+dz)*16;
            if(caves.bodiesNear(x0,z0).isEmpty())continue;
            var later=laterCaves(registry,CaveRegistry.Type.RIVER_CASCADE,x0,z0);
            RiverCaveCascadeBlocks.settle(caves,x0,z0,getMinY()+6,topY(),rock::at,(x,y,z)->ownedBy(later,x,y,z),store);
        }
    }
    private void settleSteamCaves(WorldGenLevel level,ChunkAccess chunk) {
        var r=ready();var registry=CaveRegistry.of(r.model);
        int cx=chunk.getPos().x(),cz=chunk.getPos().z();var pos=new BlockPos.MutableBlockPos();var rock=rock(r,pos);
        var store=new SteamCaveBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return level.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {CaveEdgeRepair.set(level,pos,x,y,z,state);}
        };
        var dressingStore=new SteamCaveDressing.Store() {
            @Override public BlockState get(int x,int y,int z) {return level.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {level.setBlock(pos.set(x,y,z),state,2);}
        };
        for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++) {
            if((dx!=0||dz!=0)&&!level.hasChunk(cx+dx,cz+dz))continue;
            int x0=(cx+dx)*16,z0=(cz+dz)*16;
            // An empty centre does not rule out a loaded neighbour needing repair.
            var caves=steamAt(r.model,x0,z0);
            if(caves==null)continue;
            var environment=SteamCaveEnvironment.of(r.model);
            var later=laterCaves(registry,CaveRegistry.Type.STEAM_CAVE,x0,z0);
            SteamCaveBlocks.settle(caves,x0,z0,getMinY()+6,topY(),rock::at,(x,y,z)->ownedBy(later,x,y,z),store);
            SteamCaveDressing.dress(caves,environment,x0,z0,getMinY()+6,topY(),(x,y,z)->ownedBy(later,x,y,z),dressingStore,
                    state->state.getFluidState().isEmpty()
                            &&state.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE,BlockPos.ZERO)
                            &&CaveDressing.GAME_KINDS.rock(state));
        }
    }
    private void settleVolcanicCaves(WorldGenLevel level,ChunkAccess chunk,VolcanicCaves.Type family,CaveRegistry.Type type) {
        var r=ready();var caves=VolcanicCaves.of(r.model);var registry=CaveRegistry.of(r.model);
        int cx=chunk.getPos().x(),cz=chunk.getPos().z();var pos=new BlockPos.MutableBlockPos();var rock=rock(r,pos);
        var store=new VolcanicCaveBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return level.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {CaveEdgeRepair.set(level,pos,x,y,z,state);}
        };
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
            if((dx!=0||dz!=0)&&!level.hasChunk(cx+dx,cz+dz)) continue;
            int x0=(cx+dx)*16,z0=(cz+dz)*16;
            if(!caves.touches(family,x0,z0)) continue;
            var later=laterCaves(registry,type,x0,z0);
            VolcanicCaveBlocks.settle(caves,family,x0,z0,getMinY()+6,topY(),rock::at,store,(x,y,z)->ownedBy(later,x,y,z));
        }
    }

    private void settleGlacierCaves(WorldGenLevel level,ChunkAccess chunk) {
        var r=ready();
        int cx=chunk.getPos().x(),cz=chunk.getPos().z();var pos=new BlockPos.MutableBlockPos();var rock=rock(r,pos);
        var store=new GlacierCaveBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return level.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {level.setBlock(pos.set(x,y,z),state,2);}
        };
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
            if((dx!=0||dz!=0)&&!level.hasChunk(cx+dx,cz+dz)) continue;
            int x0=(cx+dx)*16,z0=(cz+dz)*16;
            var ice=GlacierReach.nearby(r.model,x0,z0);
            if(ice!=null&&(ice.caves().touches(x0,z0)||ice.branches().touches(x0,z0))) GlacierCaveBlocks.settleComposite(ice.caves(),ice.branches(),x0,z0,
                    getMinY()+6,topY(),rock::at,store,(x,y,z)->false);
        }
    }

    /** Features can reach neighboring chunks, so settle every available chunk in their local reach.
     * The solver yields to later glacier conduits, including at seal targets outside its own hollow. */
    private void settleSolver(WorldGenLevel level,ChunkAccess chunk) {
        var r=ready();var carve=SolverCarve.of(r.model);
        int cx=chunk.getPos().x(),cz=chunk.getPos().z();
        var pos=new BlockPos.MutableBlockPos();
        var rock=rock(r,pos);
        var store=new SolverBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return level.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {CaveEdgeRepair.set(level,pos,x,y,z,state);}
        };
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
            if((dx!=0||dz!=0)&&!level.hasChunk(cx+dx,cz+dz)) continue;
            int x0=(cx+dx)*16,z0=(cz+dz)*16;
            if(!carve.touches(x0,z0)) continue;
            var later=laterCaves(CaveRegistry.of(r.model),CaveRegistry.Type.SOLVER,x0,z0);
            SolverBlocks.settle(carve,x0,z0,getMinY()+6,topY(),rock::at,store,(x,y,z)->ownedBy(later,x,y,z));
        }
    }
    /** R269. Kills the cover over the gas ground ({@link LimnicGasBlocks}). A chunk no gas reaches costs one bin
     *  lookup. */
    private void dressLimnicGas(ChunkAccess chunk) {
        var gas=org.realisticworldgen.planet.LimnicLakes.of(model());
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        if(!gas.touches(minX,minZ)) return;
        var pos=new BlockPos.MutableBlockPos();
        LimnicGasBlocks.build(gas,minX,minZ,
                (bx,bz)->Heights.top(chunk,Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,bx-minX,bz-minZ),
                new LimnicGasBlocks.Store() {
            @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {chunk.setBlockState(pos.set(x,y,z),state);}
        });
    }
    /** Free-standing rock columns from block-form landmarks. They are grounded on the existing surface and
     * never placed over water or inside a channel, so they cannot float or dam a river. */
    private void placeLandmarkColumns(WorldGenLevel level,ChunkAccess chunk) {
        var model=model();var r=ready();
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int bx=chunk.getPos().getMinBlockX()+x,bz=chunk.getPos().getMinBlockZ()+z;
            var s=model.column(bx,bz);
            if(Double.isFinite(s.water())||s.channelDistance()<1.3||s.height()<=config.seaLevel()+1) continue;
            var at=model.grid.facePoint(bx,bz);
            double gx=(at.u()+1)*model.grid.n*.5-.5,gz=(at.v()+1)*model.grid.n*.5-.5;
            int cell=model.grid.index(at.face(),(int)Math.round(gx),(int)Math.round(gz));
            int height=model.landmarks.column(cell,gx,gz,bx,bz);
            if(height<=0) continue;
            // R208. A stone forest's blades are its own rock columns; a hoodoo stacked on a pinnacle's needle is two landforms in one.
            if(planetBiomes.hasStoneForests()&&StoneForests.of(model).column(bx,bz)!=null) continue;
            // R223. A rock column standing on frost-sorted tundra is a second landform on ground the frost has already ruled.
            if(planetBiomes.hasPatternedGround()&&PatternedReach.possible(model,bx,bz)&&PatternedGround.of(model).field(bx,bz)!=null) continue;
            // R274. A rock landmark standing in a termite mound field is a second landform on ground a colony has ruled,
            // and a hoodoo the size of a house beside a metre of clay reads as neither.
            if(TermiteMounds.of(model).at(bx+.5,bz+.5)!=null) continue;
            // R270. Nothing stands on a glacier or on the ground it has just uncovered: the ice took it away.
            if(planetBiomes.hasGlaciers()&&Glaciers.of(model).at(bx,bz)!=null) continue;
            // R395. Nor on an ice shelf's apron: it is ice to the ground, and a hoodoo does not stand on ice.
            if(planetBiomes.hasIceShelves()&&IceShelves.of(model).at(bx,bz)!=null) continue;
            // R224. A mud volcano field's cones are its own; a hoodoo of hard rock standing in a mud pile is not one.
            if(planetBiomes.hasMudVolcanoes()&&MudVolcanoes.of(model).field(bx,bz)!=null) continue;
            // R232. A bog's surface is peat and moss metres deep; a rock landmark standing out of it never stood on it.
            if(planetBiomes.hasPeatBogs()&&PeatBogs.of(model).column(bx,bz)!=null) continue;
            int ground=Heights.top(chunk,Heightmap.Types.WORLD_SURFACE_WG,x,z);
            if(ground<=getMinY()+6||ground+height+1>topY()) continue;
            var base=new BlockPos(bx,ground,bz);
            if(!level.getBlockState(base).isFaceSturdy(level,base,Direction.UP)||!level.getFluidState(base).isEmpty()) continue;
            // The landmark is cut from the ground it stands on, so it is banded by the same stratigraphy as
            // the cliff behind it: a hoodoo made of a rock its own country does not contain is exactly the
            // arbitrary bedding R177 forbids, seen from the outside.
            var profile=model.lithology.profile(bx,bz);
            var province=rockStrata?model.geology.at(bx,bz):null;
            for(int y=1;y<=height;y++) {
                var pos=new BlockPos(bx,ground+y,bz);
                if(!level.getBlockState(pos).isAir()) break;
                // The resistant cap is what preserves a hoodoo; the shaft below it is the weaker rock.
                level.setBlock(pos,r.materials.lithology(y==height?Lithology.Unit.GNEISS:profile.at(ground+y),
                        province,rockStrata&&RockFamily.expandedBed(profile,ground+y),model.seed,bx,ground+y,bz),2);
            }
        }
    }
    /** RR-10 (3.7, 3.8): the blocks of every river head and resurgence mouth in the chunk; a no-op with the headwaters switch off. */
    private void placeRiverHeads(WorldGenLevel level,ChunkAccess chunk,StructureManager structures) {
        ready().surface.riverHeads().decorate(level,chunk,getMinY(),topY(),structures);
    }
    /** Renders the model's waterfall spray field as climate-banded blocks; never places fluids or meltable ice. */
    private void placeSprayAccents(WorldGenLevel level,ChunkAccess chunk,DecoGround surface) {
        var model=model();
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int bx=chunk.getPos().getMinBlockX()+x,bz=chunk.getPos().getMinBlockZ()+z;
            var s=RareValleyPainters.read(model,model.column(bx,bz),bx,bz).sample(); // RT-23: a hanging fall's plunge pool throws spray too
            if(s.spray()<.15||s.channelDistance()<1)continue;
            var band=PlanetModel.sprayBand(s.spray(),s.temperature(),s.moisture());
            if(band==PlanetModel.SprayBand.NONE)continue;
            int ground=(int)Math.floor(s.height());
            if(ground+2>topY()||ground<=getMinY()+6)continue;
            var pos=new BlockPos(bx,ground,bz);var above=pos.above();
            var groundState=level.getBlockState(pos);
            if(!sprayGround(groundState,level,pos)||!level.getFluidState(above).isEmpty()||surface.boxed(bx,ground,bz))continue;
            double roll=Noise.unit(model.seed^(bx*0x9e3779b97f4a7c15L)^(bz*0x632be59bd9b4e019L));
            double roll2=Noise.unit(model.seed*31L^(bx*0x85157af5d66d8415L)^(bz*0x9e3779b97f4a7c15L));
            boolean airAbove=sprayAir(surface,bx,ground+1,bz);
            switch(band) {
                case FROZEN -> {
                    // Packed ice never melts back to water, so the gametest flood inventory stays closed.
                    if(s.spray()>=.45)level.setBlock(pos,Blocks.PACKED_ICE.defaultBlockState(),2);
                    if(airAbove&&roll<.35+.6*s.spray()&&Blocks.SNOW.defaultBlockState().canSurvive(level,above)) {
                        // Vanilla snow cannot lie on the packed ice just laid; skipped here instead of broken at the first update.
                        level.setBlock(above,Blocks.SNOW.defaultBlockState().setValue(net.minecraft.world.level.block.SnowLayerBlock.LAYERS,Math.clamp((int)(1+s.spray()*3),1,3)),2);
                        if(s.spray()<.45&&groundState.is(Blocks.GRASS_BLOCK))
                            level.setBlock(pos,groundState.setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.SNOWY,true),2);
                    }
                }
                case COOL -> {
                    boolean mossy=s.spray()>=.45;
                    if(mossy)level.setBlock(pos,Blocks.MOSS_BLOCK.defaultBlockState(),2);
                    if(airAbove&&roll<s.spray()*.7)
                        level.setBlock(above,(mossy&&roll<s.spray()*.25?Blocks.FERN:Blocks.MOSS_CARPET).defaultBlockState(),2);
                }
                case LUSH -> {
                    boolean mossy=s.spray()>=.35;
                    if(mossy)level.setBlock(pos,Blocks.MOSS_BLOCK.defaultBlockState(),2);
                    if(airAbove&&roll<.85) {
                        if(mossy&&roll2<.25&&sprayAir(surface,bx,ground+2,bz)) {
                            level.setBlock(above,Blocks.LARGE_FERN.defaultBlockState(),2);
                            level.setBlock(above.above(),Blocks.LARGE_FERN.defaultBlockState()
                                    .setValue(net.minecraft.world.level.block.DoublePlantBlock.HALF,net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER),2);
                        } else if(mossy&&roll2<.6)level.setBlock(above,Blocks.FERN.defaultBlockState(),2);
                        else level.setBlock(above,Blocks.MOSS_CARPET.defaultBlockState(),2);
                    }
                    if(s.channelDistance()<=2.4&&Double.isFinite(s.riverWater())) {
                        int placed=0;
                        for(int y=(int)Math.floor(s.riverWater())+2;y<ground&&placed<6;y++) {
                            var wallPos=new BlockPos(bx,y,bz);
                            if(!sprayAir(surface,bx,y,bz)||Noise.unit(model.seed^wallPos.asLong()*0x632be59bd9b4e019L)>=s.spray()*.4)continue;
                            for(var direction:Direction.Plane.HORIZONTAL) {
                                var support=wallPos.relative(direction);
                                if(level.getBlockState(support).isFaceSturdy(level,support,direction.getOpposite())) {
                                    level.setBlock(wallPos,Blocks.VINE.defaultBlockState()
                                            .setValue(net.minecraft.world.level.block.VineBlock.getPropertyForFace(direction),true),2);
                                    placed++;break;
                                }
                            }
                        }
                    }
                }
                case ARID -> {
                    // Arid spray evaporates: only a sparse grass fringe where soil exists at all.
                    // Soil is both tags: 26.x moved grass, podzol and mycelium out of #dirt into #grass_blocks (R227).
                    if(s.spray()>=.6&&roll<.4&&airAbove&&(groundState.is(net.minecraft.tags.BlockTags.DIRT)||groundState.is(net.minecraft.tags.BlockTags.GRASS_BLOCKS)))
                        level.setBlock(above,Blocks.SHORT_GRASS.defaultBlockState(),2);
                }
                case NONE -> {}
            }
        }
    }

    /** A structure can enclose air above the bank or down the cliff independently of its floor. */
    static boolean sprayAir(DecoGround surface,int x,int y,int z) {
        return surface.get(x,y,z).isAir()&&!surface.boxed(x,y,z);
    }

    static boolean sprayGround(BlockState ground,BlockGetter level,BlockPos pos) {
        // Exposed alluvium can already hold seeded brushable loot when the spray pass lays moss or ice.
        return !ground.hasBlockEntity()&&ground.isFaceSturdy(level,pos,Direction.UP)&&ground.getFluidState().isEmpty();
    }
    // TOPOLOGY: a structure may not reach past a seam or stand in ground outside the planet (PlanetSeams).
    @Override public CompletableFuture<ChunkAccess> createStructures(HolderGetter.Provider access,ChunkGeneratorStructureState state,StructureManager structures,ChunkAccess chunk,
                                           net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager templates,
                                           net.minecraft.resources.ResourceKey<Level> level) {
        var current=runtime;
        if(current!=null)current.hypogene.request();
        return super.createStructures(access,state,structures,chunk,templates,level).thenApply(built->{
            PlanetSeams.discardStructuresAcrossSeams(config,built);
            return built;
        });
    }
    @Override public void spawnOriginalMobs(WorldGenRegion region) {
        ready().delegate.spawnOriginalMobs(region);
    }
    // These describe the planet's own column, not the vanilla settings it borrows its router from. Reading
    // them off baseSettings would report 384 while the generator actually builds WORLD_HEIGHT, and every
    // ceiling guard derived from them would cut terrain short.
    @Override public int getGenDepth() { return WORLD_HEIGHT; }
    @Override public int getMinY() { return WORLD_MIN_Y; }
    /** Highest buildable Y. Derive ceiling guards from this rather than writing the number in. */
    public int topY() { return WORLD_MIN_Y+WORLD_HEIGHT-1; }
    @Override public int getSeaLevel() { return config.seaLevel(); }
    @Override public NoiseColumn getBaseColumn(int x,int z,LevelHeightAccessor accessor,RandomState random) {
        var r=ready();return r.delegate.getBaseColumn(x,z,accessor,r.random);
    }
    @Override public void addDebugScreenInfo(java.util.function.BiConsumer<String,String> result,RandomState random,BlockPos pos,SamplerContext context) {
        result.accept("Planet",model().column(pos.getX(),pos.getZ()).toString());
    }
}
