package org.realisticworldgen.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.Identifier;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.nio.ByteBuffer;
import java.io.*;
import java.util.Collections;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import org.realisticworldgen.planet.SurfaceRiverStage;

/** Dormant durable staging owner. A codec reload is required before any absolute block effect may be attempted. */
final class SurfaceRiverFloodEffectSavedData extends SavedData {
    private record Raw(int schema,Optional<ByteBuffer> effect,long appliedIdentity,Optional<ByteBuffer> playerTombstones) {}
    private static final Codec<Raw> RAW=RecordCodecBuilder.create(i->i.group(
            Codec.INT.fieldOf("schema").forGetter(Raw::schema),Codec.BYTE_BUFFER.optionalFieldOf("effect").forGetter(Raw::effect),
            Codec.LONG.optionalFieldOf("applied_identity",0L).forGetter(Raw::appliedIdentity),
            Codec.BYTE_BUFFER.optionalFieldOf("player_tombstones").forGetter(Raw::playerTombstones)).apply(i,Raw::new));
    static final Codec<SurfaceRiverFloodEffectSavedData> CODEC=RAW.flatXmap(SurfaceRiverFloodEffectSavedData::decode,
            data->DataResult.success(data.raw()));
    static final SavedDataType<SurfaceRiverFloodEffectSavedData> TYPE=new SavedDataType<>(
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"surface_river_flood_effect"),
            SurfaceRiverFloodEffectSavedData::new,CODEC,DataFixTypes.LEVEL);
    record InMemoryApplication(long effectIdentity,boolean absoluteCompareAndSet) {
        InMemoryApplication {if(effectIdentity==0||!absoluteCompareAndSet)throw new IllegalArgumentException("invalid flood application");}
    }
    record Replay(SurfaceRiverFloodBlockEffect.Intent effect,Set<SurfaceRiverStage.Cell> playerTombstones) {
        Replay {if(effect==null||playerTombstones==null)throw new IllegalArgumentException("invalid flood replay");
            playerTombstones=Collections.unmodifiableSet(new TreeSet<>(playerTombstones));}
    }
    record PlayerRemovalPermit(long effectIdentity,SurfaceRiverStage.Cell cell,boolean persistedBarrier) {
        PlayerRemovalPermit {if(effectIdentity==0||cell==null||!persistedBarrier)throw new IllegalArgumentException("invalid player flood removal permit");}
    }
    enum PlayerRemovalState {UNOWNED,STAGED,WAITING_FOR_RELOAD,PERMITTED}
    private SurfaceRiverFloodBlockEffect.Intent effect;private long appliedIdentity;private boolean decoded;
    private final Set<SurfaceRiverStage.Cell> playerTombstones=new TreeSet<>();

    void stage(SurfaceRiverFloodBlockEffect.Intent next) {
        if(next==null||effect!=null)throw new IllegalArgumentException("flood effect staging already occupied");
        effect=next;appliedIdentity=0;decoded=false;setDirty();
    }
    SurfaceRiverFloodBlockEffect.Intent ready(SurfaceRiverFloodProjectionIntent.View view) {
        if(!playerTombstones.isEmpty())throw new IllegalArgumentException("flood replay must include player tombstones");
        return replay(view).effect();
    }
    Replay replay(SurfaceRiverFloodProjectionIntent.View view) {
        if(!decoded||effect==null||view==null||effect.routeIntentIdentity()!=view.routeIntentIdentity()
                ||effect.projectionIdentity()!=view.identity()||effect.throughTick()!=view.throughTick()
                ||effect.riverFingerprint()!=view.riverFingerprint())
            throw new IllegalArgumentException("flood block effect lacks exact decoded projection authority");
        return new Replay(effect,playerTombstones);
    }
    private boolean ownsMarker(SurfaceRiverStage.Cell cell) {
        // Ownership describes the bank after recession. A queued removal can still be present in the chunk.
        return effect.remove().contains(cell)
                ||effect.ownership().values().stream().anyMatch(owner->owner.generated().contains(cell));
    }
    /** Stages provenance before the player's bucket/break/removal is allowed to change the marker block. */
    void stagePlayerRemoval(long effectIdentity,SurfaceRiverStage.Cell cell) {
        if(!decoded||effect==null||effect.identity()!=effectIdentity||cell==null
                ||!ownsMarker(cell)
                ||playerTombstones.size()>=SurfaceRiverFloodProjectionIntent.MAX_PROJECTED_CELLS)
            throw new IllegalArgumentException("player flood removal lacks generated ownership");
        playerTombstones.add(cell);decoded=false;setDirty();
    }
    PlayerRemovalPermit permitPlayerRemoval(long effectIdentity,SurfaceRiverStage.Cell cell) {
        if(!decoded||effect==null||effect.identity()!=effectIdentity||!playerTombstones.contains(cell))
            throw new IllegalArgumentException("player flood removal lacks decoded tombstone");
        return new PlayerRemovalPermit(effectIdentity,cell,true);
    }
    PlayerRemovalState requestPlayerRemoval(SurfaceRiverStage.Cell cell) {
        if(cell==null)throw new IllegalArgumentException("missing player flood removal cell");
        if(effect==null||!ownsMarker(cell))
            return PlayerRemovalState.UNOWNED;
        if(playerTombstones.contains(cell))return decoded?PlayerRemovalState.PERMITTED:PlayerRemovalState.WAITING_FOR_RELOAD;
        if(!decoded||playerTombstones.size()>=SurfaceRiverFloodProjectionIntent.MAX_PROJECTED_CELLS)
            return PlayerRemovalState.WAITING_FOR_RELOAD;
        stagePlayerRemoval(effect.identity(),cell);return PlayerRemovalState.STAGED;
    }
    void acknowledgeInMemory(InMemoryApplication application) {
        if(effect==null||application==null||application.effectIdentity()!=effect.identity())
            throw new IllegalArgumentException("flood application differs from staged effect");
        appliedIdentity=effect.identity();setDirty();
    }
    /** Historical acknowledgement only; callers must still replay {@link #ready} after every reload. */
    boolean applicationAcknowledged(){return effect!=null&&appliedIdentity==effect.identity();}
    private Raw raw(){return new Raw(2,Optional.ofNullable(effect).map(value->ByteBuffer.wrap(
            SurfaceRiverFloodBlockEffect.encode(value)).asReadOnlyBuffer()),appliedIdentity,
            playerTombstones.isEmpty()?Optional.empty():Optional.of(ByteBuffer.wrap(encodeCells(playerTombstones)).asReadOnlyBuffer()));}
    private static DataResult<SurfaceRiverFloodEffectSavedData> decode(Raw raw) {
        try {
            if(raw.schema()<1||raw.schema()>2)throw new IllegalArgumentException("unsupported surface-river flood effect schema");
            if(raw.schema()==1&&raw.playerTombstones().isPresent())throw new IllegalArgumentException("old flood schema carries tombstones");
            var data=new SurfaceRiverFloodEffectSavedData();
            if(raw.effect().isPresent()){var buffer=raw.effect().orElseThrow().duplicate();byte[] bytes=new byte[buffer.remaining()];
                buffer.get(bytes);data.effect=SurfaceRiverFloodBlockEffect.decode(bytes);}
            if(raw.appliedIdentity()!=0&&(data.effect==null||raw.appliedIdentity()!=data.effect.identity()))
                throw new IllegalArgumentException("flood application acknowledgement lacks exact effect");
            if(raw.playerTombstones().isPresent()) {var buffer=raw.playerTombstones().orElseThrow().duplicate();
                if(buffer.remaining()>12*SurfaceRiverFloodProjectionIntent.MAX_PROJECTED_CELLS+4)
                    throw new IllegalArgumentException("flood tombstones exceed byte bound");
                byte[] bytes=new byte[buffer.remaining()];buffer.get(bytes);data.playerTombstones.addAll(decodeCells(bytes));}
            if(data.effect==null&&!data.playerTombstones.isEmpty())throw new IllegalArgumentException("flood tombstones lack effect");
            data.appliedIdentity=raw.appliedIdentity();data.decoded=true;return DataResult.success(data);
        } catch(IllegalArgumentException e){return DataResult.error(()->"invalid surface-river flood effect: "+e.getMessage());}
    }
    private static byte[] encodeCells(Set<SurfaceRiverStage.Cell> cells) {
        try {var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);out.writeInt(cells.size());
            for(var cell:cells){out.writeInt(cell.x());out.writeInt(cell.y());out.writeInt(cell.z());}out.flush();return bytes.toByteArray();}
        catch(IOException impossible){throw new IllegalStateException(impossible);}
    }
    private static Set<SurfaceRiverStage.Cell> decodeCells(byte[] bytes) {
        try {var in=new DataInputStream(new ByteArrayInputStream(bytes));int count=in.readInt();
            if(count<0||count>SurfaceRiverFloodProjectionIntent.MAX_PROJECTED_CELLS||bytes.length!=4+12*count)
                throw new IllegalArgumentException("invalid flood tombstone count");
            var cells=new TreeSet<SurfaceRiverStage.Cell>();for(int i=0;i<count;i++)
                if(!cells.add(new SurfaceRiverStage.Cell(in.readInt(),in.readInt(),in.readInt())))
                    throw new IllegalArgumentException("duplicate flood tombstone");return cells;
        }catch(IOException e){throw new IllegalArgumentException("truncated flood tombstones",e);}
    }
}
