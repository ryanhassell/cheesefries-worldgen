package org.realisticworldgen.fabric.season;

import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.realisticworldgen.fabric.PlanetChunkGenerator;
import org.realisticworldgen.fabric.RealisticWorldgen;
import org.realisticworldgen.fabric.WeatherTickGuard;
import org.realisticworldgen.fabric.mob.MobSpawns;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.season.SeasonField;
import org.realisticworldgen.planet.season.SeasonLaws;
import org.realisticworldgen.planet.season.SeasonLocal;
import org.realisticworldgen.planet.season.SeasonWindow;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.IntToDoubleFunction;

/**
 * {@code season_field_v1} (SEASONS.md 4.1, 5.2, SN-7b): the window of the season field around one player, in the quantised
 * values the client display reads. Header: dimension, grid side in blocks, resolution (cells per side), wrapped flag, window
 * origin and size in (unwrapped) cell coordinates, and the SEASON TICK only (there is no integer season day: the photoperiod
 * enters the key as a bucket computed from this tick, 4.10). Then {@value #CELL_BYTES} bytes per cell, row by row:
 *
 * <pre>
 *  0 tDay   int8 x 2 (0.5 C)        7 flags: bit0 flushed, bit1 frostKilled, bit2 anthLatched, bit3 nip (days left &gt; 0),
 *  1 tWeek  int8 x 2 (0.5 C)                 bits4-5 mode, bit7 land (an ocean cell is all zero)
 *  2 tau    uint8 x 100            8 ice    uint8 cm (saturates at 255; the field's cap is 300)
 *  3-4 dtau/dT int16 x 10,000      9 wetRatio uint8 x 100
 *  5 s      uint8 x 200            10 seasonLat int8 x 127
 *  6 anthCell uint8 x 100          11-12 height int16 (model cell height, blocks)
 *                                  13 frost uint8 x 200
 * </pre>
 *
 * <p>Sends follow 5.2: per player at most one per {@value #PERIOD} ticks (one per {@value #CATCHING_UP_PERIOD} while the clock
 * is catching up), at once on join, a dimension change and a teleport over one cell width, on crossing a cell edge, when a
 * step has changed the field, and once when a catch-up ends (the final full pass). A cube level sends nothing (it keeps the
 * vanilla looks), and nothing is sent while the {@code rwgSeasons} rule is off.
 */
public final class SeasonFieldPackets {
    public static final long PERIOD = 20L, CATCHING_UP_PERIOD = 200L;
    public static final int CELL_BYTES = 14;

    private static final int FLAG_LAND = 0x80, FLAG_NIP = 0x08;
    private static final int MODE_SHIFT = 4;

    /** One window on the wire. {@code cells} is {@code width x height x CELL_BYTES} bytes. */
    public record Payload(Identifier dimension, int side, int resolution, boolean wrapped, int originX, int originZ,
                          int width, int height, long seasonTick, byte[] cells) implements CustomPacketPayload {
        public static final Type<Payload> TYPE = new Type<>(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "season_field_v1"));
        /** Typed on the plain buffer so a test can run it without a registry; play registration accepts it. */
        public static final StreamCodec<FriendlyByteBuf, Payload> CODEC = StreamCodec.of(
                (b, p) -> {
                    b.writeIdentifier(p.dimension);
                    b.writeVarInt(p.side);
                    b.writeVarInt(p.resolution);
                    b.writeBoolean(p.wrapped);
                    b.writeVarInt(p.originX);
                    b.writeVarInt(p.originZ);
                    b.writeVarInt(p.width);
                    b.writeVarInt(p.height);
                    b.writeLong(p.seasonTick);
                    b.writeBytes(p.cells);
                },
                b -> {
                    Identifier dimension = b.readIdentifier();
                    int side = b.readVarInt(), resolution = b.readVarInt();
                    boolean wrapped = b.readBoolean();
                    int ox = b.readVarInt(), oz = b.readVarInt(), w = b.readVarInt(), h = b.readVarInt();
                    long tick = b.readLong();
                    int limit = 2 * SeasonWindow.MAX_RADIUS + 1;
                    if (w < 1 || h < 1 || w > Math.max(limit, resolution) || h > Math.max(limit, resolution)
                            || (long) w * h > MAX_CELLS || resolution < 1 || side < 1 || b.readableBytes() != w * h * CELL_BYTES) {
                        throw new IllegalArgumentException("bad season window " + w + "x" + h + " with " + b.readableBytes() + " bytes");
                    }
                    byte[] cells = new byte[w * h * CELL_BYTES];
                    b.readBytes(cells);
                    return new Payload(dimension, side, resolution, wrapped, ox, oz, w, h, tick, cells);
                });

        public Payload {
            if (cells.length != width * height * CELL_BYTES) throw new IllegalArgumentException("cells " + cells.length);
        }

        /** The window of key cells this packet describes (the display reads only these quantised values). */
        public SeasonWindow toWindow() {
            var out = new SeasonLocal.Cell[width * height];
            for (int i = 0; i < out.length; i++) out[i] = decodeCell(cells, i * CELL_BYTES, seasonTick);
            return new SeasonWindow(side, resolution, wrapped, originX, originZ, width, height, seasonTick, out);
        }

        @Override public Type<Payload> type() {return TYPE;}
        @Override public boolean equals(Object o) {
            return o instanceof Payload p && dimension.equals(p.dimension) && side == p.side && resolution == p.resolution
                    && wrapped == p.wrapped && originX == p.originX && originZ == p.originZ && width == p.width
                    && height == p.height && seasonTick == p.seasonTick && Arrays.equals(cells, p.cells);
        }
        @Override public int hashCode() {
            return Arrays.hashCode(cells) * 31 + (int) seasonTick;
        }
    }

    /** The largest window the codec accepts, cells. */
    public static final int MAX_CELLS = (2 * SeasonWindow.MAX_RADIUS + 1) * (2 * SeasonWindow.MAX_RADIUS + 1);

    private SeasonFieldPackets() {}

    // ---------------------------------------------------------------- quantisation

    private static int clampInt(long v, int lo, int hi) {
        return (int) Math.max(lo, Math.min(hi, v));
    }

    /** Writes one land cell of the field ({@code li} its land index, {@code height} the model cell height) at {@code off}. */
    static void putCell(byte[] out, int off, SeasonField f, int li, double height) {
        out[off] = (byte) clampInt(Math.round(f.tDay(li) * 2), -128, 127);
        out[off + 1] = (byte) clampInt(Math.round(f.tWeek(li) * 2), -128, 127);
        out[off + 2] = (byte) clampInt(Math.round(f.tau(li) * 100), 0, 255);
        int dtau = clampInt(Math.round(f.ng(li) / f.gRefCell(li) * 10_000), -32_768, 32_767);
        out[off + 3] = (byte) (dtau >> 8);
        out[off + 4] = (byte) dtau;
        out[off + 5] = (byte) clampInt(Math.round(f.s(li) * 200), 0, 255);
        out[off + 6] = (byte) clampInt(Math.round(f.anthCell(li) * 100), 0, 255);
        int flags = FLAG_LAND | ((f.mode(li) & 3) << MODE_SHIFT);
        if (f.flushed(li)) flags |= SeasonLaws.FLAG_FLUSHED;
        if (f.frostKilled(li)) flags |= SeasonLaws.FLAG_FROST_KILLED;
        if (f.anthLatched(li)) flags |= SeasonLaws.FLAG_ANTH_LATCHED;
        if (f.nip(li) > 0) flags |= FLAG_NIP;
        out[off + 7] = (byte) flags;
        out[off + 8] = (byte) clampInt(Math.round(f.ice(li)), 0, 255);
        out[off + 9] = (byte) clampInt(Math.round(f.wetRatio(li) * 100), 0, 255);
        // Zero belongs to the nonnegative hemisphere. Preserve the half-year shift
        // even for the first negative row, whose latitude can round to zero.
        double lat = f.seasonLatitude(li);
        out[off + 10] = (byte) clampInt(Math.round(lat * 127), -127, lat < 0 ? -1 : 127);
        int h = clampInt(Math.round(height), -32_768, 32_767);
        out[off + 11] = (byte) (h >> 8);
        out[off + 12] = (byte) h;
        // Keep the decoded value on the same side of the strict ground-frost threshold.
        double frost = f.frost(li);
        int lastClear = (int) (SeasonLocal.FROST_BIT * 200);
        boolean frosted = frost > SeasonLocal.FROST_BIT;
        out[off + 13] = (byte) clampInt(Math.round(frost * 200), frosted ? lastClear + 1 : 0, frosted ? 255 : lastClear);
    }

    /** The key cell of the bytes at {@code off} (null for an ocean cell), the photoperiod bucket and the shortening bit
     *  taken from the packet's season tick: the display is a pure function of the packet. */
    public static SeasonLocal.Cell decodeCell(byte[] d, int off, long seasonTick) {
        int flags = d[off + 7] & 0xFF;
        if ((flags & FLAG_LAND) == 0) return null;
        double tWeek = d[off + 1] / 2.0;
        double tau = (d[off + 2] & 0xFF) / 100.0;
        double dtau = (short) (((d[off + 3] & 0xFF) << 8) | (d[off + 4] & 0xFF)) / 10_000.0;
        double s = (d[off + 5] & 0xFF) / 200.0;
        double anth = (d[off + 6] & 0xFF) / 100.0;
        double wet = (d[off + 9] & 0xFF) / 100.0;
        double lat = d[off + 10] / 127.0;
        double height = (short) (((d[off + 11] & 0xFF) << 8) | (d[off + 12] & 0xFF));
        double frost = (d[off + 13] & 0xFF) / 200.0;
        byte mode = (byte) ((flags >> MODE_SHIFT) & 3);
        return SeasonLocal.quantise(s, tau, dtau, tWeek, wet, anth, (flags & FLAG_NIP) != 0, frost > SeasonLocal.FROST_BIT,
                (flags & SeasonLaws.FLAG_FLUSHED) != 0, (flags & SeasonLaws.FLAG_FROST_KILLED) != 0,
                SeasonLaws.localPhase(seasonTick, lat), mode, lat, height);
    }

    /** The day mean temperature of the cell at {@code off}, C (for the query; the display never reads it). */
    public static double tDayOf(byte[] d, int off) {
        return d[off] / 2.0;
    }

    /** The ice thickness of the cell at {@code off}, cm. */
    public static int iceOf(byte[] d, int off) {
        return d[off + 8] & 0xFF;
    }

    // ---------------------------------------------------------------- the window

    /**
     * Builds the window of radius {@code radius} cells around cell ({@code cx}, {@code cz}) (unwrapped grid coordinates) from
     * a published field. {@code landIndexOfCell} maps a model cell to its land index (-1 for open ocean); {@code heightOf} is the model
     * cell height. A bounded planet clips at its edge; a wrapped one wraps the data across the seam.
     */
    public static Payload encode(Identifier dimension, SeasonField field, int[] landIndexOfCell, IntToDoubleFunction heightOf,
                                 int side, int resolution, boolean wrapped, int cx, int cz, int radius, long seasonTick) {
        var b = SeasonWindow.bounds(cx, cz, radius, resolution, wrapped);
        byte[] cells = new byte[b.width() * b.height() * CELL_BYTES];
        for (int iz = 0; iz < b.height(); iz++) {
            for (int ix = 0; ix < b.width(); ix++) {
                int gx = SeasonWindow.gridIndex(b.originX() + ix, resolution, wrapped);
                int gz = SeasonWindow.gridIndex(b.originZ() + iz, resolution, wrapped);
                int cell = gz * resolution + gx;
                int li = cell >= 0 && cell < landIndexOfCell.length ? landIndexOfCell[cell] : -1;
                if (li >= 0) putCell(cells, (iz * b.width() + ix) * CELL_BYTES, field, li, heightOf.applyAsDouble(cell));
            }
        }
        return new Payload(dimension, side, resolution, wrapped, b.originX(), b.originZ(), b.width(), b.height(), seasonTick, cells);
    }

    // ---------------------------------------------------------------- the cadence (5.2)

    /** Why a window goes out now. */
    public enum Reason { NONE, JOIN, DIMENSION, TELEPORT, EDGE, STEP, CATCH_UP_END }

    /** What the server last sent to one player and last saw of them. */
    static final class PlayerState {
        boolean sent, seen;
        String dimension = "";
        long lastSendTick;
        int cellX, cellZ, radius;
        long cursor;
        boolean catchingUp;
        double seenX, seenZ;
    }

    /** One look at a player (every {@value #PERIOD} ticks). */
    record Look(String dimension, long gameTick, double x, double z, int cellX, int cellZ, int radius, long cursor,
                boolean catchingUp, double cellBlocks) {}

    /** The send rule: immediate for a join, a dimension change, a teleport over one cell width and the end of a catch-up;
     *  otherwise (after the period) for a cell edge, a changed radius or a step of the field. Records the player's position. */
    static Reason decide(PlayerState st, Look o) {
        boolean moved = st.seen && Math.hypot(o.x() - st.seenX, o.z() - st.seenZ) > o.cellBlocks();
        st.seen = true;
        st.seenX = o.x();
        st.seenZ = o.z();
        if (!st.sent) return Reason.JOIN;
        if (!st.dimension.equals(o.dimension())) return Reason.DIMENSION;
        if (moved) return Reason.TELEPORT;
        if (st.catchingUp && !o.catchingUp()) return Reason.CATCH_UP_END;
        long period = o.catchingUp() ? CATCHING_UP_PERIOD : PERIOD;
        if (o.gameTick() - st.lastSendTick < period) return Reason.NONE;
        if (o.cellX() != st.cellX || o.cellZ() != st.cellZ || o.radius() != st.radius) return Reason.EDGE;
        if (o.cursor() != st.cursor) return Reason.STEP;
        return Reason.NONE;
    }

    static void markSent(PlayerState st, Look o) {
        st.sent = true;
        st.dimension = o.dimension();
        st.lastSendTick = o.gameTick();
        st.cellX = o.cellX();
        st.cellZ = o.cellZ();
        st.radius = o.radius();
        st.cursor = o.cursor();
        st.catchingUp = o.catchingUp();
    }

    // ---------------------------------------------------------------- the server hook

    /** Windows go to bounded and wrapped planes only; a cube planet is set aside and keeps the vanilla looks. */
    static boolean sendsWindows(PlanetConfig.Topology topology) {
        return topology != PlanetConfig.Topology.CUBE;
    }

    private static final Map<UUID, PlayerState> STATES = new HashMap<>(); // server thread only

    static void register() {
        PayloadTypeRegistry.clientboundPlay().register(Payload.TYPE, Payload.CODEC);
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> STATES.remove(handler.player.getUUID()));
        ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.register((player, origin, destination) -> STATES.remove(player.getUUID()));
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> STATES.clear());
        ServerTickEvents.END_SERVER_TICK.register(SeasonFieldPackets::tick);
    }

    private static void tick(MinecraftServer server) {
        if (!Seasons.serviceEnabled() || server.getTickCount() % PERIOD != 0) return;
        if (!SeasonRules.effectsEnabled(server)) {
            STATES.clear(); // switching the rule back on sends everybody a fresh window
            return;
        }
        for (ServerLevel level : server.getAllLevels()) {
            if (level.players().isEmpty() || !(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator)) continue;
            WeatherTickGuard.run(level, "SeasonFieldPackets", level.getGameTime(), () -> tickLevel(server, level));
        }
    }

    private static void tickLevel(MinecraftServer server, ServerLevel level) {
        var model = MobSpawns.planet(level);
        var published = SeasonService.published(level);
        var snapshot = Seasons.snapshotOf(level);
        if (model == null || published == null || snapshot == null || !SeasonService.ready(level)) return;
        PlanetConfig config = model.config;
        if (!sendsWindows(config.topology())) return; // cube clients keep the vanilla looks
        boolean wrapped = config.topology() == PlanetConfig.Topology.WRAPPED;
        int side = config.side(), n = config.resolution();
        double cw = config.cellWidth();
        int radius = SeasonWindow.radius(server.getPlayerList().getViewDistance(), cw);
        String dim = level.dimension().identifier().toString();
        for (ServerPlayer player : level.players()) {
            if (!ServerPlayNetworking.canSend(player, Payload.TYPE)) continue;
            int cx = SeasonWindow.cellCoordinate(player.getX(), side, n), cz = SeasonWindow.cellCoordinate(player.getZ(), side, n);
            if (!wrapped) {
                cx = Math.max(0, Math.min(n - 1, cx));
                cz = Math.max(0, Math.min(n - 1, cz));
            }
            var look = new Look(dim, level.getGameTime(), player.getX(), player.getZ(), cx, cz, radius, published.cursor(),
                    snapshot.catchingUp(), cw);
            var state = STATES.computeIfAbsent(player.getUUID(), id -> new PlayerState());
            if (decide(state, look) == Reason.NONE) continue;
            var payload = encode(level.dimension().identifier(), published.field(), published.landIndexOfCell(), model::height,
                    side, n, wrapped, cx, cz, radius, published.seasonTick());
            ServerPlayNetworking.send(player, payload);
            markSent(state, look);
        }
    }
}
