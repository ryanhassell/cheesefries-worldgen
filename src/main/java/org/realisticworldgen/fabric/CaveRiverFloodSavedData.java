package org.realisticworldgen.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.Identifier;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import org.realisticworldgen.planet.CaveRiverFloodJournal;
import org.realisticworldgen.planet.CaveRiverFloodRuntime;
import org.realisticworldgen.planet.CaveRiverFloodState;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Persistence schema only for cave-river weather coverage and routed storage. Runtime registration is separate. */
public final class CaveRiverFloodSavedData extends SavedData {
    public static final int SCHEMA=2;

    private record RawRun(long startTick,long endTick,int rainQ) {}
    private record RawReach(long reachId,double storage,long lastCanonicalTick) {}
    private record RawHead(int head,List<RawRun> runs) {}
    private record Raw(int schema,List<RawHead> weather,List<RawReach> reaches) {}

    private static final Codec<RawRun> RUN_CODEC=RecordCodecBuilder.create(i->i.group(
            Codec.LONG.fieldOf("start_tick").forGetter(RawRun::startTick),
            Codec.LONG.fieldOf("end_tick").forGetter(RawRun::endTick),
            Codec.INT.fieldOf("rain_q").forGetter(RawRun::rainQ)
    ).apply(i,RawRun::new));
    private static final Codec<RawHead> HEAD_CODEC=RecordCodecBuilder.create(i->i.group(
            Codec.INT.fieldOf("head").forGetter(RawHead::head),
            RUN_CODEC.listOf().fieldOf("runs").forGetter(RawHead::runs)
    ).apply(i,RawHead::new));
    private static final Codec<RawReach> REACH_CODEC=RecordCodecBuilder.create(i->i.group(
            Codec.LONG.fieldOf("id").forGetter(RawReach::reachId),
            Codec.DOUBLE.fieldOf("storage").forGetter(RawReach::storage),
            Codec.LONG.fieldOf("last_tick").forGetter(RawReach::lastCanonicalTick)
    ).apply(i,RawReach::new));
    private static final Codec<Raw> RAW_CODEC=RecordCodecBuilder.create(i->i.group(
            Codec.INT.fieldOf("schema").forGetter(Raw::schema),
            HEAD_CODEC.listOf().fieldOf("weather").forGetter(Raw::weather),
            REACH_CODEC.listOf().fieldOf("reaches").forGetter(Raw::reaches)
    ).apply(i,Raw::new));

    public static final Codec<CaveRiverFloodSavedData> CODEC=RAW_CODEC.flatXmap(CaveRiverFloodSavedData::decode,
            data->DataResult.success(data.raw()));
    public static final SavedDataType<CaveRiverFloodSavedData> TYPE=new SavedDataType<>(
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"cave_river_flood"),
            CaveRiverFloodSavedData::new,CODEC,DataFixTypes.LEVEL);

    private CaveRiverFloodRuntime.Persisted state=CaveRiverFloodRuntime.Persisted.empty();

    public CaveRiverFloodRuntime.Persisted runtimeState(){return state;}

    public void setRuntimeState(CaveRiverFloodRuntime.Persisted next) {
        if(next==null)throw new IllegalArgumentException("missing cave-river runtime state");
        if(!next.equals(state)) {
            state=next;
            setDirty();
        }
    }

    private Raw raw() {
        var weather=state.journals().entrySet().stream().sorted(Map.Entry.comparingByKey())
                .map(entry->new RawHead(entry.getKey(),entry.getValue().runs().stream()
                        .map(run->new RawRun(run.startTick(),run.endTick(),run.rainQ())).toList())).toList();
        var reaches=state.reaches().entrySet().stream().sorted(Map.Entry.comparingByKey())
                .map(entry->new RawReach(entry.getKey(),entry.getValue().storage(),
                        entry.getValue().lastAdvancedTick())).toList();
        return new Raw(SCHEMA,weather,reaches);
    }

    private static DataResult<CaveRiverFloodSavedData> decode(Raw raw) {
        try {
            if(raw.schema()!=SCHEMA)return DataResult.error(()->"unsupported cave-river flood schema "+raw.schema());
            var weather=new LinkedHashMap<Integer,CaveRiverFloodJournal.Journal>();
            for(var head:raw.weather()) {
                var runs=head.runs().stream().map(r->new CaveRiverFloodJournal.Run(r.startTick(),r.endTick(),r.rainQ())).toList();
                if(weather.put(head.head(),new CaveRiverFloodJournal.Journal(runs))!=null)
                    throw new IllegalArgumentException("duplicate cave-river head "+head.head());
            }
            var reaches=new LinkedHashMap<Long,CaveRiverFloodState.ReachState>();
            for(var reach:raw.reaches()) {
                if(reaches.put(reach.reachId(),new CaveRiverFloodState.ReachState(
                        reach.storage(),reach.lastCanonicalTick()))!=null)
                    throw new IllegalArgumentException("duplicate cave-river reach "+reach.reachId());
            }
            var data=new CaveRiverFloodSavedData();
            data.state=new CaveRiverFloodRuntime.Persisted(weather,reaches);
            return DataResult.success(data);
        } catch(IllegalArgumentException e) {
            return DataResult.error(()->"invalid cave-river flood data: "+e.getMessage());
        }
    }
}
