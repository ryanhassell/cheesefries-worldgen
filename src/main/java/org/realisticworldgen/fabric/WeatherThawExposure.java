package org.realisticworldgen.fabric;

import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.SeasonalTemperature;
import org.realisticworldgen.planet.SurfaceMicroclimate;
import org.realisticworldgen.planet.Year;
import org.realisticworldgen.planet.season.SeasonCalendar;

import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.LongToDoubleFunction;

/** Bounded reconstruction of above-freezing exposure from the planet's seasonal and daily thermal model. */
public final class WeatherThawExposure {
    static final long SAMPLE_TICKS=600,MAX_LOOKBACK_TICKS=Year.TICKS_A_DAY*(long)Year.DAYS;
    static final int MAX_TEMPERATURE_SAMPLES=32768,MAX_QUERIES=8192,MAX_INTERVAL_QUERIES=2048;
    public record Exposure(double positiveCelsiusTicks,long warmTicks,long trailingWarmTicks) {
        public static final Exposure NONE=new Exposure(0,0,0);
        public Exposure {
            if(!Double.isFinite(positiveCelsiusTicks)||positiveCelsiusTicks<0||warmTicks<0
                    ||trailingWarmTicks<0||trailingWarmTicks>warmTicks)
                throw new IllegalArgumentException("invalid thaw exposure");
        }
    }
    public record WarmInterval(long fromInclusive,long toExclusive) {
        public WarmInterval {if(fromInclusive<0||toExclusive<=fromInclusive)throw new IllegalArgumentException("invalid warm interval");}
    }
    private record TemperatureKey(int cell,long tick) {}
    private record QueryKey(int cell,long elevation,long from,long to) {}
    private static final SeasonCalendar IDENTITY=SeasonCalendar.identity();
    private static final class Cache {
        final SeasonCalendar calendar;
        Cache(SeasonCalendar calendar){this.calendar=calendar;}
        final Map<TemperatureKey,Double> temperatures=bounded(MAX_TEMPERATURE_SAMPLES);
        final Map<QueryKey,Exposure> queries=bounded(MAX_QUERIES);
        final Map<QueryKey,List<WarmInterval>> intervals=bounded(MAX_INTERVAL_QUERIES);
    }
    private static final Map<PlanetModel,Cache> CACHES=new WeakHashMap<>();
    private WeatherThawExposure() {}

    // Changing the season can change the answer for the same model and weather ticks.
    // Keep a single bounded cache per model even across repeated calendar changes.
    private static Cache cache(PlanetModel model,SeasonCalendar calendar) {
        var cache=CACHES.get(model);
        if(cache==null||!cache.calendar.equals(calendar)) {
            cache=new Cache(calendar);
            CACHES.put(model,cache);
        }
        return cache;
    }

    public static boolean aboveFreezing(double celsius) {return Double.isFinite(celsius)&&celsius>0;}

    /**
     * A modeled interval, not observed weather: uses the colder clear/wet surface estimate at each endpoint, then
     * applies the host elevation. Unknown older time contributes nothing; current warmth is never extended backward.
     * Exact observed intervals, where available, should take precedence over this reconstruction.
     */
    public static Exposure between(PlanetModel model,int cell,
                                   double elevationAboveModel,long fromInclusive,long toExclusive) {
        if(model==null||cell<0||cell>=model.grid.count
                ||!Double.isFinite(elevationAboveModel)||fromInclusive<0||toExclusive<fromInclusive)
            throw new IllegalArgumentException("invalid modeled thaw query");
        if(fromInclusive==toExclusive)return Exposure.NONE;
        long from=Math.max(fromInclusive,Math.max(0,toExclusive-MAX_LOOKBACK_TICKS));
        var cache=cache(model,IDENTITY);
        var query=new QueryKey(cell,Double.doubleToLongBits(elevationAboveModel),from,toExclusive);
        var cached=cache.queries.get(query);if(cached!=null)return cached;
        double lapse=elevationAboveModel*PlanetModel.LAPSE_PER_METRE*SeasonalTemperature.CELSIUS_PER_MODEL_UNIT;
        var result=integrate(tick->temperature(cache,model,cell,tick)-lapse,from,toExclusive);
        cache.queries.put(query,result);return result;
    }

    /** Chronological warm spans retain completed melt even when the interval ends in a later freeze. */
    public static List<WarmInterval> warmIntervals(PlanetModel model,int cell,
                                                  double elevationAboveModel,long fromInclusive,long toExclusive) {
        return warmIntervals(model,cell,elevationAboveModel,fromInclusive,toExclusive,IDENTITY);
    }

    static List<WarmInterval> warmIntervals(PlanetModel model,int cell,double elevationAboveModel,
                                            long fromInclusive,long toExclusive,SeasonCalendar calendar) {
        if(model==null||cell<0||cell>=model.grid.count
                ||!Double.isFinite(elevationAboveModel)||fromInclusive<0||toExclusive<fromInclusive)
            throw new IllegalArgumentException("invalid modeled warm intervals");
        if(fromInclusive==toExclusive)return List.of();
        long from=Math.max(fromInclusive,Math.max(0,toExclusive-MAX_LOOKBACK_TICKS));
        var cache=cache(model,calendar);
        var query=new QueryKey(cell,Double.doubleToLongBits(elevationAboveModel),from,toExclusive);
        var cached=cache.intervals.get(query);if(cached!=null)return cached;
        double lapse=elevationAboveModel*PlanetModel.LAPSE_PER_METRE*SeasonalTemperature.CELSIUS_PER_MODEL_UNIT;
        var result=warmIntervals(tick->temperature(cache,model,cell,tick)-lapse,from,toExclusive);
        cache.intervals.put(query,result);return result;
    }

    // LW-17 shims: the first argument was the legacy override provenance, which never changed the answer except by fencing the
    // cache. The callers in WeatherSurfaceCoatingService, IceSheetService and WeatherLoggedCoverService
    // (LW-28) still pass it; LW-28 moves them to the overloads above and LW-20 deletes these two.
    /** @deprecated pass no provenance: the first argument is ignored. */
    @Deprecated public static Exposure between(Object ignoredProvenance,PlanetModel model,int cell,
                                               double elevationAboveModel,long fromInclusive,long toExclusive) {
        return between(model,cell,elevationAboveModel,fromInclusive,toExclusive);
    }
    /** @deprecated pass no provenance: the first argument is ignored. */
    @Deprecated public static List<WarmInterval> warmIntervals(Object ignoredProvenance,PlanetModel model,int cell,
                                                               double elevationAboveModel,long fromInclusive,long toExclusive) {
        return warmIntervals(model,cell,elevationAboveModel,fromInclusive,toExclusive);
    }

    static List<WarmInterval> warmIntervals(LongToDoubleFunction celsius,long from,long to) {
        if(celsius==null||from<0||to<from)throw new IllegalArgumentException("invalid thermal interval");
        from=Math.max(from,Math.max(0,to-MAX_LOOKBACK_TICKS));
        if(from==to)return List.of();
        var result=new ArrayList<WarmInterval>();double a=celsius.applyAsDouble(from);
        if(!Double.isFinite(a))throw new IllegalArgumentException("non-finite thermal sample");
        for(long cursor=from;cursor<to;) {
            long duration=Math.min(SAMPLE_TICKS-Math.floorMod(cursor,SAMPLE_TICKS),to-cursor),next=cursor+duration;
            double b=celsius.applyAsDouble(next);if(!Double.isFinite(b))throw new IllegalArgumentException("non-finite thermal sample");
            if(a>0||b>0) {
                long start=a>0?cursor:cursor+(long)Math.ceil(duration*(-a)/(b-a));
                long end=b>0?next:cursor+(long)Math.floor(duration*a/(a-b));
                if(end>start) {
                    if(!result.isEmpty()&&result.getLast().toExclusive()==start) {
                        var previous=result.removeLast();start=previous.fromInclusive();
                    }
                    result.add(new WarmInterval(start,end));
                }
            }
            a=b;cursor=next;
        }
        return List.copyOf(result);
    }

    private static double temperature(Cache cache,PlanetModel model,int cell,long tick) {
        long lower=tick-Math.floorMod(tick,SAMPLE_TICKS);
        double a=sample(cache,model,cell,lower);if(lower==tick)return a;
        if(lower>Long.MAX_VALUE-SAMPLE_TICKS)return a;
        double b=sample(cache,model,cell,lower+SAMPLE_TICKS);
        return a+(b-a)*((tick-lower)/(double)SAMPLE_TICKS);
    }

    private static double sample(Cache cache,PlanetModel model,int cell,long tick) {
        var key=new TemperatureKey(cell,tick);var found=cache.temperatures.get(key);if(found!=null)return found;
        double[] point=model.grid.block(model.grid.face(cell),model.grid.x(cell),model.grid.z(cell));
        long seasonTick=cache.calendar.seasonTick(tick);
        double clear=SurfaceMicroclimate.sampleAtSeason(model,point[0],point[1],tick,0,seasonTick,0,0).surfaceCelsius();
        double wet=SurfaceMicroclimate.sampleAtSeason(model,point[0],point[1],tick,0,seasonTick,1,0).surfaceCelsius();
        double value=Math.min(clear,wet);cache.temperatures.put(key,value);return value;
    }

    /** Integrates fixed-bin linear segments, clipping each at its actual zero crossing. */
    static Exposure integrate(LongToDoubleFunction celsius,long from,long to) {
        if(celsius==null||from<0||to<from)throw new IllegalArgumentException("invalid thermal interval");
        from=Math.max(from,Math.max(0,to-MAX_LOOKBACK_TICKS));
        if(from==to)return Exposure.NONE;
        double heat=0,warm=0,trailing=0,a=celsius.applyAsDouble(from);
        if(!Double.isFinite(a))throw new IllegalArgumentException("non-finite thermal sample");
        for(long cursor=from;cursor<to;) {
            long duration=Math.min(SAMPLE_TICKS-Math.floorMod(cursor,SAMPLE_TICKS),to-cursor),next=cursor+duration;
            double b=celsius.applyAsDouble(next);
            if(!Double.isFinite(b))throw new IllegalArgumentException("non-finite thermal sample");
            if(a>0&&b>0) {heat+=(a+b)*.5*duration;warm+=duration;trailing+=duration;}
            else if(a<=0&&b>0) {double fraction=b/(b-a),part=duration*fraction;
                heat+=b*.5*part;warm+=part;trailing=part;}
            else if(a>0) {double part=duration*a/(a-b);heat+=a*.5*part;warm+=part;trailing=0;}
            else trailing=0;
            a=b;cursor=next;
        }
        return new Exposure(heat,(long)Math.floor(warm+1e-7),(long)Math.floor(trailing+1e-7));
    }

    private static <K,V> Map<K,V> bounded(int maximum) {
        return new LinkedHashMap<K,V>(64,.75f,true) {
            @Override protected boolean removeEldestEntry(Map.Entry<K,V> eldest){return size()>maximum;}
        };
    }
}
