package org.realisticworldgen.fabric;

import net.minecraft.server.level.ServerLevel;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.WeatherClock;
import org.realisticworldgen.planet.Year;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * Server-thread persistence boundary for physical weather time. The registered surface-river service invokes
 * {@link #observe}; precipitation rendering and other weather effects remain separate. Callers never infer
 * physical-weather progress from raw game time.
 */
public final class WeatherClockService {
    public static final long MAX_PROCESS_TICKS=1_280;
    public static final WeatherClock.Policy POLICY=WeatherClock.Policy.climatology(MAX_PROCESS_TICKS);

    /**
     * One idempotent observation. Consumers retain their own persisted cursor and process only unseen weather ticks. A
     * consumer snapshot may safely lag this cursor after a crash: the processed cursor is durable authority, while the
     * consumer replays its own missing interval from deterministic forcing.
     */
    public record Advance(long beforeProcessedTick,long processedWeatherTick,long targetWeatherTick,long pendingTicks,
                          long policyId,WeatherClock.Source source,WeatherClock.Observation observation,
                          List<WeatherClock.Window> windows,long sunOffsetTicks) {
        public Advance {
            windows=List.copyOf(windows);
            if(beforeProcessedTick<0||processedWeatherTick<beforeProcessedTick||targetWeatherTick<processedWeatherTick
                    ||pendingTicks!=targetWeatherTick-processedWeatherTick||policyId==0||source==null||observation==null
                    ||sunOffsetTicks<0||sunOffsetTicks>=Year.TICKS_A_DAY)
                throw new IllegalArgumentException("invalid weather service advance");
        }
        /** Test-only: an advance without a day/cursor divergence, so the model sun follows the weather tick. Production
         *  code must pass the clock's {@code sunOffsetTicks()} through the canonical constructor. */
        Advance(long beforeProcessedTick,long processedWeatherTick,long targetWeatherTick,long pendingTicks,
                       long policyId,WeatherClock.Source source,WeatherClock.Observation observation,
                       List<WeatherClock.Window> windows) {
            this(beforeProcessedTick,processedWeatherTick,targetWeatherTick,pendingTicks,policyId,source,observation,
                windows,0);
        }
        /** Safe boundary for fixed 20-tick physics consumers; any tail remains owned by the weather cursor. */
        public long canonicalProcessedTick(){return processedWeatherTick-processedWeatherTick%20;}
    }

    private record Cached(long dayTick,long gameTick,Advance advance) {}
    private static final Map<ServerLevel,Cached> CACHE=new WeakHashMap<>();
    private static final Map<ServerLevel,WeatherClock.Source> SOURCES=new WeakHashMap<>();

    private WeatherClockService() {}

    /** Idempotent within an observed server tick, including when several consumers run in different callback orders. */
    public static synchronized Advance observe(ServerLevel level) {
        if(level==null)throw new IllegalArgumentException("weather level required");
        long day=level.getDefaultClockTime(),game=level.getGameTime();
        var cached=CACHE.get(level);
        if(cached!=null&&cached.dayTick()==day&&cached.gameTick()==game)return cached.advance();
        if(!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator))
            throw new IllegalArgumentException("weather clock requires a planet level");
        var model=generator.model();
        var source=SOURCES.computeIfAbsent(level,l->source(model,l.dimension().identifier().toString()));
        var data=level.getDataStorage().computeIfAbsent(WeatherClockSavedData.TYPE);
        var advance=advance(data,POLICY,source,day,game);
        CACHE.put(level,new Cached(day,game,advance));
        return advance;
    }

    /** Purely testable saved-state transaction used by {@link #observe}. */
    static Advance advance(WeatherClockSavedData data,WeatherClock.Policy policy,WeatherClock.Source source,
                           long observedDayTick,long monotonicGameTick) {
        if(data==null||policy==null||source==null)throw new IllegalArgumentException("weather service state required");
        if(data.initialized()&&(data.state().policyId()!=policy.id()||!data.state().source().equals(source))) {
            // A changed model or policy cannot inherit the old catalog cursor. The river snapshot carries the same
            // authority identity and will restart at this new anchor; no old precipitation is silently replayed.
            RealisticWorldgen.LOGGER.warn("[planet] resetting physical weather clock: policy {} -> {}, source {} -> {}",
                    data.state().policyId(),policy.id(),data.state().source(),source);
            var initial=WeatherClock.initial(policy,source,observedDayTick,monotonicGameTick);
            data.set(initial);
            return view(initial.processedWeatherTick(),initial,WeatherClock.Observation.REANCHORED,List.of());
        }
        if(!data.initialized()) {
            var initial=WeatherClock.initial(policy,source,observedDayTick,monotonicGameTick);
            data.set(initial);
            return view(initial.processedWeatherTick(),initial,WeatherClock.Observation.UNCHANGED,List.of());
        }
        long before=data.state().processedWeatherTick();
        long previousDay=data.state().lastObservedDayTick();
        var result=WeatherClock.advance(policy,source,data.state(),observedDayTick,monotonicGameTick);
        data.set(result.state());
        if(result.observation()==WeatherClock.Observation.JUMPED&&observedDayTick-previousDay>Year.TICKS_A_DAY) {
            // A larger forward jump is logged once, at the observation that made it; later observations see no change.
            long jump=observedDayTick-previousDay;
            RealisticWorldgen.LOGGER.info("[planet] forward day-time jump of {} ticks accrued {} weather ticks{}",
                jump,result.accruedTicks(),jump>WeatherClock.MAX_FORWARD_ACCRUAL_TICKS?" (capped at one year)":"");
        }
        return view(before,result.state(),result.observation(),result.windows());
    }

    static WeatherClock.Source source(PlanetModel model,String dimension) {
        if(model==null||dimension==null||dimension.isEmpty())throw new IllegalArgumentException("weather source required");
        UUID id=UUID.nameUUIDFromBytes(dimension.getBytes(StandardCharsets.UTF_8));
        long dimensionId=Noise.mix(id.getMostSignificantBits()^id.getLeastSignificantBits());
        return new WeatherClock.Source(model.seed,dimensionId,model.fingerprint(),PlanetModel.ALGORITHM_VERSION);
    }

    private static Advance view(long before,WeatherClock.State state,WeatherClock.Observation observation,
                                List<WeatherClock.Window> windows) {
        return new Advance(before,state.processedWeatherTick(),state.targetWeatherTick(),state.pendingTicks(),
            state.policyId(),state.source(),observation,windows,WeatherClock.sunOffsetTicks(state));
    }
}
