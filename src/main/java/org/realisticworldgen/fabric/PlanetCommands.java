package org.realisticworldgen.fabric;

import net.minecraft.commands.arguments.IntegerArgument;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.CommandPermissionLevels;
import net.minecraft.commands.suggestions.SuggestionContext;
import net.minecraft.commands.suggestions.SuggestionProviders;
import net.minecraft.commands.arguments.IdentifierArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentUtils;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.planet.Sands;
import org.realisticworldgen.planet.CaveRegistry;
import org.realisticworldgen.planet.BlueGrottos;
import org.realisticworldgen.planet.InterlevelAvens;
import org.realisticworldgen.planet.RiverCaveFeatures;
import org.realisticworldgen.planet.RiverCaveCascades;
import org.realisticworldgen.planet.RiverSumpAirBells;
import org.realisticworldgen.planet.RiverEntrenchedMeanders;
import org.realisticworldgen.planet.SeaCaveExtensions;
import org.realisticworldgen.planet.SeaCaves;
import org.realisticworldgen.planet.SolverCarve;
import org.realisticworldgen.planet.SteamCaves;
import org.realisticworldgen.planet.PlanetStatistics;
import java.util.*;
import java.util.concurrent.*;

public final class PlanetCommands {
    private PlanetCommands() {}
    /** Watershed, stream-order and channel diagnostics for the coarse cell under a position. */
    private static String watershed(org.realisticworldgen.planet.PlanetModel model,BlockPos pos) {
        var grid=model.grid;var config=model.config;
        int cell=grid.cellAt(pos.getX(),pos.getZ());
        int outlet=model.drainage.basin(cell);
        int outletX=(int)Math.floor(grid.u(outlet)*config.side()/2),outletZ=(int)Math.floor(grid.v(outlet)*config.side()/2);
        if(config.topology()==org.realisticworldgen.planet.PlanetConfig.Topology.CUBE) {
            double[] at=grid.block(grid.face(outlet),grid.x(outlet),grid.z(outlet));outletX=(int)Math.floor(at[0]);outletZ=(int)Math.floor(at[1]);
        }
        var reach=model.rivers.contains(cell)?String.format(java.util.Locale.ROOT,
                " Channel %.1f m wide, %.1f m deep%s%s%s.",model.rivers.width(cell),model.rivers.depthLimit(cell),
                model.rivers.waterfall(cell)!=null?", waterfall "+model.rivers.waterfall(cell).drop()+" m ("+model.rivers.waterfall(cell).cause()+")":"",
                model.rivers.rapid(cell)!=null?", "+model.rivers.rapid(cell).kind()+" rapid":"",
                model.rivers.source(cell)!=null?", channel head fed by "+model.rivers.source(cell).name().toLowerCase(java.util.Locale.ROOT).replace('_',' '):"")
                :" No active channel in this cell.";
        return String.format(java.util.Locale.ROOT,
                "Watershed: basin %d outletting near [%d, ~, %d], %d cells downstream; stream order %d; contributing flow %.2f (%s); %s.%s",
                outlet,outletX,outletZ,model.drainage.distanceToOutlet(cell),model.drainage.order(cell),
                model.drainage.accumulation(cell),model.drainage.dischargeClass(cell),
                model.drainage.divide(grid,cell)?"drainage divide":"receives upslope flow",reach);
    }
    /** Block centre of a wonder's cell, in the same frame the waterfall locator reports. Defined once here
     *  rather than inlined twice, because a duplicated coordinate conversion is the kind of thing that goes
     *  stale silently the next time the grid changes. */
    private static double[] position(org.realisticworldgen.planet.PlanetModel model,org.realisticworldgen.planet.Wonders.Wonder wonder) {
        var grid=model.grid;double cellWidth=model.config.cellWidth(),half=model.config.side()/2.0;
        if(model.config.topology()==org.realisticworldgen.planet.PlanetConfig.Topology.CUBE)
            return grid.block(grid.face(wonder.cell()),grid.x(wonder.cell()),grid.z(wonder.cell()));
        return new double[]{(grid.x(wonder.cell())+.5)*cellWidth-half,(grid.z(wonder.cell())+.5)*cellWidth-half};
    }
    public static void register() {
        CommandRegistrationCallback.EVENT.register((dispatcher,access,environment)->dispatcher.register(tree()));
    }
    /** Kinds whose {@code locate} literal keeps its own, older report: the waterfall's discharge and the list of every wonder. */
    static final Set<String> OWN_REPORT=Set.of("waterfall","wonder");
    /** The prefix of the ore kinds, which hang under {@code locate deposit} and not directly under {@code locate}. */
    static final String DEPOSIT="deposit_";
    /** Maximum authoritative body chunks inspected for one cave query. Bodies may cross thousands of chunks on large planets. */
    static final int CAVE_CHUNK_LIMIT=512;
    /** River caverns are indexed by 1024-block owner tiles. Locate opens at most this many nearest tiles. */
    static final int RIVER_TILE=1024,RIVER_TILE_LIMIT=64;
    /** The /planet tree this class owns. Separate from registration so the command tree can be tested without a server. */
    public static LiteralArgumentBuilder<CommandSourceStack> tree() {
        return Commands.literal("planet").requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_GAMEMASTERS))
                .then(Commands.literal("inspect").executes(context->{
                    var source=context.getSource();
                    if(!(source.getLevel().getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator)) {
                        source.sendFailure(Component.literal("This dimension does not use a planet generator."));return 0;
                    }
                    var pos=BlockPos.containing(source.getPosition());var model=generator.model();
                    var s=model.column(pos.getX(),pos.getZ());
                    String biome=source.getLevel().getBiome(pos).unwrapKey().orElseThrow().identifier().toString();
                    var geology=model.geology.at(pos.getX(),pos.getZ());
                    source.sendSuccess(()->Component.literal("Biome="+biome+"; geology="+geology.id()+" (hardness="+geology.hardness+", permeability="+geology.permeability+"); "+s),false);
                    source.sendSuccess(()->Component.literal(watershed(model,pos)),false);
                    return 1;
                }))
                .then(Commands.literal("river").executes(context->{
                    var source=context.getSource();
                    if(!(source.getLevel().getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator)) {
                        source.sendFailure(Component.literal("This dimension does not use a planet generator."));return 0;
                    }
                    var pos=BlockPos.containing(source.getPosition());
                    source.sendSuccess(()->Component.literal(org.realisticworldgen.planet.RiverTypes.describe(generator.model(),pos.getX(),pos.getZ())),false);
                    return 1;
                }))
                .then(Commands.literal("weather").executes(context->weather(context.getSource())))
                .then(Commands.literal("atmosphere").executes(context->atmosphere(context.getSource()))
                        .then(Commands.literal("restart").requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_GAMEMASTERS)).executes(context->atmosphereRestart(context.getSource()))))
                .then(hydrology())
                .then(locate())
                .then(Commands.literal("stats").executes(context->{
                    var source=context.getSource();
                    if(!(source.getLevel().getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator)) {
                        source.sendFailure(Component.literal("This dimension does not use a planet generator."));return 0;
                    }
                    var s=PlanetStatistics.measure(generator.model());
                    source.sendSuccess(()->Component.literal(String.format(java.util.Locale.ROOT,
                            "Planet %d blocks; %.2f%% land; %d substantial landmasses and %d smaller land components; largest ocean %.2f%%; Y %.1f..%.1f; %d river cells; fingerprint %s",
                            generator.config.side(),s.landFraction()*100,s.substantialLandmasses(),s.continents()-s.substantialLandmasses(),s.largestOceanFraction()*100,s.minHeight(),s.maxHeight(),
                            s.riverCells(),Long.toUnsignedString(generator.model().fingerprint()))),false);return 1;
                }));
    }

    /**
     * {@code /planet hydrology [status|set <name> <bool>]} (operator level 2 from the parent): the hydrology router's state
     * and the {@code rwgFlashFloods} toggle. The water follows the precipitation ledger only; there is nothing to switch.
     */
    static LiteralArgumentBuilder<CommandSourceStack> hydrology() {
        return Commands.literal("hydrology").requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_GAMEMASTERS))
                .executes(context->hydrologyStatus(context.getSource()))
                .then(Commands.literal("status").executes(context->hydrologyStatus(context.getSource())))
                .then(Commands.literal("set").then(Commands.argument("name",net.minecraft.commands.arguments.StringArgument.word())
                        .then(Commands.argument("value",net.minecraft.commands.arguments.BooleanArgument.bool())
                                .executes(context->hydrologyReply(context.getSource(),PrecipitationRouterService.setToggle(
                                        context.getSource().getLevel(),
                                        net.minecraft.commands.arguments.StringArgument.getString(context,"name"),
                                        net.minecraft.commands.arguments.BooleanArgument.getBool(context,"value")))))));
    }

    private static int hydrologyStatus(CommandSourceStack source) {
        var level=source.getLevel();
        if(!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator)) {
            source.sendFailure(Component.literal("This dimension does not use a planet generator."));return 0;
        }
        for(String line:PrecipitationRouterService.status(level)) source.sendSuccess(()->Component.literal(line),false);
        return 1;
    }

    private static int hydrologyReply(CommandSourceStack source,PrecipitationRouterService.Reply reply) {
        if(!(source.getLevel().getChunkSource().getGenerator() instanceof PlanetChunkGenerator)) {
            source.sendFailure(Component.literal("This dimension does not use a planet generator."));return 0;
        }
        if(reply.ok()) source.sendSuccess(()->Component.literal(reply.text()),true);
        else source.sendFailure(Component.literal(reply.text()));
        return reply.ok()?1:0;
    }

    /** The shadow atmosphere's readout for the executing player (T26): read-only, one line per fact. */
    private static int atmosphere(CommandSourceStack source) {
        var level=source.getLevel();
        if(!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator)) {
            source.sendFailure(Component.literal("This dimension does not use a planet generator."));return 0;
        }
        var at=source.getPosition();
        for(String line:AtmosphereService.readout(level,generator.model(),at.x,at.y,at.z))
            source.sendSuccess(()->Component.literal(line),false);
        return 1;
    }

    /** {@code /planet atmosphere restart} (op 2): rebuilds this level's atmosphere engine from its last saved state (LW-24). */
    private static int atmosphereRestart(CommandSourceStack source) {
        var level=source.getLevel();
        if(!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator)) {
            source.sendFailure(Component.literal("This dimension does not use a planet generator."));return 0;
        }
        String line=AtmosphereService.restart(level);
        source.sendSuccess(()->Component.literal("Atmosphere: "+line),true);
        return 1;
    }

    /**
     * {@code /planet weather}: the atmosphere sampled at the player, the ledger's newest closed slice at the player's cell, the
     * saved snowpack of that cell and its surface wetness (LW-26). Read-only. The atmosphere has no forecast, so none is printed.
     */
    private static int weather(CommandSourceStack source) {
        var level=source.getLevel();
        if(!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator)) {
            source.sendFailure(Component.literal("This dimension does not use a planet generator."));return 0;
        }
        String reason=AtmosphereGate.reason(level);
        if(reason!=null) {
            source.sendSuccess(()->Component.literal("Weather: no atmosphere here ("+reason+")."),false);return 1;
        }
        var model=generator.model();var clock=WeatherClockService.observe(level);
        var at=source.getPosition();int cell=model.grid.cellAt(at.x,at.z);
        var snapshot=AtmosphereService.snapshot(level);
        double ground=Heights.free(level,net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                (int)Math.floor(at.x),(int)Math.floor(at.z));
        var sample=AtmosphereWeatherAdapter.sampleAt(snapshot,at.x,at.y,at.z,ground,clock.targetWeatherTick(),
                AtmosphereWeatherAdapter.surface(model));
        String kind=AtmosphereWeatherAdapter.eventAt(level,model,clock,at.x,at.z).kind().label();
        int stale=snapshot==null?0:AtmospherePackets.staleTicks(snapshot,level.getGameTime());
        var view=AtmosphereService.ledgerView(level);
        var slice=view==null||view.slices().isEmpty()?null:view.slices().get(view.slices().size()-1);
        var lines=new ArrayList<String>();
        lines.add(atmosphereLine(kind,sample,stale,cell));
        lines.addAll(AtmosphereCommands.vortexReadout(level,at.x,at.z));
        lines.add(ledgerLine(slice,cell));
        lines.addAll(snowLines(level,cell));
        long tick=clock.processedWeatherTick();
        lines.addAll(wetnessLines(level,cell,SurfaceWetnessLiveService.secondAtTick(
                tick-Math.floorMod(tick,SurfaceWetnessLiveService.INTERVAL_TICKS))));
        for(String line:lines) source.sendSuccess(()->Component.literal(line),false);
        return 1;
    }

    private static final String[] BEARINGS={"east","southeast","south","southwest","west","northwest","north","northeast"};
    /** Weather ticks in one modelled hour, the ledger's own rate unit ({@code AtmosphereReadout.TICKS_PER_HOUR}). */
    private static final double TICKS_PER_HOUR=org.realisticworldgen.planet.atmosphere.AtmosphereReadout.TICKS_PER_HOUR;

    /** The atmosphere sample at the player in physical units; {@code sample} null means no frame has been computed yet. */
    static String atmosphereLine(String kind,org.realisticworldgen.planet.atmosphere.WeatherSample sample,int staleTicks,int cell) {
        if(sample==null)return "Atmosphere: no frame computed yet; try again shortly.";
        double speed=Math.hypot(sample.windX,sample.windZ);
        String toward=speed<.3?"calm":"toward "+BEARINGS[Math.floorMod(
                (int)Math.floor((Math.toDegrees(Math.atan2(sample.windZ,sample.windX))+22.5)/45),8)];
        return String.format(Locale.ROOT,
                "Atmosphere, cell %d: %s; air %.1f C, surface %.1f C; wind %.1f m/s %s; rain %.2f mm/h, snow %.2f mm/h%s; low cloud %.0f%%, high cloud %.0f%%; visibility %.0f blocks%s.",
                cell,kind,sample.airC,sample.surfaceC,speed,toward,
                sample.rainMmPerTick*TICKS_PER_HOUR,sample.snowMmPerTick*TICKS_PER_HOUR,
                sample.hailMm>0?String.format(Locale.ROOT,", hail %.0f mm",sample.hailMm):"",
                sample.cloudLow*100,sample.cloudHigh*100,sample.visibilityBlocks,
                staleTicks>0?String.format(Locale.ROOT,"; frames %d ticks old",staleTicks):"");
    }

    /** The newest closed ledger slice at one model cell; a cell the slice lists no water for was dry. */
    static String ledgerLine(org.realisticworldgen.planet.atmosphere.LedgerSlice slice,int cell) {
        if(slice==null)return "Ledger: no closed slice yet.";
        int k=Arrays.binarySearch(slice.cells(),cell);
        double liquid=k<0?0:slice.liquid()[k],solid=k<0?0:slice.solid()[k];
        double hours=Math.max(1,slice.durationTicks())/TICKS_PER_HOUR;
        return String.format(Locale.ROOT,
                "Ledger, last closed slice [%d, %d), cell %d: %.2f mm liquid (%.2f mm/h), %.2f mm snow water equivalent (%.2f mm/h)%s.",
                slice.startTick(),slice.endTick(),cell,liquid,liquid/hours,solid,solid/hours,k<0?"; dry":"");
    }

    /** The saved snow state of the cell under whichever single owner is active (sparse or full planet), or why there is none. */
    private static List<String> snowLines(net.minecraft.server.level.ServerLevel level,int cell) {
        var mode=SurfaceSnowMigrationRuntimeGate.mode(level);
        org.realisticworldgen.planet.SurfaceSnowBudget.State state=null;
        if(mode==SurfaceSnowMigrationRuntimeGate.Mode.FULL) {
            var bridge=level.getDataStorage().computeIfAbsent(SurfaceRiverFlowSavedData.TYPE).snowRunoffBridge().orElse(null);
            if(bridge!=null&&cell>=0&&cell<bridge.snow().cells())state=bridge.snow().state(cell);
        } else if(mode==SurfaceSnowMigrationRuntimeGate.Mode.SPARSE)
            state=level.getDataStorage().computeIfAbsent(SurfaceSnowSavedData.TYPE).cells().get(cell);
        return List.of(snowLine(mode==SurfaceSnowMigrationRuntimeGate.Mode.FULL?"full planet":"sparse",state));
    }

    /** The snowpack line; a null state reads as no stored snow (uninitialized, paused, or a cell never tracked). */
    static String snowLine(String owner,org.realisticworldgen.planet.SurfaceSnowBudget.State state) {
        if(state==null)return "Snowpack ("+owner+"): none stored here (uninitialized, paused, or an untracked cell).";
        return String.format(Locale.ROOT,
                "Snowpack (%s): %.1f mm SWE, %.0f kg/m3 bulk density, %.1f cm physical depth, %.3f MJ/m2 cold content; wind transport in %.2f/out %.2f mm SWE; saved through tick %d.",
                owner,state.storedSweMm(),state.bulkDensityKgM3(),
                org.realisticworldgen.planet.SurfaceSnowVisualLedger.depthMetresFor(state)*100,
                state.coldContentMJPerM2(),state.cumulativeTransportInMm(),state.cumulativeTransportOutMm(),state.nextWeatherTick());
    }

    /** How old a saved wetness cell is against the second the weather clock last handed to the wetness service. */
    static String wetnessAge(long endSecond,long expectedSecond) {
        return endSecond==expectedSecond?"current":endSecond<expectedSecond
                ?String.format(Locale.ROOT,"stale by %.1f modeled hours",(expectedSecond-endSecond)/3600.0)
                :"ahead of weather clock";
    }

    /** The surface wetness lines of one cell, or an empty list when the cell has no saved state. */
    private static List<String> wetnessLines(net.minecraft.server.level.ServerLevel level,int cell,long expectedSecond) {
        var data=level.getDataStorage().computeIfAbsent(SurfaceWetnessSavedData.TYPE);
        var state=data.initialized()?data.snapshot().cells().get((long)cell):null;
        if(state==null)return List.of();
        String age=wetnessAge(state.endSecond(),expectedSecond);
        var lines=new ArrayList<String>();
        lines.add(String.format(Locale.ROOT,"Surface wetness: %.2f/%.1f mm stored, %s (weather second %d).",
                state.storageMm(),SurfaceWetnessLiveService.STORAGE_CAPACITY_MM,age,state.endSecond()));
        var combined=data.combinedSnapshot().orElse(null);
        if(combined!=null&&combined.soilPolicyId()==SurfaceWetnessLiveService.SOIL_POLICY.id()) {
            var root=combined.cell(cell);
            if(root!=null&&root.endSecond()==state.endSecond()) {
                lines.add(String.format(Locale.ROOT,"Root-zone water: %.2f/%.1f mm stored, %s (same surface cursor).",
                        root.soilStorageMm(),SurfaceWetnessLiveService.SOIL_POLICY.capacityMm(),age));
                if(combined.groundwaterPolicyId()==SurfaceWetnessLiveService.GROUNDWATER_POLICY.id())
                    lines.add(String.format(Locale.ROOT,
                        "Shallow groundwater: %.2f/%.1f mm stored; total drainage in %.2f, capillary return %.2f, deep recharge %.2f mm; %s (same surface cursor).",
                        root.groundwaterStorageMm(),SurfaceWetnessLiveService.GROUNDWATER_POLICY.capacityMm(),
                        root.cumulativeDrainageInMm(),root.cumulativeCapillaryReturnMm(),root.cumulativeDeepRechargeMm(),age));
                else lines.add("Shallow groundwater: incompatible saved policy; observations withheld.");
            }
        }
        return lines;
    }

    // ---- /planet locate ----
    /** Default and largest radius of {@code locate near}, and of the bounded biome search, in blocks. */
    public static final int NEAR_RADIUS=2048,MAX_NEAR_RADIUS=32768,BIOME_RADIUS=6400,MAX_BIOME_RADIUS=32000;
    /** Seconds one kind may search: a nearest-anywhere query, and each kind of a {@code near} listing. */
    static final long NEAREST_BUDGET=20,NEAR_BUDGET=2,BIOME_BUDGET=20,DEEP_BUDGET=90;
    /** {@code locate deep}: blocks between samples, and its default and largest radius. At 5 blocks a 1024-block radius is
     *  about 170,000 points; the largest, 4096, is about 2.7 million and may use the whole time budget. */
    static final int DEEP_STEP=5,DEEP_RADIUS=1024,MAX_DEEP_RADIUS=4096;
    /** Depths under the surface a deep search also samples, so cave biomes are found as well as surface ones. */
    static final int[] DEEP_DEPTHS={0,-12,-28,-48,-80};
    /** Hits per kind that {@code near} lists. */
    static final int NEAR_LIMIT=3;
    /** Searches run here, never on the server thread: the first question of a kind can build its site class, which on
     *  VERY_LARGE takes seconds, and a rule-decided kind samples columns. One at a time, a few queued. */
    private static final ThreadPoolExecutor SEARCH=new ThreadPoolExecutor(1,1,30,TimeUnit.SECONDS,new ArrayBlockingQueue<>(4),r->{
        var t=new Thread(r,"planet-locate");t.setDaemon(true);return t;
    });
    static {SEARCH.allowCoreThreadTimeOut(true);}

    record WaterfallHit(org.realisticworldgen.planet.RiverNetwork.Waterfall fall,int x,int z) {}

    // Keep the discharge and rock of the winning reach while measuring the same block as locate near.
    static WaterfallHit nearestWaterfall(org.realisticworldgen.planet.PlanetModel model,double x,double z) {
        var query=new PlanetSites.Query(model,x,z,Double.POSITIVE_INFINITY,1,Long.MAX_VALUE);
        WaterfallHit best=null;
        double distance=Double.POSITIVE_INFINITY;
        for(var fall:model.rivers.waterfalls()) {
            double[] at=PlanetSites.fall(model,fall);
            double[] here=query.image(at[0],at[1]);
            double dx=here[0]-x,dz=here[1]-z,d=dx*dx+dz*dz;
            if(d<distance) {
                distance=d;
                best=new WaterfallHit(fall,(int)Math.floor(here[0]),(int)Math.floor(here[1]));
            }
        }
        return best;
    }

    static LiteralArgumentBuilder<CommandSourceStack> locate() {
        var locate=Commands.literal("locate");
        locate.then(Commands.literal("waterfall").executes(context->{
            var source=context.getSource();
            if(!(source.getLevel().getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator)) {
                source.sendFailure(Component.literal("This dimension does not use a planet generator."));return 0;
            }
            var model=generator.model();var origin=source.getPosition();
            var hit=nearestWaterfall(model,origin.x,origin.z);
            if(hit==null) {source.sendFailure(Component.literal("No resistant river knickpoints were found in this planet."));return 0;}
            var fall=hit.fall();
            int x=hit.x(),z=hit.z();
            source.sendSuccess(()->Component.literal(String.format(java.util.Locale.ROOT,"Nearest %s waterfall at ",fall.kind().name().toLowerCase(java.util.Locale.ROOT)))
                    .append(coordinates(x,fall.top()+1,z))
                    .append(String.format(java.util.Locale.ROOT,": %s %s, %d m drop to Y %d, discharge %.1f, %s bedrock.",
                            distance(Math.hypot(x+.5-origin.x,z+.5-origin.z)),direction(x+.5-origin.x,z+.5-origin.z),fall.drop(),fall.bottom(),fall.discharge(),
                            model.geology.province(fall.from()).id())),false);
            return 1;
        })).then(Commands.literal("wonder").executes(context->{
            // R125's operator locator. Gated on LEVEL_GAMEMASTERS with the rest of this tree,
            // so a player cannot use it to skip the finding: it exists for operators and for
            // debugging, which is the condition the requirement attaches to it.
            var source=context.getSource();
            if(!(source.getLevel().getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator)) {
                source.sendFailure(Component.literal("This dimension does not use a planet generator."));return 0;
            }
            var model=generator.model();
            if(model.wonders.isEmpty()) {
                source.sendFailure(Component.literal("This planet's terrain offered no site for a great landform."));return 0;
            }
            var origin=source.getPosition();
            // Listed nearest first rather than reporting only the nearest: there are at most
            // six on a planet and they are deliberately far apart, so the useful answer is
            // where they all are, not which one happens to be closest to the caller.
            model.wonders.stream().sorted(java.util.Comparator.comparingDouble(w->{
                double[] at=position(model,w);
                return (at[0]-origin.x)*(at[0]-origin.x)+(at[1]-origin.z)*(at[1]-origin.z);
            })).forEach(w->{
                double[] at=position(model,w);
                double width=2*w.halfWidth()*model.config.cellWidth(),length=2*w.halfLength()*model.config.cellWidth();
                int x=(int)Math.floor(at[0]),z=(int)Math.floor(at[1]);
                int y=(int)Math.floor(model.column(x,z).height())+1;
                source.sendSuccess(()->Component.literal(w.kind().label.substring(0,1).toUpperCase(java.util.Locale.ROOT)+w.kind().label.substring(1)+" at ")
                        .append(coordinates(x,y,z))
                        .append(String.format(java.util.Locale.ROOT,": %.1f km by %.1f km, %.0f m of relief, %.0f m cut.",length/1000,width/1000,w.rise(),w.drop())),false);
            });
            return model.wonders.size();
        }));
        for(var kind:PlanetSites.kinds()) {
            if(OWN_REPORT.contains(kind.id())||kind.id().startsWith(DEPOSIT)||kind.id().startsWith(PlanetSites.RIVER_TYPE)) continue;
            locate.then(Commands.literal(kind.id()).executes(context->nearest(context.getSource(),kind)));
        }
        // /planet locate deposit <ore>: the ore's kinds are registered as deposit_<ore> and answered under one literal.
        var deposit=Commands.literal("deposit");
        for(var kind:PlanetSites.kinds()) if(kind.id().startsWith(DEPOSIT))
            deposit.then(Commands.literal(kind.id().substring(DEPOSIT.length())).executes(context->nearest(context.getSource(),kind)));
        locate.then(deposit);
        // /planet locate river_type <type>: the river-type kinds (RT-4) are registered as river_type_<type> and answered under one literal.
        var riverType=Commands.literal("river_type");
        for(var kind:PlanetSites.kinds()) if(kind.id().startsWith(PlanetSites.RIVER_TYPE))
            riverType.then(Commands.literal(kind.id().substring(PlanetSites.RIVER_TYPE.length())).executes(context->nearest(context.getSource(),kind)));
        locate.then(riverType);
        // The former planet locators only explain the migration. Neither one queries terrain.
        locate.then(Commands.literal("bear_dens").executes(context->denStructureHelp(context.getSource())));
        var cave=Commands.literal("cave");
        for(var type:caveTypes()) cave.then(Commands.literal(type.tag).executes(context->nearestCave(context.getSource(),type)));
        cave.then(Commands.literal("bear_den").executes(context->denStructureHelp(context.getSource())));
        cave.then(Commands.literal("blue_grotto").executes(context->nearestBlueGrotto(context.getSource())));
        locate.then(cave);
        locate.then(Commands.literal("near").executes(context->near(context.getSource(),NEAR_RADIUS))
                .then(Commands.argument("radius",IntegerArgument.integer(16,MAX_NEAR_RADIUS))
                        .executes(context->near(context.getSource(),IntegerArgument.getInteger(context,"radius")))));
        locate.then(Commands.literal("deep")
                .then(Commands.argument("biome",IdentifierArgument.id()).suggests(BIOMES)
                        .executes(context->deep(context,DEEP_RADIUS))
                        .then(Commands.argument("radius",IntegerArgument.integer(16,MAX_DEEP_RADIUS))
                                .executes(context->deep(context,IntegerArgument.getInteger(context,"radius"))))));
        locate.then(Commands.literal("biome")
                .then(Commands.argument("biome",IdentifierArgument.id()).suggests(BIOMES)
                        .executes(context->biome(context,BIOME_RADIUS))
                        .then(Commands.argument("radius",IntegerArgument.integer(64,MAX_BIOME_RADIUS))
                                .executes(context->biome(context,IntegerArgument.getInteger(context,"radius"))))));
        return locate;
    }
    private static int denStructureHelp(CommandSourceStack source) {
        source.sendFailure(Component.literal("With Cheesefries' Mobs installed, use /locate structure realistic_worldgen:bear_den"));
        return 0;
    }
    // Older Core versions still advertise the former terminal cave in their census.
    private static boolean planetCave(CaveRegistry.Type type) {return !"bear_den".equals(type.tag);}
    static List<CaveRegistry.Type> caveTypes() {
        return Arrays.stream(CaveRegistry.Type.values()).filter(CaveRegistry.Type::census).filter(PlanetCommands::planetCave)
                .sorted(Comparator.comparing(t->t.tag)).toList();
    }
    /** Every biome this dimension's source can hand out, for tab completion. */
    static final SuggestionProvider<CommandSourceStack> BIOMES=SuggestionProviders.serverOnly((server,context,builder)->{
        var level=server.getLevel(context.getSource().level().dimension());
        if(level==null)return builder.buildFuture();
        var ids=level.getChunkSource().getGenerator().getBiomeSource().possibleBiomes().stream()
                .flatMap(h->h.unwrapKey().stream()).map(k->k.identifier()).toList();
        return SuggestionContext.suggestResource(ids,builder);
    });

    private static PlanetChunkGenerator planet(CommandSourceStack source) {
        if(source.getLevel().getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator) return generator;
        source.sendFailure(Component.literal("This dimension does not use a planet generator."));
        return null;
    }
    private static boolean submit(CommandSourceStack source,Runnable task) {
        try {SEARCH.execute(task);return true;}
        catch(RejectedExecutionException e) {
            source.sendFailure(Component.literal("Other planet searches are still running; try again shortly."));return false;
        }
    }
    private static void onServer(CommandSourceStack source,Runnable action) {
        var server=source.getServer();
        // During shutdown execute() can run inline on the search worker. Drop stale results
        // rather than reading chunks or sending a reply from that thread.
        server.execute(()->{if(server.isSameThread()) action.run();});
    }
    private static void reply(CommandSourceStack source,Component message,boolean failure) {
        onServer(source,()->{if(failure) source.sendFailure(message);else source.sendSuccess(()->message,false);});
    }
    private static int nearest(CommandSourceStack source,PlanetSites.Kind kind) {
        var generator=planet(source);if(generator==null) return 0;
        var origin=source.getPosition();
        var sand=PlanetSites.beachKind(kind);
        var shore=sand==null?null:shoreLookup(source.getLevel(),generator);
        boolean accepted=submit(source,()->{
            try {
                var model=generator.model();
                var query=new PlanetSites.Query(model,origin.x,origin.z,PlanetSites.nearestRadius(kind,model,origin.x,origin.z),1,System.nanoTime()+TimeUnit.SECONDS.toNanos(NEAREST_BUDGET));
                var result=kind.search().find(query.checking(kind,generator.getBiomeSource()));
                if(sand!=null) {
                    beachReply(source,sand,query,result,shore,true);
                } else if(!result.hits().isEmpty()) {
                    var hit=result.hits().getFirst();
                    String prefix=!result.complete()?"Search incomplete. Found ":
                            kind.search() instanceof MoorDeltaLocator?"Nearest sampled ":"Nearest ";
                    reply(source,Component.literal(prefix+kind.label()+" at ").append(hitText(hit,origin.x,origin.z,true)),false);
                } else if(kind.biome()!=null&&result.sampledMiss()) {
                    reply(source,Component.literal("No matching "+kind.label()+" waypoint found at the sampled positions."),true);
                } else if(result.absence()!=null) {
                    reply(source,Component.literal(PlanetSites.planetName(model.config)+" has no "+kind.label()+": "+result.absence()+"."),true);
                } else {
                    reply(source,Component.literal(String.format(Locale.ROOT,"No %s confirmed within the %d s search budget: %d of %d candidate places checked, nearest first.",
                            kind.label(),NEAREST_BUDGET,result.examined(),result.candidates())),true);
                }
            } catch(RuntimeException e) {
                RealisticWorldgen.LOGGER.error("Planet locate for {} failed",kind.id(),e);
                reply(source,Component.literal("The search for "+kind.label()+" failed; see the server log."),true);
            }
        });
        return accepted?1:0;
    }

    // Keep the level's zoom seed but replace its live chunk resolver before submitting work.
    private static PlanetSites.Voxel shoreLookup(ServerLevel level,PlanetChunkGenerator generator) {
        var resolver=generator.getBiomeSource().createUncachedResolver(level.getChunkSource().randomState());
        var manager=new net.minecraft.world.level.biome.BiomeManager(resolver, net.minecraft.world.level.biome.BiomeManager.obfuscateSeed(level.getSeed()));
        return (x,y,z)->GroundCover.shore(manager.getBiome(x,y,z));
    }

    /** Server thread only. Read each chunk at most once per reply, including misses.
     *  Never request a chunk or build a missing heightmap to answer a locate command. */
    static PlanetSites.BeachTop loadedSand(ServerLevel level,Sands.Kind sand) {
        var wanted=WorldgenContent.sand(sand);
        var chunks=new HashMap<Long,LevelChunk>();
        var pos=new BlockPos.MutableBlockPos();
        return (x,z)->{
            int cx=x>>4,cz=z>>4;
            long key=((long)cx<<32)^(cz&0xffffffffL);
            if(!chunks.containsKey(key)) chunks.put(key,level.getChunkSource().getChunkNow(cx,cz));
            var chunk=chunks.get(key);
            if(chunk==null||!chunk.hasPrimedHeightmap(Heightmap.Types.WORLD_SURFACE)) return PlanetSites.NO_TOP;
            int y=Heights.top(chunk,Heightmap.Types.WORLD_SURFACE,x,z);
            if(y<level.getMinY()||y+2>level.getMaxY()) return PlanetSites.NO_TOP;
            return chunk.getBlockState(pos.set(x,y,z)).is(wanted)?y:PlanetSites.NO_TOP;
        };
    }

    // The expensive model checks run on SEARCH. On the server, inspect only the eight-block
    // neighborhood of each original hit, never the full search area.
    private static void beachReply(CommandSourceStack source,Sands.Kind sand,PlanetSites.Query q,PlanetSites.Result result,
                                   PlanetSites.Voxel shore,boolean direct) {
        var estimates=result.hits().stream().map(hit->PlanetSites.beachEstimate(q,hit,sand,shore)).toList();
        onServer(source,()->{
            var loaded=loadedSand(source.getLevel(),sand);
            var hits=new ArrayList<PlanetSites.Hit>();
            for(int i=0;i<estimates.size();i++) {
                var site=result.hits().get(i).site();
                var confirmed=PlanetSites.nearbySand(q.x(),q.z(),q.radius(),site.x(),site.z(),loaded,"exposed sand below");
                hits.add(confirmed==null?estimates.get(i):confirmed);
            }
            // An isolated patch near the player may fall outside every sampled beach.
            if(direct&&hits.isEmpty()) {
                var local=PlanetSites.nearbySand(q.x(),q.z(),q.radius(),(int)Math.floor(q.x()),(int)Math.floor(q.z()),
                        loaded,"exposed sand below, no beach confirmed");
                if(local!=null) hits.add(local);
            }
            if(hits.isEmpty()) {
                source.sendFailure(Component.literal(beachMiss(PlanetSites.beachLabel(sand),result.complete())));
                return;
            }
            hits.sort(Comparator.comparingDouble(PlanetSites.Hit::distance));
            String material=sand==Sands.Kind.PEBBLE?"quartz pebble sand":sand.name().toLowerCase(Locale.ROOT)+" sand";
            var line=Component.literal(capital(material)+" near ");
            for(int i=0;i<hits.size();i++) {
                if(i>0) line.append("; ");
                line.append(hitText(hits.get(i),q.x(),q.z(),false));
            }
            if(!result.complete()) line.append(" (search incomplete)");
            source.sendSuccess(()->line,false);
        });
    }
    static String beachMiss(String labels,boolean complete) {
        return (complete?"No match in sampled locations for ":"Search timed out while sampling for ")+labels+
                ". Smaller patches of sand may still be present.";
    }

    private record CaveCandidate(CaveRegistry.Body body,long chunk,int shiftX,int shiftZ,double distance2) {}
    record CaveHit(int x,int y,int z,boolean entrance,boolean underwater,String body,double distance2) {}

    private static int nearestCave(CommandSourceStack source,CaveRegistry.Type type) {
        var generator=planet(source);if(generator==null) return 0;
        var origin=source.getPosition();
        boolean accepted=submit(source,()->{
            try {
                var hit=findCave(generator.model(),type,origin.x,origin.z,CAVE_CHUNK_LIMIT);
                if(hit==null) {
                    String scope=type==CaveRegistry.Type.INTERLEVEL_AVEN?" within the nearest "+RIVER_TILE_LIMIT+" shaft owner tiles"
                            :type==CaveRegistry.Type.RIVER_CAVERN||type==CaveRegistry.Type.RIVER_CASCADE
                            ||type==CaveRegistry.Type.RIVER_SUMP_AIR_BELL||type==CaveRegistry.Type.RIVER_ENTRENCHED_MEANDER
                            ?" within the nearest "+RIVER_TILE_LIMIT+" river owner tiles"
                            :" within this search";
                    reply(source,Component.literal("No usable "+type.tag.replace('_',' ')+" position was found"+scope+"."),true);
                    return;
                }
                String access=hit.entrance?(hit.underwater?"underwater entrance":"surface entrance")
                        :hit.underwater?"underground below surface water":"underground position";
                String note=access+"; "+type.description;
                var site=new PlanetSites.Site(hit.x,hit.y,hit.z,note);
                reply(source,Component.literal("Nearby "+type.tag.replace('_',' ')+" at ")
                        .append(hitText(new PlanetSites.Hit(site,Math.sqrt(hit.distance2)),origin.x,origin.z,true)),false);
            } catch(RuntimeException e) {
                RealisticWorldgen.LOGGER.error("Planet cave locate for {} failed",type.tag,e);
                reply(source,Component.literal("The search for "+type.tag.replace('_',' ')+" failed; see the server log."),true);
            }
        });
        return accepted?1:0;
    }

    private static int nearestBlueGrotto(CommandSourceStack source) {
        var generator=planet(source);if(generator==null)return 0;var origin=source.getPosition();
        boolean accepted=submit(source,()->{
            try {
                var hit=findBlueGrotto(generator.model(),origin.x,origin.z,CAVE_CHUNK_LIMIT);
                if(hit==null) {
                    reply(source,Component.literal("No usable blue grotto underwater portal was found within the nearest "
                            +CAVE_CHUNK_LIMIT+" candidate bodies."),true);return;
                }
                var site=new PlanetSites.Site(hit.x,hit.y,hit.z,
                        "underwater portal; swim route to a daylight-lit sea chamber");
                reply(source,Component.literal("Nearby blue grotto underwater portal at ")
                        .append(hitText(new PlanetSites.Hit(site,Math.sqrt(hit.distance2)),origin.x,origin.z,true)),false);
            } catch(RuntimeException e) {
                RealisticWorldgen.LOGGER.error("Planet cave locate for blue_grotto failed",e);
                reply(source,Component.literal("The search for blue grotto failed; see the server log."),true);
            }
        });
        return accepted?1:0;
    }

    /** Bounded feature locator for an intact underwater aperture and its complete retained water route. */
    static CaveHit findBlueGrotto(org.realisticworldgen.planet.PlanetModel model,double originX,double originZ,int limit) {
        if(limit<=0)return null;var grottos=BlueGrottos.of(model);
        return grottos.bodies().stream().sorted(Comparator.<BlueGrottos.Body>comparingDouble(body->{
            var p=body.aperture().portal();double dx=p.x()+.5-originX,dz=p.z()+.5-originZ;return dx*dx+dz*dz;
        }).thenComparingLong(BlueGrottos.Body::id)).limit(limit).filter(body->blueGrottoRouteSurvives(model,grottos,body))
                .map(body->{var p=body.aperture().portal();double dx=p.x()+.5-originX,dz=p.z()+.5-originZ;
                    return new CaveHit(p.x(),p.y(),p.z(),true,true,"blue_grotto:"+body.id(),dx*dx+dz*dz);
                }).findFirst().orElse(null);
    }

    private static boolean blueGrottoRouteSurvives(org.realisticworldgen.planet.PlanetModel model,BlueGrottos grottos,BlueGrottos.Body body) {
        var sea=SeaCaves.of(model);var portal=body.aperture().portal();
        if(grottos.sample(portal.x(),portal.y(),portal.z())==null)return false;
        for(var cell:body.route()) {
            if(sea.code(cell.x(),cell.y(),cell.z())!=SeaCaves.WATER
                    ||sea.code(cell.x(),cell.y()+1,cell.z())!=SeaCaves.WATER
                    ||laterCaveOwnsWater(model,cell.x(),cell.y(),cell.z()))return false;
        }
        return true;
    }

    private static boolean laterCaveOwnsWater(org.realisticworldgen.planet.PlanetModel model,int x,int y,int z) {
        boolean later=false;int minX=Math.floorDiv(x,16)*16,minZ=Math.floorDiv(z,16)*16;
        for(var system:CaveRegistry.of(model).systems()) {
            if(system.type()==CaveRegistry.Type.SEA_CAVE){later=true;continue;}
            if(!later||!system.touches(minX,minZ))continue;
            if(system.owns(x,y,z)||system.owns(x,y+1,z))return true;
        }
        return false;
    }

    /** Finds a real hollow cell, preferring a usable mouth. Block inspection is capped; river caverns additionally use
     * an origin-centred owner-tile window so this command never constructs their planet-wide census. */
    static CaveHit findCave(org.realisticworldgen.planet.PlanetModel model,CaveRegistry.Type type,double originX,double originZ,int limit) {
        if(!planetCave(type)) return null;
        var system=CaveRegistry.of(model).system(type);
        if(system==null||!system.measurable()||limit<=0) return null;
        // A blowhole is vertical: locate a supported exterior rim, never the unsupported shaft bottom.
        if(type==CaveRegistry.Type.SEA_CAVE_EXTENSION)return findSeaCaveRim(model,originX,originZ,limit);
        if(type==CaveRegistry.Type.INTERLEVEL_AVEN)return findInterlevelAvenLanding(model,originX,originZ,limit);
        if(type==CaveRegistry.Type.LOST_WORLD)return findLostWorldLanding(model,originX,originZ,limit);
        var order=Comparator.comparingDouble(CaveCandidate::distance2).thenComparingLong(CaveCandidate::chunk)
                .thenComparing(c->c.body().id());
        var nearest=new PriorityQueue<CaveCandidate>(order.reversed());
        var seenChunks=new HashSet<Long>();
        Collection<CaveRegistry.Body> bodies=type==CaveRegistry.Type.RIVER_CAVERN
                ?riverCavernBodies(model,originX,originZ):type==CaveRegistry.Type.RIVER_CASCADE
                ?riverCascadeBodies(model,originX,originZ):type==CaveRegistry.Type.RIVER_SUMP_AIR_BELL
                ?riverSumpAirBellBodies(model,originX,originZ):type==CaveRegistry.Type.RIVER_ENTRENCHED_MEANDER
                ?riverMeanderBodies(model,originX,originZ):system.bodies();
        for(var body:bodies) for(long chunk:body.chunks()) {
            if(!seenChunks.add(chunk)) continue;
            double x=CaveRegistry.chunkX(chunk)*16+8.0,z=CaveRegistry.chunkZ(chunk)*16+8.0;
            int shiftX=0,shiftZ=0;
            if(model.config.topology()==org.realisticworldgen.planet.PlanetConfig.Topology.WRAPPED) {
                int side=model.config.side();shiftX=imageShift(x,originX,side);shiftZ=imageShift(z,originZ,side);
            }
            double imageX=x+shiftX,imageZ=z+shiftZ;
            var c=new CaveCandidate(body,chunk,shiftX,shiftZ,(imageX-originX)*(imageX-originX)+(imageZ-originZ)*(imageZ-originZ));
            if(nearest.size()<limit) nearest.add(c);
            else if(order.compare(c,nearest.peek())<0) {nearest.poll();nearest.add(c);}
        }
        var ordered=new ArrayList<>(nearest);ordered.sort(order);
        RiverCaveFeatures riverFeatures=type==CaveRegistry.Type.RIVER_CAVERN?RiverCaveFeatures.of(model):null;
        CaveHit entrance=type==CaveRegistry.Type.GLACIER_CAVE?nearestFirnCavity(model,originX,originZ):null,below=null;
        for(var candidate:ordered) {
            int minX=CaveRegistry.chunkX(candidate.chunk)*16,minZ=CaveRegistry.chunkZ(candidate.chunk)*16;
            if(type==CaveRegistry.Type.GLACIER_CAVE&&candidate.body.id().startsWith("firn_cavity:"))continue;
            if(type==CaveRegistry.Type.SOLVER) for(var mouth:SolverCarve.of(model).mouthsNear(minX,minZ,0)) {
                int x=(int)Math.floor(mouth.x()),z=(int)Math.floor(mouth.z()),y=mouth.top();
                if(x<minX||x>minX+15||z<minZ||z>minZ+15||!system.hollow(x,y,z)) continue;
                var sample=model.column(x,z);boolean underwater=sample.top(model.config.seaLevel())<=model.config.seaLevel()
                        ||Double.isFinite(sample.water())&&sample.water()>sample.height();
                int outX=x+candidate.shiftX,outZ=z+candidate.shiftZ;
                double d2=(outX+.5-originX)*(outX+.5-originX)+(outZ+.5-originZ)*(outZ+.5-originZ);
                var hit=new CaveHit(outX,y,outZ,true,underwater,candidate.body.id(),d2);
                if(entrance==null||d2<entrance.distance2) entrance=hit;
            }
            for(int z=minZ;z<minZ+16;z++) for(int x=minX;x<minX+16;x++) {
                int[] spans=system.hollowSpans(x,z);if(spans.length==0) continue;
                int y=type==CaveRegistry.Type.STEAM_CAVE?steamStandingY(SteamCaves.of(model),x,z)
                        :type==CaveRegistry.Type.RIVER_CASCADE?cascadeStandingY(RiverCaveCascades.of(model),x,z)
                        :type==CaveRegistry.Type.RIVER_SUMP_AIR_BELL?sumpAirBellBreathingY(RiverSumpAirBells.of(model),x,z)
                        :type==CaveRegistry.Type.RIVER_ENTRENCHED_MEANDER?meanderStandingY(RiverEntrenchedMeanders.of(model),x,z)
                        :riverFeatures==null?standingY(spans):riverStandingY(riverFeatures,x,z);if(y==Integer.MIN_VALUE) continue;
                int hi=y+1;
                if(riverFeatures==null)for(int i=0;i<spans.length;i+=2) if(y>=spans[i]&&y<=spans[i+1]) {hi=spans[i+1];break;}
                var sample=model.column(x,z);int ground=sample.top(model.config.seaLevel());
                boolean underwater=ground<=model.config.seaLevel()||Double.isFinite(sample.water())&&sample.water()>sample.height();
                int outX=x+candidate.shiftX,outZ=z+candidate.shiftZ;
                double d2=(outX+.5-originX)*(outX+.5-originX)+(outZ+.5-originZ)*(outZ+.5-originZ);
                // The true ground block itself must be hollow for surface access. A span ending at ground-1 is merely
                // a cave with a one-block roof, not an entrance a player can walk or swim through.
                var hit=new CaveHit(outX,y,outZ,hi>=ground,underwater,candidate.body.id(),d2);
                if(hit.entrance) {if(entrance==null||d2<entrance.distance2) entrance=hit;}
                else if(below==null||d2<below.distance2) below=hit;
            }
        }
        return entrance!=null?entrance:below;
    }
    private static CaveHit nearestFirnCavity(org.realisticworldgen.planet.PlanetModel model,double originX,double originZ) {
        CaveHit best=null;for(var body:org.realisticworldgen.planet.FirnCavities.of(model).bodies()) {
            var entry=body.entry();int shiftX=0,shiftZ=0;
            if(model.config.topology()==org.realisticworldgen.planet.PlanetConfig.Topology.WRAPPED) {
                shiftX=imageShift(entry.x()+.5,originX,model.config.side());shiftZ=imageShift(entry.z()+.5,originZ,model.config.side());
            }
            int x=entry.x()+shiftX,z=entry.z()+shiftZ;double d2=(x+.5-originX)*(x+.5-originX)+(z+.5-originZ)*(z+.5-originZ);
            var hit=new CaveHit(x,entry.y(),z,true,false,"firn_cavity:"+body.id(),d2);
            if(best==null||d2<best.distance2)best=hit;
        }
        return best;
    }
    /** The nearest owner tiles, clipped to the bounded planet. Returns an empty list for topologies whose river
     * cavern index deliberately has no owner tiles. Package-visible for the command contract test. */
    static List<Long> riverOwnerTiles(org.realisticworldgen.planet.PlanetConfig config,double originX,double originZ) {
        if(config.topology()!=org.realisticworldgen.planet.PlanetConfig.Topology.BOUNDED)return List.of();
        int tiles=Math.max(1,(config.side()+RIVER_TILE-1)/RIVER_TILE);var ranked=new ArrayList<double[]>(tiles*tiles);
        double half=config.side()*.5;
        for(int tz=0;tz<tiles;tz++)for(int tx=0;tx<tiles;tx++) {
            double x=tx*RIVER_TILE+RIVER_TILE*.5-half,z=tz*RIVER_TILE+RIVER_TILE*.5-half;
            double distance=(x-originX)*(x-originX)+(z-originZ)*(z-originZ);
            ranked.add(new double[]{tx,tz,distance});
        }
        ranked.sort(Comparator.<double[]>comparingDouble(a->a[2]).thenComparingDouble(a->a[1]).thenComparingDouble(a->a[0]));
        return ranked.stream().limit(RIVER_TILE_LIMIT).map(a->(long)a[0]<<32^((long)a[1]&0xffffffffL)).toList();
    }
    private static List<CaveRegistry.Body> riverCavernBodies(org.realisticworldgen.planet.PlanetModel model,double originX,double originZ) {
        var byId=new LinkedHashMap<Long,RiverCaveFeatures.Body>();
        var features=RiverCaveFeatures.of(model);
        for(long tile:riverOwnerTiles(model.config,originX,originZ)) {
            int tx=(int)(tile>>32),tz=(int)tile;
            for(var body:features.bodiesInTiles(0,tx,tz,tx,tz))byId.put(body.id(),body);
        }
        return byId.values().stream().map(body->new CaveRegistry.Body(
                "river_cavern:"+body.type().name().toLowerCase(Locale.ROOT)+":"+body.id(),body.length(),body.chunks())).toList();
    }
    private static List<CaveRegistry.Body> riverCascadeBodies(org.realisticworldgen.planet.PlanetModel model,double originX,double originZ) {
        var byId=new LinkedHashMap<Long,RiverCaveCascades.Body>();var cascades=RiverCaveCascades.of(model);
        for(long tile:riverOwnerTiles(model.config,originX,originZ)) {
            int tx=(int)(tile>>32),tz=(int)tile;
            for(var body:cascades.bodiesInTiles(0,tx,tz,tx,tz))byId.put(body.id(),body);
        }
        return byId.values().stream().map(body->new CaveRegistry.Body("river_cascade:"+body.id(),body.length(),body.chunks())).toList();
    }
    private static List<CaveRegistry.Body> riverMeanderBodies(org.realisticworldgen.planet.PlanetModel model,double originX,double originZ) {
        var byId=new LinkedHashMap<Long,RiverEntrenchedMeanders.Body>();var caves=RiverEntrenchedMeanders.of(model);
        for(long tile:riverOwnerTiles(model.config,originX,originZ)) {
            int tx=(int)(tile>>32),tz=(int)tile;
            for(var body:caves.bodiesInTiles(0,tx,tz,tx,tz))byId.put(body.id(),body);
        }
        return byId.values().stream().map(body->new CaveRegistry.Body(
                "river_entrenched_meander:"+body.id(),body.endArc()-body.startArc(),body.chunks())).toList();
    }
    static int meanderStandingY(RiverEntrenchedMeanders caves,int x,int z) {
        for(var body:caves.bodiesNear(x,z))for(int y=body.maxY()-1;y>body.minY();y--)
            if(body.onDryRoute(x,y,z)&&caves.code(x,y,z)==RiverEntrenchedMeanders.Block.AIR
                    &&caves.code(x,y+1,z)==RiverEntrenchedMeanders.Block.AIR
                    &&caves.code(x,y-1,z)==RiverEntrenchedMeanders.Block.FLOOR)return y;
        return Integer.MIN_VALUE;
    }
    private static CaveHit findLostWorldLanding(org.realisticworldgen.planet.PlanetModel model,double originX,double originZ,int limit) {
        var caves=org.realisticworldgen.planet.LostWorlds.of(model);
        // Already inside a candidate footprint: return its supported landing without a regional inventory.
        var local=caves.nearChunk(Math.floorDiv((int)Math.floor(originX),16)*16,Math.floorDiv((int)Math.floor(originZ),16)*16);
        var localHit=lostWorldLanding(model,local,originX,originZ,limit);
        if(localHit!=null)return localHit;
        var byId=new LinkedHashMap<Long,org.realisticworldgen.planet.LostWorlds.Body>();
        for(long tile:riverOwnerTiles(model.config,originX,originZ)) {
            int tx=(int)(tile>>32),tz=(int)tile;
            for(var body:caves.bodiesInTiles(0,tx,tz,tx,tz))byId.put(body.id,body);
        }
        return lostWorldLanding(model,byId.values(),originX,originZ,limit);
    }
    private static CaveHit lostWorldLanding(org.realisticworldgen.planet.PlanetModel model,
            Collection<org.realisticworldgen.planet.LostWorlds.Body> bodies,double originX,double originZ,int limit) {
        return bodies.stream().sorted(Comparator
                .<org.realisticworldgen.planet.LostWorlds.Body>comparingDouble(b->{
                    double dx=(b.minX+b.maxX)*.5-originX,dz=(b.minZ+b.maxZ)*.5-originZ;return dx*dx+dz*dz;
                }).thenComparingLong(b->b.id)).limit(limit).flatMap(body->body.route.stream().map(p->{
                    if(laterCaveOwnsLanding(model,CaveRegistry.Type.LOST_WORLD,p.x(),p.feetY(),p.z()))return (CaveHit)null;
                    double dx=p.x()+.5-originX,dz=p.z()+.5-originZ;
                    return new CaveHit(p.x(),p.feetY(),p.z(),false,false,"lost_world:"+body.id,dx*dx+dz*dz);
                })).filter(Objects::nonNull).min(Comparator.comparingDouble(CaveHit::distance2).thenComparing(CaveHit::body)).orElse(null);
    }

    private static CaveHit findInterlevelAvenLanding(org.realisticworldgen.planet.PlanetModel model,double originX,double originZ,int limit) {
        var caves=InterlevelAvens.of(model);var byId=new LinkedHashMap<Long,InterlevelAvens.Body>();
        for(long tile:riverOwnerTiles(model.config,originX,originZ)) {
            int tx=(int)(tile>>32),tz=(int)tile;
            for(var body:caves.bodiesInTiles(0,tx,tz,tx,tz))byId.put(body.id(),body);
        }
        // A vertical connection has no walkable descent. Report only its supported lower passage landing.
        return byId.values().stream().sorted(Comparator.<InterlevelAvens.Body>comparingDouble(b->{
            double dx=b.x()-originX,dz=b.z()-originZ;return dx*dx+dz*dz;
        }).thenComparingLong(InterlevelAvens.Body::id)).limit(limit).map(b->{
            var p=b.lowerLanding();int y=caves.lowerLandingY(p.x(),p.z());
            if(y!=p.feetY()||laterCaveOwnsLanding(model,CaveRegistry.Type.INTERLEVEL_AVEN,p.x(),y,p.z()))return (CaveHit)null;
            double dx=p.x()+.5-originX,dz=p.z()+.5-originZ;
            return new CaveHit(p.x(),y,p.z(),false,false,"interlevel_aven:"+b.id(),dx*dx+dz*dz);
        }).filter(Objects::nonNull).min(Comparator.comparingDouble(CaveHit::distance2).thenComparing(CaveHit::body)).orElse(null);
    }
    private static boolean laterCaveOwnsLanding(org.realisticworldgen.planet.PlanetModel model,CaveRegistry.Type owner,int x,int y,int z) {
        boolean later=false;int minX=Math.floorDiv(x,16)*16,minZ=Math.floorDiv(z,16)*16;
        for(var system:CaveRegistry.of(model).systems()) {
            if(system.type()==owner){later=true;continue;}
            if(!later||!system.touches(minX,minZ))continue;
            if(system.owns(x,y-1,z)||system.owns(x,y,z)||system.owns(x,y+1,z))return true;
        }
        return false;
    }
    private static CaveHit findSeaCaveRim(org.realisticworldgen.planet.PlanetModel model,double originX,double originZ,int limit) {
        var caves=SeaCaveExtensions.of(model);var candidates=new ArrayList<CaveHit>();
        // These parent-derived marine bodies are already finite; cap candidate bodies as the generic locator caps chunks.
        var bodies=caves.bodies().stream().sorted(Comparator.<SeaCaveExtensions.Body>comparingDouble(b->{
            double dx=b.x()-originX,dz=b.z()-originZ;
            if(model.config.topology()==org.realisticworldgen.planet.PlanetConfig.Topology.WRAPPED) {
                dx+=imageShift(b.x(),originX,model.config.side());dz+=imageShift(b.z(),originZ,model.config.side());
            }
            return dx*dx+dz*dz;
        }).thenComparingLong(SeaCaveExtensions.Body::id)).limit(limit).toList();
        for(var body:bodies)for(var rim:caves.rimPositions(body)) {
            int x=rim.x(),z=rim.z();
            if(model.config.topology()==org.realisticworldgen.planet.PlanetConfig.Topology.WRAPPED) {
                x+=imageShift(x,originX,model.config.side());z+=imageShift(z,originZ,model.config.side());
            }
            double d2=(x+.5-originX)*(x+.5-originX)+(z+.5-originZ)*(z+.5-originZ);
            candidates.add(new CaveHit(x,rim.y(),z,true,false,"sea_cave_extension:"+body.id(),d2));
        }
        return candidates.stream().min(Comparator.comparingDouble(CaveHit::distance2).thenComparing(CaveHit::body)
                .thenComparingInt(CaveHit::x).thenComparingInt(CaveHit::z)).orElse(null);
    }
    private static List<CaveRegistry.Body> riverSumpAirBellBodies(org.realisticworldgen.planet.PlanetModel model,double originX,double originZ) {
        var byId=new LinkedHashMap<Long,RiverSumpAirBells.Body>();var bells=RiverSumpAirBells.of(model);
        for(long tile:riverOwnerTiles(model.config,originX,originZ)) {
            int tx=(int)(tile>>32),tz=(int)tile;
            for(var body:bells.bodiesInTiles(0,tx,tz,tx,tz))byId.put(body.id(),body);
        }
        return byId.values().stream().map(body->new CaveRegistry.Body(
                "river_sump_air_bell:"+body.id(),body.sumpLength(),body.chunks())).toList();
    }
    static int cascadeStandingY(RiverCaveCascades caves,int x,int z) {
        for(var body:caves.bodiesNear(x,z))for(int y=body.maxY()-1;y>body.minY();y--) {
            var floor=caves.code(x,y-1,z);
            if(caves.code(x,y,z)==RiverCaveCascades.Block.AIR&&caves.code(x,y+1,z)==RiverCaveCascades.Block.AIR
                    &&(floor==RiverCaveCascades.Block.FLOOR||floor==RiverCaveCascades.Block.BANK||floor==RiverCaveCascades.Block.SHELL))return y;
        }
        return Integer.MIN_VALUE;
    }
    /** A real breathing position at an air bell's water surface. This is deliberately not a dry standing-floor rule:
     * reaching it requires swimming through one of the authored drowned throats. */
    static int sumpAirBellBreathingY(RiverSumpAirBells bells,int x,int z) {
        for(var body:bells.bodiesNear(x,z)) {
            int y=body.head()+1;
            if(bells.code(x,y-1,z)==RiverSumpAirBells.Block.WATER
                    &&bells.code(x,y,z)==RiverSumpAirBells.Block.AIR
                    &&bells.code(x,y+1,z)==RiverSumpAirBells.Block.AIR)return y;
        }
        return Integer.MIN_VALUE;
    }
    /** A dry, two-block-high landing in the final river-cavern volume. Its modeled bank/floor support keeps locate
     * from reporting the bottom of a deep lake as a dry standing position. */
    static int riverStandingY(RiverCaveFeatures features,int x,int z) {
        int minX=Math.floorDiv(x,16)*16,minZ=Math.floorDiv(z,16)*16;int[] bounds=features.yBounds(minX,minZ);
        if(bounds.length==0)return Integer.MIN_VALUE;
        for(int y=bounds[1]-1;y>bounds[0];y--) {
            var floor=features.code(x,y-1,z);
            if(features.code(x,y,z)==RiverCaveFeatures.Block.AIR&&features.code(x,y+1,z)==RiverCaveFeatures.Block.AIR
                    &&(floor==RiverCaveFeatures.Block.FLOOR||floor==RiverCaveFeatures.Block.BANK))return y;
        }
        return Integer.MIN_VALUE;
    }
    /** Floor of the uppermost inclusive span with two blocks of space, rather than a position hanging below its ceiling. */
    static int standingY(int[] spans) {
        for(int i=spans.length-2;i>=0;i-=2) if(spans[i+1]-spans[i]>=1) return spans[i];
        return Integer.MIN_VALUE;
    }
    /** A supported dry landing, excluding both the groundwater sump and the sealed geyser feeder. */
    static int steamStandingY(SteamCaves caves,int x,int z) {
        for(var body:caves.nearChunk(Math.floorDiv(x,16)*16,Math.floorDiv(z,16)*16)) {
            for(int y=body.maxY()-1;y>body.minY();y--) {
                var floor=caves.code(x,y-1,z);
                if(caves.code(x,y,z)==SteamCaves.Block.AIR&&caves.code(x,y+1,z)==SteamCaves.Block.AIR
                        &&(floor==SteamCaves.Block.FLOOR||floor==SteamCaves.Block.SHELL))return y;
            }
        }
        return Integer.MIN_VALUE;
    }
    /** Translation to the nearest repeated image of a wrapped coordinate. */
    static int imageShift(double coordinate,double origin,int side) {return (int)(-side*Math.rint((coordinate-origin)/side));}
    private static int near(CommandSourceStack source,int radius) {
        var generator=planet(source);if(generator==null) return 0;
        var origin=source.getPosition();
        var shore=shoreLookup(source.getLevel(),generator);
        boolean accepted=submit(source,()->{
            var model=generator.model();
            reply(source,Component.literal(String.format(Locale.ROOT,"Within %s of you:",distance(radius))),false);
            var absent=new ArrayList<String>();var missing=new ArrayList<String>();var cut=new ArrayList<String>();
            var sampledBeaches=new ArrayList<String>();
            var sampledBiomes=new ArrayList<String>();
            for(var kind:PlanetSites.kinds()) {
                // RT-4: the river-type kinds answer only locate river_type <type>: 27 near lines of "every reach is a type" would bury the rest.
                if(kind.id().startsWith(PlanetSites.RIVER_TYPE)) continue;
                PlanetSites.Result result;
                try {
                    var query=new PlanetSites.Query(model,origin.x,origin.z,radius,NEAR_LIMIT,System.nanoTime()+TimeUnit.SECONDS.toNanos(NEAR_BUDGET));
                    result=kind.search().find(query.checking(kind,generator.getBiomeSource()));
                    var sand=PlanetSites.beachKind(kind);
                    if(sand!=null) {
                        if(!result.hits().isEmpty()) beachReply(source,sand,query,result,shore,false);
                        else if(result.complete()) sampledBeaches.add(kind.label());
                        else cut.add(kind.label());
                        continue;
                    }
                } catch(RuntimeException e) {
                    RealisticWorldgen.LOGGER.error("Planet locate near for {} failed",kind.id(),e);cut.add(kind.label());continue;
                }
                if(!result.hits().isEmpty()) {
                    MutableComponent line=Component.literal(capital(kind.label())+": ");
                    for(int i=0;i<result.hits().size();i++) {
                        if(i>0) line.append("; ");
                        line.append(hitText(result.hits().get(i),origin.x,origin.z,false));
                    }
                    if(!result.complete()) line.append(" (search incomplete)");
                    reply(source,line,false);
                } else if(kind.biome()!=null&&result.sampledMiss()) sampledBiomes.add(kind.label());
                else if(result.absence()!=null) absent.add(kind.label()+" ("+result.absence()+")");
                else if(!result.complete()) cut.add(kind.label());
                else missing.add(kind.label());
            }
            if(!missing.isEmpty()) reply(source,Component.literal("None within range: "+String.join(", ",missing)+".").withStyle(ChatFormatting.GRAY),false);
            if(!sampledBeaches.isEmpty()) reply(source,Component.literal(beachMiss(String.join(", ",sampledBeaches),true)).withStyle(ChatFormatting.GRAY),false);
            if(!sampledBiomes.isEmpty()) reply(source,Component.literal("No matching waypoint at the sampled positions for "+String.join(", ",sampledBiomes)+".").withStyle(ChatFormatting.GRAY),false);
            if(!cut.isEmpty()) reply(source,Component.literal("Search budget ran out before any was confirmed: "+String.join(", ",cut)+".").withStyle(ChatFormatting.GRAY),false);
            if(!absent.isEmpty()) reply(source,Component.literal(PlanetSites.planetName(model.config)+" has none of: "+String.join("; ",absent)+".").withStyle(ChatFormatting.GRAY),false);
        });
        return accepted?1:0;
    }
    private static int biome(CommandContext<CommandSourceStack> context,int radius) {
        var source=context.getSource();var generator=planet(source);if(generator==null) return 0;
        Identifier id=IdentifierArgument.getId(context,"biome");
        var kind=PlanetSites.byBiome(id.toString());
        // A biome this mod places from a site list is answered from that list, planet-wide.
        if(kind!=null) return nearest(source,kind);
        var level=source.getLevel();
        boolean known=generator.getBiomeSource().possibleBiomes().stream().anyMatch(h->h.is(id));
        if(!known) {source.sendFailure(Component.literal("This dimension's biome source never places "+id+"."));return 0;}
        var origin=source.getPosition();var biomes=generator.getBiomeSource().createUncachedResolver(level.getChunkSource().randomState());
        int minY=level.getMinY();
        boolean accepted=submit(source,()->{
            try {
                var hit=BiomeSearch.nearest(generator.model(),(x,y,z)->biomes.getNoiseBiome(x>>2,y>>2,z>>2).is(id),
                        origin.x,origin.z,radius,minY,System.nanoTime()+TimeUnit.SECONDS.toNanos(BIOME_BUDGET));
                if(hit.site()!=null) reply(source,Component.literal("Nearest "+id+" at ").append(hitText(hit.site(),origin.x,origin.z,true)),false);
                else if(hit.complete()) reply(source,Component.literal(String.format(Locale.ROOT,
                        "No %s within %s (the surface and two depths sampled every %d blocks).",id,distance(radius),hit.step())),true);
                else reply(source,Component.literal(String.format(Locale.ROOT,
                        "No %s found before the %d s budget ran out, %s out (sampled every %d blocks).",id,BIOME_BUDGET,distance(hit.reached()),hit.step())),true);
            } catch(RuntimeException e) {
                RealisticWorldgen.LOGGER.error("Planet biome search for {} failed",id,e);
                reply(source,Component.literal("The search for "+id+" failed; see the server log."),true);
            }
        });
        return accepted?1:0;
    }

    /** {@code /planet locate deep <biome> [radius]}: the biome source itself, every {@link #DEEP_STEP} blocks, at the surface
     *  and several depths, ring by ring outward from the caller, for anything the site lists or the coarse search miss. */
    private static int deep(CommandContext<CommandSourceStack> context,int radius) {
        var source=context.getSource();var generator=planet(source);if(generator==null) return 0;
        Identifier id=IdentifierArgument.getId(context,"biome");
        var level=source.getLevel();
        boolean known=generator.getBiomeSource().possibleBiomes().stream().anyMatch(h->h.is(id));
        if(!known) {source.sendFailure(Component.literal("This dimension's biome source never places "+id+"."));return 0;}
        var origin=source.getPosition();var biomes=generator.getBiomeSource().createUncachedResolver(level.getChunkSource().randomState());
        int minY=level.getMinY();
        source.sendSuccess(()->Component.literal(String.format(Locale.ROOT,"Deep search for %s within %s, every %d blocks; this can take a while.",
                id,distance(radius),DEEP_STEP)).withStyle(ChatFormatting.GRAY),false);
        boolean accepted=submit(source,()->{
            try {
                var hit=BiomeSearch.nearest(generator.model(),(x,y,z)->biomes.getNoiseBiome(x>>2,y>>2,z>>2).is(id),
                        origin.x,origin.z,radius,minY,System.nanoTime()+TimeUnit.SECONDS.toNanos(DEEP_BUDGET),DEEP_STEP,DEEP_DEPTHS,true);
                if(hit.site()!=null) reply(source,Component.literal("Nearest "+id+" at ").append(hitText(hit.site(),origin.x,origin.z,true)),false);
                else if(hit.complete()) reply(source,Component.literal(String.format(Locale.ROOT,
                        "No %s within %s (sampled every %d blocks at the surface and five depths).",id,distance(radius),DEEP_STEP)),true);
                else reply(source,Component.literal(String.format(Locale.ROOT,
                        "No %s found before the %d s budget ran out, %s out.",id,DEEP_BUDGET,distance(hit.reached()))),true);
            } catch(RuntimeException e) {
                RealisticWorldgen.LOGGER.error("Planet deep search for {} failed",id,e);
                reply(source,Component.literal("The deep search for "+id+" failed; see the server log."),true);
            }
        });
        return accepted?1:0;
    }

    // ---- Report text ----
    /** Coordinates as vanilla's locate shows them: green, bracketed, and a click that suggests the teleport. */
    static MutableComponent coordinates(int x,int y,int z) {
        String command="/tp @s "+x+" "+y+" "+z;
        return ComponentUtils.wrapInSquareBrackets(Component.translatable("chat.coordinates",x,y,z)).withStyle(style->style.withColor(ChatFormatting.GREEN)
                .withClickEvent(new ClickEvent.SuggestCommand(command))
                .withHoverEvent(new HoverEvent.ShowText(Component.translatable("chat.coordinates.tooltip"))));
    }
    static MutableComponent hitText(PlanetSites.Hit hit,double originX,double originZ,boolean sentence) {
        var s=hit.site();double dx=s.x()+.5-originX,dz=s.z()+.5-originZ;
        var text=Component.empty().append(coordinates(s.x(),s.y(),s.z()));
        text.append((sentence?": ":" ")+distance(hit.distance())+" "+direction(dx,dz));
        if(s.note()!=null&&!s.note().isEmpty()) text.append(" ("+s.note()+")");
        if(sentence) text.append(".");
        return text;
    }
    static String distance(double metres) {
        return metres<1000?String.format(Locale.ROOT,"%d m",Math.round(metres)):String.format(Locale.ROOT,"%.1f km",metres/1000);
    }
    private static final String[] COMPASS={"north","north-east","east","south-east","south","south-west","west","north-west"};
    /** Eight-point compass bearing of an offset: north is -Z and east is +X, as the game's F3 screen names them. */
    static String direction(double dx,double dz) {
        if(Math.hypot(dx,dz)<.5) return "here";
        double bearing=Math.toDegrees(Math.atan2(dx,-dz));
        return COMPASS[Math.floorMod((int)Math.round(bearing/45),8)];
    }
    private static String capital(String text) {return text.isEmpty()?text:Character.toUpperCase(text.charAt(0))+text.substring(1);}
}
