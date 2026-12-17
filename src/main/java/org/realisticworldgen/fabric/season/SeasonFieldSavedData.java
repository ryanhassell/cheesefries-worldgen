package org.realisticworldgen.fabric.season;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.Identifier;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import org.realisticworldgen.fabric.RealisticWorldgen;

import java.nio.ByteBuffer;
import java.util.Optional;

/**
 * The season field of one planet level (SEASONS 4.1 persistence), id {@code realistic_worldgen:season_field_v1}. It holds one
 * opaque byte blob written by {@code SeasonFieldCodec} on the season worker (magic, schema, model fingerprint, cursor, land
 * index length, deflated arrays, CRC32) together with the cursor that blob carries. The blob is decoded, and refused with ONE
 * warning, by the service on the worker: this wrapper never refuses a file, so a bad record can never stop a world loading
 * (it reads as "no blob" and the service spins up).
 *
 * <p>{@link Blob} is immutable and held in one volatile field, so a world save on the server thread always sees a blob and
 * the cursor of THAT blob, even while the worker replaces it. {@link #cursorOfSnapshot()} is what the ledger-cursor supplier
 * reports (advisor edit 5): the cursor of the snapshot the save writes, never the live stepping cursor.
 */
public final class SeasonFieldSavedData extends SavedData {
    /** The wrapper's own schema (the blob carries the field codec's schema separately). */
    public static final int SCHEMA = 1;
    /** The cursor of "no snapshot yet". */
    public static final long NONE = Long.MIN_VALUE;

    /** One snapshot: the encoded bytes and the end tick of the last slice they include. */
    public record Blob(byte[] bytes, long cursor) {}

    private record Raw(int schema, Optional<ByteBuffer> field, long cursor) {}

    private static final Codec<Raw> RAW_CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.INT.optionalFieldOf("schema", 0).forGetter(Raw::schema),
            Codec.BYTE_BUFFER.optionalFieldOf("field").forGetter(Raw::field),
            Codec.LONG.optionalFieldOf("cursor", NONE).forGetter(Raw::cursor)
    ).apply(i, Raw::new));

    public static final Codec<SeasonFieldSavedData> CODEC =
            RAW_CODEC.flatXmap(raw -> DataResult.success(fromRaw(raw)), data -> DataResult.success(data.raw()));

    public static final SavedDataType<SeasonFieldSavedData> TYPE = new SavedDataType<>(
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "season_field_v1"), SeasonFieldSavedData::new, CODEC,
            DataFixTypes.LEVEL);

    private volatile Blob blob;
    /** Why a stored record held no usable blob on load ("" when none was refused). */
    private String discarded = "";

    public SeasonFieldSavedData() {}

    /** The current snapshot, or null. The arrays are shared: callers only read them. */
    public Blob blob() {
        return blob;
    }

    /** The cursor of the snapshot the next save writes, or {@link #NONE}. */
    public long cursorOfSnapshot() {
        Blob b = blob;
        return b == null ? NONE : b.cursor();
    }

    /** Replaces the snapshot (a fresh array the caller no longer touches) and marks the data dirty. Any thread. */
    public void set(byte[] bytes, long cursor) {
        blob = bytes == null ? null : new Blob(bytes, cursor);
        discarded = "";
        setDirty();
    }

    public String discarded() {
        return discarded;
    }

    private Raw raw() {
        Blob b = blob;
        return b == null ? new Raw(SCHEMA, Optional.empty(), NONE) : new Raw(SCHEMA, Optional.of(ByteBuffer.wrap(b.bytes())), b.cursor());
    }

    private static SeasonFieldSavedData fromRaw(Raw raw) {
        SeasonFieldSavedData data = new SeasonFieldSavedData();
        if (raw.schema() != SCHEMA) {
            data.discarded = "unknown season field wrapper schema " + raw.schema();
            return data;
        }
        raw.field().ifPresent(buffer -> {
            ByteBuffer b = buffer.duplicate();
            byte[] bytes = new byte[b.remaining()];
            b.get(bytes);
            data.blob = new Blob(bytes, raw.cursor());
        });
        return data;
    }
}
