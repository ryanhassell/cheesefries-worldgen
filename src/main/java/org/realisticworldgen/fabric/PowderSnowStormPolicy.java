package org.realisticworldgen.fabric;

import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.WeatherEventState;

import java.util.ArrayList;
import java.util.List;

/** Pure cold/wind gate and elapsed-weather target for layered powder snow. */
final class PowderSnowStormPolicy {
    static final double MAX_TEMPERATURE_C=-6,MIN_WIND_MPS=18,MIN_INTENSITY=.65;
    static final int MAX_TOTAL_LAYERS=24,COMMAND_TICKS_PER_LAYER=40;
    /** Loose powder lasts longer than an ordinary surface layer but starts melting at the first positive warmth. */
    static final double MELT_POSITIVE_CELSIUS_TICKS_PER_LAYER=800;
    private PowderSnowStormPolicy() {}

    static boolean suitable(WeatherEventState event,double temperatureC) {
        if(event==null||!Double.isFinite(temperatureC)||temperatureC>MAX_TEMPERATURE_C
                ||event.intensity()<MIN_INTENSITY||event.windMetresPerSecond()<MIN_WIND_MPS)return false;
        return event.kind()==WeatherEventState.Kind.BLIZZARD||event.kind()==WeatherEventState.Kind.THUNDERSNOW;
    }

    /** Uniform blanket with only the fractional layer distributed deterministically between columns. */
    static int naturalLayers(double intradaySnowSweMm,long position,long salt) {
        if(!Double.isFinite(intradaySnowSweMm)||intradaySnowSweMm<0)throw new IllegalArgumentException("invalid powder snowfall");
        double exact=Math.min(MAX_TOTAL_LAYERS,intradaySnowSweMm/SurfaceStormSnowVisualPolicy.FRESH_SNOW_DENSITY_KG_M3
                /SurfaceStormSnowVisualPolicy.METRES_PER_LAYER);
        int complete=(int)Math.floor(exact);
        return Math.min(MAX_TOTAL_LAYERS,complete+(unit(position,salt^0x504f57444552L)<exact-complete?1:0));
    }

    static int commandedLayers(double intensity,long elapsedTicks) {
        if(!Double.isFinite(intensity)||intensity<0||intensity>1||elapsedTicks<0)
            throw new IllegalArgumentException("invalid powder command");
        if(intensity==0)return 0;
        return Math.max(1,commandedLayersFromExposure(elapsedTicks*intensity));
    }
    static int commandedLayersFromExposure(double intensityTicks) {
        if(!Double.isFinite(intensityTicks)||intensityTicks<0)throw new IllegalArgumentException("invalid powder command exposure");
        if(intensityTicks==0)return 0;
        return Math.min(MAX_TOTAL_LAYERS,1+(int)Math.floor(intensityTicks/COMMAND_TICKS_PER_LAYER));
    }
    static double commandUnitsFromExposure(double intensityTicks) {
        if(!Double.isFinite(intensityTicks)||intensityTicks<0)throw new IllegalArgumentException("invalid powder command exposure");
        return intensityTicks==0?0:Math.min((double)MAX_TOTAL_LAYERS*COMMAND_TICKS_PER_LAYER,
                COMMAND_TICKS_PER_LAYER+intensityTicks);
    }
    static double addCommandExposure(double commandUnits,double intensityTicks) {
        if(!Double.isFinite(commandUnits)||commandUnits<0
                ||commandUnits>(double)MAX_TOTAL_LAYERS*COMMAND_TICKS_PER_LAYER
                ||!Double.isFinite(intensityTicks)||intensityTicks<0)
            throw new IllegalArgumentException("invalid powder command chronology");
        if(intensityTicks==0)return commandUnits;
        double seeded=commandUnits==0?COMMAND_TICKS_PER_LAYER:commandUnits;
        return Math.min((double)MAX_TOTAL_LAYERS*COMMAND_TICKS_PER_LAYER,seeded+intensityTicks);
    }
    static double meltCommandUnits(double commandUnits,double positiveCelsiusTicks) {
        if(!Double.isFinite(commandUnits)||commandUnits<0
                ||commandUnits>(double)MAX_TOTAL_LAYERS*COMMAND_TICKS_PER_LAYER
                ||!Double.isFinite(positiveCelsiusTicks)||positiveCelsiusTicks<0)
            throw new IllegalArgumentException("invalid powder command melt exposure");
        double melted=positiveCelsiusTicks*COMMAND_TICKS_PER_LAYER/MELT_POSITIVE_CELSIUS_TICKS_PER_LAYER;
        return Math.max(0,commandUnits-melted);
    }
    static int commandedLayersFromUnits(double commandUnits) {
        if(!Double.isFinite(commandUnits)||commandUnits<0
                ||commandUnits>(double)MAX_TOTAL_LAYERS*COMMAND_TICKS_PER_LAYER)
            throw new IllegalArgumentException("invalid powder command units");
        return Math.min(MAX_TOTAL_LAYERS,(int)Math.floor(commandUnits/COMMAND_TICKS_PER_LAYER+1e-12));
    }
    static int target(int existing,int natural,int commanded) {
        if(existing<0||existing>MAX_TOTAL_LAYERS||natural<0||natural>MAX_TOTAL_LAYERS
                ||commanded<0||commanded>MAX_TOTAL_LAYERS)throw new IllegalArgumentException("invalid powder target");
        return Math.max(existing,Math.max(natural,commanded));
    }
    static List<Integer> segments(int totalLayers,int stackOffset) {
        return segments(totalLayers,stackOffset,stackOffset==2?16:8);
    }
    static List<Integer> segments(int totalLayers,int stackOffset,int firstCapacity) {
        if(totalLayers<1||totalLayers>MAX_TOTAL_LAYERS||stackOffset<1||stackOffset>2)
            throw new IllegalArgumentException("invalid powder column geometry");
        if(firstCapacity<1||firstCapacity>16)throw new IllegalArgumentException("invalid powder base capacity");
        var result=new ArrayList<Integer>(4);int remaining=totalLayers;
        result.add(Math.min(firstCapacity,remaining));remaining-=result.getFirst();
        while(remaining>0){result.add(Math.min(8,remaining));remaining-=result.getLast();}
        return List.copyOf(result);
    }
    private static double unit(long position,long salt){return (Noise.mix(position^salt)>>>11)*0x1.0p-53;}
}
