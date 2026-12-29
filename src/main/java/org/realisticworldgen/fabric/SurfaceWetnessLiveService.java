package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.level.ServerLevel;
import org.realisticworldgen.planet.*;
import org.realisticworldgen.planet.season.SeasonCalendar;

import java.math.BigInteger;
import java.util.*;

/** Bounded server owner for coherent liquid precipitation and its atomic surface/root-zone ledger. */
public final class SurfaceWetnessLiveService {
    public static final int INTERVAL_TICKS=200,MAX_CELLS=32,MAX_INTERVALS_PER_CELL=4;
    public static final double INFILTRATION_MM_PER_HOUR=1,STORAGE_CAPACITY_MM=5;
    static final SoilWaterRetentionLedger.Policy SOIL_POLICY=SoilWaterRetentionLedger.Policy.shallowRootZone();
    static final ShallowGroundwaterBudget.Policy GROUNDWATER_POLICY=ShallowGroundwaterBudget.Policy.shallow();
    // Use the authoritative weather-clock policy. Reducing the ratio keeps the exact integer conversion cheap.
    private static final long CATALOG_TICK_DENOMINATOR=Math.multiplyExact(
        WeatherClockService.POLICY.catalogSecondsDenominator(),Year.TICKS);
    private static final long CATALOG_REDUCTION=gcd(
        WeatherClockService.POLICY.catalogSecondsNumerator(),CATALOG_TICK_DENOMINATOR);
    private static final long CATALOG_SECONDS_NUMERATOR=WeatherClockService.POLICY.catalogSecondsNumerator()/CATALOG_REDUCTION;
    private static final long CATALOG_SECONDS_DENOMINATOR=CATALOG_TICK_DENOMINATOR/CATALOG_REDUCTION;
    private static final long POLICY_ID=0x5357464c49564532L;
    private static final Map<ServerLevel,SurfaceWetnessSavedData> ACTIVE=new WeakHashMap<>();
    private static final Map<ServerLevel,String> REJECTED_WATER_STATES=new WeakHashMap<>();

    record Source(String id) { Source {if(id==null||id.isBlank())throw new IllegalArgumentException("wetness source required");} }
    record Weather(double liquidMm,double temperatureC,double windMetresPerSecond,double solarFraction) {}
    @FunctionalInterface interface IntervalSource {
        Weather interval(long cell,long fromTick,long toTick);
        /** False while the authority cannot answer this interval yet (an unclosed ledger slice): the cell waits, nothing is credited. */
        default boolean ready(long cell,long fromTick,long toTick){return true;}
    }
    record Advance(int initializedCells,int advancedIntervals,long remainingIntervals,boolean changed) {}

    private SurfaceWetnessLiveService() {}
    public static void register(){ServerTickEvents.END_LEVEL_TICK.register(level->WeatherTickGuard.run(level,"SurfaceWetnessLiveService",level.getGameTime(),()->{
        if(level.getGameTime()%INTERVAL_TICKS==137&&!level.players().isEmpty())tick(level);
    }));}

    static void tick(ServerLevel level) {
        if(!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator))return;
        var clock=WeatherClockService.observe(level);long target=clock.canonicalProcessedTick();target-=Math.floorMod(target,INTERVAL_TICKS);
        var router=PrecipitationRouterService.router(level);
        if(router==null)return;
        var cells=loadedPlayerCells(level,generator.model());if(cells.isEmpty())return;
        var data=level.getDataStorage().computeIfAbsent(SurfaceWetnessSavedData.TYPE);
        String ledgerId=ledgerSourceId(clock.policyId(),clock.source(),router.identity());
        // The router is the only source: a level whose router does not answer at this tick has no weather to credit.
        if(!routed(router,target))return;
        var source=new Source(ledgerId);
        if(data.initialized()&&identityDecision(data.snapshot().sourceId(),ledgerId)==Identity.REANCHOR)data.reanchor(ledgerId);
        // An incompatible persisted soil policy cannot be advanced by this owner. Withhold observations rather than
        // exposing water under an interpretation different from the one that wrote it.
        var combined=data.combinedSnapshot().orElse(null);
        if(combined!=null&&(combined.soilPolicyId()!=SOIL_POLICY.id()
                ||combined.groundwaterPolicyId()!=GROUNDWATER_POLICY.id())){
            pause(level,"saved water policies "+combined.soilPolicyId()+"/"+combined.groundwaterPolicyId()
                +" differ from live policies "+SOIL_POLICY.id()+"/"+GROUNDWATER_POLICY.id());
            return;
        }
        try {
            IntervalSource intervals=new RoutedSource(generator.model(),atmosGrid(generator.model()),router,
                    AtmosphereService.calendar(level,clock));
            registerWithRouter(level);
            advance(data,source,target,cells,intervals);
            REJECTED_WATER_STATES.remove(level);
            ACTIVE.put(level,data);LAST_TARGET.put(level,target);
        } catch(IllegalArgumentException|IllegalStateException invalid) {
            pause(level,invalid.getClass().getSimpleName()+": "+String.valueOf(invalid.getMessage()));
        }
    }
    // ---- the router path (P3-8) ------------------------------------------------------------------------------------

    /** Name this consumer registers under with the ledger. */
    static final String CONSUMER="surface_wetness";
    private static final Set<ServerLevel> REGISTERED=Collections.newSetFromMap(new WeakHashMap<>());
    private static final Map<ServerLevel,Long> LAST_TARGET=new WeakHashMap<>();
    private record GridHolder(PlanetModel model,org.realisticworldgen.planet.atmosphere.AtmosGrid grid) {}
    private static volatile GridHolder grids;

    /** Whether the router answers at {@code tick}: a LEDGER or GAP segment. A segment from before the ledger answers nothing. */
    static boolean routed(PrecipitationRouter router,long tick) {
        if(router==null||tick<0)return false;
        var mode=router.modeAt(tick);
        return mode==PrecipitationRouter.Mode.LEDGER||mode==PrecipitationRouter.Mode.GAP;
    }
    private static org.realisticworldgen.planet.atmosphere.AtmosGrid atmosGrid(PlanetModel model) {
        var h=grids;
        if(h==null||h.model()!=model)grids=h=new GridHolder(model,org.realisticworldgen.planet.atmosphere.AtmosGrid.of(model.config));
        return h.grid();
    }

    enum Identity {KEEP,REANCHOR}
    /**
     * What to do with a persisted identity once the router owns the level. Equal to the router's identity (or none yet): keep.
     * Anything else (an identity written by the retired precipitation catalog, or by another world) is never interpreted:
     * the water re-anchors under the ledger's identity.
     */
    static Identity identityDecision(String persisted,String routerId) {
        return persisted==null||persisted.equals(routerId)?Identity.KEEP:Identity.REANCHOR;
    }

    /** The identity a routed level binds: the router's lineage identifies the weather source. */
    static String ledgerSourceId(long clockPolicyId,WeatherClock.Source source,long routerIdentity) {
        if(clockPolicyId==0||source==null)throw new IllegalArgumentException("wetness source authority required");
        long h=Noise.mix(POLICY_ID^0x4c45444745525f31L^clockPolicyId);
        h=Noise.mix(h^source.worldInstanceId());h=Noise.mix(h^source.dimensionInstanceId());
        h=Noise.mix(h^source.modelFingerprint());h=Noise.mix(h^source.modelGeneration());
        h=Noise.mix(h^routerIdentity);h=Noise.mix(h^LocalWind.POLICY_ID);
        return "surface-wetness-ledger-"+Long.toUnsignedString(h,16);
    }

    /**
     * The identity readers (packets, the /planet weather readout) must compare the persisted wetness against: the router's
     * identity, or null (unknown) while the level has no router or clock.
     */
    static String expectedSourceId(PrecipitationRouter router,long clockPolicyId,WeatherClock.Source source) {
        return router==null?null:ledgerSourceId(clockPolicyId,source,router.identity());
    }
    static String expectedSourceId(ServerLevel level,WeatherClockService.Advance clock) {
        return clock==null?null:expectedSourceId(PrecipitationRouterService.router(level),clock.policyId(),clock.source());
    }
    /** Compatibility seam for readers that still pass the persisted data and the retired catalog bridge; both are ignored. */
    static String expectedSourceId(ServerLevel level,SurfaceWetnessSavedData ignoredData,WeatherClockService.Advance clock,
                                   Object ignoredBridge) {
        return expectedSourceId(level,clock);
    }

    /** Intervals of a routed level: each 200-tick interval takes the authority of its own segment (one authority per tick). */
    static final class RoutedSource implements IntervalSource {
        private final PlanetModel model;private final org.realisticworldgen.planet.atmosphere.AtmosGrid grid;
        private final PrecipitationRouter router;
        private final SeasonCalendar calendar;
        RoutedSource(PlanetModel model,org.realisticworldgen.planet.atmosphere.AtmosGrid grid,PrecipitationRouter router) {
            this(model,grid,router,SeasonCalendar.identity());
        }
        RoutedSource(PlanetModel model,org.realisticworldgen.planet.atmosphere.AtmosGrid grid,PrecipitationRouter router,
                     SeasonCalendar calendar) {
            this.model=model;this.grid=grid;this.router=router;
            this.calendar=calendar==null?SeasonCalendar.identity():calendar;
        }
        /** Compatibility seam for callers that still pass the retired catalog authority; it is ignored. */
        RoutedSource(PlanetModel model,org.realisticworldgen.planet.atmosphere.AtmosGrid grid,PrecipitationRouter router,
                     Object ignoredAuthority) {
            this(model,grid,router);
        }
        @Override public boolean ready(long cell,long from,long to) {
            var mode=router.modeAt(from);
            if(mode==PrecipitationRouter.Mode.LEDGER)return WetnessLedgerForcing.covering(router,from,to)!=null;
            return mode==PrecipitationRouter.Mode.GAP;
        }
        @Override public Weather interval(long cell,long from,long to) {
            var mode=router.modeAt(from);
            if(mode==PrecipitationRouter.Mode.GAP) {
                router.interval((int)cell,from,to,to);// counted dry
                return microclimate(model,cell,from,to,0,calendar);
            }
            if(mode!=PrecipitationRouter.Mode.LEDGER)throw new IllegalStateException("no wetness source answers tick "+from);
            var iv=WetnessLedgerForcing.interval(WetnessLedgerForcing.covering(router,from,to),grid,(int)cell,from,to);
            if(iv.temperatureKnown()&&iv.sunKnown())
                return new Weather(iv.liquidMm(),iv.temperatureC(),iv.windMetresPerSecond(),iv.solarFraction());
            var fallback=microclimate(model,cell,from,to,iv.liquidMm(),calendar);
            return new Weather(iv.liquidMm(),iv.temperatureKnown()?iv.temperatureC():fallback.temperatureC(),
                iv.windMetresPerSecond(),iv.sunKnown()?iv.solarFraction():fallback.solarFraction());
        }
    }
    private static Weather microclimate(PlanetModel model,long cell,long from,long to,double liquidMm,SeasonCalendar calendar) {
        long mid=from+(to-from)/2;var block=cellBlock(model,(int)cell);
        // The interval may predate a rate change. Only annual air follows the calendar.
        var climate=SurfaceMicroclimate.sampleAtSeason(model,block[0],block[1],mid,0,calendar.seasonTick(mid),
                Math.min(1,liquidMm/5),0);
        return new Weather(liquidMm,climate.surfaceCelsius(),climate.windMetresPerSecond(),climate.shortwaveWattsPerSquareMetre()/850);
    }

    private static void registerWithRouter(ServerLevel level) {
        if(!REGISTERED.add(level))return;
        PrecipitationRouterService.registerConsumer(level,CONSUMER,()->cursorTick(level));
    }
    /** The oldest tick any tracked cell still has to be advanced from (what the ledger must retain for this consumer). */
    static long cursorTick(ServerLevel level) {
        var data=ACTIVE.get(level);long best=Long.MAX_VALUE;
        if(data!=null&&data.initialized())
            for(var cell:data.snapshot().cells().values()){long t=tickAtSecond(cell.endSecond());if(t>=0)best=Math.min(best,t);}
        if(best==Long.MAX_VALUE)best=LAST_TARGET.getOrDefault(level,0L);
        return best;
    }

    private static void pause(ServerLevel level,String reason) {
        ACTIVE.remove(level);
        if(!Objects.equals(REJECTED_WATER_STATES.put(level,reason),reason))
            RealisticWorldgen.LOGGER.warn("[planet] surface/root-zone water paused: {}",reason);
    }
    /** Read-only packet seam; absent until the live owner has run for this level. */
    static SurfaceWetnessSavedData active(ServerLevel level){return ACTIVE.get(level);}

    static Advance advance(SurfaceWetnessSavedData data,Source source,long targetTick,Collection<Long> selected,IntervalSource intervals) {
        if(data==null||source==null||intervals==null||selected==null||targetTick<0||targetTick%INTERVAL_TICKS!=0)
            throw new IllegalArgumentException("invalid live surface wetness advance");
        var cells=new TreeSet<Long>();for(Long cell:selected)if(cell==null||cell<0)throw new IllegalArgumentException("invalid wetness cell");else cells.add(cell);
        if(cells.size()>MAX_CELLS)throw new IllegalArgumentException("too many wetness cells");
        if(!data.initialized())data.initialize(source.id(),Map.of());
        if(!data.snapshot().sourceId().equals(source.id()))throw new IllegalArgumentException("live wetness source changed");
        boolean changed=false;
        if(data.combinedSnapshot().isEmpty()) {
            var prepared=SurfaceSoilWaterLiveAdapter.prepareAll(data,source.id(),SOIL_POLICY,GROUNDWATER_POLICY);
            data.installCombined(prepared.expectedSurface(),prepared.combined());
            changed=true;
        }
        if(data.combinedSnapshot().orElseThrow().soilPolicyId()!=SOIL_POLICY.id()
                ||data.combinedSnapshot().orElseThrow().groundwaterPolicyId()!=GROUNDWATER_POLICY.id())
            throw new IllegalArgumentException("live soil/groundwater policy changed");
        int initialized=0,advanced=0;long remaining=0;var cursors=new TreeMap<Long,Long>();
        for(long cell:cells) {
            var state=data.combinedSnapshot().orElseThrow().cell(cell);
            if(state==null) {if(data.combinedSnapshot().orElseThrow().cells().size()>=SurfaceWetnessSavedData.MAX_CELLS)continue;
                data.admitCombined(data.combinedSnapshot().orElseThrow(),SOIL_POLICY,GROUNDWATER_POLICY,
                    source.id(),cell,secondAtTick(targetTick),0);
                initialized++;changed=true;continue;}
            long from=tickAtSecond(state.endSecond());
            if(from<0||from>targetTick||from%INTERVAL_TICKS!=0)throw new IllegalArgumentException("noncanonical wetness cursor");
            cursors.put(cell,from);
        }
        // One atomic ledger copy per replay round, even when all 32 selected cells advance together.
        for(int step=0;step<MAX_INTERVALS_PER_CELL;step++) {
            var forcings=new TreeMap<Long,SurfaceWetnessBudget.Forcing>();
            for(var entry:cursors.entrySet()) {
                long cell=entry.getKey(),from=entry.getValue();if(from>=targetTick)continue;
                long to=from+INTERVAL_TICKS;
                if(!intervals.ready(cell,from,to))continue;
                var w=intervals.interval(cell,from,to);
                if(w==null)throw new IllegalArgumentException("missing wetness interval");
                long start=secondAtTick(from),end=secondAtTick(to);
                forcings.put(cell,new SurfaceWetnessBudget.Forcing(source.id(),start,end-start,w.liquidMm(),0,
                    w.temperatureC(),w.windMetresPerSecond(),w.solarFraction(),INFILTRATION_MM_PER_HOUR,STORAGE_CAPACITY_MM));
                entry.setValue(to);
            }
            if(forcings.isEmpty())break;
            data.advanceCombined(data.combinedSnapshot().orElseThrow(),SOIL_POLICY,GROUNDWATER_POLICY,forcings);
            advanced+=forcings.size();changed=true;
        }
        for(long from:cursors.values())remaining+=(targetTick-from)/INTERVAL_TICKS;
        return new Advance(initialized,advanced,remaining,changed);
    }

    static long secondAtTick(long tick) {
        if(tick<0)throw new IllegalArgumentException("negative weather tick");
        return Math.addExact(Math.multiplyExact(tick/CATALOG_SECONDS_DENOMINATOR,CATALOG_SECONDS_NUMERATOR),
            Math.multiplyExact(tick%CATALOG_SECONDS_DENOMINATOR,CATALOG_SECONDS_NUMERATOR)/CATALOG_SECONDS_DENOMINATOR);
    }
    static long tickAtSecond(long second) {
        if(second<0)return -1;
        // An exact inverse candidate avoids a policy-dependent linear scan of denominator-sized tick windows.
        var numerator=BigInteger.valueOf(CATALOG_SECONDS_NUMERATOR);
        try {
            long tick=BigInteger.valueOf(second).multiply(BigInteger.valueOf(CATALOG_SECONDS_DENOMINATOR))
                .add(numerator.subtract(BigInteger.ONE)).divide(numerator).longValueExact();
            return secondAtTick(tick)==second?tick:-1;
        } catch(ArithmeticException overflow) {return -1;}
    }

    private static long gcd(long a,long b) {
        while(b!=0){long remainder=a%b;a=b;b=remainder;}
        return a;
    }

    private static double[] cellBlock(PlanetModel model,int cell){return model.grid.block(model.grid.face(cell),model.grid.x(cell),model.grid.z(cell));}
    private static List<Long> loadedPlayerCells(ServerLevel level,PlanetModel model) {
        var players=new ArrayList<>(level.players());players.sort(Comparator.comparing(p->p.getUUID().toString()));
        int start=players.isEmpty()?0:(int)Math.floorMod(level.getGameTime()/INTERVAL_TICKS,players.size());
        var cells=new LinkedHashSet<Long>();
        for(int n=0;n<players.size();n++){var player=players.get((start+n)%players.size());int cx=player.getBlockX()>>4,cz=player.getBlockZ()>>4;if(!level.hasChunk(cx,cz))continue;
            var tile=wetnessStencil(model,model.grid.cellAt(cx*16+8,cz*16+8));var addition=new LinkedHashSet<>(tile);addition.removeAll(cells);if(cells.size()+addition.size()>MAX_CELLS)continue;cells.addAll(tile);}
        return List.copyOf(cells);
    }
    /** Edge cells still receive soil/rain simulation even when no complete dust stencil can be owned there. */
    static List<Long> wetnessStencil(PlanetModel model,int center) {
        var tile=AeolianDustLiveService.stencilCells(model,center);
        return tile.isEmpty()?List.of((long)center):tile;
    }
    /** A population larger than the sparse per-call cap cannot starve observers later in UUID order. */
    static List<Long> selectWetnessCells(List<Long> orderedCandidates,int start,int maxCells) {
        if(orderedCandidates==null||maxCells<0)throw new IllegalArgumentException("invalid wetness observer selection");
        if(orderedCandidates.isEmpty()||maxCells==0)return List.of();
        var cells=new LinkedHashSet<Long>();int at=Math.floorMod(start,orderedCandidates.size());
        for(int n=0;n<orderedCandidates.size()&&cells.size()<maxCells;n++){
            Long cell=orderedCandidates.get((at+n)%orderedCandidates.size());if(cell!=null&&cell>=0)cells.add(cell);
        }
        return List.copyOf(cells);
    }
}
