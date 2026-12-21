package org.realisticworldgen.fabric;

/**
 * Pure formation, depth and drying policy for cosmetic rain puddles (SN-24a).
 *
 * <p>A puddle owns a depth in millimetres. Evaporation is the law of SEASONS.md 3.7,
 * {@code E = 12 mm/day x clamp((T + 5)/25, 0.05, 1.6) x (1 + 0.15 wind) x (0.5 + sun) x (1 - 0.6 RH)}, integrated
 * since the last visit; rain adds depth by intensity; an instant air temperature at or below {@link #FREEZE_C} freezes
 * the puddle and it thaws again at or above {@link #THAW_C} (a hysteresis band in between holds both ways).
 * {@link #dryTicks} is the older absolute-timer estimate that the weather-logged cover still uses.
 */
public final class RainPuddlePolicy {
    /** Deepest a cosmetic puddle (rain or meltwater) gets, millimetres. */
    public static final double MAX_DEPTH_MM=8;
    /** Depth of a freshly formed rain puddle, and of the water a thawed ice sheet returns, millimetres. */
    public static final double FORM_MM=1,THAWED_MM=3;
    /** Below this depth a puddle is gone (the block is removed), millimetres. */
    public static final double GONE_MM=0.05;
    /** Evaporation at the reference rate of the law, millimetres per game day. */
    public static final double EVAPORATION_MM_PER_DAY=12;
    /** Rain depth added per game day at full intensity, millimetres; rain only counts for {@link #RAIN_GAP_CAP_TICKS}. */
    public static final double RAIN_MM_PER_DAY=96;
    public static final long RAIN_GAP_CAP_TICKS=640;
    /** A puddle not visited for this long (unloaded for two game days) is released; its block is an orphan on reload. */
    public static final long STALE_TICKS=2*24_000L;
    /** Instant air temperature at or below which a puddle freezes, and at or above which its ice thaws, Celsius. */
    public static final double FREEZE_C=-2,THAW_C=1;

    /** Only a local downpour sustains standing water. Independent of leaf and camera rain. */
    public static final double MIN_RAIN=0.80;
    public static final long MIN_DRY_TICKS=400,BASE_DRY_TICKS=2_400,MAX_DRY_TICKS=12_000;
    private RainPuddlePolicy() {}

    /** Evaporation rate in millimetres per game day; {@code sun} and {@code relativeHumidity} are 0..1. */
    public static double evaporationMmPerDay(double airC,double windMetresPerSecond,double sun,double relativeHumidity) {
        if(!Double.isFinite(airC)||!Double.isFinite(windMetresPerSecond)||!Double.isFinite(sun)||!Double.isFinite(relativeHumidity))
            throw new IllegalArgumentException("finite puddle evaporation inputs required");
        double heat=Math.clamp((airC+5)/25,0.05,1.6);
        double wind=1+0.15*Math.max(0,windMetresPerSecond);
        double light=0.5+Math.clamp(sun,0,1);
        double dryness=1-0.6*Math.clamp(relativeHumidity,0,1);
        return EVAPORATION_MM_PER_DAY*heat*wind*light*dryness;
    }

    /** Millimetres evaporated over {@code dtTicks} at constant conditions. */
    public static double evaporatedMm(double airC,double windMetresPerSecond,double sun,double relativeHumidity,long dtTicks) {
        if(dtTicks<0)throw new IllegalArgumentException("negative puddle interval");
        return evaporationMmPerDay(airC,windMetresPerSecond,sun,relativeHumidity)*dtTicks/org.realisticworldgen.planet.Year.TICKS_A_DAY;
    }

    /** Millimetres of rain collected over {@code dtTicks}; the interval is capped, as rain is only known at the visit. */
    public static double rainMm(double intensity,long dtTicks) {
        if(dtTicks<0||!Double.isFinite(intensity))throw new IllegalArgumentException("invalid puddle rain interval");
        return RAIN_MM_PER_DAY*Math.clamp(intensity,0,1)*Math.min(dtTicks,RAIN_GAP_CAP_TICKS)
                /org.realisticworldgen.planet.Year.TICKS_A_DAY;
    }

    /**
     * The depth after one visit: evaporation over the whole interval, then the capped rain term (an unloaded interval is
     * never retroactively called wet). Result is clamped to {@code 0..MAX_DEPTH_MM}; zero means the puddle is gone.
     */
    public static double advance(double depthMm,double airC,double windMetresPerSecond,double sun,double relativeHumidity,
                                 double rainIntensity,long dtTicks) {
        if(!Double.isFinite(depthMm))throw new IllegalArgumentException("finite puddle depth required");
        double next=depthMm-evaporatedMm(airC,windMetresPerSecond,sun,relativeHumidity,dtTicks)+rainMm(rainIntensity,dtTicks);
        return Math.clamp(next,0,MAX_DEPTH_MM);
    }

    /** Diurnal-mean sun for gaps long enough that the instant sun says nothing: sky view times the mean of a half sine. */
    public static double meanSun(double skyView,double rainIntensity) {
        return Math.clamp(skyView,0,1)*(1-.65*Math.clamp(rainIntensity,0,1))/Math.PI;
    }

    /** True at the instant air temperature that freezes an open puddle. */
    public static boolean freezes(double airC) {return Double.isFinite(airC)&&airC<=FREEZE_C;}
    /** True at the instant air temperature that thaws puddle ice back to water. */
    public static boolean thaws(double airC) {return Double.isFinite(airC)&&airC>=THAW_C;}
    /** Ice layers (1/16 block each) a frozen puddle of this depth makes: one, two from 5 mm. */
    public static int iceLayers(double depthMm) {return depthMm>=5?2:1;}

    public static boolean forms(double rain,double snow,boolean skyOpen,boolean replaceable,boolean sturdyGround) {
        return Double.isFinite(rain)&&Double.isFinite(snow)&&rain>=MIN_RAIN&&rain<=1&&snow>=0&&rain>snow
                &&skyOpen&&replaceable&&sturdyGround;
    }

    public static long dryTicks(double temperatureC,double windMetresPerSecond,double surfaceWetness) {
        if(!Double.isFinite(temperatureC)||!Double.isFinite(windMetresPerSecond)||!Double.isFinite(surfaceWetness))
            throw new IllegalArgumentException("finite puddle drying inputs required");
        double wet=Math.clamp(surfaceWetness,0,1);
        double heat=Math.max(0,temperatureC-5)/25;
        double wind=Math.max(0,windMetresPerSecond)/20;
        double ticks=BASE_DRY_TICKS*(1+3*wet)/(1+1.4*heat+.8*wind);
        return Math.clamp(Math.round(ticks),MIN_DRY_TICKS,MAX_DRY_TICKS);
    }
}
