package org.realisticworldgen.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.Identifier;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Persisted visual-only snow floors created by explicit storm commands; this ledger owns no water mass. */
public final class SurfaceStormSnowSavedData extends SavedData {
    static final int SCHEMA=1;
    record Marker(int cell,int layers) {
        Marker {if(cell<0||layers<1||layers>8)throw new IllegalArgumentException("invalid storm snow marker");}
    }
    private record RawMarker(long position,int cell,int layers) {}
    private record Raw(int schema,boolean initialized,long modelFingerprint,List<RawMarker> markers) {}
    private static final Codec<RawMarker> MARKER_CODEC=RecordCodecBuilder.create(i->i.group(
            Codec.LONG.fieldOf("position").forGetter(RawMarker::position),
            Codec.INT.fieldOf("cell").forGetter(RawMarker::cell),
            Codec.INT.fieldOf("layers").forGetter(RawMarker::layers)).apply(i,RawMarker::new));
    private static final Codec<Raw> RAW_CODEC=RecordCodecBuilder.create(i->i.group(
            Codec.INT.fieldOf("schema").forGetter(Raw::schema),
            Codec.BOOL.fieldOf("initialized").forGetter(Raw::initialized),
            Codec.LONG.fieldOf("model_fingerprint").forGetter(Raw::modelFingerprint),
            MARKER_CODEC.listOf().fieldOf("markers").forGetter(Raw::markers)).apply(i,Raw::new));
    static final Codec<SurfaceStormSnowSavedData> CODEC=RAW_CODEC.flatXmap(SurfaceStormSnowSavedData::decode,
            data->DataResult.success(data.raw()));
    static final SavedDataType<SurfaceStormSnowSavedData> TYPE=new SavedDataType<>(
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"surface_storm_snow"),
            SurfaceStormSnowSavedData::new,CODEC,DataFixTypes.LEVEL);

    private boolean initialized;
    private long modelFingerprint;
    private final LinkedHashMap<Long,Marker> markers=new LinkedHashMap<>();

    public SurfaceStormSnowSavedData() {}
    private SurfaceStormSnowSavedData(long modelFingerprint,Map<Long,Marker> markers) {
        initialized=true;this.modelFingerprint=modelFingerprint;this.markers.putAll(markers);
    }
    boolean compatible(long fingerprint){return !initialized||modelFingerprint==fingerprint;}
    boolean hasMarkers(){return !markers.isEmpty();}
    int floor(long fingerprint,int cell,long position) {
        if(!initialized||modelFingerprint!=fingerprint)return 0;
        var marker=markers.get(position);return marker!=null&&marker.cell()==cell?marker.layers():0;
    }
    boolean record(long fingerprint,int cell,long position,int layers) {
        if(cell<0||layers<1||layers>8)throw new IllegalArgumentException("invalid storm snow floor");
        if(!initialized){initialized=true;modelFingerprint=fingerprint;}
        if(modelFingerprint!=fingerprint)return false;
        var before=markers.get(position);if(before!=null&&before.cell()==cell&&before.layers()>=layers)return true;
        markers.put(position,new Marker(cell,Math.max(layers,before==null?0:before.layers())));setDirty();return true;
    }
    void retire(long position) {if(markers.remove(position)!=null)setDirty();}
    Map<Long,Marker> markers(){return Map.copyOf(markers);}

    private Raw raw() {
        return new Raw(SCHEMA,initialized,initialized?modelFingerprint:0,markers.entrySet().stream()
                .sorted(Map.Entry.comparingByKey()).map(e->new RawMarker(e.getKey(),e.getValue().cell(),e.getValue().layers())).toList());
    }
    private static DataResult<SurfaceStormSnowSavedData> decode(Raw raw) {
        try {
            if(raw.schema()!=SCHEMA)return DataResult.error(()->"unsupported surface storm snow schema "+raw.schema());
            if(!raw.initialized()) {
                if(raw.modelFingerprint()!=0||!raw.markers().isEmpty())throw new IllegalArgumentException("uninitialized storm snow carries state");
                return DataResult.success(new SurfaceStormSnowSavedData());
            }
            var markers=new LinkedHashMap<Long,Marker>();
            for(var marker:raw.markers())if(markers.putIfAbsent(marker.position(),new Marker(marker.cell(),marker.layers()))!=null)
                throw new IllegalArgumentException("duplicate storm snow position "+marker.position());
            return DataResult.success(new SurfaceStormSnowSavedData(raw.modelFingerprint(),markers));
        } catch(IllegalArgumentException invalid) {
            return DataResult.error(()->"invalid surface storm snow data: "+invalid.getMessage());
        }
    }
}
