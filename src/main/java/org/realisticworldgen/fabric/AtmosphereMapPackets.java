package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.atmosphere.AtmosMath;
import org.realisticworldgen.planet.atmosphere.HollandProfile;
import org.realisticworldgen.planet.atmosphere.VortexRec;
import org.realisticworldgen.planet.atmosphere.VortexView;
import org.realisticworldgen.planet.atmosphere.CellRec;
import org.realisticworldgen.planet.atmosphere.CellView;
import org.realisticworldgen.planet.atmosphere.FrameQuantizer;
import org.realisticworldgen.planet.atmosphere.SysRec;
import org.realisticworldgen.planet.atmosphere.SystemView;
import org.realisticworldgen.planet.atmosphere.WeatherFrame;
import org.realisticworldgen.planet.atmosphere.WeatherSampler;

import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The ESC map's storm layer, drawn from the live atmosphere (LW-8, the old P2-14). The {@code atmosphere_map_v1} packet
 * answers a client's request, which the open map screen sends on open and every 100 ticks while open. It carries a square
 * of at most 128 x 128 map cells at three bytes each (low cloud, high cloud, precipitation strength and phase), the
 * severe vortices and convective cells of kind THUNDER and above at 12 bytes each, and the synoptic systems at 10 bytes each, all taken from the
 * level's current {@link AtmosphereService.AtmosphereSnapshot}. Cells and systems carry their velocity, so the client draws
 * them at moving, extrapolated positions between packets.
 *
 * <p>A level the atmosphere does not serve (not a planet level, authority not the atmosphere, no snapshot, a failed or
 * paused-until-restart engine, a cube planet) gets nothing, so the map shows a calm sky there and never a stale one.
 *
 * <p><b>Format rule:</b> any layout change bumps the channel name ({@code atmosphere_map_v2}).
 */
public final class AtmosphereMapPackets {
    public static final int MAX_GRID = 128, MIN_GRID = 16, LAYERS = 3, MAX_SPAN = 4_194_304;
    public static final int MAX_CELLS = 64, CELL_BYTES = 12, MAX_SYSTEMS = 24, SYSTEM_BYTES = 10;
    /** The server's gap between two answers to one player; the client asks no faster than it. */
    public static final int REQUEST_GAP_TICKS = 40;
    /** Wire units of a position offset: {@code span / OFFSET_UNITS} blocks per step, an int16 reaching +-4 spans. */
    public static final double OFFSET_UNITS = 8192.0;
    /** Cells (and systems) within this many spans of the packet centre are carried. */
    static final double REACH_SPANS = 3.0;
    /** The first {@link CellRec} kind ordinal that is sent: THUNDER, after SHOWER (ConvectiveCell.Kind). */
    public static final int FIRST_STORM_KIND = 1;
    /** Cell velocity steps, m/s (as {@code FrameQuantizer.CELL_VELOCITY_STEP}) and system velocity steps. */
    public static final double CELL_VELOCITY_STEP = 0.2, SYSTEM_VELOCITY_STEP = 0.25;
    /** Precipitation of this ledger rate (mm per tick) draws at full strength; the square root keeps light rain visible. */
    static final double FULL_RATE = 0.1, MIN_RATE = 0.002;

    /** First heavy radar bin (48 of 63, 194 of 255), expressed as a local liquid rate in mm/tick. */
    public static final double HEAVY_RAIN_RATE = FULL_RATE * (47.5 / 63) * (47.5 / 63);
    private static final Map<UUID, Long> LAST_REQUEST = new HashMap<>();

    private AtmosphereMapPackets() {}

    public record Request(int token, int centerX, int centerZ, int span) implements CustomPacketPayload {
        public static final Type<Request> TYPE =
                new Type<>(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "atmosphere_map_request_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC = StreamCodec.of((b, p) -> {
            b.writeInt(p.token);
            b.writeInt(p.centerX);
            b.writeInt(p.centerZ);
            b.writeInt(p.span);
        }, b -> new Request(b.readInt(), b.readInt(), b.readInt(), b.readInt()));

        @Override
        public Type<Request> type() {
            return TYPE;
        }
    }

    // Remaining v1 kind values. Older clients already draw unknown kinds as generic storm marks.
    public static final int CYCLONE = 5, TORNADO = 6, WATERSPOUT = 7;

    /** Block position, travel velocity in m/s, radius in blocks. For vortices the radius is the gale
     * radius (maximum-wind radius if no gales) or funnel core. Strength is whole m/s of peak wind,
     * age holds the original VortexRec kind, and flash stays zero. Ordinary cells are unchanged. */
    public record Storm(double x, double z, double vx, double vz, int radius, int kind, int stage, int strength,
                        int age, int flash) {
        public boolean vortex() { return kind >= CYCLONE; }
    }

    /** A synoptic low or high: block position, velocity in m/s, core radius, pressure anomaly in hPa. */
    public record Pressure(double x, double z, double vx, double vz, int coreRadius, double hpa, boolean high) {}

    /**
     * One answer. {@code weatherTick} is the weather tick the packet was built for; the positions of the cells and
     * systems belong to {@code weatherTick - ageTicks}. A held sample has zero map velocity.
     * {@code layers} is {@code grid * grid * 3} bytes, row-major, three bytes per map cell.
     */
    public record State(int token, String dimension, long weatherTick, int ageTicks, int centerX, int centerZ, int span,
                        int grid, byte[] layers, byte[] cells, byte[] systems) implements CustomPacketPayload {
        public static final Type<State> TYPE =
                new Type<>(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "atmosphere_map_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf, State> CODEC = StreamCodec.of((b, p) -> {
            b.writeInt(p.token);
            b.writeUtf(p.dimension, 128);
            b.writeVarLong(p.weatherTick);
            b.writeVarInt(p.ageTicks);
            b.writeInt(p.centerX);
            b.writeInt(p.centerZ);
            b.writeInt(p.span);
            b.writeByte(p.grid);
            b.writeByteArray(p.layers);
            b.writeByteArray(p.cells);
            b.writeByteArray(p.systems);
        }, b -> new State(b.readInt(), b.readUtf(128), b.readVarLong(), b.readVarInt(), b.readInt(), b.readInt(),
                b.readInt(), b.readUnsignedByte(), b.readByteArray(MAX_GRID * MAX_GRID * LAYERS),
                b.readByteArray(MAX_CELLS * CELL_BYTES), b.readByteArray(MAX_SYSTEMS * SYSTEM_BYTES)));

        public State {
            layers = layers == null ? null : layers.clone();
            cells = cells == null ? null : cells.clone();
            systems = systems == null ? null : systems.clone();
            if (dimension == null || dimension.isBlank() || weatherTick < 0 || ageTicks < 0 || span < 64 || span > MAX_SPAN
                    || grid < MIN_GRID || grid > MAX_GRID || layers == null || layers.length != grid * grid * LAYERS
                    || cells == null || cells.length % CELL_BYTES != 0 || cells.length > MAX_CELLS * CELL_BYTES
                    || systems == null || systems.length % SYSTEM_BYTES != 0 || systems.length > MAX_SYSTEMS * SYSTEM_BYTES) {
                throw new IllegalArgumentException("invalid atmosphere map state");
            }
        }

        @Override
        public byte[] layers() {
            return layers.clone();
        }

        @Override
        public byte[] cells() {
            return cells.clone();
        }

        @Override
        public byte[] systems() {
            return systems.clone();
        }

        /** Low and middle cloud cover of map cell {@code (x, z)}, 0 to 255. */
        public int lowCloud(int x, int z) {
            return Byte.toUnsignedInt(layers[(z * grid + x) * LAYERS]);
        }

        /** High cloud cover, 0 to 255. */
        public int highCloud(int x, int z) {
            return Byte.toUnsignedInt(layers[(z * grid + x) * LAYERS + 1]);
        }

        /** Precipitation strength, 0 to 255 (the 6 bits of the wire, scaled). */
        public int strength(int x, int z) {
            return strengthOf(Byte.toUnsignedInt(layers[(z * grid + x) * LAYERS + 2]));
        }

        /** Precipitation phase: {@link #SNOW}, {@link #MIXED} or {@link #RAIN}. */
        public int phase(int x, int z) {
            return Byte.toUnsignedInt(layers[(z * grid + x) * LAYERS + 2]) & 3;
        }

        public int stormCount() {
            return cells.length / CELL_BYTES;
        }

        public int pressureCount() {
            return systems.length / SYSTEM_BYTES;
        }

        /** Storm {@code i} at the packet's own time. */
        public Storm storm(int i) {
            ByteBuffer b = ByteBuffer.wrap(cells, i * CELL_BYTES, CELL_BYTES);
            int qx = b.getShort(), qz = b.getShort(), r = b.getShort() & 0xFFFF, vx = b.get(), vz = b.get();
            int kindStage = b.get() & 0xFF, core = b.get() & 0xFF, age = b.get() & 0xFF, flash = b.get() & 0xFF;
            double scale = span / OFFSET_UNITS;
            return new Storm(centerX + qx * scale, centerZ + qz * scale,
                    vx * CELL_VELOCITY_STEP, vz * CELL_VELOCITY_STEP, r, kindStage & 7,
                    (kindStage >> 3) & ((kindStage & 7) >= CYCLONE ? 7 : 3), core, age, flash);
        }

        /** Pressure system {@code i} at the packet's own time. */
        public Pressure pressure(int i) {
            ByteBuffer b = ByteBuffer.wrap(systems, i * SYSTEM_BYTES, SYSTEM_BYTES);
            int qx = b.getShort(), qz = b.getShort(), r = b.getShort() & 0xFFFF, vx = b.get(), vz = b.get(), dp = b.get(),
                    sign = b.get() & 0xFF;
            double scale = span / OFFSET_UNITS;
            return new Pressure(centerX + qx * scale, centerZ + qz * scale,
                    vx * SYSTEM_VELOCITY_STEP, vz * SYSTEM_VELOCITY_STEP, r, dp * 0.125, sign == 1);
        }

        @Override
        public Type<State> type() {
            return TYPE;
        }
    }

    /** Phase codes of {@link State#phase}. */
    public static final int SNOW = 0, MIXED = 1, RAIN = 2;

    static void register() {
        PayloadTypeRegistry.serverboundPlay().register(Request.TYPE, Request.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(State.TYPE, State.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(Request.TYPE, (request, context) -> {
            var player = context.player();
            var level = player.level();
            boolean planet = level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator;
            if (!planet || !ServerPlayNetworking.canSend(player, State.TYPE)) return;
            long game = level.getGameTime();
            Long previous = LAST_REQUEST.get(player.getUUID());
            if (previous != null && game >= previous && game - previous < REQUEST_GAP_TICKS) return;
            LAST_REQUEST.put(player.getUUID(), game);
            var snapshot = AtmosphereService.snapshot(level);
            if (!served(planet, AtmospherePackets.atmosphereAuthority(level), snapshot)) return;
            long target = WeatherClockService.observe(level).targetWeatherTick();
            var state = answer(request, level.dimension().identifier().toString(), target, snapshot, game);
            if (state != null) ServerPlayNetworking.send(player, state);
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> LAST_REQUEST.remove(handler.player.getUUID()));
    }

    /** Whether a level gets map storms: an atmosphere-authority planet level whose engine is not faded to calm. */
    static boolean served(boolean planetGenerator, boolean atmosphereAuthority, AtmosphereService.AtmosphereSnapshot s) {
        return planetGenerator && atmosphereAuthority && s != null && !s.fadesEverything() && s.frameA() != null;
    }

    /** Use the same live bracket as point weather. Keep the target for packet ordering, even
     * when the simulation is catching up after sleep and the markers have to hold still. */
    static State answer(Request request, String dimension, long target, AtmosphereService.AtmosphereSnapshot snapshot) {
        return answer(request, dimension, target, snapshot, 0L);
    }

    // Globe requests use the same centred survey for every player. Keep only the last
    // large overview, never the server or the frames themselves. A concurrent miss can
    // rebuild independently. A detail request must not evict the common globe.
    private static volatile Overview lastOverview;

    private record Overview(WeakReference<WeatherFrame> a, WeakReference<WeatherFrame> b,
                            long target, double fade, State result) {
        boolean matches(AtmosphereWeatherAdapter.FramePair pair, long tick, double currentFade) {
            return tick == target && fade == currentFade && a.refersTo(pair.a()) && b.refersTo(pair.b());
        }

        State reply(int token, String dimension) {
            return new State(token, dimension, result.weatherTick, result.ageTicks, result.centerX, result.centerZ,
                    result.span, result.grid, result.layers, result.cells, result.systems);
        }
    }

    /** Pause age is measured in game ticks, independent of season changes and sleep jumps. */
    static State answer(Request request, String dimension, long target, AtmosphereService.AtmosphereSnapshot snapshot,
                        long game) {
        var pair = AtmosphereWeatherAdapter.framesAt(snapshot, target);
        if (pair == null) return null;
        WeatherFrame frame = pair.tick() >= pair.b().tick() ? pair.b() : pair.a();
        double fade = AtmosphereWeatherAdapter.staleFade(AtmospherePackets.staleTicks(snapshot, game));
        if (request.centerX == 0 && request.centerZ == 0 && frame.globalCellsX() > MAX_GRID
                && request.span == frame.globalCellsX() * frame.cellWidth()) {
            Overview cached = lastOverview;
            if (cached != null && cached.matches(pair, target, fade)) return cached.reply(request.token, dimension);
            State result = build(request, dimension, target, frame, pair, fade);
            if (result != null) lastOverview = new Overview(new WeakReference<>(pair.a()), new WeakReference<>(pair.b()),
                    target, fade, result);
            return result;
        }
        return build(request, dimension, target, frame, pair, fade);
    }

    /** The answer to one request from the frame (null for a frame this map cannot show: a cube). */
    static State build(Request request, String dimension, long targetWeatherTick, WeatherFrame frame) {
        return build(request, dimension, targetWeatherTick, frame, null, 1);
    }

    private static State build(Request request, String dimension, long targetWeatherTick, WeatherFrame frame,
                               AtmosphereWeatherAdapter.FramePair pair, double fade) {
        if (frame == null || frame.topology() == PlanetConfig.Topology.CUBE) return null;
        double side = frame.globalCellsX() * frame.cellWidth();
        int maxSpan = (int) Math.min(MAX_SPAN, Math.max(64, Math.round(side)));
        int view = Math.clamp(request.span(), 64, maxSpan);
        // Cover the view with a margin for snapping and filtering. Keep the same block lattice
        // while zooming through adjacent widths. Only subdivide native cells for close views.
        int target = Math.min(maxSpan, view + Math.ceilDiv(view, 8));
        int span = 64;
        while (span < target) span += Integer.highestOneBit(span) / 2; // 64, 96, 128, 192, ...
        span = Math.min(span, maxSpan);
        // Pick spacing from the tier, never from the unrounded request. 16 or 24 close-up
        // samples, doubling towards the native grid while keeping a power-of-two block stride.
        int grid = span / Integer.highestOneBit(span / MIN_GRID);
        while (grid * 2 <= MAX_GRID && grid * frame.cellWidth() < span) grid *= 2;
        if (span == maxSpan) grid = Math.clamp(frame.globalCellsX(), MIN_GRID, MAX_GRID);
        int margin = (span - view) / 2;
        boolean wrapped = frame.topology() == PlanetConfig.Topology.WRAPPED;
        int cx = centre(request.centerX(), maxSpan, wrapped, span / (double) grid, margin);
        int cz = centre(request.centerZ(), maxSpan, wrapped, span / (double) grid, margin);
        boolean between = pair != null && pair.tick() > frame.tick();
        boolean hold = pair != null && pair.held();
        int age = between ? 0 : (int) Math.clamp(targetWeatherTick - frame.tick(), 0L, 0xFFFFL);
        // Select by the current position, before sorting and applying the v1 wire caps. Include
        // the corners of the square search box in the sampler's circular query.
        double reach = Math.hypot(span * REACH_SPANS, span * REACH_SPANS);
        WeatherFrame a = pair == null ? frame : pair.a(), b = pair == null ? frame : pair.b();
        double tick = pair == null ? frame.tick() : pair.tick();
        List<VortexView> vortices = new ArrayList<>();
        boolean cyclone = false;
        if (a.vortices().length != 0 || (a != b && b.vortices().length != 0)) {
            // A cyclone outside the icon window can still cover the entire zoomed view.
            WeatherSampler.vortices(a, b, cx, cz, reach + 25_000, tick, vortices);
            for (var v : vortices) if (v.isCyclone() && v.radius > 0) cyclone = true;
        }
        List<CellView> views = new ArrayList<>();
        if (between || cyclone) WeatherSampler.cells(a, b, cx, cz, reach + (cyclone ? 2000 : 0), tick, views);
        CellRec[] storms = between ? stormsAt(views) : frame.cells();
        SysRec[] pressure = between ? pressureAt(pair, cx, cz, reach) : frame.systems();
        // A wrapped full sheet already covers every camera. Keep its texels on
        // the same world lattice across seam pans, including the last zoom tier
        // where snapping has no spare margin. Keep the view centre for ranking.
        boolean whole = wrapped && span == maxSpan;
        int gridX = whole ? 0 : cx, gridZ = whole ? 0 : cz;
        // Symbols and the underlying weather sheet must describe the same tick.
        byte[] sky = between && sameGrid(a, b)
                ? layers(new LayerTime(a, b, (tick - a.tick()) / (b.tick() - a.tick())), gridX, gridZ, span, grid)
                : layers(frame, gridX, gridZ, span, grid);
        // A paused worker still serves new map requests. Fade the six strength bits
        // with the point weather, retaining the phase, cloud deck and held markers.
        if (fade < 1) {
            for (int i = 2; i < sky.length; i += LAYERS) {
                int packed = Byte.toUnsignedInt(sky[i]);
                int strength = (int) Math.round((packed >>> 2) * fade);
                sky[i] = (byte) ((strength << 2) | (packed & 3));
            }
        }
        byte[] marks = cells(storms, cx, cz, span, side, wrapped, hold, gridX, gridZ);
        if (cyclone) {
            // The sampler already supplies the active eyewall and spiral-arm towers.
            // They are cloud detail only, never extra storm icons or radar returns.
            for (var c : views) if (c.kind == CellView.KIND_TC_TOWER && c.r > 0)
                towerCover(sky, grid, gridX, gridZ, span, side, wrapped, c);
            for (var v : vortices) if (v.isCyclone() && v.radius > 0)
                cycloneCover(sky, grid, gridX, gridZ, span, side, wrapped, frame, v);
        }
        if (!vortices.isEmpty()) marks = withVortices(marks, vortices, cx, cz, span, side, wrapped, hold, gridX, gridZ);
        return new State(request.token(), dimension, Math.max(0L, targetWeatherTick), age, gridX, gridZ, span, grid,
                sky, marks,
                systems(pressure, cx, cz, span, side, wrapped, hold, gridX, gridZ));
    }

    // Use the same presence cut as AtmosphereReadout. Put confirmed vortices ahead of their
    // parent cells, both for the wire cap and for collision resolution in the GUI.
    private static byte[] withVortices(byte[] marks, List<VortexView> views, int cx, int cz, int span,
                                       double side, boolean wrapped, boolean hold, int gridX, int gridZ) {
        record Mark(VortexView view, double dx, double dz) {}
        List<Mark> kept = new ArrayList<>();
        for (var v : views) {
            if (v.presence < .5 || !(v.radius > 0)) continue;
            double dx = offset(v.isCyclone() ? v.x : v.cx, cx, side, wrapped);
            double dz = offset(v.isCyclone() ? v.z : v.cz, cz, side, wrapped);
            if (Math.max(Math.abs(dx), Math.abs(dz)) <= span * REACH_SPANS)
                kept.add(new Mark(v, dx, dz));
        }
        if (kept.isEmpty()) return marks;
        kept.sort(Comparator.comparingDouble(p -> p.dx * p.dx + p.dz * p.dz));
        int count = Math.min(MAX_CELLS, kept.size());
        ByteBuffer out = ByteBuffer.allocate(Math.min(MAX_CELLS * CELL_BYTES, count * CELL_BYTES + marks.length));
        for (int i = 0; i < count; i++) {
            var p = kept.get(i);
            var v = p.view;
            int kind = v.isCyclone() ? CYCLONE : v.kind == VortexRec.KIND_WATERSPOUT ? WATERSPOUT : TORNADO;
            float r = v.isCyclone() && v.r17 > 0 ? v.r17 : v.radius;
            out.putShort((short) markerOffset(v.isCyclone() ? v.x : v.cx, gridX, span, side, wrapped))
                    .putShort((short) markerOffset(v.isCyclone() ? v.z : v.cz, gridZ, span, side, wrapped))
                    .putShort((short) Math.clamp(Math.round(r), 1, 65535))
                    .put((byte) (hold ? 0 : velocity(v.vx, CELL_VELOCITY_STEP)))
                    .put((byte) (hold ? 0 : velocity(v.vz, CELL_VELOCITY_STEP)))
                    .put((byte) (kind | ((v.stage & 7) << 3))).put((byte) Math.clamp((int) v.vmax, 0, 255))
                    .put(v.kind).put((byte) 0);
        }
        return out.put(marks, 0, out.remaining()).array();
    }

    private static void towerCover(byte[] sky, int n, int cx, int cz, int span, double side,
                                   boolean wrapped, CellView tower) {
        double step = span / (double) n;
        double radius2 = tower.r * tower.r;
        for (int j = 0; j < n; j++) {
            double z = cz + (j + .5 - .5 * n) * step;
            double dz = offset(tower.z, z, side, wrapped);
            if (Math.abs(dz) >= tower.r || !wrapped && (z < -.5 * side || z >= .5 * side)) continue;
            for (int i = 0; i < n; i++) {
                double x = cx + (i + .5 - .5 * n) * step;
                if (!wrapped && (x < -.5 * side || x >= .5 * side)) continue;
                double dx = offset(tower.x, x, side, wrapped);
                double rr = dx * dx + dz * dz;
                if (rr >= radius2) continue;
                double cover = 1 - AtmosMath.smooth(rr / radius2);
                int at = (j * n + i) * LAYERS;
                sky[at] = quantize(Math.max((sky[at] & 255) / 255., cover));
                sky[at + 1] = quantize(Math.max((sky[at + 1] & 255) / 255., cover));
            }
        }
    }

    // Core already projects the rotating outflow and rainbands. Refine only the
    // moving wall and eye after the towers, leaving precipitation untouched.
    private static void cycloneCover(byte[] sky, int n, int cx, int cz, int span, double side,
                                     boolean wrapped, WeatherFrame frame, VortexView v) {
        int col = frame.globalColumnOf(v.x) - frame.originX();
        int row = frame.globalRowOf(v.z) - frame.originZ();
        // A new vortex can arrive before its first cloud projection.
        boolean projected = col >= 0 && col < frame.cellsX() && row >= 0 && row < frame.cellsZ()
                && frame.value(frame.index(col, row), WeatherFrame.Field.CLOUD_HIGH) > 0;
        double step = span / (double) n, edge = Math.min(25_000, (projected ? 1.5 : 6) * v.radius);
        double strength = v.presence * AtmosMath.smooth(v.vmax / 40.0);
        double eyeRadius = Math.min(v.eyeRadius, .5 * v.radius);
        double clear = eyeRadius > 0 ? HollandProfile.eyeClear(v.vmax) * v.presence : 0;
        // A corner touches four samples at sqrt(0.5) pitches. Widen the taper
        // for the map filter, keeping the high eyewall sharper. Fade the correction
        // when one sample spans several wind radii.
        double inner = Math.max(.8 * eyeRadius, .71 * Math.min(step, v.radius));
        double outer = Math.max(1.1 * eyeRadius, 1.45 * Math.min(step, v.radius));
        double highOuter = Math.min(outer, 1.1 * v.radius);
        clear *= 1 - AtmosMath.smooth(step / v.radius - 1.5);
        for (int j = 0; j < n; j++) {
            double z = cz + (j + .5 - .5 * n) * step;
            if (!wrapped && (z < -.5 * side || z >= .5 * side)) continue;
            double dz = offset(v.z, z, side, wrapped);
            if (Math.abs(dz) >= edge) continue;
            for (int i = 0; i < n; i++) {
                double x = cx + (i + .5 - .5 * n) * step;
                if (!wrapped && (x < -.5 * side || x >= .5 * side)) continue;
                double dx = offset(v.x, x, side, wrapped);
                double rr = dx * dx + dz * dz;
                if (rr >= edge * edge) continue;
                double r = Math.sqrt(rr);
                double eye = clear * (1 - AtmosMath.smooth((r - inner) / (outer - inner)));
                double highEye = clear * (1 - AtmosMath.smooth((r - inner) / (highOuter - inner)));
                double wall = strength * (1 - AtmosMath.smooth((Math.abs(r / v.radius - 1) - .15) / .35));
                double high = projected ? wall : strength * (1 - AtmosMath.smooth((r / v.radius - 3) / 3));
                int at = (j * n + i) * LAYERS;
                sky[at] = quantize(Math.max((sky[at] & 255) / 255., wall) * (1 - .95 * eye));
                sky[at + 1] = quantize(Math.max((sky[at + 1] & 255) / 255., high) * (1 - .92 * highEye));
            }
        }
    }

    // Reuse the v1 encoders. Only fields carried by map packets are populated.
    private static CellRec[] stormsAt(List<CellView> views) {
        var tally = new FrameQuantizer.Tally();
        List<CellRec> out = new ArrayList<>();
        for (CellView c : views) {
            if (c.kind < FIRST_STORM_KIND || c.kind == CellView.KIND_TC_TOWER || c.r <= 0) continue;
            out.add(new CellRec((int) c.id, c.x, c.z, velocity(c.vx, CELL_VELOCITY_STEP), velocity(c.vz, CELL_VELOCITY_STEP),
                    Math.round(c.r), c.kind | (c.stage << 3), Math.round(c.a * 255), 0,
                    FrameQuantizer.logCode(c.coreRate, FrameQuantizer.RATE_X0, tally),
                    (int) Math.round(c.flashPerMin / FrameQuantizer.FLASH_STEP), 0, 0, 0, 0, 0, 0, 0, 0, 0));
        }
        return out.toArray(CellRec[]::new);
    }

    private static SysRec[] pressureAt(AtmosphereWeatherAdapter.FramePair pair, int x, int z, double reach) {
        List<SystemView> views = new ArrayList<>();
        WeatherSampler.systems(pair.a(), pair.b(), x, z, reach, pair.tick(), views);
        SysRec[] out = new SysRec[views.size()];
        for (int i = 0; i < out.length; i++) {
            SystemView s = views.get(i);
            out[i] = new SysRec((int) s.id, s.x, s.z, velocity(s.vx, SYSTEM_VELOCITY_STEP), velocity(s.vz, SYSTEM_VELOCITY_STEP),
                    Math.round(s.coreRadius), (int) Math.round(s.dpPeak / FrameQuantizer.SYSTEM_DP_STEP), 0, s.high ? 1 : 0, 0, 0, 0);
        }
        return out;
    }

    private static int velocity(float speed, double step) {
        return Math.clamp(Math.round(speed / step), -128, 127);
    }

    private static int centre(int requested, int side, boolean wrapped, double pitch, int margin) {
        int half = side / 2;
        int at = wrapped ? (int) wrap(requested, side) : Math.clamp(requested, -half, half - 1);
        long snapped = Math.round(Math.round(at / pitch) * pitch);
        // Near a full-world view the cap can consume the margin. Never crop the requested square
        // or teleport an east-edge camera to the opposite edge of a wrapped map.
        return Math.clamp(snapped, Math.max(-half, at - margin), Math.min(half - 1, at + margin));
    }

    /** {@code grid * grid} map cells of three bytes: low (and middle) cloud, high cloud, strength and phase. */
    static byte[] layers(WeatherFrame f, int cx, int cz, int span, int grid) {
        return layers(new LayerTime(f, f, 0), cx, cz, span, grid);
    }

    // Never address another source or a differently cropped window by the first grid's indices.
    private static boolean sameGrid(WeatherFrame a, WeatherFrame b) {
        return a.sourceId() == b.sourceId() && a.topology() == b.topology() && a.cellWidth() == b.cellWidth()
                && a.globalCellsX() == b.globalCellsX() && a.globalCellsZ() == b.globalCellsZ()
                && a.originX() == b.originX() && a.originZ() == b.originZ()
                && a.cellsX() == b.cellsX() && a.cellsZ() == b.cellsZ();
    }

    // One per reply. Use the live time bracket on the map's native lattice, retaining
    // the existing spatial filters rather than running the full point sampler per tap.
    private record LayerTime(WeatherFrame a, WeatherFrame b, double alpha) {
        double value(int i, WeatherFrame.Field field) {
            double first = a.value(i, field);
            return a == b ? first : first + alpha * (b.value(i, field) - first);
        }

        // Interpolate delivered liquid, not the phase of a potentially dry neighbour.
        double rainFraction(int i, double rate) {
            double first = a.value(i, WeatherFrame.Field.RAIN_FRAC);
            if (a == b || rate == 0) return first;
            double second = b.value(i, WeatherFrame.Field.RAIN_FRAC);
            if (first == second) return first;
            double share = alpha * b.value(i, WeatherFrame.Field.PRECIP) / rate;
            return first + share * (second - first);
        }
    }

    private static byte[] layers(LayerTime time, int cx, int cz, int span, int grid) {
        WeatherFrame f = time.a();
        byte[] out = new byte[grid * grid * LAYERS];
        double side = f.globalCellsX() * f.cellWidth(), halfSide = side / 2;
        boolean wrapped = f.topology() == PlanetConfig.Topology.WRAPPED;
        double step = span / (double) grid;
        if (step > f.cellWidth()) {
            // A Large or Very Large overview spans multiple weather cells per pixel.
            // Integrate their actual overlap, including fractional pans and wrapped edges.
            double pitch = step / f.cellWidth();
            if (cx == 0 && cz == 0 && span == side && pitch == (int) pitch
                    && f.originX() == 0 && f.originZ() == 0
                    && f.cellsX() == grid * pitch && f.cellsZ() == grid * pitch && f.globalCellsZ() == f.cellsZ()) {
                overview(time, (int) pitch, out);
                return out;
            }
            double left = (cx + halfSide - span * .5) / f.cellWidth();
            double top = (cz + halfSide - span * .5) / f.cellWidth();
            for (int z = 0; z < grid; z++) {
                for (int x = 0; x < grid; x++) {
                    area(time, left + x * pitch, top + z * pitch, pitch, wrapped, out, (z * grid + x) * LAYERS);
                }
            }
            return out;
        }
        // Each axis is independent. Resolve wrapping and window membership once per
        // column/row, keeping the exact sub-cell position only for close zoom.
        int[] columns = new int[grid];
        double[] positions = step < f.cellWidth() ? new double[grid] : null;
        for (int x = 0; x < grid; x++) {
            double wx = cx + (x + .5 - grid * .5) * step;
            if (wrapped) wx = wrap(wx, side);
            else if (wx < -halfSide || wx >= halfSide) {
                columns[x] = -1;
                continue;
            }
            columns[x] = f.globalColumnOf(wx) - f.originX();
            if (positions != null) positions[x] = wx;
        }
        for (int z = 0; z < grid; z++) {
            double wz = cz + (z + .5 - grid * .5) * step;
            if (wrapped) wz = wrap(wz, side);
            else if (wz < -halfSide || wz >= halfSide) continue;
            int gz = f.globalRowOf(wz) - f.originZ();
            if (gz < 0 || gz >= f.cellsZ()) continue;
            for (int x = 0; x < grid; x++) {
                int gx = columns[x];
                if (gx < 0 || gx >= f.cellsX()) continue;
                int o = (z * grid + x) * LAYERS;
                if (positions != null) {
                    interpolate(time, positions[x], wz, halfSide, wrapped, out, o);
                    continue;
                }
                int cell = f.index(gx, gz);
                out[o] = quantize(Math.max(time.value(cell, WeatherFrame.Field.CLOUD_LOW), time.value(cell, WeatherFrame.Field.CLOUD_MID)));
                out[o + 1] = quantize(time.value(cell, WeatherFrame.Field.CLOUD_HIGH));
                double wet = time.value(cell, WeatherFrame.Field.PRECIP);
                out[o + 2] = precipByte(wet, time.rainFraction(cell, wet));
            }
        }
        return out;
    }

    // Full Large and Very Large surveys cover exact 2x2 or 4x4 groups. Every tap
    // is in range with weight one. Keep the same row order and native rain cutoff.
    private static void overview(LayerTime time, int pitch, byte[] out) {
        int n = time.a().cellsX(), o = 0;
        double total = (double) pitch * pitch;
        for (int z = 0; z < n; z += pitch) {
            for (int x = 0; x < n; x += pitch) {
                double deck = 0, high = 0, rate = 0, liquid = 0;
                for (int j = 0; j < pitch; j++) {
                    int row = (z + j) * n + x;
                    for (int i = row; i < row + pitch; i++) {
                        deck += Math.max(time.value(i, WeatherFrame.Field.CLOUD_LOW), time.value(i, WeatherFrame.Field.CLOUD_MID));
                        high += time.value(i, WeatherFrame.Field.CLOUD_HIGH);
                        double wet = time.value(i, WeatherFrame.Field.PRECIP);
                        if (wet >= MIN_RATE) {
                            rate += wet;
                            liquid += wet * time.rainFraction(i, wet);
                        }
                    }
                }
                out[o] = quantize(deck / total);
                out[o + 1] = quantize(high / total);
                if (rate > 0) out[o + 2] = encodeRate(rate / total, liquid / rate);
                o += LAYERS;
            }
        }
    }

    private static void area(LayerTime time, double x, double z, double pitch, boolean wrapped, byte[] out, int o) {
        WeatherFrame f = time.a();
        double right = x + pitch, bottom = z + pitch;
        double total = 0, deck = 0, high = 0, rate = 0, liquid = 0;
        for (int j = (int) Math.floor(z); j < bottom; j++) {
            int gz = (wrapped ? Math.floorMod(j, f.globalCellsZ()) : j) - f.originZ();
            if (gz < 0 || gz >= f.cellsZ()) continue;
            double height = Math.min(j + 1, bottom) - Math.max(j, z);
            for (int k = (int) Math.floor(x); k < right; k++) {
                int gx = (wrapped ? Math.floorMod(k, f.globalCellsX()) : k) - f.originX();
                if (gx < 0 || gx >= f.cellsX()) continue;
                int i = f.index(gx, gz);
                double weight = height * (Math.min(k + 1, right) - Math.max(k, x));
                total += weight;
                deck += weight * Math.max(time.value(i, WeatherFrame.Field.CLOUD_LOW), time.value(i, WeatherFrame.Field.CLOUD_MID));
                high += weight * time.value(i, WeatherFrame.Field.CLOUD_HIGH);
                // The visibility threshold belongs to a native cell. Applying it again to
                // the footprint mean would erase a narrow, otherwise visible shower.
                double wet = time.value(i, WeatherFrame.Field.PRECIP);
                if (wet >= MIN_RATE) {
                    rate += wet * weight;
                    liquid += wet * weight * time.rainFraction(i, wet);
                }
            }
        }
        if (total == 0) return;
        out[o] = quantize(deck / total);
        out[o + 1] = quantize(high / total);
        if (rate > 0) out[o + 2] = encodeRate(rate / total, liquid / rate);
    }

    /** Close zoom only. Interpolate column-centred rates before quantization and weight phase by
     * actual water, so a dry neighbour cannot turn rain into snow. No extra weather queries. */
    private static void interpolate(LayerTime time, double x, double z, double half, boolean wrapped, byte[] out, int o) {
        WeatherFrame f = time.a();
        double u = (x + half) / f.cellWidth() - .5, v = (z + half) / f.cellWidth() - .5;
        int ix = (int) Math.floor(u), iz = (int) Math.floor(v);
        double fx = u - ix, fz = v - iz;
        double low = 0, mid = 0, high = 0, rate = 0, liquid = 0;
        for (int dz = 0; dz < 2; dz++) {
            int gz = neighbour(iz + dz, f.globalCellsZ(), wrapped) - f.originZ();
            if (gz < 0 || gz >= f.cellsZ()) continue;
            for (int dx = 0; dx < 2; dx++) {
                int gx = neighbour(ix + dx, f.globalCellsX(), wrapped) - f.originX();
                if (gx < 0 || gx >= f.cellsX()) continue;
                int i = f.index(gx, gz);
                double weight = (dx == 0 ? 1 - fx : fx) * (dz == 0 ? 1 - fz : fz);
                low += weight * time.value(i, WeatherFrame.Field.CLOUD_LOW);
                mid += weight * time.value(i, WeatherFrame.Field.CLOUD_MID);
                high += weight * time.value(i, WeatherFrame.Field.CLOUD_HIGH);
                double wet = time.value(i, WeatherFrame.Field.PRECIP);
                rate += weight * wet;
                liquid += weight * wet * time.rainFraction(i, wet);
            }
        }
        out[o] = quantize(Math.max(low, mid));
        out[o + 1] = quantize(high);
        out[o + 2] = precipByte(rate, rate > 0 ? liquid / rate : 0);
    }

    private static int neighbour(int index, int count, boolean wrapped) {
        return wrapped ? Math.floorMod(index, count) : Math.clamp(index, 0, count - 1);
    }

    /** The cells of kind THUNDER and above near the centre, nearest first, at most {@link #MAX_CELLS}, 12 bytes each. */
    static byte[] cells(CellRec[] records, int cx, int cz, int span, double side, boolean wrapped) {
        return cells(records, cx, cz, span, side, wrapped, false, cx, cz);
    }

    private static byte[] cells(CellRec[] records, int cx, int cz, int span, double side, boolean wrapped, boolean hold, int gridX, int gridZ) {
        List<double[]> kept = new ArrayList<>();
        List<CellRec> list = new ArrayList<>();
        for (CellRec c : records) {
            if ((c.kindStage() & 7) < FIRST_STORM_KIND) continue;
            double dx = offset(c.x(), cx, side, wrapped), dz = offset(c.z(), cz, side, wrapped);
            if (Math.abs(dx) > span * REACH_SPANS || Math.abs(dz) > span * REACH_SPANS) continue;
            list.add(c);
            kept.add(new double[] {dx, dz});
        }
        Integer[] order = new Integer[list.size()];
        for (int i = 0; i < order.length; i++) order[i] = i;
        java.util.Arrays.sort(order, Comparator.comparingDouble(i -> kept.get(i)[0] * kept.get(i)[0] + kept.get(i)[1] * kept.get(i)[1]));
        int n = Math.min(order.length, MAX_CELLS);
        ByteBuffer b = ByteBuffer.allocate(n * CELL_BYTES);
        for (int k = 0; k < n; k++) {
            CellRec c = list.get(order[k]);
            b.putShort((short) markerOffset(c.x(), gridX, span, side, wrapped))
                    .putShort((short) markerOffset(c.z(), gridZ, span, side, wrapped))
                    .putShort((short) Math.min(c.r(), 0xFFFF)).put((byte) (hold ? 0 : c.vx())).put((byte) (hold ? 0 : c.vz()))
                    .put((byte) c.kindStage()).put((byte) c.coreQ()).put((byte) c.ageQ()).put((byte) c.flashQ());
        }
        return b.array();
    }

    /** The synoptic systems near the centre, nearest first, at most {@link #MAX_SYSTEMS}, 10 bytes each. */
    static byte[] systems(SysRec[] records, int cx, int cz, int span, double side, boolean wrapped) {
        return systems(records, cx, cz, span, side, wrapped, false, cx, cz);
    }

    private static byte[] systems(SysRec[] records, int cx, int cz, int span, double side, boolean wrapped, boolean hold, int gridX, int gridZ) {
        List<double[]> kept = new ArrayList<>();
        List<SysRec> list = new ArrayList<>();
        for (SysRec s : records) {
            double dx = offset(s.x(), cx, side, wrapped), dz = offset(s.z(), cz, side, wrapped);
            if (Math.abs(dx) > span * REACH_SPANS || Math.abs(dz) > span * REACH_SPANS) continue;
            list.add(s);
            kept.add(new double[] {dx, dz});
        }
        Integer[] order = new Integer[list.size()];
        for (int i = 0; i < order.length; i++) order[i] = i;
        java.util.Arrays.sort(order, Comparator.comparingDouble(i -> kept.get(i)[0] * kept.get(i)[0] + kept.get(i)[1] * kept.get(i)[1]));
        int n = Math.min(order.length, MAX_SYSTEMS);
        ByteBuffer b = ByteBuffer.allocate(n * SYSTEM_BYTES);
        for (int k = 0; k < n; k++) {
            SysRec s = list.get(order[k]);
            b.putShort((short) markerOffset(s.x(), gridX, span, side, wrapped))
                    .putShort((short) markerOffset(s.z(), gridZ, span, side, wrapped))
                    .putShort((short) Math.min(s.coreR(), 0xFFFF)).put((byte) (hold ? 0 : s.vx())).put((byte) (hold ? 0 : s.vz()))
                    .put((byte) s.dpPeakQ()).put((byte) s.sign());
        }
        return b.array();
    }

    /** Signed distance from the centre to {@code v}, the minimum image on a wrapped map. */
    static double offset(double v, double centre, double side, boolean wrapped) {
        double d = v - centre;
        return wrapped ? d - side * Math.rint(d / side) : d;
    }

    // Preserve the side of the half-open border in the image selected for this packet.
    // Rounding +8191 to +8192 on a Small overview would hide the symbol on bounded
    // terrain and move it to the opposite pole on a wrapped globe. Keep halo markers
    // outside too. REACH_SPANS leaves room for a one-unit correction in either direction.
    private static int markerOffset(double position, int centre, int span, double side, boolean wrapped) {
        double delta = offset(position, centre, side, wrapped);
        int q = quantizeOffset(delta, span);
        double actual = centre + delta, decoded = centre + q * (span / OFFSET_UNITS);
        double boundary = actual < 0 ? -side * .5 : side * .5;
        if ((actual < boundary) == (decoded < boundary)) return q;
        return actual < boundary ? q - 1 : q + 1;
    }

    static int quantizeOffset(double blocks, int span) {
        return (int) Math.clamp(Math.round(blocks / span * OFFSET_UNITS), Short.MIN_VALUE, Short.MAX_VALUE);
    }

    static byte quantize(double value) {
        return (byte) Math.round(Math.clamp(value, 0, 1) * 255);
    }

    /** Strength in the high 6 bits (square root of the rate against {@link #FULL_RATE}), phase in the low 2. */
    static byte precipByte(double ratePerTick, double rainFraction) {
        return encodeRate(ratePerTick < MIN_RATE ? 0 : ratePerTick, rainFraction);
    }

    private static byte encodeRate(double ratePerTick, double rainFraction) {
        int strength = (int) Math.round(Math.sqrt(Math.clamp(ratePerTick / FULL_RATE, 0, 1)) * 63);
        int phase = rainFraction < 96 / 255.0 ? SNOW : rainFraction > 160 / 255.0 ? RAIN : MIXED;
        return (byte) (strength << 2 | phase);
    }

    /** The strength byte (0 to 255) of a precipitation byte. */
    static int strengthOf(int precipByte) {
        return (int) Math.round((precipByte >> 2) * 255 / 63.0);
    }

    private static double wrap(double value, double side) {
        double half = side / 2;
        return value - side * Math.floor((value + half) / side);
    }

    /** One general-deck draw submission while preserving low/high strength in hue and opacity. */
    public static int deckColour(int low, int high) {
        low = Math.clamp(low, 0, 255);
        high = Math.clamp(high, 0, 255);
        int cover = Math.max(low, high), sum = low + high;
        if (cover < 7) return 0;
        int alpha = Math.clamp(5 + (int) Math.round(Math.sqrt(cover / 255.0) * 72), 0, 92);
        int red = (159 * low + 201 * high) / sum, green = (173 * low + 216 * high) / sum, blue = (178 * low + 224 * high) / sum;
        return alpha << 24 | red << 16 | green << 8 | blue;
    }
}
