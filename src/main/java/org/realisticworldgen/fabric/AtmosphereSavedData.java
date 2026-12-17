package org.realisticworldgen.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.Identifier;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.nio.ByteBuffer;
import java.util.Optional;

/**
 * The atmosphere's saved data (ATMOSPHERE-DESIGN 3.7, task T25): one {@code SavedData} per planet level,
 * {@code realistic_worldgen:atmosphere_v1}, holding one byte payload written by {@code AtmosCodec} (T20) on the atmosphere
 * worker from the committed state, and handed to this object on the server thread.
 *
 * <p>The payload is opaque here: its magic, schema, CRC32 and source identity are checked by {@code AtmosCodec.decode} on
 * the worker, which re-spins from climatology with one WARN on any failure. This wrapper never refuses a file: an NBT
 * record with an unknown wrapper schema, or without a payload, reads as "no payload" (and {@link #discarded()} says why),
 * so a bad file can never stop a world from loading.
 *
 * <p>Wire form (confirmed on the 26.3 jars with {@code javap}: DataFixerUpper's {@code Codec.BYTE_BUFFER} is a
 * {@code PrimitiveCodec<ByteBuffer>}, and {@code NbtOps.createByteList(ByteBuffer)} / {@code getByteBuffer(Tag)} map it to
 * an NBT byte array): {@code {schema: int, payload: byte[]}}, the payload absent when there is none.
 */
public final class AtmosphereSavedData extends SavedData {
    /** The wrapper's own schema (the payload carries the codec's schema separately). */
    public static final int SCHEMA = 1;

    private record Raw(int schema, Optional<ByteBuffer> payload) {}

    private static final Codec<Raw> RAW_CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.INT.optionalFieldOf("schema", 0).forGetter(Raw::schema),
            Codec.BYTE_BUFFER.optionalFieldOf("payload").forGetter(Raw::payload)
    ).apply(i, Raw::new));

    public static final Codec<AtmosphereSavedData> CODEC =
            RAW_CODEC.flatXmap(raw -> DataResult.success(fromRaw(raw)), data -> DataResult.success(data.raw()));

    public static final SavedDataType<AtmosphereSavedData> TYPE = new SavedDataType<>(
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "atmosphere_v1"), AtmosphereSavedData::new, CODEC,
            DataFixTypes.LEVEL);

    /** The payload, owned by this object; null when there is none. */
    private byte[] payload;
    /** Why a stored payload was not taken on load ("" when none was refused). */
    private String discarded = "";

    public AtmosphereSavedData() {}

    /** Whether a payload is held. */
    public boolean hasPayload() {
        return payload != null;
    }

    /**
     * The payload, or null. The array is this object's own: callers read it and must not change it (the service hands it
     * to the codec, which only reads).
     */
    public byte[] payload() {
        return payload;
    }

    /** Payload size in bytes (0 when none). */
    public int payloadBytes() {
        return payload == null ? 0 : payload.length;
    }

    /**
     * Replaces the payload with {@code bytes} (taken as is; the caller hands over a fresh array and keeps no reference) and
     * marks the data dirty so the next world save writes it. A null clears the payload.
     */
    public void setPayload(byte[] bytes) {
        payload = bytes;
        discarded = "";
        setDirty();
    }

    /** Why the stored record held no usable payload on load: an unknown wrapper schema. "" otherwise. */
    public String discarded() {
        return discarded;
    }

    private Raw raw() {
        return new Raw(SCHEMA, payload == null ? Optional.empty() : Optional.of(ByteBuffer.wrap(payload)));
    }

    private static AtmosphereSavedData fromRaw(Raw raw) {
        AtmosphereSavedData data = new AtmosphereSavedData();
        if (raw.schema() != SCHEMA) {
            data.discarded = "unknown atmosphere wrapper schema " + raw.schema();
            return data;
        }
        raw.payload().ifPresent(buffer -> {
            ByteBuffer b = buffer.duplicate();
            byte[] bytes = new byte[b.remaining()];
            b.get(bytes);
            data.payload = bytes;
        });
        return data;
    }
}
