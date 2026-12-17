package org.realisticworldgen.fabric;

import net.minecraft.core.Direction;
import org.realisticworldgen.planet.WeatherEventState;

import java.util.Objects;

/** Pure face-by-face accretion and thaw policy for natural storm frost and clear freezing-rain glaze. */
public final class WeatherSurfaceCoatingPolicy {
    public static final int UNITS_PER_LAYER=1024,FROST_MAX_LAYERS=4,GLAZE_MAX_LAYERS=8;
    public static final double FROST_MIN_INTENSITY=.4,FROST_MIN_WIND_MPS=15.6,
            GLAZE_MIN_INTENSITY=IceSheetPolicy.MIN_INTENSITY,FREEZE_MAX_C=0;
    public static final long FROST_MIN_GROWTH_TICKS=240,FROST_MAX_GROWTH_TICKS=720,
            GLAZE_MIN_GROWTH_TICKS=IceSheetPolicy.MIN_GROWTH_TICKS,
            GLAZE_MAX_GROWTH_TICKS=IceSheetPolicy.MAX_GROWTH_TICKS,
            MAX_LIVE_CONTINUITY_GAP_TICKS=100,FROST_THAW_TICKS=240,GLAZE_THAW_TICKS=400;
    public static final double FROST_THAW_MIN_C=0,GLAZE_THAW_MIN_C=0;

    public enum Change {NONE,GROW,MELT,REMOVE,REPLACE}

    /** exposedFaces uses one bit per {@link Direction#get3DDataValue()}. */
    public record Conditions(WeatherEventState.Kind event,double intensity,double surfaceCelsius,
                             double windXMps,double windZMps,int exposedFaces) {
        public Conditions {
            Objects.requireNonNull(event,"event");
            if(!Double.isFinite(intensity)||intensity<0||intensity>1||!Double.isFinite(surfaceCelsius)
                    ||!Double.isFinite(windXMps)||!Double.isFinite(windZMps)
                    ||(exposedFaces&~0x3f)!=0)throw new IllegalArgumentException("invalid surface-coating conditions");
        }
        public boolean exposed(Direction face){return (exposedFaces&(1<<face.get3DDataValue()))!=0;}
        public double windMetresPerSecond(){return Math.hypot(windXMps,windZMps);}
    }

    /** Exact, already weighted interval totals. Unlike persisted remainders these may cross several layer boundaries. */
    public record VerifiedExposure(WeatherSurfaceCoatingData.Kind kind,int down,int up,int north,int south,int west,int east) {
        public VerifiedExposure {
            Objects.requireNonNull(kind,"kind");
            for(int units:new int[]{down,up,north,south,west,east})if(units<0||units>GLAZE_MAX_LAYERS*UNITS_PER_LAYER)
                throw new IllegalArgumentException("invalid verified coating exposure");
        }
        public static VerifiedExposure none(WeatherSurfaceCoatingData.Kind kind){return new VerifiedExposure(kind,0,0,0,0,0,0);}
        public int units(Direction face){return switch(face){case DOWN->down;case UP->up;case NORTH->north;
            case SOUTH->south;case WEST->west;case EAST->east;};}
        public boolean isEmpty(){return down==0&&up==0&&north==0&&south==0&&west==0&&east==0;}
    }

    /** Complete intervals replace live inference, including when they prove zero accretion. */
    public record VerifiedInterval(boolean complete,VerifiedExposure exposure,long continuousWarmTicks) {
        public VerifiedInterval {
            Objects.requireNonNull(exposure,"exposure");
            if(continuousWarmTicks<0||!complete&&(!exposure.isEmpty()||continuousWarmTicks!=0))
                throw new IllegalArgumentException("invalid verified coating interval");
        }
        public static VerifiedInterval unavailable(WeatherSurfaceCoatingData.Kind kind) {
            return new VerifiedInterval(false,VerifiedExposure.none(kind),0);
        }
    }

    public record Transition(WeatherSurfaceCoatingData.Kind kind,int faceLayers,
                             WeatherSurfaceCoatingData.Timing timing,Change change) {
        public Transition {
            Objects.requireNonNull(kind,"kind");Objects.requireNonNull(timing,"timing");Objects.requireNonNull(change,"change");
            if(faceLayers<0||faceLayers>>>24!=0)throw new IllegalArgumentException("invalid coating transition layers");
            for(var face:Direction.values())if(WeatherSurfaceCoatingPolicy.layers(faceLayers,face)>8)
                throw new IllegalArgumentException("coating transition exceeds face cap");
        }
        public int layers(Direction face){return faceLayers>>>(face.get3DDataValue()*4)&0xf;}
        public boolean removed(){return faceLayers==0;}
    }

    public static WeatherSurfaceCoatingData.Kind classify(Conditions conditions) {
        Objects.requireNonNull(conditions,"conditions");
        if(conditions.surfaceCelsius()>FREEZE_MAX_C)return null;
        if(conditions.event()==WeatherEventState.Kind.FREEZING_RAIN&&conditions.intensity()>=GLAZE_MIN_INTENSITY)
            return WeatherSurfaceCoatingData.Kind.GLAZE;
        if((conditions.event()==WeatherEventState.Kind.BLIZZARD||conditions.event()==WeatherEventState.Kind.THUNDERSNOW)
                &&conditions.intensity()>=FROST_MIN_INTENSITY
                &&conditions.windMetresPerSecond()>=FROST_MIN_WIND_MPS)
            return WeatherSurfaceCoatingData.Kind.FROST;
        return null;
    }

    /** Direct precipitation coats upward faces; open walls retain a baseline and receive most accretion windward. */
    public static double faceWeight(WeatherSurfaceCoatingData.Kind kind,Direction face,double windXMps,double windZMps) {
        Objects.requireNonNull(kind,"kind");Objects.requireNonNull(face,"face");
        if(!Double.isFinite(windXMps)||!Double.isFinite(windZMps))throw new IllegalArgumentException("finite coating wind required");
        if(face==Direction.UP)return 1;
        if(face==Direction.DOWN)return 0;
        double speed=Math.hypot(windXMps,windZMps),windward=speed==0?0:
                Math.max(0,-(windXMps*face.getStepX()+windZMps*face.getStepZ())/speed);
        double baseline=kind==WeatherSurfaceCoatingData.Kind.GLAZE?.25:.15;
        return baseline+(1-baseline)*windward;
    }

    public static long growthTicks(WeatherSurfaceCoatingData.Kind kind,double intensity) {
        Objects.requireNonNull(kind,"kind");
        if(!Double.isFinite(intensity)||intensity<0||intensity>1)throw new IllegalArgumentException("invalid coating intensity");
        double minimum=kind==WeatherSurfaceCoatingData.Kind.GLAZE?GLAZE_MIN_INTENSITY:FROST_MIN_INTENSITY;
        long fast=kind==WeatherSurfaceCoatingData.Kind.GLAZE?GLAZE_MIN_GROWTH_TICKS:FROST_MIN_GROWTH_TICKS;
        long slow=kind==WeatherSurfaceCoatingData.Kind.GLAZE?GLAZE_MAX_GROWTH_TICKS:FROST_MAX_GROWTH_TICKS;
        double fraction=Math.clamp((intensity-minimum)/(1-minimum),0,1);
        return Math.clamp(Math.round(slow-(slow-fast)*fraction),fast,slow);
    }

    public static Transition advance(WeatherSurfaceCoatingData.Entry entry,long now,Conditions conditions,
                                     VerifiedInterval verified) {
        Objects.requireNonNull(entry,"entry");
        return advance(entry.kind(),entry.faceLayers(),entry.timing(),now,conditions,verified);
    }

    /**
     * Accrues known live time plus an exact historical interval delta. Current conditions are never extrapolated across
     * a long scheduling/load gap; callers may bridge such a gap only with verified per-face exposure.
     */
    static Transition advance(WeatherSurfaceCoatingData.Kind ownedKind,int faceLayers,
                              WeatherSurfaceCoatingData.Timing timing,long now,Conditions conditions,
                              VerifiedInterval verified) {
        Objects.requireNonNull(ownedKind,"ownedKind");Objects.requireNonNull(timing,"timing");
        Objects.requireNonNull(conditions,"conditions");Objects.requireNonNull(verified,"verified");
        if(now<0||faceLayers<=0)throw new IllegalArgumentException("invalid coating advance input");
        var exposure=verified.exposure();var liveKind=verified.complete()?null:classify(conditions);
        var verifiedKind=verified.complete()&&!exposure.isEmpty()?exposure.kind():null;
        var kind=stronger(ownedKind,stronger(liveKind,verifiedKind));
        boolean replaced=kind!=ownedKind;long progress=replaced?0:timing.faceExposureUnits();
        int layers=faceLayers,beforeLayers=faceLayers;boolean grew=false;
        long elapsed=timing.lastObservedTick()>=0&&now>=timing.lastObservedTick()
                &&now-timing.lastObservedTick()<=MAX_LIVE_CONTINUITY_GAP_TICKS?now-timing.lastObservedTick():0;
        long interval=growthTicks(kind,conditions.intensity());
        int cap=kind==WeatherSurfaceCoatingData.Kind.GLAZE?GLAZE_MAX_LAYERS:FROST_MAX_LAYERS;
        for(var face:Direction.values()) {
            int units=verified.complete()&&exposure.kind()==kind?exposure.units(face):0;
            if(!verified.complete()&&liveKind==kind&&elapsed>0&&conditions.exposed(face))
                units=Math.addExact(units,liveUnits(timing.lastObservedTick(),now,interval,
                        faceWeight(kind,face,conditions.windXMps(),conditions.windZMps())));
            int old=layers(layers,face),remainder=progress(progress,face);long total=(long)remainder+units;
            int added=(int)Math.min(Math.max(0,cap-old),total/UNITS_PER_LAYER),next=old+added;
            int nextRemainder=next==cap?0:(int)(total-added*(long)UNITS_PER_LAYER);
            if(nextRemainder>=UNITS_PER_LAYER)nextRemainder=UNITS_PER_LAYER-1;
            layers=WeatherSurfaceCoatingData.setLayers(layers,face,next);
            progress=WeatherSurfaceCoatingData.setProgress(progress,face,nextRemainder);grew|=added>0;
        }
        boolean depositing=!verified.complete()&&liveKind==kind
                ||verified.complete()&&exposure.kind()==kind&&!exposure.isEmpty();
        long warmSince=-1;
        if(!depositing&&verified.complete()) {
            long warm=verified.continuousWarmTicks();
            if(warm>0) {
                long intervalStart=Math.max(0,now-warm);
                warmSince=timing.warmSinceTick()>=0&&timing.lastObservedTick()>=0
                        &&warm>=now-timing.lastObservedTick()?timing.warmSinceTick():intervalStart;
                long steps=(now-warmSince)/thawTicks(kind);
                if(steps>0) {
                    var melted=melt(layers,progress,steps);layers=melted.layers();progress=melted.progress();
                    warmSince=Math.addExact(warmSince,Math.multiplyExact(steps,thawTicks(kind)));
                }
            }
        } else if(!depositing&&WeatherThawExposure.aboveFreezing(conditions.surfaceCelsius())) {
            boolean continuous=timing.lastObservedTick()>=0&&now>=timing.lastObservedTick()
                    &&now-timing.lastObservedTick()<=MAX_LIVE_CONTINUITY_GAP_TICKS;
            warmSince=continuous&&timing.warmSinceTick()>=0?timing.warmSinceTick():now;
            long steps=(now-warmSince)/thawTicks(kind);
            if(steps>0) {
                var melted=melt(layers,progress,steps);layers=melted.layers();progress=melted.progress();
                warmSince=Math.addExact(warmSince,Math.multiplyExact(steps,thawTicks(kind)));
            }
        }
        var nextTiming=new WeatherSurfaceCoatingData.Timing(now,warmSince,progress);
        if(layers==0)return new Transition(kind,0,nextTiming,Change.REMOVE);
        Change change=replaced?Change.REPLACE:grew?Change.GROW:layers!=beforeLayers?Change.MELT:Change.NONE;
        return new Transition(kind,layers,nextTiming,change);
    }

    static int liveUnits(long from,long to,long growthTicks,double weight) {
        if(from<0||to<from||growthTicks<1||!Double.isFinite(weight)||weight<0||weight>1)
            throw new IllegalArgumentException("invalid live coating interval");
        double rate=UNITS_PER_LAYER*weight/growthTicks;
        long before=(long)Math.floor(from*rate+1e-9),after=(long)Math.floor(to*rate+1e-9);
        return Math.toIntExact(Math.max(0,after-before));
    }

    private static WeatherSurfaceCoatingData.Kind stronger(WeatherSurfaceCoatingData.Kind a,WeatherSurfaceCoatingData.Kind b) {
        if(a==WeatherSurfaceCoatingData.Kind.GLAZE||b==WeatherSurfaceCoatingData.Kind.GLAZE)return WeatherSurfaceCoatingData.Kind.GLAZE;
        return a!=null?a:b;
    }
    private static int layers(int packed,Direction face){return packed>>>(face.get3DDataValue()*4)&0xf;}
    private static int progress(long packed,Direction face){return (int)(packed>>>(face.get3DDataValue()*10)&0x3ff);}
    private static long thawTicks(WeatherSurfaceCoatingData.Kind kind){return kind==WeatherSurfaceCoatingData.Kind.GLAZE?GLAZE_THAW_TICKS:FROST_THAW_TICKS;}
    private record Melted(int layers,long progress) {}
    private static Melted melt(int layers,long progress,long steps) {
        if(steps<=0)return new Melted(layers,progress);
        for(var face:Direction.values()) {
            int next=Math.max(0,layers(layers,face)-(int)Math.min(Integer.MAX_VALUE,steps));
            layers=WeatherSurfaceCoatingData.setLayers(layers,face,next);
            if(next==0)progress=WeatherSurfaceCoatingData.setProgress(progress,face,0);
        }
        return new Melted(layers,progress);
    }
    private WeatherSurfaceCoatingPolicy() {}
}
