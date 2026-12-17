package org.realisticworldgen.fabric;

import org.realisticworldgen.planet.WeatherEventState;

/** Pure cadence and thresholds for player exposure to recognized local weather. */
public final class WeatherExposurePolicy {
    static final double MIN_EXPOSURE=.35;
    static final double MIN_HAIL_MM=10;
    static final int VANILLA_THAW_PER_TICK=2;
    static final int POWDER_SNOW_GAIN_PER_TICK=1;
    static final int FREEZE_DAMAGE_INTERVAL=40;
    static final float HAIL_DAMAGE=1;
    private static final int MAX_ELAPSED_TICKS=20,MIN_HAIL_INTERVAL=60,MAX_HAIL_INTERVAL=140;
    record HailCooldown(String level,long lastAttemptTick,long lastHitTick,long nextHitTick) {}
    record HailStep(HailCooldown cooldown,boolean hit) {}

    private WeatherExposurePolicy() {}

    /**
     * Vanilla removes two frost ticks before its damage check when an entity is outside powder snow. Adding three for
     * every elapsed tick therefore leaves the same net +1/tick as standing in powder snow.
     */
    static int frozenTicks(int current,int required,WeatherEventState event,double exposure,int elapsedTicks,
                           boolean canFreeze,boolean actuallyInPowderSnow) {
        if(!blizzard(event,exposure)||!canFreeze||actuallyInPowderSnow||required<=0)return current;
        int elapsed=Math.clamp(elapsedTicks,1,MAX_ELAPSED_TICKS);
        long addition=(long)(VANILLA_THAW_PER_TICK+POWDER_SNOW_GAIN_PER_TICK)*elapsed;
        return (int)Math.min(required,Math.max(0L,current)+addition);
    }

    static boolean blizzard(WeatherEventState event,double exposure) {
        if(event==null||event.intensity()<.4||!Double.isFinite(exposure)||exposure<MIN_EXPOSURE)return false;
        if(event.kind()==WeatherEventState.Kind.BLIZZARD)return true;
        return event.kind()==WeatherEventState.Kind.THUNDERSNOW&&event.intensity()>=.4
            &&event.windMetresPerSecond()>=15.6;
    }

    /** Whether hail would strike a player with no helmet: the same event and exposure gates as {@link #hailInterval},
     *  with the helmet left out. A helmet changes what a strike does, never whether one comes, so the blocked strike
     *  keeps the cadence the damage would have had. */
    static boolean wouldHit(WeatherEventState event,double exposure) {
        return hailInterval(event,exposure,false)>0;
    }

    /** A helmet is a complete hail guard; small hail and sheltered exposure do no gameplay damage. */
    static int hailInterval(WeatherEventState event,double exposure,boolean hasHelmet) {
        if(event==null||event.kind()!=WeatherEventState.Kind.HAIL||event.intensity()<.04||event.hailDiameterMm()<MIN_HAIL_MM
                ||hasHelmet||!Double.isFinite(exposure)||exposure<MIN_EXPOSURE)return 0;
        double size=Math.clamp((event.hailDiameterMm()-MIN_HAIL_MM)/(60-MIN_HAIL_MM),0,1);
        double severity=.55*size+.30*event.intensity()+.15*Math.clamp(exposure,0,1);
        int interval=(int)Math.round((MAX_HAIL_INTERVAL-(MAX_HAIL_INTERVAL-MIN_HAIL_INTERVAL)*severity)/5)*5;
        return Math.clamp(interval,MIN_HAIL_INTERVAL,MAX_HAIL_INTERVAL);
    }

    /**
     * Advances one entity's hail cooldown. The interval is sampled only when exposure starts or a hit is attempted, so
     * a changing storm cannot hop between unrelated global interval boundaries. Ineligible exposure clears the clock;
     * re-entry then waits a full visible hail interval before its first possible hit.
     */
    static HailStep hailStep(HailCooldown previous,String level,long now,int elapsedTicks,int interval) {
        if(interval<=0||level==null||now<0||elapsedTicks<=0)return new HailStep(null,false);
        int boundedInterval=Math.clamp(interval,MIN_HAIL_INTERVAL,MAX_HAIL_INTERVAL);
        boolean reset=previous==null||!level.equals(previous.level())||now<previous.lastAttemptTick()
            ||now-previous.lastAttemptTick()>MAX_ELAPSED_TICKS;
        if(reset)return new HailStep(new HailCooldown(level,now,-1,now+boundedInterval),false);
        if(now<previous.nextHitTick())return new HailStep(
            new HailCooldown(level,now,previous.lastHitTick(),previous.nextHitTick()),false);
        return new HailStep(new HailCooldown(level,now,now,now+boundedInterval),true);
    }

    /** True once when a bounded periodic interval was crossed since the caller's previous pass. */
    static boolean crossed(long now,int elapsedTicks,int interval) {
        if(now<0||elapsedTicks<=0||interval<=0)return false;
        int elapsed=Math.clamp(elapsedTicks,1,MAX_ELAPSED_TICKS);
        return Math.floorDiv(now,interval)!=Math.floorDiv(Math.max(0,now-elapsed),interval);
    }
}
