package org.realisticworldgen.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.Identifier;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import org.realisticworldgen.planet.WeatherClock;

/** Durable per-level state for the server-owned physical-weather cursor. */
public final class WeatherClockSavedData extends SavedData {
    public static final int SCHEMA=1;

    private record Raw(int schema,boolean initialized,long policyId,long worldInstanceId,long dimensionInstanceId,
                       long modelFingerprint,long modelGeneration,long lastObservedDayTick,long lastMonotonicGameTick,
                       long targetWeatherTick,long processedWeatherTick,long reanchors) {}

    private static final Codec<Raw> RAW_CODEC=RecordCodecBuilder.create(i->i.group(
            Codec.INT.fieldOf("schema").forGetter(Raw::schema),
            Codec.BOOL.fieldOf("initialized").forGetter(Raw::initialized),
            Codec.LONG.fieldOf("policy_id").forGetter(Raw::policyId),
            Codec.LONG.fieldOf("world_instance_id").forGetter(Raw::worldInstanceId),
            Codec.LONG.fieldOf("dimension_instance_id").forGetter(Raw::dimensionInstanceId),
            Codec.LONG.fieldOf("model_fingerprint").forGetter(Raw::modelFingerprint),
            Codec.LONG.fieldOf("model_generation").forGetter(Raw::modelGeneration),
            Codec.LONG.fieldOf("last_day_tick").forGetter(Raw::lastObservedDayTick),
            Codec.LONG.fieldOf("last_game_tick").forGetter(Raw::lastMonotonicGameTick),
            Codec.LONG.fieldOf("target_weather_tick").forGetter(Raw::targetWeatherTick),
            Codec.LONG.fieldOf("processed_weather_tick").forGetter(Raw::processedWeatherTick),
            Codec.LONG.fieldOf("reanchors").forGetter(Raw::reanchors)
    ).apply(i,Raw::new));

    public static final Codec<WeatherClockSavedData> CODEC=RAW_CODEC.flatXmap(WeatherClockSavedData::decode,
        data->DataResult.success(data.raw()));
    public static final SavedDataType<WeatherClockSavedData> TYPE=new SavedDataType<>(
        Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"weather_clock"),
        WeatherClockSavedData::new,CODEC,DataFixTypes.LEVEL);

    private WeatherClock.State state;

    public WeatherClockSavedData() {}
    private WeatherClockSavedData(WeatherClock.State state){this.state=state;}
    public boolean initialized(){return state!=null;}
    public WeatherClock.State state(){return state;}

    /** Replaces the whole validated cursor only after a successful pure clock transition. */
    public void set(WeatherClock.State state) {
        if(state==null)throw new IllegalArgumentException("missing weather clock state");
        this.state=state;setDirty();
    }

    private Raw raw() {
        if(state==null)return new Raw(SCHEMA,false,0,0,0,0,0,0,0,0,0,0);
        var source=state.source();
        return new Raw(SCHEMA,true,state.policyId(),source.worldInstanceId(),source.dimensionInstanceId(),
            source.modelFingerprint(),source.modelGeneration(),state.lastObservedDayTick(),state.lastMonotonicGameTick(),
            state.targetWeatherTick(),state.processedWeatherTick(),state.reanchors());
    }

    private static DataResult<WeatherClockSavedData> decode(Raw raw) {
        try {
            if(raw.schema()!=SCHEMA)return DataResult.error(()->"unsupported weather clock schema "+raw.schema());
            if(!raw.initialized()) {
                if(raw.policyId()!=0||raw.worldInstanceId()!=0||raw.dimensionInstanceId()!=0||raw.modelFingerprint()!=0
                        ||raw.modelGeneration()!=0||raw.lastObservedDayTick()!=0||raw.lastMonotonicGameTick()!=0
                        ||raw.targetWeatherTick()!=0||raw.processedWeatherTick()!=0||raw.reanchors()!=0)
                    throw new IllegalArgumentException("uninitialized weather clock carries state");
                return DataResult.success(new WeatherClockSavedData());
            }
            var source=new WeatherClock.Source(raw.worldInstanceId(),raw.dimensionInstanceId(),raw.modelFingerprint(),
                raw.modelGeneration());
            return DataResult.success(new WeatherClockSavedData(new WeatherClock.State(raw.policyId(),source,
                raw.lastObservedDayTick(),raw.lastMonotonicGameTick(),raw.targetWeatherTick(),
                raw.processedWeatherTick(),raw.reanchors())));
        } catch(IllegalArgumentException e) {
            return DataResult.error(()->"invalid weather clock data: "+e.getMessage());
        }
    }
}
