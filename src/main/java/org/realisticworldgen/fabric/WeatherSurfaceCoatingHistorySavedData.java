package org.realisticworldgen.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import org.realisticworldgen.planet.WeatherClock;
import org.realisticworldgen.planet.WeatherEventState;
import org.realisticworldgen.planet.Year;

import java.util.*;

/** Indexed authority for coating exposure that was actually observed. */
public final class WeatherSurfaceCoatingHistorySavedData extends SavedData {
    static final int SCHEMA=1,MAX_COMMANDS=8192,MAX_NATURAL_INTERVALS=32768,
            MAX_NATURAL_INTERVALS_PER_CELL=1024;
    static final long RETENTION_TICKS=Year.TICKS_A_DAY*(long)Year.DAYS;

    /**
     * One observed interval. {@code commanded} is read only from a payload written while operator weather commands existed:
     * such an interval keeps its exact thermal coverage but deposits nothing, and no new one is ever recorded.
     */
    record Natural(WeatherClock.Source source,int cell,WeatherSurfaceCoatingData.Kind kind,
                   double intensity,double windX,double windZ,double surfaceCelsius,boolean commanded,long start,long end) {
        Natural {
            Objects.requireNonNull(source,"source");
            if(cell<0||!Double.isFinite(intensity)||intensity<0||intensity>1||!Double.isFinite(windX)||!Double.isFinite(windZ)
                    ||!Double.isFinite(surfaceCelsius)||start<0||end<=start)
                throw new IllegalArgumentException("invalid natural coating history");
        }
        boolean sameForMerge(Natural other){return source.equals(other.source)&&cell==other.cell&&kind==other.kind
                &&commanded==other.commanded&&Double.compare(intensity,other.intensity)==0
                &&Double.compare(windX,other.windX)==0&&Double.compare(windZ,other.windZ)==0
                &&Double.compare(surfaceCelsius,other.surfaceCelsius)==0&&end==other.start;}
        Natural through(long nextEnd){return new Natural(source,cell,kind,intensity,windX,windZ,surfaceCelsius,commanded,start,nextEnd);}
    }
    record Step(long endTick,WeatherSurfaceCoatingPolicy.VerifiedInterval interval,boolean thermalKnown) {
        Step(long endTick,WeatherSurfaceCoatingPolicy.VerifiedInterval interval){this(endTick,interval,true);}
        Step {if(endTick<0)throw new IllegalArgumentException("invalid coating history step");Objects.requireNonNull(interval,"interval");}
    }
    public record Historical(List<Step> steps,long latestTick,boolean complete) {
        public Historical {steps=List.copyOf(steps);if(latestTick<0)throw new IllegalArgumentException("invalid coating history answer");}
        public WeatherSurfaceCoatingPolicy.VerifiedInterval interval() {
            if(steps.size()!=1)throw new IllegalStateException("chronological coating history requires stepwise replay");
            return steps.getFirst().interval();
        }
    }
    private record NaturalKey(WeatherClock.Source source,int cell) {}
    private record NaturalRef(NaturalKey key,long start) {}
    private record QueryKey(NaturalKey natural,long naturalVersion,long xBits,long zBits,long from,long to,
                            int exposedFaces,WeatherSurfaceCoatingData.Kind ownedKind,long surfaceBits) {}
    private record Raw(int schema,List<Natural> natural) {}

    /** A payload from the era of operator weather commands also carries a {@code policy}: it is read and ignored, never written. */
    private static final Codec<WeatherClock.Source> SOURCE=RecordCodecBuilder.create(i->i.group(
            Codec.LONG.optionalFieldOf("policy").forGetter(source->Optional.empty()),
            Codec.LONG.fieldOf("world").forGetter(WeatherClock.Source::worldInstanceId),
            Codec.LONG.fieldOf("dimension").forGetter(WeatherClock.Source::dimensionInstanceId),
            Codec.LONG.fieldOf("model").forGetter(WeatherClock.Source::modelFingerprint),
            Codec.LONG.fieldOf("generation").forGetter(WeatherClock.Source::modelGeneration))
            .apply(i,(policy,world,dimension,model,generation)->new WeatherClock.Source(world,dimension,model,generation)));
    private static final Codec<WeatherSurfaceCoatingData.Kind> KIND=Codec.STRING.xmap(WeatherSurfaceCoatingData.Kind::valueOf,Enum::name);
    private static final Codec<Natural> NATURAL=RecordCodecBuilder.create(i->i.group(
            SOURCE.fieldOf("source").forGetter(Natural::source),Codec.INT.fieldOf("cell").forGetter(Natural::cell),
            KIND.optionalFieldOf("kind").forGetter(value->Optional.ofNullable(value.kind())),
            Codec.DOUBLE.fieldOf("intensity").forGetter(Natural::intensity),Codec.DOUBLE.fieldOf("wind_x").forGetter(Natural::windX),
            Codec.DOUBLE.fieldOf("wind_z").forGetter(Natural::windZ),Codec.DOUBLE.fieldOf("surface_c").forGetter(Natural::surfaceCelsius),
            Codec.BOOL.optionalFieldOf("commanded",false).forGetter(Natural::commanded),
            Codec.LONG.fieldOf("start").forGetter(Natural::start),Codec.LONG.fieldOf("end").forGetter(Natural::end)
    ).apply(i,(source,cell,kind,intensity,windX,windZ,surface,commanded,start,end)->
            new Natural(source,cell,kind.orElse(null),intensity,windX,windZ,surface,commanded,start,end)));
    /** The operator command events of an earlier build: the field stays required (and is written empty) so the file keeps its shape. */
    private static final Codec<Raw> RAW=RecordCodecBuilder.create(i->i.group(Codec.INT.fieldOf("schema").forGetter(Raw::schema),
            Codec.PASSTHROUGH.listOf(0,MAX_COMMANDS).fieldOf("commands").forGetter(raw->List.<Dynamic<?>>of()),
            NATURAL.listOf(0,MAX_NATURAL_INTERVALS).fieldOf("natural").forGetter(Raw::natural))
            .apply(i,(schema,ignoredCommands,natural)->new Raw(schema,natural)));
    public static final Codec<WeatherSurfaceCoatingHistorySavedData> CODEC=RAW.flatXmap(WeatherSurfaceCoatingHistorySavedData::decode,
            data->DataResult.success(new Raw(SCHEMA,data.naturalSnapshot())));
    public static final SavedDataType<WeatherSurfaceCoatingHistorySavedData> TYPE=new SavedDataType<>(
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"surface_coating_history"),
            WeatherSurfaceCoatingHistorySavedData::new,CODEC,DataFixTypes.LEVEL);

    private final Map<NaturalKey,ArrayDeque<Natural>> naturalByCell=new HashMap<>();
    private final LinkedHashSet<NaturalRef> naturalOrder=new LinkedHashSet<>();
    private final Map<NaturalKey,Long> naturalVersions=new HashMap<>();
    private final LinkedHashMap<QueryKey,Historical> queryCache=new LinkedHashMap<>();
    private int naturalCount;

    public WeatherSurfaceCoatingHistorySavedData() {}
    private WeatherSurfaceCoatingHistorySavedData(List<Natural> natural) {
        for(var interval:natural)appendDecoded(interval);
    }


    /** Records one exact classified/thermal interval. Adjacent identical intervals merge in the cell-local deque. */
    void recordNatural(WeatherClock.Source source,int cell,long from,long to,
                       WeatherSurfaceCoatingPolicy.Conditions conditions) {
        if(source==null||cell<0||from<0||to<=from||conditions==null)throw new IllegalArgumentException("invalid natural coating interval");
        var value=new Natural(source,cell,WeatherSurfaceCoatingPolicy.classify(conditions),conditions.intensity(),
                conditions.windXMps(),conditions.windZMps(),conditions.surfaceCelsius(),false,from,to);
        var key=new NaturalKey(source,cell);var intervals=naturalByCell.computeIfAbsent(key,ignored->new ArrayDeque<>());
        pruneKey(key,intervals,Math.max(0,to-RETENTION_TICKS));
        var last=intervals.peekLast();
        if(last!=null&&last.sameForMerge(value)){intervals.removeLast();intervals.addLast(last.through(to));}
        else {
            if(last!=null&&from<last.end())throw new IllegalArgumentException("overlapping natural coating history");
            if(intervals.size()>=MAX_NATURAL_INTERVALS_PER_CELL)evictCellHead(key,intervals,false);
            ensureNaturalCapacity();intervals=naturalByCell.computeIfAbsent(key,ignored->new ArrayDeque<>());
            intervals.addLast(value);naturalOrder.add(new NaturalRef(key,value.start()));naturalCount++;
        }
        naturalVersions.merge(key,1L,(left,right)->left==Long.MAX_VALUE?0:left+right);
        setDirty();
    }

    /** Exact chronological evidence with neutral discontinuities wherever thermal history is unknown. */
    Historical verified(WeatherClock.Source source,int cell,double x,double z,long from,long to,
                        int exposedFaces,WeatherSurfaceCoatingData.Kind ownedKind,double querySurfaceCelsius) {
        return history(source,cell,x,z,from,to,exposedFaces,ownedKind,querySurfaceCelsius);
    }

    private Historical history(WeatherClock.Source source,int cell,double x,double z,long from,long to,
                               int exposedFaces,WeatherSurfaceCoatingData.Kind ownedKind,double querySurfaceCelsius) {
        if(source==null||cell<0||!Double.isFinite(x)||!Double.isFinite(z)||from<0||to<from||(exposedFaces&~0x3f)!=0
                ||ownedKind==null||!Double.isFinite(querySurfaceCelsius))throw new IllegalArgumentException("invalid coating history query");
        if(to==from)return new Historical(List.of(),to,true);
        var naturalKey=new NaturalKey(source,cell);var queryKey=new QueryKey(naturalKey,naturalVersions.getOrDefault(naturalKey,0L),
                Double.doubleToLongBits(x),Double.doubleToLongBits(z),from,to,exposedFaces,ownedKind,
                Double.doubleToLongBits(querySurfaceCelsius));
        var cached=queryCache.get(queryKey);if(cached!=null)return cached;
        var natural=naturalByCell.getOrDefault(naturalKey,new ArrayDeque<>());
        var boundaries=new TreeSet<Long>();boundaries.add(from);boundaries.add(to);
        for(var interval:natural)if(interval.end()>from&&interval.start()<to){boundaries.add(Math.max(from,interval.start()));boundaries.add(Math.min(to,interval.end()));}
        var points=new ArrayList<>(boundaries);var steps=new ArrayList<Step>();var currentKind=ownedKind;
        var naturalIterator=natural.iterator();Natural naturalCursor=naturalIterator.hasNext()?naturalIterator.next():null;
        for(int index=0;index+1<points.size();index++) {
            long a=points.get(index),b=points.get(index+1);if(b<=a)continue;
            while(naturalCursor!=null&&naturalCursor.end()<=a)naturalCursor=naturalIterator.hasNext()?naturalIterator.next():null;
            Natural observed=naturalCursor!=null&&naturalCursor.start()<=a&&naturalCursor.end()>=b?naturalCursor:null;
            if(observed==null) {
                appendStep(steps,b,new WeatherSurfaceCoatingPolicy.VerifiedInterval(true,
                        WeatherSurfaceCoatingPolicy.VerifiedExposure.none(currentKind),0),false);continue;
            }
            if(observed.commanded()) {
                appendStep(steps,b,new WeatherSurfaceCoatingPolicy.VerifiedInterval(true,
                        WeatherSurfaceCoatingPolicy.VerifiedExposure.none(currentKind),0));continue;
            }
            WeatherSurfaceCoatingData.Kind depositKind=null;double intensity=0,windX=0,windZ=0;
            if(observed.kind()!=null) {
                depositKind=observed.kind();intensity=observed.intensity();windX=observed.windX();windZ=observed.windZ();
            }
            WeatherSurfaceCoatingPolicy.VerifiedExposure exposure;
            long warm=0;
            if(depositKind!=null) {
                int[] units=units(depositKind,intensity,windX,windZ,a,b,exposedFaces);
                exposure=exposure(depositKind,units);if(any(units))currentKind=stronger(currentKind,depositKind);
            } else {
                exposure=WeatherSurfaceCoatingPolicy.VerifiedExposure.none(currentKind);
                if(warmEnough(currentKind,observed.surfaceCelsius()))warm=b-a;
            }
            appendStep(steps,b,new WeatherSurfaceCoatingPolicy.VerifiedInterval(true,exposure,warm));
        }
        return cache(queryKey,new Historical(steps,to,true));
    }

    /**
     * Retained catch-up for a newly discovered host. Unknown gaps are explicit neutral boundaries: they neither invent
     * accretion nor warmth, while later known exposure and warm suffixes retain their chronological effect.
     */
    Historical retained(WeatherClock.Source source,int cell,double x,double z,long now,int exposedFaces,
                        WeatherSurfaceCoatingData.Kind ownedKind,double surfaceCelsius) {
        return history(source,cell,x,z,Math.max(0,now-RETENTION_TICKS),now,exposedFaces,ownedKind,surfaceCelsius);
    }

    private static void appendStep(ArrayList<Step> steps,long end,WeatherSurfaceCoatingPolicy.VerifiedInterval interval) {
        appendStep(steps,end,interval,true);
    }
    private static void appendStep(ArrayList<Step> steps,long end,WeatherSurfaceCoatingPolicy.VerifiedInterval interval,
                                   boolean thermalKnown) {
        // Keep chronology explicit. Only adjacent exact-zero cold segments are merged; warm and material boundaries stay visible.
        if(!steps.isEmpty()) {var last=steps.getLast();if(last.interval().continuousWarmTicks()==0&&interval.continuousWarmTicks()==0
                &&last.interval().exposure().isEmpty()&&interval.exposure().isEmpty()
                &&last.interval().exposure().kind()==interval.exposure().kind()&&last.thermalKnown()==thermalKnown) {
            steps.set(steps.size()-1,new Step(end,last.interval(),thermalKnown));return;
        }}
        steps.add(new Step(end,interval,thermalKnown));
    }
    private static int[] units(WeatherSurfaceCoatingData.Kind kind,double intensity,double windX,double windZ,
                               long from,long to,int exposedFaces) {
        int[] totals=new int[6];var event=kind==WeatherSurfaceCoatingData.Kind.GLAZE?WeatherEventState.Kind.FREEZING_RAIN:WeatherEventState.Kind.BLIZZARD;
        var conditions=new WeatherSurfaceCoatingPolicy.Conditions(event,Math.clamp(intensity,0,1),-1,windX,windZ,exposedFaces);
        if(WeatherSurfaceCoatingPolicy.classify(conditions)!=kind)return totals;
        long growth=WeatherSurfaceCoatingPolicy.growthTicks(kind,conditions.intensity());
        for(var face:Direction.values())if(conditions.exposed(face))totals[face.get3DDataValue()]=Math.min(
                WeatherSurfaceCoatingPolicy.GLAZE_MAX_LAYERS*WeatherSurfaceCoatingPolicy.UNITS_PER_LAYER,
                WeatherSurfaceCoatingPolicy.liveUnits(from,to,growth,WeatherSurfaceCoatingPolicy.faceWeight(kind,face,windX,windZ)));
        return totals;
    }
    private static WeatherSurfaceCoatingPolicy.VerifiedExposure exposure(WeatherSurfaceCoatingData.Kind kind,int[] units) {
        return new WeatherSurfaceCoatingPolicy.VerifiedExposure(kind,units[Direction.DOWN.get3DDataValue()],units[Direction.UP.get3DDataValue()],
                units[Direction.NORTH.get3DDataValue()],units[Direction.SOUTH.get3DDataValue()],
                units[Direction.WEST.get3DDataValue()],units[Direction.EAST.get3DDataValue()]);
    }
    private static boolean any(int[] units){for(int unit:units)if(unit>0)return true;return false;}
    private Historical cache(QueryKey key,Historical value) {
        if(queryCache.size()>=4096)queryCache.clear();queryCache.put(key,value);return value;
    }
    private void ensureNaturalCapacity() {
        if(naturalCount<MAX_NATURAL_INTERVALS)return;
        while(naturalCount>=MAX_NATURAL_INTERVALS) {
            var iterator=naturalOrder.iterator();if(!iterator.hasNext())throw new IllegalStateException("natural coating history index corrupt");
            var ref=iterator.next();iterator.remove();var queue=naturalByCell.get(ref.key());
            if(queue==null||queue.isEmpty()||queue.peekFirst().start()!=ref.start())
                throw new IllegalStateException("natural coating history order corrupt");
            queue.removeFirst();naturalCount--;invalidate(ref.key(),queue.isEmpty());
        }
    }
    private void pruneKey(NaturalKey key,ArrayDeque<Natural> intervals,long cutoff) {
        while(!intervals.isEmpty()&&intervals.peekFirst().end()<=cutoff) {
            var removed=intervals.removeFirst();
            if(!naturalOrder.remove(new NaturalRef(key,removed.start())))throw new IllegalStateException("natural coating history order corrupt");
            naturalCount--;
        }
    }
    private void evictCellHead(NaturalKey key,ArrayDeque<Natural> intervals,boolean removeEmptyKey) {
        var removed=intervals.removeFirst();
        if(!naturalOrder.remove(new NaturalRef(key,removed.start())))throw new IllegalStateException("natural coating history order corrupt");
        naturalCount--;invalidate(key,removeEmptyKey&&intervals.isEmpty());
    }
    private void invalidate(NaturalKey key,boolean removeKey) {
        if(removeKey) {
            naturalByCell.remove(key);naturalVersions.remove(key);
            queryCache.entrySet().removeIf(entry->entry.getKey().natural().equals(key));
        } else naturalVersions.merge(key,1L,(left,right)->left==Long.MAX_VALUE?0:left+right);
    }
    private void appendDecoded(Natural interval) {
        var queue=naturalByCell.computeIfAbsent(new NaturalKey(interval.source(),interval.cell()),ignored->new ArrayDeque<>());
        var last=queue.peekLast();if(last!=null&&interval.start()<last.end())throw new IllegalArgumentException("overlapping natural coating history");
        if(last!=null&&last.sameForMerge(interval)){queue.removeLast();queue.addLast(last.through(interval.end()));}
        else {
            var key=new NaturalKey(interval.source(),interval.cell());
            if(queue.size()>=MAX_NATURAL_INTERVALS_PER_CELL) {
                var removed=queue.removeFirst();naturalOrder.remove(new NaturalRef(key,removed.start()));naturalCount--;
            }
            queue.addLast(interval);naturalOrder.add(new NaturalRef(key,interval.start()));naturalCount++;
        }
    }
    private List<Natural> naturalSnapshot() {
        var result=new ArrayList<Natural>(naturalCount);naturalByCell.values().forEach(result::addAll);
        result.sort(Comparator.comparingLong(Natural::start).thenComparingLong(n->n.source().worldInstanceId())
                .thenComparingLong(n->n.source().dimensionInstanceId()).thenComparingLong(n->n.source().modelFingerprint())
                .thenComparingLong(n->n.source().modelGeneration()).thenComparingInt(Natural::cell).thenComparingLong(Natural::start));
        return List.copyOf(result);
    }
    int naturalIntervals(){return naturalCount;}int indexedCells(){return naturalByCell.size();}
    int orderedIntervals(){return naturalOrder.size();}int indexedVersions(){return naturalVersions.size();}
    int cachedQueries(){return queryCache.size();}
    private static boolean warmEnough(WeatherSurfaceCoatingData.Kind kind,double celsius){return WeatherThawExposure.aboveFreezing(celsius);}
    private static WeatherSurfaceCoatingData.Kind stronger(WeatherSurfaceCoatingData.Kind a,WeatherSurfaceCoatingData.Kind b){return a==WeatherSurfaceCoatingData.Kind.GLAZE
            ||b==WeatherSurfaceCoatingData.Kind.GLAZE?WeatherSurfaceCoatingData.Kind.GLAZE:a!=null?a:b;}

    private static DataResult<WeatherSurfaceCoatingHistorySavedData> decode(Raw raw) {try {
        if(raw.schema()!=SCHEMA)throw new IllegalArgumentException("unsupported schema "+raw.schema());
        return DataResult.success(new WeatherSurfaceCoatingHistorySavedData(raw.natural()));
    } catch(IllegalArgumentException invalid){return DataResult.error(()->"invalid surface coating history: "+invalid.getMessage());}}
}
