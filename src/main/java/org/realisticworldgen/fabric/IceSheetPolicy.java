package org.realisticworldgen.fabric;

/** Pure timing and thermal policy for weather-owned ice during freezing rain and severe snowstorms. */
public final class IceSheetPolicy {
    /** Eight sixteenth-block layers make the natural half-block cap. */
    public static final int MAX_NATURAL_LAYERS=8;
    public static final double MIN_INTENSITY=.04,FREEZE_MAX_C=0,THAW_MIN_C=0;
    public static final long MIN_GROWTH_TICKS=300,MAX_GROWTH_TICKS=900,THAW_TICKS=400,MAX_CONTINUITY_GAP_TICKS=700;
    private IceSheetPolicy() {}

    public enum Change {NONE,GROW,MELT,THAW_TO_PUDDLE}
    public record Transition(int layers,long nextGrowthTick,long warmSinceTick,long lastObservedTick,Change change) {}

    public static boolean freezingRain(boolean event,double intensity,double surfaceCelsius,boolean exposed) {
        return event&&exposed&&Double.isFinite(intensity)&&Double.isFinite(surfaceCelsius)
                &&intensity>=MIN_INTENSITY&&surfaceCelsius<=FREEZE_MAX_C;
    }

    /** Severe snow can also freeze existing surface water; it never converts ordinary dry ground to water. */
    public static boolean icingEvent(org.realisticworldgen.planet.WeatherEventState.Kind event) {
        return event==org.realisticworldgen.planet.WeatherEventState.Kind.FREEZING_RAIN
                ||event==org.realisticworldgen.planet.WeatherEventState.Kind.BLIZZARD
                ||event==org.realisticworldgen.planet.WeatherEventState.Kind.THUNDERSNOW;
    }

    /** A continuous intense event adds one layer about every 15 seconds; marginal freezing rain takes 45 seconds. */
    public static long growthTicks(double intensity) {
        if(!Double.isFinite(intensity))throw new IllegalArgumentException("finite freezing-rain intensity required");
        double fraction=Math.clamp((intensity-MIN_INTENSITY)/(1-MIN_INTENSITY),0,1);
        return Math.clamp(Math.round(MAX_GROWTH_TICKS-(MAX_GROWTH_TICKS-MIN_GROWTH_TICKS)*fraction),
                MIN_GROWTH_TICKS,MAX_GROWTH_TICKS);
    }

    /**
     * Advances at most one layer. Absolute persisted deadlines make repeated visits and reloads unable to accelerate ice.
     * A warm spell must remain above freezing for twenty seconds for each melted layer.
     */
    public static Transition advance(IceSheetSavedData.Entry entry,long now,boolean freezing,double surfaceCelsius,
                                     long growthTicks) {
        if(entry==null||now<0||!Double.isFinite(surfaceCelsius)||growthTicks<1)
            throw new IllegalArgumentException("invalid ice transition inputs");
        int layers=entry.layers();boolean continuous=entry.lastObservedTick()>=0&&now>=entry.lastObservedTick()
                &&now-entry.lastObservedTick()<=MAX_CONTINUITY_GAP_TICKS;
        if(freezing) {
            if(!continuous||entry.nextGrowthTick()==Long.MAX_VALUE)
                return new Transition(layers,Math.addExact(now,growthTicks),-1,now,Change.NONE);
            if(layers<MAX_NATURAL_LAYERS&&now>=entry.nextGrowthTick())
                return new Transition(layers+1,Math.addExact(now,growthTicks),-1,now,Change.GROW);
            return new Transition(layers,entry.nextGrowthTick(),-1,now,Change.NONE);
        }
        long stoppedGrowth=Long.MAX_VALUE;
        if(!WeatherThawExposure.aboveFreezing(surfaceCelsius))
            return new Transition(layers,stoppedGrowth,-1,now,Change.NONE);
        if(!continuous||entry.warmSinceTick()<0)
            return new Transition(layers,stoppedGrowth,now,now,Change.NONE);
        if(now-entry.warmSinceTick()<THAW_TICKS)
            return new Transition(layers,stoppedGrowth,entry.warmSinceTick(),now,Change.NONE);
        if(layers==1)return new Transition(0,stoppedGrowth,-1,now,Change.THAW_TO_PUDDLE);
        return new Transition(layers-1,stoppedGrowth,now,now,Change.MELT);
    }

    /** Applies a verified continuous above-freezing suffix in one bounded arithmetic step. */
    public static Transition advanceWarm(IceSheetSavedData.Entry entry,long now,long trailingWarmTicks) {
        if(entry==null||now<0||trailingWarmTicks<0)
            throw new IllegalArgumentException("invalid verified ice thaw interval");
        return advanceWarmIntervals(entry,now,trailingWarmTicks,
                trailingWarmTicks==0?java.util.List.of():java.util.List.of(
                        new WeatherThawExposure.WarmInterval(0,trailingWarmTicks)));
    }

    /** Replays disjoint modeled warm spells; a cold gap discards only the unfinished thaw interval. */
    public static Transition advanceWarmIntervals(IceSheetSavedData.Entry entry,long now,long intervalEnd,
            java.util.List<WeatherThawExposure.WarmInterval> intervals) {
        if(entry==null||now<0||intervalEnd<0||intervals==null)
            throw new IllegalArgumentException("invalid verified ice thaw history");
        int layers=entry.layers();long previous=-1,lastRemainder=0;boolean melted=false;
        for(var interval:intervals) {
            if(interval==null||interval.fromInclusive()<previous||interval.toExclusive()>intervalEnd)
                throw new IllegalArgumentException("unordered verified ice thaw history");
            long duration=interval.toExclusive()-interval.fromInclusive(),steps=duration/THAW_TICKS;
            if(steps>=layers)return new Transition(0,Long.MAX_VALUE,-1,now,Change.THAW_TO_PUDDLE);
            if(steps>0){layers-=Math.toIntExact(steps);melted=true;}
            lastRemainder=interval.toExclusive()==intervalEnd?duration%THAW_TICKS:0;
            previous=interval.toExclusive();
        }
        long warmSince=lastRemainder==0?-1:Math.max(0,now-lastRemainder);
        return new Transition(layers,Long.MAX_VALUE,warmSince,now,melted?Change.MELT:Change.NONE);
    }
}
