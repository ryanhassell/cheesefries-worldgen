package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.chunk.LevelChunk;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.PlanetSnowpackCheckpoint;
import org.realisticworldgen.planet.PrecipitationRouter;
import org.realisticworldgen.planet.SurfaceSnowProjection;
import org.realisticworldgen.planet.SurfaceSnowBudget;
import org.realisticworldgen.planet.SurfaceSnowVisualLedger;
import org.realisticworldgen.planet.SurfaceMicroclimate;
import org.realisticworldgen.planet.WeatherEventState;
import org.realisticworldgen.planet.atmosphere.WeatherSample;
import org.realisticworldgen.planet.season.SeasonCalendar;

import java.util.*;
import java.util.function.Predicate;
import java.util.function.Supplier;

/** Bounded loaded-column adapter from persisted cell SWE to owned surface-snow blocks. */
public final class SurfaceSnowProjectionService {
    static final int OWNED_MAINTENANCE_DIVISOR=8,POWDER_MAINTENANCE_DIVISOR=16,MAX_MAINTENANCE_CHUNKS=32;
    static final int MAX_PROJECTION_COLUMNS_PER_TICK=1536,MAX_SEND_COLUMNS_PER_TICK=1024,
            MAX_SEND_PREFLIGHTS_PER_TICK=64,COLUMNS_PER_PREPARED_CHUNK=256,
            MAX_PREPARE_RETRY_TICKS=40,WARN_EVERY_TICKS=200;
    @FunctionalInterface interface PhysicalSnow {SurfaceSnowBudget.State state(int cell);}
    /** The powder-formation temperature: climate plus the atmosphere's surface anomaly (LW-31), minus the elevation lapse. */
    static double powderCelsius(double climateCelsius,double anomalyC,double lapseC) {
        return org.realisticworldgen.planet.SurfaceTemperatureAnomaly.withAnomaly(climateCelsius,anomalyC)-lapseC;
    }
    // Keep weather time for wind and daylight. Only the annual air term follows the level calendar.
    static double projectionCelsius(PlanetModel model,double x,double z,long tick,long sunOffset,
                                    SeasonCalendar calendar,double intensity) {
        return SurfaceMicroclimate.sampleAtSeason(model,x,z,tick,sunOffset,calendar.seasonTick(tick),intensity,0).surfaceCelsius();
    }

    static double openCelsius(PlanetModel model,double x,double z,SeasonCalendar calendar,long from,long to,double totalMm) {
        double intensity=Math.clamp(totalMm/10,0,1);long elapsed=to-from;
        return (projectionCelsius(model,x,z,from+elapsed/4,0,calendar,intensity)
                +projectionCelsius(model,x,z,from+elapsed*3/4,0,calendar,intensity))*.5;
    }

    private record LiveCell(double intradaySweMm,double depthMetres,boolean blizzard,WeatherEventState event,boolean snowing) {}
    /** The projected pack of one cell: its water (mm), its depth (m) and whether the ledger projection (not the stored state) made it. */
    private record PackDepth(double sweMm,double metres,boolean projected) {}
    private record PowderTarget(int natural,int commanded) {}
    private static final class LiveSnow {
        private final ServerLevel level;private final PlanetModel model;private final long fingerprint,now,boundary;
        private final WeatherClockService.Advance clock;
        private final long sunOffset;
        private final SeasonCalendar calendar;
        /** ledgerWorld is true when the router answers LEDGER at the canonical tick; only that world has projected snow. */
        private final PrecipitationRouter router;private final boolean ledgerWorld,atmosphereEvents;
        private final Map<Integer,LiveCell> cells=new HashMap<>();
        private final Map<Integer,PackDepth> packs=new HashMap<>();
        /** The same physical field the pass reads for its own cells; its neighbours feed the depth blend (SX-9). */
        private final PhysicalSnow field;
        private final boolean firstPacket;
        private final AtmosphereWeatherAdapter.FramePair falling;
        private final Set<Long> powderGrowth=new HashSet<>();
        LiveSnow(ServerLevel level,PlanetModel model,long fingerprint,PhysicalSnow field,boolean firstPacket) {
            this.firstPacket=firstPacket;
            this.field=field;this.level=level;this.model=model;this.fingerprint=fingerprint;clock=WeatherClockService.observe(level);
            now=clock.canonicalProcessedTick();boundary=now-Math.floorMod(now,org.realisticworldgen.planet.Year.TICKS_A_DAY);
            sunOffset=clock.sunOffsetTicks();
            calendar=AtmosphereService.calendar(level,clock);
            router=PrecipitationRouterService.router(level);
            ledgerWorld=ledgerWorld(router,now);
            atmosphereEvents=ledgerWorld&&AtmosphereWeatherAdapter.active(level);
            // First-send powder growth also needs the receiving column's current flakes.
            falling=firstPacket&&!atmosphereEvents?null:AtmosphereWeatherAdapter.liveStorms(AtmosphereService.snapshot(level),clock.targetWeatherTick());
        }
        int natural(SurfaceSnowBudget.State physical,int cell,long packed) {
            return blendedLayers(model.grid,fingerprint,packed,cell,physical,field,(c,state)->pack(c,state).metres());
        }
        private java.util.function.IntToDoubleFunction neighbourPack(int own,SurfaceSnowBudget.State ownState) {
            return SurfaceSnowProjectionService.neighbourPack(own,ownState,field,(c,state)->pack(c,state).metres());
        }
        PowderTarget powder(SurfaceSnowBudget.State physical,int cell,BlockPos pos) {
            return powder(physical,cell,pos,0);
        }
        PowderTarget powder(SurfaceSnowBudget.State physical,int cell,BlockPos pos,int existingLayers) {
            boolean existing=existingLayers>0;
            var live=cell(cell,physical);
            double elevation=ThermometerReading.elevationAboveClimate(model,cell,pos.getY());
            boolean naturalStorm=PowderSnowStormPolicy.suitable(live.event(),PowderSnowStormPolicy.MAX_TEMPERATURE_C);
            boolean naturalCandidate=existing||naturalStorm;
            if(!naturalCandidate)return new PowderTarget(0,0);
            double lapse=elevation*PlanetModel.LAPSE_PER_METRE
                    *org.realisticworldgen.planet.SeasonalTemperature.CELSIUS_PER_MODEL_UNIT;
            // LW-31: the climate plus the atmosphere's surface anomaly (0 where the atmosphere does not serve), then the lapse.
            double temperature=powderCelsius(projectionCelsius(model,pos.getX()+.5,pos.getZ()+.5,now,
                    sunOffset,calendar,live.event().intensity()),
                    org.realisticworldgen.fabric.season.SurfaceAir.frame(level,model,cell,clock).anomalyC(),lapse);
            double blended=SnowDepthField.blend(model.grid,pos.getX()+.5,pos.getZ()+.5,neighbourPack(cell,physical));
            int natural=naturalCandidate&&(existing||temperature<=PowderSnowStormPolicy.MAX_TEMPERATURE_C)
                    ?PowderSnowStormPolicy.naturalLayers((Double.isNaN(blended)?live.depthMetres():blended)
                    *SurfaceStormSnowVisualPolicy.FRESH_SNOW_DENSITY_KG_M3,pos.asLong(),SnowDepthField.salt(fingerprint)):0;
            if(natural>0)natural=GaleSteppeSnow.at(level,model,pos).target(natural,existingLayers,
                    PowderSnowStormPolicy.MAX_TOTAL_LAYERS,firstPacket);
            natural=localPowderTarget(existingLayers,natural,
                    naturalStorm&&temperature<=PowderSnowStormPolicy.MAX_TEMPERATURE_C,()->at(pos));
            // The formation threshold is not a melt threshold: existing powder survives at -5 C after a -6 C storm.
            // The commanded-snow layer left with the legacy override: a powder target is natural only (commanded stays 0).
            return new PowderTarget(natural,0);
        }
        private WeatherSample at(BlockPos pos) {
            return AtmosphereWeatherAdapter.nearGround(level,model,falling,pos.getX()+.5,pos.getZ()+.5);
        }
        boolean claimPowder(BlockPos pos){return powderGrowth.add(pos.asLong());}
        /** The projected pack of a cell (water and depth), cached for the pass: shared by the cell's own column and by its neighbours' blends. */
        private PackDepth pack(int cell,SurfaceSnowBudget.State physical) {
            return packs.computeIfAbsent(cell,key->{
                double swe=0,depth=SurfaceSnowVisualLedger.depthMetresFor(physical);boolean projectedLedger=false;
                long cursor=physical.nextWeatherTick();
                if(router!=null&&cursor<now&&router.modeAt(cursor)==PrecipitationRouter.Mode.LEDGER) {
                    double[] p=cellCentre(cell);
                    // LEDGER: the cursor is the snowpack's slice cursor; the closed slices after it and the open remainder
                    // up to now are the projection, read from the router (never the legacy bridge).
                    SurfaceSnowService.SliceSource slices=(c,slice)->SurfaceSnowService.ledgerSliceDay(level,model,c,slice);
                    OpenTemperature temperature=(from,to,totalMm)->openCelsius(model,p[0],p[1],calendar,from,to,totalMm);
                    var projected=firstPacket?projectForSend(router,slices,temperature,cell,physical,now)
                            :projectLedger(router,slices,temperature,cell,physical,now);
                    swe=projected.sweMm();depth=SurfaceSnowVisualLedger.depthMetresFor(projected.state());projectedLedger=true;
                }
                return new PackDepth(swe,depth,projectedLedger);
            });
        }
        private double[] cellCentre(int cell) {return model.grid.block(model.grid.face(cell),model.grid.x(cell),model.grid.z(cell));}
        private LiveCell cell(int cell,SurfaceSnowBudget.State physical) {
            return cells.computeIfAbsent(cell,key->{
                WeatherEventState event=WeatherEventState.clear(0);
                if(atmosphereEvents) {
                    double[] p=cellCentre(cell);
                    event=AtmosphereWeatherAdapter.powderEventAt(level,model,clock,p[0],p[1]);
                }
                var pack=pack(cell,physical);
                return new LiveCell(pack.sweMm(),pack.metres(),pack.projected()&&isBlizzard(event),event,
                        snowingNow(router,ledgerWorld,cell,now,level.isRaining()));
            });
        }
    }
    /**
     * SX-9: the visible weather layers at a block, the one place the projection and the thaw both draw from. The drawn depth is
     * blended over the four model-cell centres around the block and the drift threshold uses one salt for the level, so the
     * layers have no step at a cell border. {@code field} gives the neighbours' states (missing records carry no weight).
     */
    static int blendedLayers(org.realisticworldgen.planet.PlanetGrid grid,long levelFingerprint,long packed,int cell,
                             SurfaceSnowBudget.State own,PhysicalSnow field,
                             java.util.function.BiFunction<Integer,SurfaceSnowBudget.State,Double> packMetres) {
        int layers=SnowDepthField.weatherLayers(grid,BlockPos.getX(packed),BlockPos.getZ(packed),packed,levelFingerprint,
                neighbourPack(cell,own,field,packMetres));
        return layers<0?0:layers;
    }
    /** The pack depth of a cell for the blend: the own cell from the pass's state, a neighbour from the field (NaN when it has none). */
    static java.util.function.IntToDoubleFunction neighbourPack(int own,SurfaceSnowBudget.State ownState,PhysicalSnow field,
                                                                java.util.function.BiFunction<Integer,SurfaceSnowBudget.State,Double> packMetres) {
        return c->{
            if(c==own)return packMetres.apply(c,ownState);
            var state=field==null?null:field.state(c);
            return state==null?SnowDepthField.UNAVAILABLE:packMetres.apply(c,state);
        };
    }
    /** The window (one minute) over which falling solid precipitation counts as "snowing now". */
    static final long SNOWFALL_WINDOW_TICKS=1200;
    /** Whether solid precipitation fell on the cell in the last {@link #SNOWFALL_WINDOW_TICKS}; worlds with no ledger fall back to vanilla's rain flag. */
    static boolean snowingNow(PrecipitationRouter router,boolean ledgerWorld,int cell,long now,boolean vanillaPrecipitation) {
        if(!ledgerWorld)return vanillaPrecipitation;
        return router.interval(cell,Math.max(0,now-SNOWFALL_WINDOW_TICKS),now,now).solidMm()>0;
    }
    // Recent cell water can outlast a storm or fall elsewhere. Only check the receiving block
    // for a proposed increase. Preserve the original pre-send rule and never gate recession.
    static int projectionTarget(int observed,int absolute,boolean firstPacket,boolean recent,Supplier<WeatherSample> local) {
        int next=accumulationTarget(observed,absolute,firstPacket);
        if(next<=observed)return next;
        return gatedTarget(observed,next,recent&&(firstPacket||fallingSnow(local.get(),false)));
    }
    // Test the same signal as the client's flake emitter before separating sleet for powder.
    static boolean fallingSnow(WeatherSample sample,boolean powder) {
        if(sample==null||AtmosphereWeatherAdapter.shown(sample.snowIntensity)<AtmosphereWeatherAdapter.FLAKE_MIN)
            return false;
        var n=AtmosphereWeatherAdapter.natural(sample,1);
        if(powder)n=AtmosphereWeatherAdapter.powderWeather(sample,n);
        return n.snow()>AtmosphereWeatherAdapter.PHASE_MIN&&n.snow()>n.rain();
    }
    /** Visible growth follows snowfall: a column never rises while no snow is falling, so a deep pack cannot fill in by itself. */
    static int gatedTarget(int observed,int target,boolean snowing) {
        return target>observed&&!snowing?observed:target;
    }
    static boolean isBlizzard(WeatherEventState event) {
        return event.kind()==WeatherEventState.Kind.BLIZZARD
                ||event.kind()==WeatherEventState.Kind.THUNDERSNOW&&event.windMetresPerSecond()>=15.6;
    }

    /** True when the level's router answers LEDGER at {@code now}: then commanded snow is already ledger water (P3-7). */
    static boolean ledgerWorld(PrecipitationRouter router,long now) {
        return router!=null&&SurfaceSnowService.routed(router)&&now>=0&&router.modeAt(now)==PrecipitationRouter.Mode.LEDGER;
    }

    /** Mean surface temperature over the open remainder {@code [from, to)} given the water that fell in it. */
    @FunctionalInterface interface OpenTemperature {double celsius(long from,long to,double totalMm);}

    /** A first packet may span midnight before the sparse owner has advanced.
     *  Apply complete retained slices to a private state, leaving the ordinary
     *  bounded projection to handle the open tail. Never commit to the field. */
    static SurfaceSnowProjection.Projected projectForSend(PrecipitationRouter router,SurfaceSnowService.SliceSource slices,
            OpenTemperature temperature,int cell,SurfaceSnowBudget.State physical,long now) {
        long from=physical.nextWeatherTick(),step=SurfaceSnowProjection.SLICE_TICKS;
        long tail=SurfaceSnowProjection.MAX_PROJECTED_SLICES*step;
        if(now-from<=tail||now-from>MAX_SEND_LAG||from%step!=0
                ||!ledgerWorld(router,from)||router.segmentEnd(from)<=now)
            return projectLedger(router,slices,temperature,cell,physical,now);
        var state=physical;double water=0;int count=0;
        while(now-from>tail) {
            var slice=router.slice(from);
            if(slice==null||slice.endTick()!=from+step)break;
            var day=slices.day(cell,slice);
            if(day==null)break;
            from+=step;
            state=SurfaceSnowBudget.advance(SurfaceSnowBudget.Policy.temperate(),state,from,
                    day.precipitation(),day.meanSurfaceCelsius()).state();
            water+=day.precipitation().snowWaterEquivalentMm();count++;
        }
        if(now-from>tail)return projectLedger(router,slices,temperature,cell,physical,now);
        var last=projectLedger(router,slices,temperature,cell,state,now);
        return new SurfaceSnowProjection.Projected(last.state(),water+last.sweMm(),last.throughTick(),
                count+last.closedSlices(),last.exact());
    }

    /**
     * Visible-snow state of one LEDGER cell (P3-7): the pack at its slice cursor, the closed slices after it applied exactly
     * as {@link SurfaceSnowService} commits them, then the open remainder from the router. At a slice edge the remainder is
     * empty and the result equals the committed state.
     */
    static SurfaceSnowProjection.Projected projectLedger(PrecipitationRouter router,SurfaceSnowService.SliceSource slices,
                                                         OpenTemperature temperature,int cell,
                                                         SurfaceSnowBudget.State physical,long now) {
        return SurfaceSnowProjection.ledger(SurfaceSnowBudget.Policy.temperate(),physical,now,
                from->{
                    var slice=router.slice(from);if(slice==null)return null;
                    var day=slices.day(cell,slice);if(day==null)return null;
                    return new SurfaceSnowProjection.ClosedStep(slice.endTick(),
                            new PlanetSnowpackCheckpoint.Day(day.precipitation(),day.meanSurfaceCelsius()));
                },
                (from,to)->{
                    var water=router.interval(cell,from,to,now);double total=water.liquidMm()+water.solidMm();
                    var precipitation=new org.realisticworldgen.planet.CellPrecipitation(total,
                            total>0?Math.min(1,water.liquidMm()/total):0);
                    return new PlanetSnowpackCheckpoint.Day(precipitation,temperature.celsius(from,to,total));
                });
    }

    /** Read-only intraday projection includes melt; the durable snow/runoff owner still commits its own daily step. */
    static SurfaceSnowBudget.State projectedNaturalState(SurfaceSnowBudget.State physical,long now,
            org.realisticworldgen.planet.CellPrecipitation precipitation,double meanSurfaceCelsius) {
        return SurfaceSnowBudget.advance(SurfaceSnowBudget.Policy.temperate(),physical,now,precipitation,meanSurfaceCelsius).state();
    }

    // A blizzard at the model-cell centre can miss a whole chunk. Only sample proposed increases.
    static int localPowderTarget(int existing,int target,boolean forming,Supplier<WeatherSample> local) {
        return retainedPowderTarget(existing,target,forming&&target>existing&&fallingSnow(local.get(),true));
    }
    /** Ordinary snow can preserve existing powder, but only a qualifying powder storm can deepen it. */
    static int retainedPowderTarget(int existingLayers,int physicalTarget,boolean formingPowder) {
        if(existingLayers<0||physicalTarget<0)throw new IllegalArgumentException("negative powder target");
        return formingPowder?physicalTarget:Math.min(existingLayers,physicalTarget);
    }
    private static final Map<ServerLevel,LoadedSnowChunkScheduler> SCHEDULERS=new WeakHashMap<>();
    private static final Map<ServerLevel,ProjectionBudget> PROJECTION_BUDGETS=new WeakHashMap<>();
    private static final Map<ServerLevel,SnowChunkSendAdmission> SEND_ADMISSIONS=new WeakHashMap<>();
    private static final Map<ServerLevel,Map<Long,Long>> OWNED_OFFSETS=new WeakHashMap<>(),POWDER_OFFSETS=new WeakHashMap<>();
    private static final Map<ServerLevel,Long> OWNED_CHUNK_OFFSETS=new WeakHashMap<>(),POWDER_CHUNK_OFFSETS=new WeakHashMap<>();
    static final class ProjectionBudget {
        long tick=Long.MIN_VALUE;int normalUsed,sendUsed,preflights;
        long lastSendRequestTick=Long.MIN_VALUE;
        final WeakHashMap<LevelChunk,Boolean> prepared=new WeakHashMap<>();
        final WeakHashMap<LevelChunk,Long> retrySince=new WeakHashMap<>();
        final WeakHashMap<LevelChunk,ChunkCells> chunkCells=new WeakHashMap<>();
        long lastWarningTick=Long.MIN_VALUE;
        /** The sparse physical field the last full preflight read (null in FULL mode): a held chunk re-checks against it alone. */
        PhysicalSnow heldProbe;
        void reset(long now){if(tick!=now){tick=now;normalUsed=0;sendUsed=0;preflights=0;}}
        boolean beginSendPreflight() {
            lastSendRequestTick=tick;
            if(preflights>=MAX_SEND_PREFLIGHTS_PER_TICK)return false;
            preflights++;return true;
        }
        boolean claimSend(int columns) {
            lastSendRequestTick=tick;
            if(columns<0||sendUsed+columns>MAX_SEND_COLUMNS_PER_TICK
                    ||normalUsed+sendUsed+columns>MAX_PROJECTION_COLUMNS_PER_TICK)return false;
            sendUsed+=columns;return true;
        }
        int claimNormal(int requested) {
            int available=MAX_PROJECTION_COLUMNS_PER_TICK-normalUsed-sendUsed;
            if(lastSendRequestTick>=tick-1)available=Math.min(available,
                    MAX_PROJECTION_COLUMNS_PER_TICK-MAX_SEND_COLUMNS_PER_TICK-normalUsed);
            int granted=Math.clamp(requested,0,Math.max(0,available));normalUsed+=granted;return granted;
        }
        boolean sweeps(LoadedSnowChunkScheduler scheduler,long key,long now) {
            return tick==now&&normalUsed>0&&scheduler!=null&&scheduler.hasLiveSweep(key);
        }
        int used(){return normalUsed+sendUsed;}
    }
    private record ChunkCells(long modelFingerprint,int[] cells,int[] neighbours) {}

    /** A chunk can still receive snow from across a model-cell boundary. Cache the
     *  geometry for its lifetime, but never carry a dry verdict into another weather tick. */
    static int[] blendNeighbours(org.realisticworldgen.planet.PlanetGrid grid,int minX,int minZ,Set<Integer> own) {
        var support=new LinkedHashSet<Integer>();
        java.util.function.IntToDoubleFunction read=cell->{support.add(cell);return 0;};
        for(int z=0;z<16;z++)for(int x=0;x<16;x++)SnowDepthField.blend(grid,minX+x+.5,minZ+z+.5,read);
        support.removeAll(own);
        return support.stream().mapToInt(Integer::intValue).toArray();
    }

    static final class Sweep {
        private final Map<Long,Boolean> wet=new HashMap<>();
        private final java.util.function.LongPredicate test;
        Sweep(java.util.function.LongPredicate test){this.test=test;}
        boolean needs(long key){return wet.computeIfAbsent(key,test::test);}
    }
    private SurfaceSnowProjectionService() {}

    static void register() {
        LoadedSnowChunks.register();
        ServerChunkEvents.CHUNK_UNLOAD.register((level,chunk)->{
            forgetPrepared(level,chunk);var scheduler=SCHEDULERS.get(level);
            if(scheduler!=null)scheduler.forget(chunk.getPos().pack());
        });
        ServerLevelEvents.UNLOAD.register((server,level)->{
            SCHEDULERS.remove(level);OWNED_OFFSETS.remove(level);POWDER_OFFSETS.remove(level);
            PROJECTION_BUDGETS.remove(level);SEND_ADMISSIONS.remove(level);
            OWNED_CHUNK_OFFSETS.remove(level);POWDER_CHUNK_OFFSETS.remove(level);
        });
        ServerTickEvents.END_LEVEL_TICK.register(level->WeatherTickGuard.run(level,"SurfaceSnowProjectionService",level.getGameTime(),()->{
            prunePrepared(level,LoadedSnowChunks.activeView(level));
            if(level.players().isEmpty()
                    ||!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator))return;
            var mode=SurfaceSnowMigrationRuntimeGate.mode(level);
            if(mode==SurfaceSnowMigrationRuntimeGate.Mode.FROZEN)return;
            if(mode==SurfaceSnowMigrationRuntimeGate.Mode.FULL) {
                projectFullOwner(level,generator.model(),generator.model().fingerprint());return;
            }
            var snow=level.getDataStorage().computeIfAbsent(SurfaceSnowSavedData.TYPE);
            if(snow.cells().isEmpty())return;
            var clock=WeatherClockService.observe(level);
            project(level,generator.model(),clock.source().modelFingerprint(),snow);
        }));
    }

    static void project(ServerLevel level,PlanetModel model,long modelFingerprint,SurfaceSnowSavedData snow) {
        if(snow==null)throw new IllegalArgumentException("missing sparse surface snow");
        project(level,model,modelFingerprint,cell->snow.cells().get(cell));
    }

    /**
     * Full-owner projection seam. The projected checkpoint must come from the same durable river owner that
     * passed the decoded ACTIVE migration barrier; callers cannot inject a merely compatible checkpoint.
     */
    static void projectFullOwner(ServerLevel level,PlanetModel model,long modelFingerprint) {
        if(level==null||model==null)throw new IllegalArgumentException("missing full surface snow projection input");
        var storage=level.getDataStorage();
        var mode=SurfaceSnowMigrationRuntimeGate.mode(storage.computeIfAbsent(SurfaceSnowMigrationJournalSavedData.TYPE));
        var bridge=storage.computeIfAbsent(SurfaceRiverFlowSavedData.TYPE).snowRunoffBridge().orElse(null);
        project(level,model,modelFingerprint,fullOwnerField(mode,bridge,modelFingerprint,model.grid.count));
    }

    static PhysicalSnow fullOwnerField(SurfaceSnowMigrationRuntimeGate.Mode mode,
                                       org.realisticworldgen.planet.SnowRunoffBridge.State bridge,
                                       long modelFingerprint,int modelCells) {
        if(mode!=SurfaceSnowMigrationRuntimeGate.Mode.FULL||bridge==null)
            throw new IllegalArgumentException("full surface snow owner is not durably active");
        var snow=bridge.snow();
        if(snow.source().modelFingerprint()!=modelFingerprint||snow.cells()!=modelCells)
            throw new IllegalArgumentException("full surface snow does not match projection model");
        return fullField(snow);
    }

    static PhysicalSnow fullField(PlanetSnowpackCheckpoint.Snapshot snow) {
        if(snow==null)throw new IllegalArgumentException("missing full surface snow");
        return cell->cell>=0&&cell<snow.cells()?snow.state(cell):null;
    }

    /**
     * Prepares one already-loaded chunk before PlayerChunkSender builds its packet. Returning false asks the sender to
     * retain the chunk in its pending queue; this method never loads or generates a chunk. Multiple players sharing the
     * same LevelChunk identity reuse the result until unloading or leaving the active view.
     */
    public static boolean prepareForSend(ServerLevel level,LevelChunk chunk) {
        return prepareForSend(level,chunk,SurfaceSnowProjectionService.class);
    }

    public static boolean prepareForSend(ServerLevel level,LevelChunk chunk,Object sender) {
        if(level==null||chunk==null)throw new IllegalArgumentException("missing snow send preparation input");
        if(sender==null)throw new IllegalArgumentException("missing snow chunk sender identity");
        if(!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator))return true;
        if(level.getChunkSource().getChunkNow(chunk.getPos().x(),chunk.getPos().z())!=chunk)return false;
        var budget=projectionBudget(level);if(budget.prepared.containsKey(chunk))return true;
        // Bounds authority/storage/cell readiness work even when thousands of chunks enter the sender queue together.
        // Clear chunks do not consume the narrower four-chunk mutation allowance after this preflight proves them safe.
        var admission=SEND_ADMISSIONS.computeIfAbsent(level,ignored->new SnowChunkSendAdmission());
        var model=generator.model();long fingerprint=model.fingerprint();
        var clock=WeatherClockService.observe(level);
        // CL-2 step 2: a chunk already held is re-checked with the cheap physicalReady probe alone, before it can take one of the
        // 64 preflight slots a tick, so held chunks no longer starve the queue behind them.
        if(budget.heldProbe!=null&&budget.retrySince.containsKey(chunk)) {
            long heldBoundary=clock.canonicalProcessedTick()-Math.floorMod(clock.canonicalProcessedTick(),
                    org.realisticworldgen.planet.Year.TICKS_A_DAY);
            int[] heldCells=chunkCells(level,model,chunk);
            if(!sendReady(level,budget.heldProbe,heldCells,heldBoundary,clock.canonicalProcessedTick())) {
                SurfaceSnowService.demand(level,heldCells);
                return retryOrFailOpen(level,chunk,"represented snow cells have not reached the current day");
            }
        }
        if(!admission.claimPreflight(sender,level.getGameTime(),MAX_SEND_PREFLIGHTS_PER_TICK)
                ||!budget.beginSendPreflight())
            // CL-2 step 2: the retry timer starts at the first admission refusal too, so the cap bounds every pending chunk.
            return refusedAdmission(level,chunk);
        var storage=level.getDataStorage();
        var mode=SurfaceSnowMigrationRuntimeGate.mode(storage.computeIfAbsent(SurfaceSnowMigrationJournalSavedData.TYPE));
        if(mode==SurfaceSnowMigrationRuntimeGate.Mode.FROZEN)
            return retryOrFailOpen(level,chunk,"surface snow migration is paused");
        PhysicalSnow physical;
        if(mode==SurfaceSnowMigrationRuntimeGate.Mode.FULL) {
            var bridge=storage.computeIfAbsent(SurfaceRiverFlowSavedData.TYPE).snowRunoffBridge().orElse(null);
            if(bridge==null)return retryOrFailOpen(level,chunk,"full snow owner is still hydrating");
            if(bridge.snow().source().modelFingerprint()!=fingerprint||bridge.snow().cells()!=model.grid.count)
                return sendUnmodified(level,chunk);
            physical=fullField(bridge.snow());budget.heldProbe=null;
        } else {
            var sparse=storage.computeIfAbsent(SurfaceSnowSavedData.TYPE);
            physical=cell->sparse.cells().get(cell);budget.heldProbe=physical;
        }
        var markers=storage.computeIfAbsent(SurfaceSnowMarkerSavedData.TYPE);
        var storm=storage.computeIfAbsent(SurfaceStormSnowSavedData.TYPE);
        var powder=storage.computeIfAbsent(PowderSnowLayerSavedData.TYPE);
        if(markers.initialized()&&markers.state().modelFingerprint()!=fingerprint
                ||!storm.compatible(fingerprint)||!powder.compatible(fingerprint))return sendUnmodified(level,chunk);
        long boundary=clock.canonicalProcessedTick()-Math.floorMod(clock.canonicalProcessedTick(),
                org.realisticworldgen.planet.Year.TICKS_A_DAY);
        int[] representedCells=chunkCells(level,model,chunk);
        if(!sendReady(level,physical,representedCells,boundary,clock.canonicalProcessedTick())) {
            SurfaceSnowService.demand(level,representedCells);
            return retryOrFailOpen(level,chunk,"represented snow cells have not reached the current day");
        }
        var live=new LiveSnow(level,model,fingerprint,physical,true);
        if(!chunkNeedsProjection(physical,live,markers,storm,powder,chunk,representedCells,
                budget.chunkCells.get(chunk).neighbours())) {
            markPrepared(level,chunk);return true;
        }
        if(!admission.claimProjection(sender,level.getGameTime(),
                MAX_SEND_COLUMNS_PER_TICK/COLUMNS_PER_PREPARED_CHUNK))return false;
        if(!claimProjectionColumns(level,COLUMNS_PER_PREPARED_CHUNK)) {
            admission.releaseProjection(sender,level.getGameTime());return false;
        }
        var original=markers.initialized()?markers.state().cells():Map.<Integer,SurfaceSnowMarkerSavedData.Cell>of();
        var batch=new SurfaceSnowMarkerBatch(original);
        projectWholeChunk(level,model,fingerprint,physical,live,storm,powder,batch,chunk,true);
        if(batch.changed())markers.applyChanges(fingerprint,batch.changes());
        markPrepared(level,chunk);
        return true;
    }

    private static void markPrepared(ServerLevel level,LevelChunk chunk) {
        projectionBudget(level).prepared.put(chunk,Boolean.TRUE);projectionBudget(level).retrySince.remove(chunk);
        SCHEDULERS.computeIfAbsent(level,ignored->new LoadedSnowChunkScheduler())
                .markCatchupComplete(chunk.getPos().pack());
    }

    private static boolean chunkNeedsProjection(PhysicalSnow physical,LiveSnow live,SurfaceSnowMarkerSavedData markers,
                                                SurfaceStormSnowSavedData storm,PowderSnowLayerSavedData powder,
                                                LevelChunk chunk,int[] representedCells,int[] neighbours) {
        int cx=chunk.getPos().x(),cz=chunk.getPos().z();
        if(storm.hasMarkers()
                ||!markers.inChunk(cx,cz).isEmpty()||!powder.inChunk(cx,cz).isEmpty())return true;
        for(var section:chunk.getSections())if(section.maybeHas(SurfaceSnowProjectionService::isNaturalSnowState))return true;
        for(var cover:WeatherLoggedCoverAccess.entries(chunk))if(cover.natural()
                &&(cover.kind()==WeatherLoggedCoverData.Kind.SNOW||cover.kind()==WeatherLoggedCoverData.Kind.POWDER))return true;
        if(hasEarnedSnow(physical,representedCells,cell->live.cell(cell,physical.state(cell)).intradaySweMm()))return true;
        // A thin fall can already have melted in this cell while the blend still draws
        // snow from next door. The first packet must see the same footprint as live work.
        return needsNeighbourSnow(representedCells,neighbours,cell->{
            var local=live.cell(cell,physical.state(cell));
            return local.snowing()||PowderSnowStormPolicy.suitable(local.event(),PowderSnowStormPolicy.MAX_TEMPERATURE_C);
        },cell->{
            var state=physical.state(cell);
            return state==null?SnowDepthField.UNAVAILABLE:live.pack(cell,state).metres();
        });
    }

    /** No markers or local pack remain. Only falling snow or forming powder can add cover. */
    static boolean needsNeighbourSnow(int[] cells,int[] neighbours,java.util.function.IntPredicate canGrow,
                                      java.util.function.IntToDoubleFunction depth) {
        if(neighbours.length==0)return false;
        for(int cell:cells)if(canGrow.test(cell)) {
            for(int neighbour:neighbours)if(depth.applyAsDouble(neighbour)>0)return true;
            return false;
        }
        return false;
    }

    static boolean isNaturalSnowState(net.minecraft.world.level.block.state.BlockState state) {
        return state.is(WorldgenContent.SURFACE_SNOW)||PowderSnowLayerBlock.isLayer(state)
                ||SnowloggedVegetationBlock.isSnowlogged(state);
    }

    static boolean hasEarnedSnow(PhysicalSnow physical,int[] cells,
                                 java.util.function.IntToDoubleFunction intradaySweMm) {
        if(physical==null||cells==null||intradaySweMm==null)
            throw new IllegalArgumentException("invalid earned-snow query");
        for(int cell:cells) {
            var state=physical.state(cell);if(state==null)return true;
            double live=intradaySweMm.applyAsDouble(cell);
            if(!Double.isFinite(live)||live<0)throw new IllegalArgumentException("invalid intraday snow");
            if(state.storedSweMm()>0||live>0)return true;
        }
        return false;
    }

    private static boolean sendUnmodified(ServerLevel level,LevelChunk chunk) {
        var budget=projectionBudget(level);budget.prepared.put(chunk,Boolean.TRUE);budget.retrySince.remove(chunk);return true;
    }

    /** A chunk the preflight admission refused this tick: it waits, and its fail-open timer is running from now. */
    private static boolean refusedAdmission(ServerLevel level,LevelChunk chunk) {
        return retryOrFailOpen(level,chunk,"the send preflight admission stayed saturated");
    }

    /**
     * Starts the chunk's retry timer at its first refusal (a not-ready cell or an admission refusal alike) and says whether the
     * cap has run out. The timer is never restarted by a later refusal.
     */
    static <K> boolean refusalExpired(Map<K,Long> retrySince,K chunk,long now) {
        long first=retrySince.computeIfAbsent(chunk,key->now);
        return retryExpired(first,now);
    }

    private static boolean retryOrFailOpen(ServerLevel level,LevelChunk chunk,String reason) {
        var budget=projectionBudget(level);long now=level.getGameTime();
        if(!refusalExpired(budget.retrySince,chunk,now))return false;
        budget.prepared.put(chunk,Boolean.TRUE);budget.retrySince.remove(chunk);
        if(warningDue(budget.lastWarningTick,now)) {
            budget.lastWarningTick=now;
            RealisticWorldgen.LOGGER.warn("Sending chunk {}, {} without surface-snow catch-up after {} ticks: {}",
                    chunk.getPos().x(),chunk.getPos().z(),MAX_PREPARE_RETRY_TICKS,reason);
        }
        return true;
    }

    static boolean retryExpired(long first,long now) {
        if(first<0||now<first)throw new IllegalArgumentException("invalid projection retry interval");
        return now-first>=MAX_PREPARE_RETRY_TICKS;
    }

    /** Fail-open warnings are rate limited by WARN_EVERY_TICKS, independent of the retry window. */
    static boolean warningDue(long lastWarningTick,long now) {
        return lastWarningTick==Long.MIN_VALUE||now-lastWarningTick>=WARN_EVERY_TICKS;
    }

    private static int[] chunkCells(ServerLevel level,PlanetModel model,LevelChunk chunk) {
        var budget=projectionBudget(level);var cached=budget.chunkCells.get(chunk);
        if(cached!=null&&cached.modelFingerprint()==model.fingerprint())return cached.cells();
        var cells=new LinkedHashSet<Integer>();int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        for(int z=0;z<16;z++)for(int x=0;x<16;x++)cells.add(model.grid.cellAt(minX+x,minZ+z));
        int[] packed=cells.stream().mapToInt(Integer::intValue).toArray();
        budget.chunkCells.put(chunk,new ChunkCells(model.fingerprint(),packed,blendNeighbours(model.grid,minX,minZ,cells)));return packed;
    }

    private static final long MAX_SEND_LAG=org.realisticworldgen.planet.Year.TICKS_A_DAY+
            SurfaceSnowProjection.MAX_PROJECTED_SLICES*SurfaceSnowProjection.SLICE_TICKS;

    private static boolean sendReady(ServerLevel level,PhysicalSnow snow,int[] cells,long boundary,long now) {
        if(physicalReady(snow,cells,boundary))return true;
        var view=AtmosphereService.ledgerView(level);
        if(view==null)return false;
        return retainedReady(snow,cells,boundary,now,PrecipitationRouterService.router(level),view.firstRetainedTick());
    }

    /** Only relax the day boundary for a continuous ledger segment with available history.
     *  Gaps, missing states, unaligned cursors and larger backlogs still need owner catch-up. */
    static boolean retainedReady(PhysicalSnow snow,int[] cells,long boundary,long now,PrecipitationRouter router,long oldest) {
        if(oldest<0||!ledgerWorld(router,now))return false;
        for(int c:cells) {
            if(c<0)return false;
            var state=snow.state(c);if(state==null)return false;
            long cursor=state.nextWeatherTick();
            if(cursor>=boundary)continue;
            long step=SurfaceSnowProjection.SLICE_TICKS;
            if(cursor<oldest||now-cursor>MAX_SEND_LAG||cursor%step!=0
                    ||!ledgerWorld(router,cursor)||router.segmentEnd(cursor)<=now)return false;
            // A retained view can be newer than the router binding. The open tail
            // covers at most two intervals. Every preceding interval must be closed.
            for(long t=cursor;now-t>SurfaceSnowProjection.MAX_PROJECTED_SLICES*step;t+=step)
                if(router.slice(t)==null)return false;
        }
        return true;
    }

    static boolean physicalReady(PhysicalSnow snow,Collection<Integer> cells,long boundary) {
        if(snow==null||cells==null||boundary<0)throw new IllegalArgumentException("invalid physical snow readiness input");
        for(Integer cell:cells) {
            if(cell==null||cell<0)return false;
            var state=snow.state(cell);if(state==null||state.nextWeatherTick()<boundary)return false;
        }
        return true;
    }
    static boolean physicalReady(PhysicalSnow snow,int[] cells,long boundary) {
        if(snow==null||cells==null||boundary<0)throw new IllegalArgumentException("invalid physical snow readiness input");
        for(int cell:cells) {
            if(cell<0)return false;
            var state=snow.state(cell);if(state==null||state.nextWeatherTick()<boundary)return false;
        }
        return true;
    }

    private static ProjectionBudget projectionBudget(ServerLevel level) {
        var budget=PROJECTION_BUDGETS.computeIfAbsent(level,ignored->new ProjectionBudget());
        budget.reset(level.getGameTime());return budget;
    }

    private static boolean claimProjectionColumns(ServerLevel level,int requested) {
        if(requested<0||requested>MAX_PROJECTION_COLUMNS_PER_TICK)
            throw new IllegalArgumentException("invalid projection column request");
        return projectionBudget(level).claimSend(requested);
    }

    private static int claimNormalProjectionColumns(ServerLevel level,int requested) {
        if(requested<0)throw new IllegalArgumentException("invalid normal projection column request");
        return projectionBudget(level).claimNormal(requested);
    }

    private static void forgetPrepared(ServerLevel level,LevelChunk chunk) {
        var budget=PROJECTION_BUDGETS.get(level);if(budget!=null){budget.prepared.remove(chunk);budget.retrySince.remove(chunk);
            budget.chunkCells.remove(chunk);}
    }

    private static void prunePrepared(ServerLevel level,List<Long> activeChunks) {
        var budget=PROJECTION_BUDGETS.get(level);if(budget==null)return;
        var active=new HashSet<>(activeChunks);
        budget.prepared.keySet().removeIf(chunk->!active.contains(chunk.getPos().pack()));
        budget.retrySince.keySet().removeIf(chunk->!active.contains(chunk.getPos().pack()));
        budget.chunkCells.keySet().removeIf(chunk->!active.contains(chunk.getPos().pack()));
    }

    private static void project(ServerLevel level,PlanetModel model,long modelFingerprint,PhysicalSnow snow) {
        var markers=level.getDataStorage().computeIfAbsent(SurfaceSnowMarkerSavedData.TYPE);
        var storm=level.getDataStorage().computeIfAbsent(SurfaceStormSnowSavedData.TYPE);
        var powder=level.getDataStorage().computeIfAbsent(PowderSnowLayerSavedData.TYPE);
        // A different model changes the position-to-cell geometry. Quarantine it for an explicit migration rather than
        // guessing which old positions are safe to mutate.
        if(markers.initialized()&&markers.state().modelFingerprint()!=modelFingerprint)return;
        if(!storm.compatible(modelFingerprint)||!powder.compatible(modelFingerprint))return;
        var activeChunks=LoadedSnowChunks.activeView(level);
        var scheduler=SCHEDULERS.computeIfAbsent(level,ignored->new LoadedSnowChunkScheduler());
        scheduler.syncSnapshot(activeChunks);int budget=claimNormalProjectionColumns(level,
                LoadedSnowChunkScheduler.budgetForChunks(scheduler.activeChunks()));
        if(budget==0)return;
        var live=new LiveSnow(level,model,modelFingerprint,snow,false);
        var original=markers.initialized()?markers.state().cells():Map.<Integer,SurfaceSnowMarkerSavedData.Cell>of();
        var batch=new SurfaceSnowMarkerBatch(original);
        int powderBudget=Math.max(1,budget/POWDER_MAINTENANCE_DIVISOR);
        maintainPowder(level,model,modelFingerprint,snow,live,powder,activeChunks,powderBudget);
        int ownedBudget=Math.max(1,budget/OWNED_MAINTENANCE_DIVISOR);
        maintainOwned(level,model,snow,live,storm,markers,batch,activeChunks,ownedBudget,scheduler,
                sweptSurface(level,powder,modelFingerprint));

        // Maintenance has its own small bounded allowance. It must never steal the discovery columns that make the
        // advertised full-view sweep deadline true.
        // Test once per chunk before the lookahead ranker can touch a heightmap. A clear
        // chunk still takes its fair turn, so a storm entering it can use the very next sweep.
        var pass=projectionBudget(level);
        var sweep=new Sweep(key->{
            var chunk=level.getChunkSource().getChunkNow(ChunkPos.getX(key),ChunkPos.getZ(key));
            if(chunk==null)return false;
            int[] cells=chunkCells(level,model,chunk);
            return chunkNeedsProjection(snow,live,markers,storm,powder,chunk,cells,
                    pass.chunkCells.get(chunk).neighbours());
        });
        long start=System.nanoTime();
        scheduler.visit(budget,candidate->candidate.catchup()||!sweep.needs(candidate.chunkKey())?0:
                projectionRank(level,powder,modelFingerprint,candidate),()->System.nanoTime()-start<2_000_000L,scheduled->{
            if(scheduled.catchup()||!sweep.needs(scheduled.chunkKey()))return;
            int cx=ChunkPos.getX(scheduled.chunkKey()),cz=ChunkPos.getZ(scheduled.chunkKey());
            var chunk=level.getChunkSource().getChunkNow(cx,cz);if(chunk==null)return;
            projectColumn(level,model,modelFingerprint,snow,live,storm,powder,batch,chunk,
                    scheduled.localIndex(),false);
        });
        if(batch.changed())markers.applyChanges(modelFingerprint,batch.changes());
    }

    private static int projectionRank(ServerLevel level,PowderSnowLayerSavedData powder,long fingerprint,
                                      LoadedSnowChunkScheduler.Column candidate) {
        if(candidate.catchup())return 0;
        int cx=ChunkPos.getX(candidate.chunkKey()),cz=ChunkPos.getZ(candidate.chunkKey());
        var chunk=level.getChunkSource().getChunkNow(cx,cz);if(chunk==null)return Integer.MAX_VALUE;
        int x=chunk.getPos().getMinBlockX()+(candidate.localIndex()&15);
        int z=chunk.getPos().getMinBlockZ()+(candidate.localIndex()>>>4);
        BlockPos pos=surfaceCandidate(level,powder,fingerprint,x,z);var column=powder.column(fingerprint,pos.asLong());
        if(column!=null)return looseCoverRank(column.totalLayers(),true);
        var cover=WeatherLoggedCoverService.cover(level,pos);
        if(cover!=null&&(cover.kind()==WeatherLoggedCoverData.Kind.SNOW
                ||cover.kind()==WeatherLoggedCoverData.Kind.POWDER))return looseCoverRank(cover.layers(),true);
        return looseCoverRank(layers(level.getBlockState(pos)),true);
    }

    static int looseCoverRank(int layers,boolean available) {
        if(layers<0||layers>PowderSnowStormPolicy.MAX_TOTAL_LAYERS)
            throw new IllegalArgumentException("invalid loose cover depth");
        return available?Math.min(layers,8):Integer.MAX_VALUE;
    }

    private static void projectWholeChunk(ServerLevel level,PlanetModel model,long fingerprint,PhysicalSnow snow,
                                          LiveSnow live,SurfaceStormSnowSavedData storm,PowderSnowLayerSavedData powder,
                                          SurfaceSnowMarkerBatch batch,LevelChunk chunk,boolean catchup) {
        for(int sequence=0;sequence<256;sequence++)projectColumn(level,model,fingerprint,snow,live,storm,powder,batch,
                chunk,LoadedSnowChunkScheduler.permutedLocalIndex(chunk.getPos().pack(),sequence),catchup);
    }

    private static void projectColumn(ServerLevel level,PlanetModel model,long fingerprint,PhysicalSnow snow,
                                      LiveSnow live,SurfaceStormSnowSavedData storm,PowderSnowLayerSavedData powder,
                                      SurfaceSnowMarkerBatch batch,LevelChunk chunk,int localIndex,boolean catchup) {
        int x=chunk.getPos().getMinBlockX()+(localIndex&15),z=chunk.getPos().getMinBlockZ()+(localIndex>>>4);
        BlockPos candidate=surfaceCandidate(level,powder,fingerprint,x,z);
        long packed=candidate.asLong();int cell=model.grid.cellAt(x,z);
        var existingPowder=powder.column(fingerprint,packed);
        if(existingPowder!=null)applyPowder(level,model,fingerprint,snow,live,powder,packed,existingPowder,catchup);
        else projectNew(level,model,snow,live,storm,powder,batch,cell,packed,catchup);
    }

    private static int maintainPowder(ServerLevel level,PlanetModel model,long fingerprint,PhysicalSnow snow,LiveSnow live,
                                      PowderSnowLayerSavedData powder,
                                      List<Long> activeChunks,int limit) {
        if(limit<=0||activeChunks.isEmpty())return 0;
        var offsets=POWDER_OFFSETS.computeIfAbsent(level,ignored->new HashMap<>());
        offsets.keySet().removeIf(key->Collections.binarySearch(activeChunks,key)<0);
        int chunks=maintenanceChunkCount(activeChunks.size(),limit);long start=POWDER_CHUNK_OFFSETS.getOrDefault(level,0L);
        POWDER_CHUNK_OFFSETS.put(level,start+chunks);
        int perChunk=(limit+chunks-1)/chunks,work=0;
        for(int n=0;n<chunks&&work<limit;n++) {
            long chunk=activeChunks.get(keyedMaintenanceIndex(start+n,activeChunks.size(),0x4f1bbcdcbfa54001L));
            var entries=powder.inChunk(ChunkPos.getX(chunk),ChunkPos.getZ(chunk));if(entries.isEmpty())continue;
            int count=Math.min(Math.min(perChunk,entries.size()),limit-work);
            long offset=offsets.getOrDefault(chunk,0L);
            for(int i=0;i<count;i++) {var entry=entries.get(keyedMaintenanceIndex(offset+i,entries.size(),
                    chunk^0x6a09e667f3bcc909L));
                applyPowder(level,model,fingerprint,snow,live,powder,entry.getKey(),entry.getValue(),false);work++;
            }
            offsets.put(chunk,offset+count);
        }
        return work;
    }

    // Reuse the marker pass's definition of an exposed column. A prepared packet or
    // a cursor left from last tick alone does not guarantee a live projection.
    static Predicate<BlockPos> thawSurface(ServerLevel level,long key,PowderSnowLayerSavedData powder,long fingerprint) {
        var pass=PROJECTION_BUDGETS.get(level);
        return pass!=null&&pass.sweeps(SCHEDULERS.get(level),key,level.getGameTime())
                ?sweptSurface(level,powder,fingerprint):null;
    }

    private static Predicate<BlockPos> sweptSurface(ServerLevel level,PowderSnowLayerSavedData powder,long fingerprint) {
        return pos->powder.column(fingerprint,pos.asLong())==null
                &&pos.equals(surfaceCandidate(level,powder,fingerprint,pos.getX(),pos.getZ()));
    }

    private static int maintainOwned(ServerLevel level,PlanetModel model,PhysicalSnow snow,LiveSnow live,
                                     SurfaceStormSnowSavedData storm,SurfaceSnowMarkerSavedData markers,
                                     SurfaceSnowMarkerBatch batch,
                                     List<Long> activeChunks,int limit,LoadedSnowChunkScheduler scheduler,
                                     Predicate<BlockPos> sweptSurface) {
        if(limit<=0||activeChunks.isEmpty()||!markers.initialized())return 0;
        var offsets=OWNED_OFFSETS.computeIfAbsent(level,ignored->new HashMap<>());
        offsets.keySet().removeIf(key->Collections.binarySearch(activeChunks,key)<0);
        int chunks=maintenanceChunkCount(activeChunks.size(),limit);long start=OWNED_CHUNK_OFFSETS.getOrDefault(level,0L);
        OWNED_CHUNK_OFFSETS.put(level,start+chunks);
        int perChunk=(limit+chunks-1)/chunks,work=0;
        for(int n=0;n<chunks&&work<limit;n++) {
            long chunk=activeChunks.get(keyedMaintenanceIndex(start+n,activeChunks.size(),0x243f6a8885a308d3L));
            var entries=markers.inChunk(ChunkPos.getX(chunk),ChunkPos.getZ(chunk));if(entries.isEmpty())continue;
            int count=Math.min(Math.min(perChunk,entries.size()),limit-work);
            // Catch-up turns do not project. Re-entering the view can restart them
            // indefinitely, so maintenance must keep thawing until discovery is live.
            var activeSurface=scheduler.hasLiveSweep(chunk)?sweptSurface:null;
            long offset=offsets.getOrDefault(chunk,0L);
            for(int i=0;i<count;i++) {var owned=entries.get(keyedMaintenanceIndex(offset+i,entries.size(),
                    chunk^0xbb67ae8584caa73bL));
                projectOwned(level,model,snow,live,storm,batch,owned.cell(),owned.position(),activeSurface);work++;
            }
            offsets.put(chunk,offset+count);
        }
        return work;
    }

    static int maintenanceChunkCount(int activeChunks,int limit) {
        if(activeChunks<0||limit<0)throw new IllegalArgumentException("invalid snow maintenance budget");
        return Math.min(Math.min(activeChunks,limit),MAX_MAINTENANCE_CHUNKS);
    }

    static int keyedMaintenanceIndex(long ordinal,int size,long salt) {
        if(ordinal<0||size<1)throw new IllegalArgumentException("invalid maintenance permutation cursor");
        int sequence=(int)Math.floorMod(ordinal,size);long sweep=Math.floorDiv(ordinal,size);
        if(size==1)return 0;
        int domain=Integer.highestOneBit(size-1)<<1,mask=domain-1,bits=Integer.numberOfTrailingZeros(domain);
        long key=mix64(salt^sweep*0x9e3779b97f4a7c15L);int value=sequence;
        for(int attempt=0;attempt<domain;attempt++) {
            value=permutedPowerOfTwo(value,mask,bits,key);
            if(value<size)return value;
        }
        throw new IllegalStateException("bounded maintenance permutation did not close");
    }
    private static int permutedPowerOfTwo(int value,int mask,int bits,long key) {
        long mixed=mix64(key^0x243f6a8885a308d3L);int result=(value+(int)mixed)&mask;
        int right=Math.max(1,bits/2),left=Math.max(1,(bits+1)/2);
        result^=result>>>right;result&=mask;
        result=result*((int)mix64(key^0x13198a2e03707344L)|1)&mask;
        result^=result<<left;result&=mask;
        result=result*((int)mix64(key^0xa4093822299f31d0L)|1)&mask;
        result^=result>>>right;return result&mask;
    }
    private static long mix64(long value) {
        value^=value>>>30;value*=0xbf58476d1ce4e5b9L;value^=value>>>27;
        value*=0x94d049bb133111ebL;return value^(value>>>31);
    }

    private static final boolean DEBUG_CHUNK_SOURCE=Boolean.getBoolean("rwg.snow.debugChunkSource");
    private static BlockPos surfaceCandidate(ServerLevel level,PowderSnowLayerSavedData powder,long fingerprint,int x,int z) {
        if(DEBUG_CHUNK_SOURCE&&!net.minecraft.server.level.ServerChunkCache.class.isInstance(level.getChunkSource()))
            throw new IllegalStateException("Unexpected snow height source "+level.getChunkSource().getClass());
        int y=Heights.free(level,Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,x,z);
        // Heightmaps point above full blocks but may point at replaceable plants or the top of generated snow.
        var candidate=new BlockPos(x,y,z);var owner=powder.ownerBase(fingerprint,candidate.asLong());
        if(owner.isEmpty())owner=powder.ownerBase(fingerprint,candidate.below().asLong());
        if(owner.isPresent())return BlockPos.of(owner.getAsLong());
        if(isOwnedSnow(level.getBlockState(candidate.below())))candidate=candidate.below();
        candidate=SnowloggedVegetationBlock.anchor(candidate,level.getBlockState(candidate));
        var partial=WeatherLoggedCoverService.partialHost(level,candidate,WeatherLoggedCoverData.Kind.SNOW);
        return partial==null?candidate:partial;
    }

    /**
     * Reload catch-up materializes the complete already-earned target. During a live update a newly selected bare
     * column starts loose at one layer; the scheduler's shuffled preference distributes those new patches.
     */
    static int accumulationTarget(int observed,int absoluteTarget,boolean catchup) {
        if(observed<0||observed>8||absoluteTarget<0||absoluteTarget>8)
            throw new IllegalArgumentException("invalid snow accumulation wave");
        // No catch-up (2026-10-21): growth is one layer per visit, scattered by the shuffled scheduler, never a jump.
        // Melt is symmetrical (2026-10-26): at most one layer lost per visit, so several layers never vanish in one step.
        if(absoluteTarget<observed)return Math.max(absoluteTarget,observed-1);
        return absoluteTarget==observed?observed:observed+1;
    }

    static int powderAccumulationTarget(int observed,int absoluteTarget,boolean catchup) {
        if(observed<0||observed>PowderSnowStormPolicy.MAX_TOTAL_LAYERS||absoluteTarget<0
                ||absoluteTarget>PowderSnowStormPolicy.MAX_TOTAL_LAYERS)
            throw new IllegalArgumentException("invalid powder accumulation wave");
        if(absoluteTarget<=observed)return absoluteTarget;
        return observed+1;
    }

    private static void projectOwned(ServerLevel level,PlanetModel model,
            PhysicalSnow snow,LiveSnow live,SurfaceStormSnowSavedData storm,SurfaceSnowMarkerBatch batch,
            int declaredCell,long packed,Predicate<BlockPos> sweptSurface) {
        BlockPos pos=BlockPos.of(packed);if(level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4)==null)return;
        Integer ownedLayers=batch.layers(declaredCell,packed);if(ownedLayers==null)return;
        var physical=snow.state(declaredCell);
        if(ownershipStale(declaredCell,batch.sourceIdentity(declaredCell,Long.MIN_VALUE),
                model.grid.cellAt(pos.getX(),pos.getZ()),physical)) {
            removeOwned(level,pos);storm.retire(packed);
            batch.remove(declaredCell,packed);return;
        }
        if(physical==null)return;
        apply(level,model,physical,live,storm,batch,declaredCell,packed,true,false,null,sweptSurface);
    }

    private static void projectNew(ServerLevel level,PlanetModel model,
            PhysicalSnow snow,LiveSnow live,SurfaceStormSnowSavedData storm,PowderSnowLayerSavedData powder,
            SurfaceSnowMarkerBatch batch,int cell,long packed,boolean catchup) {
        var physical=snow.state(cell);if(physical==null)return;
        long source=batch.sourceIdentity(cell,physical.sourceIdentity());
        if(source!=physical.sourceIdentity())return;
        boolean owned=batch.layers(cell,packed)!=null;
        if(owned) {apply(level,model,physical,live,storm,batch,cell,packed,true,catchup,null,null);return;}
        BlockPos pos=BlockPos.of(packed);var target=live.powder(physical,cell,pos);
        if((target.natural()>0||target.commanded()>0)&&live.claimPowder(pos)
                &&applyNewPowder(level,model,live.fingerprint,physical,cell,pos,target,powder,false,catchup))return;
        apply(level,model,physical,live,storm,batch,cell,packed,false,catchup,target,null);
    }

    private static void apply(ServerLevel level,PlanetModel model,
            org.realisticworldgen.planet.SurfaceSnowBudget.State physical,LiveSnow live,SurfaceStormSnowSavedData storm,
            SurfaceSnowMarkerBatch batch,int cell,long packed,boolean owned,boolean catchup,PowderTarget knownPowder,
            Predicate<BlockPos> sweptSurface) {
        BlockPos pos=BlockPos.of(packed);var here=level.getBlockState(pos);boolean weather=isOwnedSnow(here)
                ||WeatherLoggedCoverService.is(level,pos,WeatherLoggedCoverData.Kind.SNOW);
        // A bare cell whose host cannot hold snow (ice, packed ice, barrier, a partial block) was judged once: skip it unchanged.
        if(!owned&&(here.isAir()||here.is(WorldgenContent.RAIN_PUDDLE))
                &&rejectedHosts(level).skip(packed,level.getBlockState(pos.below())))return;
        if(!owned&&(PowderSnowLayerBlock.isLayer(here)||SnowloggedVegetationBlock.isSnowlogged(here)
                &&SnowloggedVegetationBlock.kind(here)==SnowloggedVegetationBlock.Kind.POWDER
                ||WeatherLoggedCoverService.is(level,pos,WeatherLoggedCoverData.Kind.POWDER)))return;
        var powderTarget=knownPowder==null?live.powder(physical,cell,pos):knownPowder;
        if(owned&&(powderTarget.natural()>0||powderTarget.commanded()>0)&&live.claimPowder(pos)
                &&applyNewPowder(level,model,live.fingerprint,physical,cell,pos,powderTarget,
                level.getDataStorage().computeIfAbsent(PowderSnowLayerSavedData.TYPE),true,catchup)) {
            storm.retire(packed);batch.remove(cell,packed);return;
        }
        int command=0,floor=storm.floor(live.fingerprint,cell,packed);
        if(!owned&&floor>0) {storm.retire(packed);floor=0;}
        int natural=live.natural(physical,cell,packed),old=WeatherLoggedCoverService.is(level,pos,WeatherLoggedCoverData.Kind.SNOW)
                ?WeatherLoggedCoverService.layers(level,pos,WeatherLoggedCoverData.Kind.SNOW):layers(here);
        if(natural>0)natural=GaleSteppeSnow.at(level,model,pos).target(natural,old,
                SurfaceStormSnowVisualPolicy.MAX_WEATHER_LAYERS,catchup);
        // Retained command history is authoritative and can decline. The old marker must not pin melted layers.
        int absolute=SurfaceStormSnowVisualPolicy.accumulatedTarget(old,natural,0,command);
        if(floor!=command) {
            storm.retire(packed);
            if(command>0&&owned)storm.record(live.fingerprint,cell,packed,command);
            floor=command;
        }
        int target=projectionTarget(old,absolute,catchup,live.cell(cell,physical).snowing(),()->live.at(pos));
        if(deferSurfaceMelt(sweptSurface,pos,weather,old,target))return;
        // Only placement and growth need exposure. Maintenance must still thaw buried markers.
        boolean exposed=target>0&&(!owned||target>old)&&receivesSnow(level,skyProbe(pos,here));
        // Outside a qualifying powder storm, world-generated cover retains its distinct unmarked provenance. It may
        // deepen without being adopted into the ordinary daily ledger, which keeps cold-biome cover from disappearing
        // merely because the persisted daily SWE started empty.
        if(!owned&&here.is(WorldgenContent.SURFACE_SNOW)) {
            // Generated cover vanilla would break at its next neighbour update (laid on ice) goes quietly, never with a break effect.
            if(!here.canSurvive(level,pos)){level.removeBlock(pos,false);return;}
            if(exposed&&target>old)level.setBlock(pos,here.setValue(SnowLayerBlock.LAYERS,target),Block.UPDATE_ALL);
            return;
        }
        boolean ownAfter=owned;int layersAfter=0;
        if(owned&&!weather) {ownAfter=false;storm.retire(packed);}
        else if(owned&&target==0) {removeOwned(level,pos);ownAfter=false;storm.retire(packed);}
        else if(target>0&&(owned||exposed)) {
            if(owned&&!exposed&&target>old)target=old;
            boolean placed=placeOrSet(level,pos,here,target);
            if(placed) {
                ownAfter=true;var logged=WeatherLoggedCoverService.cover(level,pos);
                layersAfter=logged!=null&&logged.kind()==WeatherLoggedCoverData.Kind.SNOW?logged.layers():target;
                if(command>0)storm.record(live.fingerprint,cell,packed,command);
            } else if(owned) {
                // Obstructed attachment growth leaves the old sheet in place. Keep its marker
                // so it can grow after the occupant moves, or melt if the weather changes.
                var kept=WeatherLoggedCoverService.cover(level,pos);
                if(keepsSnowMarker(kept,old,target))return;
                ownAfter=false;storm.retire(packed);
            }
        }
        Integer recorded=batch.layers(cell,packed);
        if(ownAfter&&layersAfter==0)layersAfter=recorded==null?target:recorded;
        if(ownAfter==owned&&(!owned||recorded!=null&&recorded==layersAfter))return;
        if(ownAfter)batch.put(cell,physical.sourceIdentity(),packed,layersAfter);else batch.remove(cell,packed);
    }

    // The marker pass shuffles individual entries. Let the patch-ordered live sweep melt
    // its own surface instead of punching random holes ahead of it. Buried markers still
    // need maintenance. Only probe the loaded column for a real reduction of owned snow.
    static boolean deferSurfaceMelt(Predicate<BlockPos> sweptSurface,BlockPos pos,boolean weather,int old,int target) {
        return sweptSurface!=null&&weather&&target<old&&sweptSurface.test(pos);
    }

    static boolean keepsSnowMarker(WeatherLoggedCoverData.Entry kept,int old,int target) {
        return target>old&&kept!=null&&kept.natural()&&kept.kind()==WeatherLoggedCoverData.Kind.SNOW
                &&kept.layers()==old;
    }

    private static boolean applyNewPowder(ServerLevel level,PlanetModel model,long fingerprint,SurfaceSnowBudget.State physical,
                                          int cell,BlockPos pos,PowderTarget target,PowderSnowLayerSavedData powder) {
        return applyNewPowder(level,model,fingerprint,physical,cell,pos,target,powder,false,false);
    }

    private static boolean applyNewPowder(ServerLevel level,PlanetModel model,long fingerprint,SurfaceSnowBudget.State physical,
                                          int cell,BlockPos pos,PowderTarget target,PowderSnowLayerSavedData powder,
                                          boolean convertingOwnedSnow,boolean catchup) {
        var state=level.getBlockState(pos);int offset=powderStackOffset(state,convertingOwnedSnow);
        var attached=WeatherLoggedCoverService.cover(level,pos);
        int attachedCapacity=attached==null
                ?WeatherLoggedCoverService.genericCapacity(level,pos,state,WeatherLoggedCoverData.Kind.POWDER)
                :WeatherLoggedCoverGeometry.capacityLayers(level,pos,attached.host(),WeatherLoggedCoverData.Kind.POWDER);
        if(attachedCapacity>0)offset=1;
        if(offset==0||!receivesSnow(level,skyProbe(pos,state)))return false;
        int initial=attached!=null&&(attached.kind()==WeatherLoggedCoverData.Kind.SNOW
                ||attached.kind()==WeatherLoggedCoverData.Kind.POWDER)?attached.layers()
                :powderInitialLayers(state,convertingOwnedSnow);
        int desired=powderAccumulationTarget(initial,
                PowderSnowStormPolicy.target(initial,target.natural(),target.commanded()),catchup);
        if(desired==0)return false;
        int baseCapacity=attachedCapacity>0?attachedCapacity:(offset==2?16:8);
        var segments=PowderSnowStormPolicy.segments(desired,offset,baseCapacity);
        var column=new PowderSnowLayerSavedData.Column(cell,physical.sourceIdentity(),offset,baseCapacity,
                target.commanded(),segments);
        if(!preflightPowder(level,pos,state,column))return false;
        if(!powder.put(fingerprint,pos.asLong(),column))return false;
        if(writePowder(level,pos,state,column))return true;
        retirePowder(level,pos,column);powder.remove(pos.asLong());return false;
    }

    private static void applyPowder(ServerLevel level,PlanetModel model,long fingerprint,PhysicalSnow snow,LiveSnow live,
                                    PowderSnowLayerSavedData powder,long packed,PowderSnowLayerSavedData.Column column,
                                    boolean catchup) {
        BlockPos base=BlockPos.of(packed);var physical=snow.state(column.cell());
        if(ownershipStale(column.cell(),column.sourceIdentity(),model.grid.cellAt(base.getX(),base.getZ()),physical)
                ||!matchesPowder(level,base,column)) {
            retirePowder(level,base,column);powder.remove(packed);return;
        }
        if(physical==null)return;
        int existing=column.totalLayers();var target=live.powder(physical,column.cell(),base,existing);
        int commanded=target.commanded();
        if(commanded!=column.commandedTarget()) {
            column=new PowderSnowLayerSavedData.Column(column.cell(),column.sourceIdentity(),column.stackOffset(),
                    column.baseCapacity(),commanded,column.layers());
            if(!powder.put(fingerprint,packed,column))return;
        }
        int desired=powderAccumulationTarget(existing,Math.max(target.natural(),commanded),catchup);
        if(desired==existing||desired>existing&&!receivesSnow(level,powderSkyProbe(base,column))||!live.claimPowder(base))return;
        if(desired==0){retirePowder(level,base,column);powder.remove(packed);return;}
        var next=new PowderSnowLayerSavedData.Column(column.cell(),column.sourceIdentity(),column.stackOffset(),
                column.baseCapacity(),commanded,
                PowderSnowStormPolicy.segments(desired,column.stackOffset(),column.baseCapacity()));
        if(!preflightPowder(level,base,level.getBlockState(base),next))return;
        // Shrink only the exact upper segments verified against this weather-owned column. Never remove a new host.
        if(!removePowderAbove(base,column,next.layers().size(),level::getBlockState,at->level.removeBlock(at,false)))return;
        if(!powder.put(fingerprint,packed,next))return;
        if(!writePowder(level,base,level.getBlockState(base),next)) {
            // Persist exactly what still exists. If a player or another system won the position, retire the remaining
            // weather states and surrender ownership rather than overwriting the replacement on a later pass.
            retirePowder(level,base,next);powder.remove(packed);
        }
    }

    static boolean removePowderAbove(BlockPos base,PowderSnowLayerSavedData.Column before,int keptSegments,
            java.util.function.Function<BlockPos,net.minecraft.world.level.block.state.BlockState> states,
            java.util.function.Predicate<BlockPos> remove) {
        if(base==null||before==null||states==null||remove==null||keptSegments<1)
            throw new IllegalArgumentException("invalid powder shrink input");
        // Check every doomed segment before the first mutation so an intervening player edit preserves the column.
        for(int i=before.layers().size()-1;i>=keptSegments;i--) {
            var observed=states.apply(before.position(base,i));
            if(!PowderSnowLayerBlock.isLayer(observed)||PowderSnowLayerBlock.layers(observed)!=before.layers().get(i))return false;
        }
        for(int i=before.layers().size()-1;i>=keptSegments;i--) {
            var at=before.position(base,i);var observed=states.apply(at);
            if(!PowderSnowLayerBlock.isLayer(observed)||PowderSnowLayerBlock.layers(observed)!=before.layers().get(i)
                    ||!remove.test(at))return false;
        }
        return true;
    }

    static int powderStackOffset(net.minecraft.world.level.block.state.BlockState state,boolean convertingOwnedSnow) {
        // Existing custom powder without an exact ledger entry is not adopted: it may be an interrupted old write or
        // an operator/player placement. Only a successful fresh conversion below establishes ownership.
        if(PowderSnowLayerBlock.isLayer(state))return 0;
        if(SnowloggedVegetationBlock.isSnowlogged(state)) {
            if(!convertingOwnedSnow||SnowloggedVegetationBlock.kind(state)!=SnowloggedVegetationBlock.Kind.SNOW)return 0;
            return state.getValue(SnowloggedVegetationBlock.ORIGINAL).tall?2:1;
        }
        // This identity is used only by natural generation and weather projection. Vanilla SNOW remains rejected.
        if(state.is(WorldgenContent.SURFACE_SNOW))return 1;
        if(PuddleloggedVegetationBlock.isPuddlelogged(state))
            return state.getValue(PuddleloggedVegetationBlock.FROZEN)?0
                    :state.getValue(PuddleloggedVegetationBlock.ORIGINAL).tall?2:1;
        var original=SnowloggedVegetationBlock.Original.fromVanilla(state);
        if(original!=null)return original.tall?2:1;
        return (state.isAir()||state.is(WorldgenContent.RAIN_PUDDLE))?1:0;
    }

    static int powderInitialLayers(net.minecraft.world.level.block.state.BlockState state,boolean convertingOwnedSnow) {
        return convertingOwnedSnow||state.is(WorldgenContent.SURFACE_SNOW)?layers(state):0;
    }

    private static BlockPos powderSkyProbe(BlockPos base,PowderSnowLayerSavedData.Column column) {
        return column.layers().size()==1?base.above(column.stackOffset())
                :column.position(base,column.layers().size()-1).above();
    }

    static boolean matchesPowder(ServerLevel level,BlockPos base,PowderSnowLayerSavedData.Column column) {
        var first=level.getBlockState(base);int firstLayers=column.layers().getFirst();
        var attached=WeatherLoggedCoverService.cover(level,base);
        if(attached!=null) {
            if(attached.kind()!=WeatherLoggedCoverData.Kind.POWDER||!attached.natural()
                    ||attached.layers()!=firstLayers
                    ||WeatherLoggedCoverGeometry.capacityLayers(level,base,attached)!=column.baseCapacity())return false;
        } else if(PowderSnowLayerBlock.isLayer(first)) {
            if(column.stackOffset()!=1||PowderSnowLayerBlock.layers(first)!=firstLayers)return false;
        } else if(!SnowloggedVegetationBlock.isSnowlogged(first)
                ||SnowloggedVegetationBlock.kind(first)!=SnowloggedVegetationBlock.Kind.POWDER
                ||SnowloggedVegetationBlock.powderStackOffset(first)!=column.stackOffset()
                ||SnowloggedVegetationBlock.powderTotalLayers(level,base,first)!=firstLayers)return false;
        for(int i=1;i<column.layers().size();i++) {
            var state=level.getBlockState(column.position(base,i));
            if(!PowderSnowLayerBlock.isLayer(state)||PowderSnowLayerBlock.layers(state)!=column.layers().get(i))return false;
        }
        return true;
    }

    private static boolean writePowder(ServerLevel level,BlockPos base,net.minecraft.world.level.block.state.BlockState observed,
                                       PowderSnowLayerSavedData.Column column) {
        int first=column.layers().getFirst();
        var attached=WeatherLoggedCoverService.cover(level,base);
        if(attached!=null) {
            if(!WeatherLoggedCoverService.convertNatural(level,base,WeatherLoggedCoverData.Kind.POWDER,first,
                    WeatherLoggedCoverService.inertTiming()))return false;
        } else if(WeatherLoggedCoverService.genericCapacity(level,base,observed,WeatherLoggedCoverData.Kind.POWDER)>0) {
            if(!WeatherLoggedCoverService.placeNatural(level,base,WeatherLoggedCoverData.Kind.POWDER,first,
                    WeatherLoggedCoverService.inertTiming()))return false;
        } else if(PowderSnowLayerBlock.isLayer(observed)) {
            if(column.stackOffset()!=1||!setPowderLayer(level,base,first))return false;
        } else if(SnowloggedVegetationBlock.Original.fromVanilla(observed)!=null
                ||SnowloggedVegetationBlock.isSnowlogged(observed)||PuddleloggedVegetationBlock.isPuddlelogged(observed)) {
            if(!SnowloggedVegetationBlock.placePowderOrSet(level,base,first,Block.UPDATE_ALL))return false;
        } else if(!setPowderLayer(level,base,first))return false;
        for(int i=1;i<column.layers().size();i++)if(!setPowderLayer(level,column.position(base,i),column.layers().get(i)))return false;
        return true;
    }

    private static boolean preflightPowder(ServerLevel level,BlockPos base,
                                           net.minecraft.world.level.block.state.BlockState observed,
                                           PowderSnowLayerSavedData.Column column) {
        if(!level.hasChunkAt(base)||level.isOutsideBuildHeight(base))return false;
        var attached=WeatherLoggedCoverService.cover(level,base);
        if(attached!=null) {
            if(!attached.natural()||attached.kind()!=WeatherLoggedCoverData.Kind.SNOW
                    &&attached.kind()!=WeatherLoggedCoverData.Kind.POWDER
                    ||WeatherLoggedCoverGeometry.capacityLayers(level,base,attached.host(),WeatherLoggedCoverData.Kind.POWDER)
                    !=column.baseCapacity())return false;
        }
        if(PuddleloggedVegetationBlock.isPuddlelogged(observed)&&observed.getValue(PuddleloggedVegetationBlock.FROZEN))return false;
        boolean baseWritable=attached!=null||WeatherLoggedCoverService.genericCapacity(level,base,observed,
                WeatherLoggedCoverData.Kind.POWDER)==column.baseCapacity()
                ||PowderSnowLayerBlock.isLayer(observed)||observed.is(WorldgenContent.SURFACE_SNOW)
                ||SnowloggedVegetationBlock.isSnowlogged(observed)||PuddleloggedVegetationBlock.isPuddlelogged(observed)
                ||SnowloggedVegetationBlock.Original.fromVanilla(observed)!=null;
        if(!baseWritable&&(observed.isAir()||observed.is(WorldgenContent.RAIN_PUDDLE)))
            baseWritable=level.getBlockState(base.below()).isFaceSturdy(level,base.below(),Direction.UP);
        if(!baseWritable)return false;
        for(int i=1;i<column.layers().size();i++) {
            BlockPos pos=column.position(base,i);if(!level.hasChunkAt(pos)||level.isOutsideBuildHeight(pos))return false;
            var state=level.getBlockState(pos);
            if(!powderStackPositionWritable(state))return false;
        }
        return true;
    }

    static boolean powderStackPositionWritable(net.minecraft.world.level.block.state.BlockState state) {
        return PowderSnowLayerBlock.isLayer(state)||state.isAir()||state.is(WorldgenContent.RAIN_PUDDLE);
    }

    static boolean ownershipStale(int declaredCell,long sourceIdentity,int actualCell,SurfaceSnowBudget.State physical) {
        return actualCell!=declaredCell||physical!=null&&physical.sourceIdentity()!=sourceIdentity;
    }

    private static boolean setPowderLayer(ServerLevel level,BlockPos pos,int layers) {
        var current=level.getBlockState(pos);
        if(PowderSnowLayerBlock.isLayer(current)) {
            var next=current.setValue(PowderSnowLayerBlock.LAYERS,layers);
            return next==current||level.setBlock(pos,next,Block.UPDATE_ALL);
        }
        if(!current.isAir()&&!current.is(WorldgenContent.RAIN_PUDDLE)&&!current.is(WorldgenContent.SURFACE_SNOW))return false;
        var registered=level.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.BLOCK)
                .getOptional(PowderSnowLayerBlock.KEY).orElse(null);
        if(!(registered instanceof PowderSnowLayerBlock layer))return false;
        var target=layer.defaultBlockState().setValue(PowderSnowLayerBlock.LAYERS,layers);
        return target.canSurvive(level,pos)&&level.setBlock(pos,target,Block.UPDATE_ALL);
    }

    static void retirePowder(ServerLevel level,BlockPos base,PowderSnowLayerSavedData.Column column) {
        for(int i=column.layers().size()-1;i>=1;i--) {
            BlockPos pos=column.position(base,i);var state=level.getBlockState(pos);
            if(PowderSnowLayerBlock.isLayer(state)&&PowderSnowLayerBlock.layers(state)==column.layers().get(i))
                level.removeBlock(pos,false);
        }
        var first=level.getBlockState(base);
        var attached=WeatherLoggedCoverService.cover(level,base);
        if(attached!=null&&attached.kind()==WeatherLoggedCoverData.Kind.POWDER&&attached.natural()
                &&attached.layers()==column.layers().getFirst())WeatherLoggedCoverAccess.remove(level,base,
                WeatherLoggedCoverData.Kind.POWDER,attached.host());
        else if(PowderSnowLayerBlock.isLayer(first)&&column.stackOffset()==1
                &&PowderSnowLayerBlock.layers(first)==column.layers().getFirst())level.removeBlock(base,false);
        else if(SnowloggedVegetationBlock.isSnowlogged(first)
                &&SnowloggedVegetationBlock.kind(first)==SnowloggedVegetationBlock.Kind.POWDER)
            SnowloggedVegetationBlock.restore(level,base,Block.UPDATE_ALL);
    }

    private static boolean isOwnedSnow(net.minecraft.world.level.block.state.BlockState state) {
        return state.is(WorldgenContent.SURFACE_SNOW)||SnowloggedVegetationBlock.isSnowlogged(state)
                &&SnowloggedVegetationBlock.kind(state)==SnowloggedVegetationBlock.Kind.SNOW;
    }
    private static int layers(net.minecraft.world.level.block.state.BlockState state) {
        if(state.is(WorldgenContent.SURFACE_SNOW))return state.getValue(SnowLayerBlock.LAYERS);
        return SnowloggedVegetationBlock.layers(state);
    }
    // Marker maintenance can revisit a column below a newly built glass roof. Full
    // skylight alone is not a path for flakes. Match the motion height in WeatherShelter.
    static boolean receivesSnow(LevelReader level,BlockPos probe) {
        return level.canSeeSky(probe)
                &&Heights.free(level,Heightmap.Types.MOTION_BLOCKING,probe.getX(),probe.getZ())<=probe.getY();
    }
    static BlockPos skyProbe(BlockPos anchor,net.minecraft.world.level.block.state.BlockState state) {
        var original=SnowloggedVegetationBlock.Original.fromVanilla(state);
        boolean tall=original!=null&&original.tall
                ||SnowloggedVegetationBlock.isSnowlogged(state)&&state.getValue(SnowloggedVegetationBlock.ORIGINAL).tall
                ||PuddleloggedVegetationBlock.isPuddlelogged(state)
                &&state.getValue(PuddleloggedVegetationBlock.ORIGINAL).tall;
        return anchor.above(tall?2:1);
    }
    private static boolean placeOrSet(ServerLevel level,BlockPos pos,net.minecraft.world.level.block.state.BlockState state,int layers) {
        if(state.is(WorldgenContent.SURFACE_SNOW)) {
            // One survival rule for placing and for staying: a cover its host would break is removed quietly and not recorded.
            if(!state.canSurvive(level,pos)){level.removeBlock(pos,false);return false;}
            var target=state.setValue(SnowLayerBlock.LAYERS,layers);
            return target==state||level.setBlock(pos,target,Block.UPDATE_ALL);
        }
        if(SnowloggedVegetationBlock.isSnowlogged(state))return SnowloggedVegetationBlock.placeOrSet(level,pos,layers,Block.UPDATE_ALL);
        if(state.isAir()||state.is(WorldgenContent.RAIN_PUDDLE)) {
            var below=level.getBlockState(pos.below());
            if(below.isFaceSturdy(level,pos.below(),Direction.UP)) {
                if(!mayLayFreshSnow(level,pos)) {rejectedHosts(level).remember(pos.asLong(),below);return false;}
                return level.setBlock(pos,WorldgenContent.SURFACE_SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS,layers),Block.UPDATE_ALL);
            }
        }
        if(SnowloggedVegetationBlock.Original.fromVanilla(state)!=null)
            return SnowloggedVegetationBlock.placeOrSet(level,pos,layers,Block.UPDATE_ALL);
        var attached=WeatherLoggedCoverService.cover(level,pos);
        return (attached!=null||WeatherLoggedCoverGeometry.capacityLayers(level,pos,state,WeatherLoggedCoverData.Kind.SNOW)>0)
                &&WeatherLoggedCoverService.placeNatural(level,pos,WeatherLoggedCoverData.Kind.SNOW,layers,
                WeatherLoggedCoverService.inertTiming());
    }
    /** The single survival rule for weather snow laid on a bare cell: exactly vanilla's snow-layer test for the block below
     *  (no ice, packed ice or barrier; a full collision top; or eight layers of snow, or of ash). Checked BEFORE the write. */
    static boolean mayLayFreshSnow(net.minecraft.world.level.LevelReader level,BlockPos pos) {
        return WorldgenContent.SURFACE_SNOW.defaultBlockState().canSurvive(level,pos);
    }
    private static final Map<ServerLevel,RejectedSnowHosts> REJECTED_HOSTS=new WeakHashMap<>();
    private static RejectedSnowHosts rejectedHosts(ServerLevel level) {
        return REJECTED_HOSTS.computeIfAbsent(level,ignored->new RejectedSnowHosts());
    }
    /** Cells whose host block cannot hold snow, remembered with that host so they are skipped without recomputing until the host changes. */
    static final class RejectedSnowHosts {
        static final int CAPACITY=8192;
        private final java.util.LinkedHashMap<Long,net.minecraft.world.level.block.state.BlockState> hosts=
                new java.util.LinkedHashMap<>(256,.75f,true) {
                    @Override protected boolean removeEldestEntry(Map.Entry<Long,net.minecraft.world.level.block.state.BlockState> eldest) {
                        return size()>CAPACITY;
                    }
                };
        void remember(long pos,net.minecraft.world.level.block.state.BlockState host){hosts.put(pos,host);}
        /** True while the cell still sits on the exact host that was rejected; a changed host forgets the entry. */
        boolean skip(long pos,net.minecraft.world.level.block.state.BlockState host) {
            var remembered=hosts.get(pos);
            if(remembered==null)return false;
            if(remembered==host)return true;
            hosts.remove(pos);return false;
        }
        int size(){return hosts.size();}
    }
    private static boolean removeOwned(ServerLevel level,BlockPos pos) {
        if(WeatherLoggedCoverService.removeNatural(level,pos,WeatherLoggedCoverData.Kind.SNOW))return true;
        var state=level.getBlockState(pos);
        if(state.is(WorldgenContent.SURFACE_SNOW))return level.removeBlock(pos,false);
        return SnowloggedVegetationBlock.isSnowlogged(state)&&SnowloggedVegetationBlock.restore(level,pos,Block.UPDATE_ALL);
    }

}
