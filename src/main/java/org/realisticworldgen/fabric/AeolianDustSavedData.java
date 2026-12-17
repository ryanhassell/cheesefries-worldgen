package org.realisticworldgen.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.Identifier;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import org.realisticworldgen.planet.AeolianDustBridge;
import org.realisticworldgen.planet.AeolianTransport;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Durable, bounded owner of explicitly loose and airborne sediment; no live scheduler is attached yet. */
public final class AeolianDustSavedData extends SavedData {
    public static final int SCHEMA=1,MAX_TILES=64,MAX_TOTAL_CELLS=16_384,MAX_SOURCE_LENGTH=128;
    public static final double MAX_CELL_MASS_KG=1_000_000_000_000d;
    private record RawMaterial(double looseKg,double airborneKg,double erodibility) {}
    private record RawTile(long tileId,String sourceId,String wetnessSourceId,long endStep,int width,int height,
                           List<RawMaterial> cells) {}
    private record Raw(int schema,List<RawTile> tiles) {}
    private static final Codec<RawMaterial> MATERIAL_CODEC=RecordCodecBuilder.create(i->i.group(
            Codec.DOUBLE.fieldOf("loose_kg").forGetter(RawMaterial::looseKg),
            Codec.DOUBLE.fieldOf("airborne_kg").forGetter(RawMaterial::airborneKg),
            Codec.DOUBLE.fieldOf("erodibility").forGetter(RawMaterial::erodibility)
    ).apply(i,RawMaterial::new));
    private static final Codec<RawTile> TILE_CODEC=RecordCodecBuilder.create(i->i.group(
            Codec.LONG.fieldOf("tile_id").forGetter(RawTile::tileId),
            Codec.STRING.fieldOf("source_id").forGetter(RawTile::sourceId),
            Codec.STRING.fieldOf("wetness_source_id").forGetter(RawTile::wetnessSourceId),
            Codec.LONG.fieldOf("end_step").forGetter(RawTile::endStep),
            Codec.INT.fieldOf("width").forGetter(RawTile::width),
            Codec.INT.fieldOf("height").forGetter(RawTile::height),
            MATERIAL_CODEC.listOf(0,AeolianTransport.Policy.bounded().maxCells()).fieldOf("cells").forGetter(RawTile::cells)
    ).apply(i,RawTile::new));
    private static final Codec<Raw> RAW_CODEC=RecordCodecBuilder.create(i->i.group(
            Codec.INT.fieldOf("schema").forGetter(Raw::schema),
            TILE_CODEC.listOf(0,MAX_TILES).fieldOf("tiles").forGetter(Raw::tiles)
    ).apply(i,Raw::new));
    public static final Codec<AeolianDustSavedData> CODEC=RAW_CODEC.flatXmap(AeolianDustSavedData::decode,
            data->DataResult.success(data.raw()));
    public static final SavedDataType<AeolianDustSavedData> TYPE=new SavedDataType<>(
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"aeolian_dust"),
            AeolianDustSavedData::new,CODEC,DataFixTypes.LEVEL);

    private final TreeMap<Long,AeolianDustBridge.State> tiles=new TreeMap<>();
    public int tileCount(){return tiles.size();}
    public AeolianDustBridge.State state(long tileId){return tiles.get(tileId);}
    public Map<Long,AeolianDustBridge.State> tiles(){return Map.copyOf(tiles);}

    /** Tracks only a source-owned initial inventory; an occupied tile cannot be silently replaced. */
    public void track(long tileId,AeolianDustBridge.State initial) {
        validateTile(tileId,initial);
        if(tiles.containsKey(tileId))throw new IllegalArgumentException("dust tile already has an owner");
        tiles.put(tileId,initial);
        try{validateTotals(tiles);}catch(IllegalArgumentException e){tiles.remove(tileId);throw e;}
        setDirty();
    }

    /** Drops a tile that was captured under an older source id and holds no material at all, so it can be captured again
     *  (worlds saved before desert surfaces counted as a supply have empty inventories under the old id). */
    public boolean retireEmptyLegacy(long tileId,String currentPrefix) {
        var state=tiles.get(tileId);
        if(state==null||state.sourceId().startsWith(currentPrefix))return false;
        for(var cell:state.cells())if(cell.looseKg()>0||cell.airborneKg()>0)return false;
        tiles.remove(tileId);setDirty();return true;
    }

    /** Computes one exact conservative transport step from the owned inventory and matching wetness. */
    public AeolianDustBridge.Result advance(long tileId,AeolianTransport.Policy policy,
                                            AeolianDustBridge.Wetness wetness,double windX,double windZ) {
        var before=tiles.get(tileId);
        if(before==null||policy==null||wetness==null)throw new IllegalArgumentException("dust tile/forcing missing");
        var result=AeolianDustBridge.step(policy,before,wetness,windX,windZ);
        var after=result.state();validateTile(tileId,after);
        if(!before.sourceId().equals(after.sourceId())||!before.wetnessSourceId().equals(after.wetnessSourceId())
                ||before.width()!=after.width()||before.height()!=after.height()
                ||after.endStep()!=Math.addExact(before.endStep(),1))
            throw new IllegalArgumentException("dust transport does not continue the owned tile");
        double oldMass=0,newMass=0,loose=0,airborne=0;
        for(int cell=0;cell<before.cells().size();cell++) {
            var a=before.cells().get(cell);var b=after.cells().get(cell);
            if(Double.doubleToLongBits(a.erodibility())!=Double.doubleToLongBits(b.erodibility()))
                throw new IllegalArgumentException("dust erodibility changed during transport");
            oldMass+=a.looseKg()+a.airborneKg();loose+=a.looseKg();
            newMass+=b.looseKg()+b.airborneKg();airborne+=b.airborneKg();
        }
        double tolerance=Math.max(1e-9,oldMass*1e-10);
        if(!Double.isFinite(result.entrainedKg())||!Double.isFinite(result.depositedKg())
                ||!Double.isFinite(result.airborneKg())||!Double.isFinite(result.closureErrorKg())
                ||result.entrainedKg()<0||result.entrainedKg()>loose+tolerance
                ||result.depositedKg()<0||result.depositedKg()>oldMass+result.entrainedKg()+tolerance
                ||Math.abs(newMass-oldMass)>tolerance||Math.abs(result.closureErrorKg()-(newMass-oldMass))>tolerance
                ||Math.abs(result.airborneKg()-airborne)>tolerance)
            throw new IllegalArgumentException("dust transport does not close its material budget");
        tiles.put(tileId,after);setDirty();return result;
    }

    /** Skips unavailable dormant forcing without resetting or duplicating inventory; the next exact boundary still transports once. */
    public long alignDormantCursor(long tileId,long nextWetnessStep) {
        var before=tiles.get(tileId);if(before==null||nextWetnessStep<1||before.endStep()>=nextWetnessStep) return 0;
        long aligned=nextWetnessStep-1,skipped=aligned-before.endStep();
        tiles.put(tileId,new AeolianDustBridge.State(before.sourceId(),before.wetnessSourceId(),aligned,before.width(),before.height(),before.cells()));setDirty();return skipped;
    }

    /**
     * Rewrites the wetness identity of every tile captured under {@code oldId} to {@code newId}, in place: cursor, mass and
     * erodibility are untouched. Tiles under any other identity are left alone; blank or over-long ids are refused.
     * Returns how many tiles changed.
     */
    public int rebindWetness(String oldId,String newId) {
        if(oldId==null||oldId.isBlank()||newId==null||newId.isBlank()
                ||oldId.length()>MAX_SOURCE_LENGTH||newId.length()>MAX_SOURCE_LENGTH)
            throw new IllegalArgumentException("invalid dust wetness identity");
        if(oldId.equals(newId))return 0;
        int changed=0;
        for(var entry:tiles.entrySet()) {
            var s=entry.getValue();if(!s.wetnessSourceId().equals(oldId))continue;
            entry.setValue(new AeolianDustBridge.State(s.sourceId(),newId,s.endStep(),s.width(),s.height(),s.cells()));changed++;
        }
        if(changed>0)setDirty();
        return changed;
    }

    private Raw raw() {
        var out=new ArrayList<RawTile>(tiles.size());
        tiles.forEach((id,state)->out.add(new RawTile(id,state.sourceId(),state.wetnessSourceId(),
                state.endStep(),state.width(),state.height(),state.cells().stream()
                .map(c->new RawMaterial(c.looseKg(),c.airborneKg(),c.erodibility())).toList())));
        return new Raw(SCHEMA,List.copyOf(out));
    }
    private static DataResult<AeolianDustSavedData> decode(Raw raw) {
        try {
            if(raw.schema()!=SCHEMA)return DataResult.error(()->"unsupported aeolian dust schema "+raw.schema());
            var data=new AeolianDustSavedData();
            for(var tile:raw.tiles()) {
                var materials=tile.cells().stream().map(c->new AeolianDustBridge.Material(
                        c.looseKg(),c.airborneKg(),c.erodibility())).toList();
                var state=new AeolianDustBridge.State(tile.sourceId(),tile.wetnessSourceId(),tile.endStep(),
                        tile.width(),tile.height(),materials);
                validateTile(tile.tileId(),state);
                if(data.tiles.putIfAbsent(tile.tileId(),state)!=null)
                    throw new IllegalArgumentException("duplicate dust tile identity");
            }
            validateTotals(data.tiles);return DataResult.success(data);
        }catch(IllegalArgumentException e){return DataResult.error(()->"invalid aeolian dust data: "+e.getMessage());}
    }
    private static void validateTile(long id,AeolianDustBridge.State state) {
        if(id==0||state==null||state.sourceId().length()>MAX_SOURCE_LENGTH
                ||state.wetnessSourceId().length()>MAX_SOURCE_LENGTH)
            throw new IllegalArgumentException("invalid dust tile source");
        for(var cell:state.cells())if(cell.looseKg()+cell.airborneKg()>MAX_CELL_MASS_KG)
            throw new IllegalArgumentException("dust tile cell exceeds material mass bound");
    }
    private static void validateTotals(Map<Long,AeolianDustBridge.State> states) {
        if(states.size()>MAX_TILES)throw new IllegalArgumentException("too many dust tiles");
        long cells=0;var sources=new HashSet<String>();
        for(var state:states.values()) {
            cells+=state.cells().size();
            if(cells>MAX_TOTAL_CELLS||!sources.add(state.sourceId()))
                throw new IllegalArgumentException("dust tile inventory exceeds bound or repeats a source");
        }
    }
}
