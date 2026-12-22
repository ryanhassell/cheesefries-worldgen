package org.realisticworldgen.fabric;

import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.SeasonalTemperature;

import java.util.Locale;

/** Pure temperature conversion and bounded analog-dial policy for the thermometer block. */
public final class ThermometerReading {
    public static final double MIN_CELSIUS=-40,MAX_CELSIUS=60;
    public static final int LEVELS=11,MIN_LEVEL=0,MAX_LEVEL=LEVELS-1;
    /** Approximate conversion for vanilla's biome-temperature scale: snowy 0 -> -5 C, plains .8 -> 15 C. */
    static final double VANILLA_CELSIUS_PER_UNIT=25,VANILLA_ZERO_CELSIUS=-5,VANILLA_LAPSE_C_PER_BLOCK=.0065;

    public enum Source {PLANET,VANILLA,UNAVAILABLE}
    public record Reading(Source source,double celsius,int level) {
        public Reading {
            if(source==null||level<MIN_LEVEL||level>MAX_LEVEL
                    ||source==Source.UNAVAILABLE!=!Double.isFinite(celsius))
                throw new IllegalArgumentException("invalid thermometer reading");
        }
        public boolean available(){return source!=Source.UNAVAILABLE;}
        /** Four degrees per comparator step. Floor before shifting so even a small frost reads below five. */
        public int signal() {
            if(!available())return 0;
            int degrees=(int)Math.floor(Math.clamp(celsius,-20.0,40.0));
            return (degrees+20)/4;
        }
        public String formattedCelsius(){return available()?String.format(Locale.ROOT,"%.1f",celsius):"";}
    }

    private ThermometerReading() {}

    public static Reading of(Source source,double celsius) {
        if(source==null||source==Source.UNAVAILABLE||!Double.isFinite(celsius))
            throw new IllegalArgumentException("available thermometer reading required");
        return new Reading(source,celsius,level(celsius));
    }
    public static Reading unavailable(){return new Reading(Source.UNAVAILABLE,Double.NaN,5);}

    /** Eleven visible marks at -40,-30,...,60 C; values beyond the dial clamp to its end stops. */
    public static int level(double celsius) {
        if(!Double.isFinite(celsius))throw new IllegalArgumentException("finite thermometer temperature required");
        double clamped=Math.clamp(celsius,MIN_CELSIUS,MAX_CELSIUS);
        return Math.clamp((int)Math.round((clamped-MIN_CELSIUS)/10),MIN_LEVEL,MAX_LEVEL);
    }
    public static double indicatedCelsius(int level) {
        if(level<MIN_LEVEL||level>MAX_LEVEL)throw new IllegalArgumentException("invalid thermometer dial level");
        return MIN_CELSIUS+level*10;
    }

    /** The model's base air temperature already uses sea level over submerged terrain.
     *  Count air above the waterline, never the water depth. Keep signed offsets below ground. */
    public static double elevationAboveClimate(PlanetModel model,int cell,int blockY) {
        return elevationAboveClimate(model.height(cell),model.config.seaLevel(),blockY);
    }

    static double elevationAboveClimate(float terrainY,int seaLevel,int blockY) {
        if(terrainY<seaLevel&&blockY>terrainY)return Math.max(0,blockY-seaLevel);
        return blockY-terrainY;
    }

    /** Uses the same coarse-cell elevation lapse already used by live snow and weather cover. */
    public static double planetAirCelsius(double coarseCellAirCelsius,double elevationAboveModel) {
        if(!Double.isFinite(coarseCellAirCelsius)||!Double.isFinite(elevationAboveModel))
            throw new IllegalArgumentException("invalid planet thermometer inputs");
        return coarseCellAirCelsius-elevationAboveModel*PlanetModel.LAPSE_PER_METRE
                *SeasonalTemperature.CELSIUS_PER_MODEL_UNIT;
    }

    /** Vanilla fallback from biome climate, with only a conventional altitude lapse above sea level. */
    public static double vanillaAirCelsius(double biomeTemperature,int blockY) {
        if(!Double.isFinite(biomeTemperature))throw new IllegalArgumentException("invalid vanilla biome temperature");
        return biomeTemperature*VANILLA_CELSIUS_PER_UNIT+VANILLA_ZERO_CELSIUS
                -Math.max(0,blockY-63)*VANILLA_LAPSE_C_PER_BLOCK;
    }
}
