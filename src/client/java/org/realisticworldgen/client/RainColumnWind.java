package org.realisticworldgen.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.state.level.WeatherRenderState;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/** Frame-local wind and pure top-vertex shear for vanilla rain columns. */
public final class RainColumnWind {
    private static final double MAX_SLOPE=1.1,MAX_OFFSET=12;
    private static final Map<WeatherRenderState,Frame> FRAMES=Collections.synchronizedMap(new WeakHashMap<>());
    public record Wind(double x,double z) {}
    public record Offset(float x,float z) {}
    private record Frame(ClientLevel level,Wind wind) {}
    private RainColumnWind() {}

    /** Binds a fresh packet wind to the render state built from that same client level. */
    public static void capture(ClientLevel level,WeatherRenderState state) {
        var wind=LocalWeatherView.wind(level);
        if(wind==null)FRAMES.remove(state);
        else FRAMES.put(state,new Frame(level,new Wind(wind.x(),wind.z())));
    }

    /**
     * A render state receives one preparation. Consuming the sample prevents a recycled state from retaining an old
     * wind when no new extraction ran (for example while levels or render pipelines are changing).
     */
    public static Wind take(WeatherRenderState state) {
        var frame=FRAMES.remove(state);
        if(frame==null)return null;
        if(frame.level()!=null&&(Minecraft.getInstance().level!=frame.level()
                ||!LocalWeatherView.hasAuthoritativeSample(frame.level())))return null;
        return frame.wind();
    }

    static void remember(WeatherRenderState state,Wind wind) {
        if(wind==null)FRAMES.remove(state);else FRAMES.put(state,new Frame(null,wind));
    }

    /**
     * The column bottom remains on the roof/ground selected by vanilla. Its top moves upwind, so reading the textured
     * quad from top to bottom follows the packet's downwind direction. Only the column's world-space height controls
     * the shear; translating the camera cannot change its slope and a column below the camera still leans.
     */
    public static Offset top(double windX,double windZ,int topY,int bottomY) {
        double height=(double)topY-bottomY;
        if(height<=0||!Double.isFinite(height))return new Offset(0,0);
        var drift=LocalPrecipitationWind.rain(windX,windZ);
        double fall=-LocalPrecipitationWind.rainFall(.5),length=Math.hypot(drift.x(),drift.z());
        if(length<1e-9)return new Offset(0,0);
        double slope=Math.min(MAX_SLOPE,length/fall),distance=Math.min(MAX_OFFSET,height*slope);
        return new Offset((float)(-drift.x()/length*distance),(float)(-drift.z()/length*distance));
    }

    /** {@link #top(double,double,int,int)} for the live atmosphere: lean from the sample wind (blocks per tick, up to 45 m/s),
     *  streak angle capped at 60 degrees from the vertical. Legacy callers pass false and get the old shear exactly. */
    public static Offset top(double windX,double windZ,int topY,int bottomY,boolean atmosphere) {
        if(!atmosphere)return top(windX,windZ,topY,bottomY);
        double height=(double)topY-bottomY;
        if(height<=0||!Double.isFinite(height))return new Offset(0,0);
        double fall=-LocalPrecipitationWind.rainFall(.5);
        var drift=AtmospherePrecipitation.lean(windX,windZ,fall);
        double length=Math.hypot(drift.x(),drift.z());
        if(length<1e-9)return new Offset(0,0);
        double distance=Math.min(AtmospherePrecipitation.MAX_COLUMN_OFFSET,height*length/fall);
        return new Offset((float)(-drift.x()/length*distance),(float)(-drift.z()/length*distance));
    }
}
