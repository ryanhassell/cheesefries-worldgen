package org.realisticworldgen.fabric;

import org.realisticworldgen.planet.Icicles;
import org.realisticworldgen.planet.WeatherEventState;

/** Pure formation, growth, and above-freezing melt policy for weather-owned icicles. */
public final class WeatherIciclePolicy {
    public static final double MIN_INTENSITY=.02,FREEZE_MAX_C=0;
    public static final long MIN_GROWTH_TICKS=400,MAX_GROWTH_TICKS=1_600;
    /** Endpoint observations may be interpolated only across one minute; longer gaps use modeled thermal history. */
    public static final long MAX_OBSERVED_THERMAL_GAP_TICKS=1_200;
    /** One degree above freezing for thirty seconds melts one metre-long segment. */
    public static final double MELT_DEGREE_TICKS_PER_SEGMENT=600;

    public record Conditions(WeatherEventState.Kind event,double intensity,double surfaceCelsius,boolean exposed) {
        public Conditions {
            if(event==null||!Double.isFinite(intensity)||intensity<0||intensity>1
                    ||!Double.isFinite(surfaceCelsius))throw new IllegalArgumentException("invalid icicle weather");
        }
    }
    public record State(int length,long nextGrowthTick,long lastObservedTick,double meltDegreeTicks) {
        public State {
            if(length<1||length>Icicles.LONGEST||nextGrowthTick<0||lastObservedTick<0
                    ||!Double.isFinite(meltDegreeTicks)||meltDegreeTicks<0
                    ||meltDegreeTicks>=MELT_DEGREE_TICKS_PER_SEGMENT)
                throw new IllegalArgumentException("invalid weather icicle state");
        }
    }
    public enum Change {NONE,GROW,MELT,REMOVE}
    public record Transition(int length,long nextGrowthTick,long lastObservedTick,double meltDegreeTicks,Change change) {
        public Transition {
            if(length<0||length>Icicles.LONGEST||nextGrowthTick<0||lastObservedTick<0
                    ||!Double.isFinite(meltDegreeTicks)||meltDegreeTicks<0
                    ||meltDegreeTicks>=MELT_DEGREE_TICKS_PER_SEGMENT||change==null)
                throw new IllegalArgumentException("invalid weather icicle transition");
        }
        public boolean removed(){return change==Change.REMOVE;}
    }

    public static boolean depositing(Conditions conditions) {
        if(conditions==null)throw new IllegalArgumentException("icicle conditions required");
        if(!conditions.exposed()||conditions.intensity()<MIN_INTENSITY
                ||conditions.surfaceCelsius()>FREEZE_MAX_C)return false;
        return switch(conditions.event()) {
            case SNOW,BLIZZARD,THUNDERSNOW,FREEZING_RAIN -> true;
            default -> false;
        };
    }

    public static long growthTicks(double intensity) {
        if(!Double.isFinite(intensity)||intensity<0||intensity>1)
            throw new IllegalArgumentException("invalid icicle intensity");
        double fraction=Math.clamp((intensity-MIN_INTENSITY)/(1-MIN_INTENSITY),0,1);
        return Math.clamp(Math.round(MAX_GROWTH_TICKS-(MAX_GROWTH_TICKS-MIN_GROWTH_TICKS)*fraction),
                MIN_GROWTH_TICKS,MAX_GROWTH_TICKS);
    }

    /** Positive-degree exposure under a linear interpolation between two directly observed temperatures. */
    static WeatherThawExposure.Exposure observedExposure(double fromCelsius,double toCelsius,long elapsedTicks) {
        if(!Double.isFinite(fromCelsius)||!Double.isFinite(toCelsius)||elapsedTicks<0
                ||elapsedTicks>MAX_OBSERVED_THERMAL_GAP_TICKS)
            throw new IllegalArgumentException("invalid observed icicle thermal interval");
        if(elapsedTicks==0||fromCelsius<=0&&toCelsius<=0)return WeatherThawExposure.Exposure.NONE;
        double warm,heat;long trailing;
        if(fromCelsius>0&&toCelsius>0) {
            warm=elapsedTicks;heat=(fromCelsius+toCelsius)*.5*elapsedTicks;trailing=elapsedTicks;
        } else if(fromCelsius<=0) {
            warm=elapsedTicks*toCelsius/(toCelsius-fromCelsius);heat=toCelsius*.5*warm;
            trailing=(long)Math.floor(warm+1e-7);
        } else {
            warm=elapsedTicks*fromCelsius/(fromCelsius-toCelsius);heat=fromCelsius*.5*warm;trailing=0;
        }
        return new WeatherThawExposure.Exposure(heat,(long)Math.floor(warm+1e-7),trailing);
    }

    /**
     * Uses only thermal exposure measured after this chain's last persisted observation. A sparse visit can grow at
     * most one segment, while a verified long warm interval may melt every segment that its positive-degree budget
     * pays for. Cold clear weather therefore preserves an icicle indefinitely.
     */
    public static Transition advance(State state,long now,Conditions conditions,
                                     WeatherThawExposure.Exposure thaw) {
        if(state==null||conditions==null||thaw==null||now<state.lastObservedTick())
            throw new IllegalArgumentException("invalid weather icicle advance");
        double budget=state.meltDegreeTicks()+thaw.positiveCelsiusTicks();
        int melt=(int)Math.min(state.length(),Math.floor(budget/MELT_DEGREE_TICKS_PER_SEGMENT));
        int thermallyRetained=state.length()-melt;
        double remainder=budget-melt*MELT_DEGREE_TICKS_PER_SEGMENT;
        if(thermallyRetained==0)return new Transition(0,Long.MAX_VALUE,now,0,Change.REMOVE);
        // The verified interval precedes the endpoint observation. Pay its melt first; a storm that has only just
        // become visible cannot retroactively protect ice through an earlier warm spell.
        if(melt>0) {
            boolean depositing=depositing(conditions);
            long next=depositing?Math.addExact(now,growthTicks(conditions.intensity())):Long.MAX_VALUE;
            return new Transition(thermallyRetained,next,now,remainder,Change.MELT);
        }
        if(depositing(conditions)) {
            long interval=growthTicks(conditions.intensity());
            if(state.nextGrowthTick()==Long.MAX_VALUE)
                return new Transition(state.length(),Math.addExact(now,interval),now,remainder,Change.NONE);
            if(now>=state.nextGrowthTick()&&state.length()<Icicles.LONGEST)
                return new Transition(state.length()+1,Math.addExact(now,interval),now,remainder,Change.GROW);
            return new Transition(state.length(),state.nextGrowthTick(),now,remainder,Change.NONE);
        }
        if(remainder>=MELT_DEGREE_TICKS_PER_SEGMENT)remainder=Math.nextDown(MELT_DEGREE_TICKS_PER_SEGMENT);
        return new Transition(state.length(),Long.MAX_VALUE,now,remainder,Change.NONE);
    }

    /** Stable sparse fringe selection: stronger precipitation fills more otherwise identical eaves. */
    static boolean admitted(long position,double intensity) {
        if(!Double.isFinite(intensity)||intensity<0||intensity>1)
            throw new IllegalArgumentException("invalid icicle admission intensity");
        long value=position^0x6a09e667f3bcc909L;value^=value>>>30;value*=0xbf58476d1ce4e5b9L;
        value^=value>>>27;value*=0x94d049bb133111ebL;value^=value>>>31;
        double unit=(value>>>11)*0x1.0p-53;
        return unit<.12+.48*intensity;
    }

    private WeatherIciclePolicy() {}
}
