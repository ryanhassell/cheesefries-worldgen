package org.realisticworldgen.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.Identifier;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import org.realisticworldgen.planet.PrecipitationRouter;

import java.nio.ByteBuffer;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The hydrology router's saved data (PHASE3-TASKS P3-3), one {@code SavedData} per planet level,
 * {@code realistic_worldgen:precipitation_router_v1}. It holds the {@link PrecipitationRouter}'s own encoded state
 * (lineage, segments, pending switch; the router's schema 1), the last ledger ticks the service saw answer, and the
 * fallback toggle behind {@code /planet hydrology set}.
 *
 * <p><b>Never written until something happens.</b> A level without a usable router behaves as {@code (0, GAP)}:
 * {@link #router()} then creates a dry router with a random lineage but leaves the data clean, so the file is written only
 * once the router changes: the ledger resumes, falls back, or a switch is scheduled, cancelled or reached
 * ({@link #changed()}, which the service calls), and through the toggle setter. A brand-new planet level is given
 * {@code (0, LEDGER)} by the service before its first save ({@code PrecipitationRouterService.newLevelRouter}).
 *
 * <p>This wrapper never refuses a file (a bad file can never stop a world from loading): an unknown wrapper schema or an
 * undecodable router reads as "no router" ({@link #discarded()} says why) and the level behaves as {@code (0, GAP)} until
 * the ledger resumes. This is the decode-failure path a router from before M2 takes: a segment of the retired mode
 * (ordinal 0, the old catalog) makes {@link PrecipitationRouter#decode} throw, {@link #fromRaw} records it in
 * {@link #discarded()} and the service logs it once at start.
 *
 * <p>Wire form (same byte-array mapping as {@code AtmosphereSavedData}, confirmed with {@code javap} on the 26.3 jars):
 * {@code {schema: int, router?: byte[], closedThrough?: long, ledgerTick?: long, flashFloods?: bool, ledgerOriginTick?: long}}.
 */
public final class PrecipitationRouterSavedData extends SavedData {
    /** The wrapper's own schema (the router bytes carry {@link PrecipitationRouter#SCHEMA} separately). */
    public static final int SCHEMA = 1;

    private record Raw(int schema, Optional<ByteBuffer> router, Optional<Long> closedThrough, Optional<Long> ledgerTick,
                       Optional<Boolean> flashFloods, Optional<Long> ledgerOriginTick) {}

    private static final Codec<Raw> RAW_CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.INT.optionalFieldOf("schema", 0).forGetter(Raw::schema),
            Codec.BYTE_BUFFER.optionalFieldOf("router").forGetter(Raw::router),
            Codec.LONG.optionalFieldOf("closedThrough").forGetter(Raw::closedThrough),
            Codec.LONG.optionalFieldOf("ledgerTick").forGetter(Raw::ledgerTick),
            Codec.BOOL.optionalFieldOf("flashFloods").forGetter(Raw::flashFloods),
            Codec.LONG.optionalFieldOf("ledgerOriginTick").forGetter(Raw::ledgerOriginTick)
    ).apply(i, Raw::new));

    public static final Codec<PrecipitationRouterSavedData> CODEC =
            RAW_CODEC.flatXmap(raw -> DataResult.success(fromRaw(raw)), data -> DataResult.success(data.raw()));

    public static final SavedDataType<PrecipitationRouterSavedData> TYPE = new SavedDataType<>(
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "precipitation_router_v1"),
            PrecipitationRouterSavedData::new, CODEC, DataFixTypes.LEVEL);

    private PrecipitationRouter router;
    /** True once the held router came from disk or was marked changed: only then does it have to be written. */
    private boolean persisted;
    private long closedThrough = -1, ledgerTick = -1;
    /** The canonical weather tick at which a new planet's LEDGER-from-0 router was created (CL-2 step 3), or -1 when never recorded. */
    private long ledgerOriginTick = -1;
    private boolean flashFloods = true;
    private String discarded = "";

    public PrecipitationRouterSavedData() {}

    /**
     * The router: the stored one, or (a level without a usable saved router) a dry {@code (lineage, [(0, GAP)])} that
     * stays unwritten until {@link #changed()}. The same object every call.
     */
    public PrecipitationRouter router() {
        if (router == null) router = PrecipitationRouter.gapFromZero(ThreadLocalRandom.current().nextLong());
        return router;
    }

    /** Whether a router has been stored (read from disk, or marked changed since the level loaded). */
    public boolean persisted() {
        return persisted;
    }

    /** Replaces the held router (a test or a restore) and marks the data dirty. */
    public void setRouter(PrecipitationRouter replacement) {
        if (replacement == null) throw new IllegalArgumentException("router required");
        router = replacement;
        changed();
    }

    /** The router's state changed (scheduled, cancelled, activated, postponed, fallback): write it with the next save. */
    public void changed() {
        router();
        persisted = true;
        setDirty();
    }

    /** The ledger's last closed tick the service saw (the fallback's GAP start), or -1. */
    public long closedThrough() {
        return closedThrough;
    }

    /** The newest ledger tick the service saw answer, or -1. */
    public long ledgerTick() {
        return ledgerTick;
    }

    /** Records what the ledger answered; writes only when it moved at least one slice, and only on a level with a stored router. */
    public void noteLedger(long closed, long ledger) {
        if (!persisted) return;
        boolean moved = closed >= closedThrough + PrecipitationRouter.SLICE || ledger >= ledgerTick + PrecipitationRouter.SLICE;
        if (!moved) return;
        closedThrough = Math.max(closedThrough, closed);
        ledgerTick = Math.max(ledgerTick, ledger);
        setDirty();
    }

    /**
     * The canonical weather tick at which this level's LEDGER-from-0 router was created at game time 0, or 0 when the field was
     * never recorded (a world from before it, or one whose router did not start new): nothing then changes, the ledger is taken
     * to have begun at tick 0 as it always was. Nothing before the origin can ever have fallen.
     */
    public long ledgerOriginTick() {
        return Math.max(0, ledgerOriginTick);
    }

    /** Records the origin once, when the new level's router is created; written with the next save. */
    public void setLedgerOriginTick(long tick) {
        if (tick < 0 || ledgerOriginTick == tick) return;
        ledgerOriginTick = tick;
        setDirty();
    }

    /** The live toggle of {@code rwgFlashFloods}: written only when an operator turns floods off (the game rule is opt-in). */
    public boolean flashFloods() {
        return flashFloods;
    }

    public void setFlashFloods(boolean value) {
        if (flashFloods == value) return;
        flashFloods = value;
        setDirty();
    }

    /** Why a stored record held no usable router on load ("" when none was refused). */
    public String discarded() {
        return discarded;
    }

    private Raw raw() {
        Optional<ByteBuffer> bytes = persisted && router != null ? Optional.of(ByteBuffer.wrap(router.encode())) : Optional.empty();
        return new Raw(SCHEMA, bytes, closedThrough >= 0 ? Optional.of(closedThrough) : Optional.empty(),
                ledgerTick >= 0 ? Optional.of(ledgerTick) : Optional.empty(),
                flashFloods ? Optional.empty() : Optional.of(false),
                ledgerOriginTick >= 0 ? Optional.of(ledgerOriginTick) : Optional.empty());
    }

    private static PrecipitationRouterSavedData fromRaw(Raw raw) {
        PrecipitationRouterSavedData data = new PrecipitationRouterSavedData();
        if (raw.schema() != SCHEMA) {
            data.discarded = "unknown hydrology router wrapper schema " + raw.schema();
            return data;
        }
        data.flashFloods = raw.flashFloods().orElse(true);
        data.ledgerOriginTick = raw.ledgerOriginTick().orElse(-1L);
        raw.router().ifPresent(buffer -> {
            ByteBuffer b = buffer.duplicate();
            byte[] bytes = new byte[b.remaining()];
            b.get(bytes);
            try {
                data.router = PrecipitationRouter.decode(bytes);
                data.persisted = true;
                data.closedThrough = raw.closedThrough().orElse(-1L);
                data.ledgerTick = raw.ledgerTick().orElse(-1L);
            } catch (IllegalArgumentException refused) {
                data.discarded = "hydrology router refused: " + refused.getMessage();
            }
        });
        return data;
    }
}
