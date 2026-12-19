package org.realisticworldgen.fabric;

import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.atmosphere.AtmosMotion;
import org.realisticworldgen.planet.atmosphere.AtmosTropical;
import org.realisticworldgen.planet.atmosphere.AtmosphereReadout;
import org.realisticworldgen.planet.atmosphere.Perturbation;
import org.realisticworldgen.planet.atmosphere.Perturbations;
import org.realisticworldgen.planet.atmosphere.VortexParams;
import org.realisticworldgen.planet.atmosphere.VortexView;
import org.realisticworldgen.planet.atmosphere.WeatherSample;
import org.realisticworldgen.planet.atmosphere.WeatherSampler;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

/**
 * {@code /weather} as perturbations of the live atmosphere: {@code storm}, {@code event <kind>}, {@code wind}, vanilla
 * {@code rain}, {@code thunder} and {@code clear}, {@code query}, and {@code reset} (LW-4), and the severe vortices
 * {@code hurricane}, {@code tornado} and {@code waterspout} (SV-12, refused while {@link VortexParams#enabled()} is false;
 * {@code query} adds the vortex lines). A command does not set an
 * override on the snapshot weather: it appends a {@link Perturbation} to the atmosphere's journal (see
 * {@link AtmosphereService#inject}), and the weather it makes forms in the real simulation and reaches the ground through the
 * ledger like natural weather. The perturbation enters only the first step that has not been committed, so the weather shows
 * 100 to 300 ticks (about 5 to 15 s) after the command; the reply says so. A level whose atmosphere is not running answers
 * with the {@link AtmosphereGate} reason and changes nothing.
 *
 * <p>Before injecting, each kind is checked against the sample at the place it forms ({@link #refusal}): a blizzard that could
 * not reach freezing, a freezing rain with no precipitation or a warm ground, a sandstorm with no sand and a command the
 * stepper would ignore are refused with the reason, never a silent no-op.
 *
 * <p>The text builders are pure ({@link #bearingDegrees}, {@link #compass}, {@link #stormReply}, {@link #eventReply},
 * {@link #windReply}, {@link #clearReply}, {@link #resetReply}, {@link #refusalLine}) so the tests check the wording and the
 * numbers without a server.
 */
public final class AtmosphereCommands {
    private AtmosphereCommands() {}

    /** The "forming" notice every injected storm carries: the perturbation applies 1 to 3 steps from now. */
    public static final String FORMING = "forming over the next ~15 s";

    /**
     * The failure line of a command on a level whose atmosphere does not answer: it carries the gate reason (cube planet,
     * weather switched off, failed, loaded late), or null when the reason is not a fault (a healthy or starting run). Pure.
     */
    static String notRunning(String gateReason) {
        return AtmosphereGate.fault(gateReason)
                ? "No atmosphere runs on this level, so it is calm, dry and clear (" + gateReason + "); nothing was changed." : null;
    }

    /** The {@code storm} literal for the {@code /weather} tree: {@code storm [intensity 0..4] [here]}. */
    static LiteralArgumentBuilder<CommandSourceStack> stormNode() {
        return literal("storm")
                .executes(c -> storm(c.getSource(), 1.0, false))
                .then(literal("here").executes(c -> storm(c.getSource(), 1.0, true)))
                .then(argument("intensity", DoubleArgumentType.doubleArg(0, Perturbations.INTENSITY_MAX))
                        .executes(c -> storm(c.getSource(), DoubleArgumentType.getDouble(c, "intensity"), false))
                        .then(literal("here").executes(c -> storm(c.getSource(), DoubleArgumentType.getDouble(c, "intensity"), true))));
    }

    // ---- the command bodies (server thread) -------------------------------------------------------------------------

    static int storm(CommandSourceStack s, double intensity, boolean here) {
        ServerLevel level = s.getLevel();
        if (!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator)) {
            s.sendFailure(Component.literal("Atmosphere storms exist only in a planet dimension."));
            return 0;
        }
        String refusal = notRunning(AtmosphereGate.reason(level));
        if (refusal != null) {
            s.sendFailure(Component.literal(refusal));
            return 0;
        }
        var p = s.getPosition();
        double[] wind = windAt(level, p.x, p.y, p.z);
        var result = AtmosphereService.inject(level, new AtmosphereService.Request(Perturbation.Kind.STORM, p.x, p.z, intensity,
                0, here));
        if (!result.accepted()) {
            s.sendFailure(Component.literal("The storm was not started: " + result.why()));
            return 0;
        }
        String text = stormReply(intensity, here, wind == null ? Double.NaN : wind[0], wind == null ? Double.NaN : wind[1],
                result.evictsOldest());
        s.sendSuccess(() -> Component.literal(text), true);
        return 1;
    }

    /**
     * Vanilla {@code /weather clear [duration]} on the atmosphere. Always true on a planet level (the mixin then cancels
     * vanilla's): the reply or the reason is sent. Server thread.
     */
    public static boolean clear(CommandSourceStack s, long durationTicks) {
        ServerLevel level = s.getLevel();
        if (!usable(s)) return true;
        var p = s.getPosition();
        var result = AtmosphereService.inject(level, new AtmosphereService.Request(Perturbation.Kind.CLEAR, p.x, p.z, 1.0,
                durationTicks < 1 ? 0 : durationTicks, true));
        if (!result.accepted()) {
            s.sendFailure(Component.literal("The clearing was not started: " + result.why()));
            return true;
        }
        long shown = durationTicks < 1 ? Perturbations.DEFAULT_DURATION_TICKS : durationTicks;
        String text = clearReply(shown, result.evictsOldest());
        s.sendSuccess(() -> Component.literal(text), true);
        return true;
    }

    /**
     * {@code /weather reset} and {@code auto}: ramps every commanded perturbation out of the atmosphere. True when handled (a
     * planet level); false elsewhere.
     */
    public static boolean reset(CommandSourceStack s) {
        ServerLevel level = s.getLevel();
        if (!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator)) return false;
        String gateReason = AtmosphereGate.reason(level);
        if (notRunning(gateReason) != null) {
            s.sendSuccess(() -> Component.literal("The atmosphere is not running on this level (" + gateReason
                    + "); there is nothing to reset."), true);
            return true;
        }
        var result = AtmosphereService.resetPerturbations(level);
        if (!result.accepted()) {
            s.sendFailure(Component.literal("Nothing was reset: " + result.why()));
        } else {
            s.sendSuccess(() -> Component.literal(resetReply()), true);
        }
        return true;
    }

    /** True for a planet level whose atmosphere answers; otherwise tells the player why and returns false. */
    private static boolean usable(CommandSourceStack s) {
        ServerLevel level = s.getLevel();
        if (!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator)) {
            s.sendFailure(Component.literal("Regional modeled weather is available only in a planet dimension; vanilla weather was not changed."));
            return false;
        }
        String refusal = notRunning(AtmosphereGate.reason(level));
        if (refusal != null) {
            s.sendFailure(Component.literal(refusal));
            return false;
        }
        return true;
    }

    /**
     * {@code /weather query}: the readout of the atmosphere at the player, then the severe-vortex lines (SV-12,
     * {@link #queryLines(ServerLevel, double, double)}: none on a level the {@link AtmosphereGate} does not serve).
     */
    static int query(CommandSourceStack s) {
        if (!usable(s)) return 0;
        var level = s.getLevel();
        var p = s.getPosition();
        var model = ((PlanetChunkGenerator) level.getChunkSource().getGenerator()).model();
        for (String line : AtmosphereService.readout(level, model, p.x, p.y, p.z, false)) {
            s.sendSuccess(() -> Component.literal(line), false);
        }
        for (String line : queryLines(level, p.x, p.z)) {
            s.sendSuccess(() -> Component.literal(line), false);
        }
        return 1;
    }

    /**
     * {@code /weather event <kind> [duration]}, {@code hail [duration] [diameter_mm]} and the vanilla {@code rain} and
     * {@code thunder}: one perturbation of the kind, intensity 1, placed upwind (freezing rain: over the player). Returns 1 when
     * it was queued. {@code extra} is the kind's own numbers (hail: the diameter in mm).
     */
    static int event(CommandSourceStack s, Perturbation.Kind kind, String label, long duration, boolean here, double... extra) {
        if (!usable(s)) return 0;
        ServerLevel level = s.getLevel();
        var p = s.getPosition();
        double[] wind = windAt(level, p.x, p.y, p.z);
        double wx = wind == null ? Double.NaN : wind[0], wz = wind == null ? Double.NaN : wind[1];
        String why = refusal(kind, 1.0, siteAt(level, p.x, p.y, p.z, kind, wx, wz, here));
        if (why != null) {
            s.sendFailure(Component.literal("No " + label + " was started: " + why));
            return 0;
        }
        var result = AtmosphereService.inject(level, new AtmosphereService.Request(kind, p.x, p.z, 1.0, duration, here, extra));
        if (!result.accepted()) {
            s.sendFailure(Component.literal("The " + label + " was not started: " + result.why()));
            return 0;
        }
        String detail = kind == Perturbation.Kind.HAIL && extra.length > 0 ? String.format(Locale.ROOT, ", hail %.0f mm", extra[0]) : "";
        String text = eventReply(label, kind, detail, duration, here, wx, wz, result.evictsOldest());
        s.sendSuccess(() -> Component.literal(text), true);
        return 1;
    }

    /**
     * {@code /weather wind <speed> <degrees> [duration]}: a wind anomaly equal to the requested vector minus the wind sampled
     * at the player, so the total at the player starts from the request once the ramp ends. Degrees follow the block axes
     * (0 toward +x, east; 90 toward +z, south). Speeds above the atmosphere's {@link #WIND_LIMIT_MPS} are clamped and the reply
     * says so.
     */
    static int wind(CommandSourceStack s, double speed, double degrees, long duration) {
        if (!usable(s)) return 0;
        ServerLevel level = s.getLevel();
        var p = s.getPosition();
        double[] sampled = windAt(level, p.x, p.y, p.z);
        WindPlan plan = windPlan(speed, degrees, sampled == null ? 0.0 : sampled[0], sampled == null ? 0.0 : sampled[1]);
        String why = windRefusal(plan);
        if (why != null) {
            s.sendFailure(Component.literal("The wind was not changed: " + why));
            return 0;
        }
        var result = AtmosphereService.inject(level, windRequest(p.x, p.z, plan, duration));
        if (!result.accepted()) {
            s.sendFailure(Component.literal("The wind was not started: " + result.why()));
            return 0;
        }
        String text = windReply(plan, sampled != null, duration, result.evictsOldest());
        s.sendSuccess(() -> Component.literal(text), true);
        return 1;
    }

    /**
     * The vanilla {@code /weather rain|thunder} (the mixin): {@code RAIN} or {@code STORM} at intensity 1 for the vanilla
     * duration. Always true on a planet level: the reply or the reason is sent, and vanilla's command does not run.
     */
    public static boolean vanilla(CommandSourceStack s, Perturbation.Kind kind, long durationTicks) {
        event(s, kind, kind == Perturbation.Kind.RAIN ? "rain" : "thunderstorm", durationTicks, false);
        return true;
    }

    /** The sample at a point from the level's newest frames, or null when there is none yet (or no sampler). Server thread. */
    private static WeatherSample sampleAt(ServerLevel level, double x, double y, double z) {
        try {
            var snap = AtmosphereService.snapshot(level);
            if (snap == null || snap.frameA() == null || snap.frameB() == null
                    || !(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator gen)) return null;
            int bx = (int) Math.floor(x), bz = (int) Math.floor(z);
            double ground = groundOrUnknown(level.getChunkSource().getChunkNow(bx >> 4, bz >> 4) != null,
                    () -> Heights.free(level,Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bx, bz));
            return WeatherSampler.sample(snap.frameA(), snap.frameB(), x, y, z, ground, snap.targetWeatherTick(),
                    WeatherSampler.surfaceOf(gen.model()), null);
        } catch (RuntimeException e) {
            RealisticWorldgen.LOGGER.warn("[atmosphere] /weather: no sample at the command point", e);
            return null;
        }
    }

    /**
     * The ground height the sampler is given for a column: NaN (the frame's mean surface) when its chunk is not loaded. The
     * anchor of a command is 6 to 25 km upwind, where the chunks usually are not loaded, and {@code getHeight} on them
     * answers the world bottom: a ground that far below the frame's mean surface warms the sampled temperature and could
     * wrongly refuse a blizzard near freezing. A chunk is never loaded for this.
     */
    public static double groundOrUnknown(boolean chunkLoaded, java.util.function.IntSupplier height) {
        return chunkLoaded ? height.getAsInt() : Double.NaN;
    }

    /** The wind at a point from the level's newest frames, m/s as {@code {x, z}}, or null when there is none yet. */
    private static double[] windAt(ServerLevel level, double x, double y, double z) {
        WeatherSample w = sampleAt(level, x, y, z);
        return w == null ? null : new double[] {w.windX, w.windZ};
    }

    /** What the feasibility checks read at the place a kind forms; {@code known} is false when there is no sample yet. */
    public record Site(boolean known, double surfaceC, boolean precipitating, boolean sandSupply) {
        /** No sample: the temperature and precipitation checks are skipped, and sand is taken as present. */
        public static final Site UNKNOWN = new Site(false, Double.NaN, false, true);
    }

    /** The site of a command: the sample where the kind forms (the anchor), and the sand at the anchor or under the player. */
    private static Site siteAt(ServerLevel level, double x, double y, double z, Perturbation.Kind kind, double wx, double wz,
                               boolean here) {
        double[] at = anchorPoint(x, z, kind, wx, wz, here);
        WeatherSample w = sampleAt(level, at[0], y, at[1]);
        if (w == null) return Site.UNKNOWN;
        boolean sand = true;
        if (kind == Perturbation.Kind.SANDSTORM && level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator gen) {
            sand = hasSand(level, gen.model(), at[0], at[1]) || hasSand(level, gen.model(), x, z);
        }
        return new Site(true, w.surfaceC, precipitating(w), sand);
    }

    private static boolean hasSand(ServerLevel level, PlanetModel model, double x, double z) {
        return SandSupply.levelSupplies(level, model, (int) Math.round(x), (int) Math.round(z));
    }

    static boolean precipitating(WeatherSample w) {
        return w.rainMmPerTick > 0 || w.snowMmPerTick > 0 || w.rainIntensity > 0 || w.snowIntensity > 0 || w.freezingRain > 0
                || w.drizzle > 0;
    }

    // ---- severe vortices (SV-12) ----------------------------------------------------------------------------------------

    /** What the commands say when the vortex physics is switched off in this build. */
    public static final String VORTICES_OFF = "Severe vortices (hurricanes, tornadoes, waterspouts) are not enabled in this "
            + "build, so nothing was changed.";

    /** The open-water share the hurricane's ocean must have (the natural fetch gate), and the waterspout's water share. */
    public static final double OCEAN_SHARE_MIN = AtmosTropical.FETCH_MIN, WATER_SHARE_MIN = 0.6;

    /** The share of open water (0 to 1) around a point; the live one reads the planet model. */
    @FunctionalInterface
    public interface WaterProbe {
        double share(double x, double z);
    }

    /** The {@code hurricane} literal: {@code hurricane [category 1..5] [here]}. Category 3 when omitted. */
    static LiteralArgumentBuilder<CommandSourceStack> hurricaneNode() {
        return literal("hurricane")
                .executes(c -> hurricane(c.getSource(), 3, false))
                .then(literal("here").executes(c -> hurricane(c.getSource(), 3, true)))
                .then(argument("category", IntegerArgumentType.integer(1, 5))
                        .executes(c -> hurricane(c.getSource(), IntegerArgumentType.getInteger(c, "category"), false))
                        .then(literal("here").executes(c -> hurricane(c.getSource(), IntegerArgumentType.getInteger(c, "category"), true))));
    }

    /** The {@code tornado} literal: {@code tornado [rating 0..5] [here]}. EF2 when omitted. */
    static LiteralArgumentBuilder<CommandSourceStack> tornadoNode() {
        return literal("tornado")
                .executes(c -> tornado(c.getSource(), 2, false))
                .then(literal("here").executes(c -> tornado(c.getSource(), 2, true)))
                .then(argument("rating", IntegerArgumentType.integer(0, 5))
                        .executes(c -> tornado(c.getSource(), IntegerArgumentType.getInteger(c, "rating"), false))
                        .then(literal("here").executes(c -> tornado(c.getSource(), IntegerArgumentType.getInteger(c, "rating"), true))));
    }

    /** The {@code waterspout} literal: {@code waterspout [here]} (both find the nearest water within 500 blocks). */
    static LiteralArgumentBuilder<CommandSourceStack> waterspoutNode() {
        return literal("waterspout")
                .executes(c -> waterspout(c.getSource()))
                .then(literal("here").executes(c -> waterspout(c.getSource())));
    }

    /**
     * Common gate of the three commands; false (after telling the player) when the command cannot run. Server thread. The
     * same admission as the LW-4 commands ({@link #usable}: a planet level on atmosphere authority), plus the
     * {@link AtmosphereGate} (a failed or paused level refuses with its reason) and the vortex switch. An admitted command is
     * injected like any other, so a cap refusal in the step comes back as the LW-4 follow-up line ({@link #refusalLine}).
     */
    private static boolean severeAllowed(CommandSourceStack s, String what, String command) {
        ServerLevel level = s.getLevel();
        if (!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator)) {
            s.sendFailure(Component.literal("Atmosphere " + what + " exist only in a planet dimension."));
            return false;
        }
        if (!AtmosphereGate.served(level)) {
            String reason = AtmosphereGate.reason(level);
            s.sendFailure(Component.literal("This level has no running weather" + (reason == null ? "" : " (" + reason + ")")
                    + ", so /weather " + command + " cannot run; nothing was changed."));
            return false;
        }
        if (!usable(s)) return false;
        if (!VortexParams.enabled()) {
            s.sendFailure(Component.literal(VORTICES_OFF));
            return false;
        }
        return true;
    }

    static int hurricane(CommandSourceStack s, int category, boolean here) {
        if (!severeAllowed(s, "hurricanes", "hurricane")) return 0;
        ServerLevel level = s.getLevel();
        var gen = (PlanetChunkGenerator) level.getChunkSource().getGenerator();
        var p = s.getPosition();
        double[] wind = windAt(level, p.x, p.y, p.z);
        double wx = wind == null ? Double.NaN : wind[0], wz = wind == null ? Double.NaN : wind[1];
        double[] up = upwindUnit(Double.isFinite(wx) ? wx : 0, Double.isFinite(wz) ? wz : 0);
        var surface = WeatherSampler.surfaceOf(gen.model());
        boolean overLand = surface.nearbyWater(p.x, p.z) < 0.5;
        AtmosphereService.Injected result;
        double bearing, distance;
        if (here) {
            result = AtmosphereService.inject(level, new AtmosphereService.Request(Perturbation.Kind.TROPICAL_CYCLONE, p.x, p.z,
                    1.0, Perturbations.COMMANDED_TC_TICKS, true, category, 0));
            bearing = bearingDegrees(Double.isFinite(wx) ? wx : 0, Double.isFinite(wz) ? wz : 0);
            distance = Perturbations.UPWIND_TC_HERE_M;
        } else {
            double[] o = findOcean(surface::nearbyWater, p.x, p.z, up[0], up[1]);
            if (o == null) {
                s.sendFailure(Component.literal(noOceanReply()));
                return 0;
            }
            result = AtmosphereService.inject(level, new AtmosphereService.Request(Perturbation.Kind.TROPICAL_CYCLONE, o[0], o[1],
                    1.0, Perturbations.COMMANDED_TC_TICKS, false, category, 1));
            bearing = bearingOf(o[0] - p.x, o[1] - p.z);
            distance = Math.hypot(o[0] - p.x, o[1] - p.z);
        }
        if (!result.accepted()) {
            s.sendFailure(Component.literal("The hurricane was not started: " + result.why()));
            return 0;
        }
        String text = hurricaneReply(category, here, bearing, distance, steerSpeed(wx, wz), here && overLand,
                result.evictsOldest());
        s.sendSuccess(() -> Component.literal(text), true);
        return 1;
    }

    static int tornado(CommandSourceStack s, int rating, boolean here) {
        if (!severeAllowed(s, "tornadoes", "tornado")) return 0;
        ServerLevel level = s.getLevel();
        var p = s.getPosition();
        double[] wind = windAt(level, p.x, p.y, p.z);
        double wx = wind == null ? Double.NaN : wind[0], wz = wind == null ? Double.NaN : wind[1];
        var result = AtmosphereService.inject(level, new AtmosphereService.Request(Perturbation.Kind.TORNADO, p.x, p.z, 1.0, 0,
                here, rating, 0));
        if (!result.accepted()) {
            s.sendFailure(Component.literal("The tornado was not started: " + result.why()));
            return 0;
        }
        String text = tornadoReply(rating, here, bearingDegrees(Double.isFinite(wx) ? wx : 0, Double.isFinite(wz) ? wz : 0),
                steerSpeed(wx, wz), result.evictsOldest());
        s.sendSuccess(() -> Component.literal(text), true);
        return 1;
    }

    static int waterspout(CommandSourceStack s) {
        if (!severeAllowed(s, "waterspouts", "waterspout")) return 0;
        ServerLevel level = s.getLevel();
        var gen = (PlanetChunkGenerator) level.getChunkSource().getGenerator();
        var p = s.getPosition();
        double[] w = findWater(WeatherSampler.surfaceOf(gen.model())::nearbyWater, p.x, p.z);
        if (w == null) {
            s.sendFailure(Component.literal(noWaterReply()));
            return 0;
        }
        var result = AtmosphereService.inject(level, new AtmosphereService.Request(Perturbation.Kind.WATERSPOUT, w[0], w[1], 1.0, 0,
                false, 0, 1));
        if (!result.accepted()) {
            s.sendFailure(Component.literal("The waterspout was not started: " + result.why()));
            return 0;
        }
        String text = waterspoutReply(bearingOf(w[0] - p.x, w[1] - p.z), Math.hypot(w[0] - p.x, w[1] - p.z), result.evictsOldest());
        s.sendSuccess(() -> Component.literal(text), true);
        return 1;
    }

    /**
     * The atmosphere lines {@code /weather query} adds (SV-12): the vortices of the level with their ids, nearest first, and
     * the capped storm-damage count. Empty when the level has no atmosphere run. Server thread.
     */
    public static List<String> queryLines(ServerLevel level, double x, double z) {
        if (!AtmosphereGate.served(level)) return List.of();
        double wrapSide = level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator g
                && g.model().config.topology() == org.realisticworldgen.planet.PlanetConfig.Topology.WRAPPED
                ? g.model().config.side() : 0;
        return queryLines(AtmosphereService.vortices(level, x, z), StormDamageStats.counts(level), StormDamageStats.detail(level), x, z, wrapSide);
    }

    /**
     * The vortex lines {@code /planet weather} adds in atmosphere mode (SV-12): one per vortex within 60 km, nearest first,
     * as {@code /planet atmosphere} prints them. Empty when the level has no atmosphere run and when no vortex is alive. Server thread.
     */
    public static List<String> vortexReadout(ServerLevel level, double x, double z) {
        if (!AtmosphereGate.served(level)) return List.of();
        double wrapSide = level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator g
                && g.model().config.topology() == org.realisticworldgen.planet.PlanetConfig.Topology.WRAPPED
                ? g.model().config.side() : 0;
        return AtmosphereReadout.vortexLines(AtmosphereService.vortices(level, x, z), x, z, wrapSide);
    }

    /** The pure body of {@link #queryLines(ServerLevel, double, double)}: {@code damage} is {@code {blocks, entities}}. */
    public static List<String> queryLines(List<VortexView> vortices, long[] damage, double x, double z, double wrapSide) {
        return queryLines(vortices, damage, null, x, z, wrapSide);
    }

    /**
     * As above with the regrowable-damage detail {@code {scoured grass, tufts removed, blocks broken}} (SV-7); a
     * null or all-zero detail adds no line. Level 1 damage grows back, levels 2 and 3 have no undo.
     */
    public static List<String> queryLines(List<VortexView> vortices, long[] damage, long[] detail, double x, double z, double wrapSide) {
        List<String> out = new ArrayList<>();
        List<String> lines = AtmosphereReadout.vortexLines(vortices, x, z, wrapSide, true);
        out.add(lines.isEmpty() ? "Severe vortices: none within 60 km."
                : "Severe vortices (" + lines.size() + ", nearest first):");
        for (String l : lines) out.add("  " + l);
        long blocks = damage == null || damage.length < 1 ? 0 : damage[0];
        long entities = damage == null || damage.length < 2 ? 0 : damage[1];
        out.add(String.format(Locale.ROOT, "Storm damage so far: %d blocks changed, %d entities lifted (counts are capped; "
                + "level 1 damage regrows, levels 2 and 3 have no undo).", blocks, entities));
        if (detail != null && detail.length >= 3 && (detail[0] | detail[1] | detail[2]) != 0)
            out.add(String.format(Locale.ROOT, "  scoured grass %d, tufts removed %d, blocks broken %d.",
                    detail[0], detail[1], detail[2]));
        return out;
    }

    // ---- placement searches (pure) ----------------------------------------------------------------------------------

    /** The unit vector pointing upwind (against the wind); west when calm. */
    static double[] upwindUnit(double windX, double windZ) {
        double sp = Math.hypot(windX, windZ);
        if (!(sp >= Perturbations.CALM_MPS)) return new double[] {-1.0, 0.0};
        return new double[] {-windX / sp, -windZ / sp};
    }

    /** Compass bearing (degrees clockwise from north, 0 to 360) of the offset {@code (dx east, dz south)}. */
    public static double bearingOf(double dx, double dz) {
        double deg = Math.toDegrees(Math.atan2(dx, -dz));
        return deg < 0 ? deg + 360.0 : deg;
    }

    /**
     * The nearest qualifying ocean for a hurricane: the point 30 km upwind of the player if its open-water share is at least
     * {@link #OCEAN_SHARE_MIN}, otherwise the nearest such point to that one on rings of 3 km up to 30 km around it (12
     * bearings each), never more than 60 km from the player; null when there is none.
     */
    public static double[] findOcean(WaterProbe water, double px, double pz, double upX, double upZ) {
        double nx = px + upX * Perturbations.UPWIND_TC_M, nz = pz + upZ * Perturbations.UPWIND_TC_M;
        double maxRing = Perturbations.TC_SEARCH_MAX_M - Perturbations.UPWIND_TC_M;
        for (double ring = 0; ring <= maxRing + 1e-9; ring += 3_000.0) {
            int n = ring == 0 ? 1 : 12;
            for (int k = 0; k < n; k++) {
                double a = 2.0 * Math.PI * k / n;
                double x = nx + ring * Math.cos(a), z = nz + ring * Math.sin(a);
                if (Math.hypot(x - px, z - pz) > Perturbations.TC_SEARCH_MAX_M) continue;
                if (water.share(x, z) >= OCEAN_SHARE_MIN) return new double[] {x, z};
            }
        }
        return null;
    }

    /** The nearest water for a waterspout: the player's own column, then rings of 100 blocks to 500 (8 bearings each); null for none. */
    public static double[] findWater(WaterProbe water, double px, double pz) {
        for (double ring = 0; ring <= Perturbations.WATERSPOUT_REACH_M + 1e-9; ring += 100.0) {
            int n = ring == 0 ? 1 : 8;
            for (int k = 0; k < n; k++) {
                double a = 2.0 * Math.PI * k / n;
                double x = px + ring * Math.cos(a), z = pz + ring * Math.sin(a);
                if (water.share(x, z) >= WATER_SHARE_MIN) return new double[] {x, z};
            }
        }
        return null;
    }

    /** The steering speed used in arrival estimates: the wind speed kept inside the cyclone's 1 to 15 m/s motion range; NaN when unknown. */
    static double steerSpeed(double windX, double windZ) {
        if (!Double.isFinite(windX) || !Double.isFinite(windZ)) return Double.NaN;
        // The cyclone's motion range is on the wind; it travels the weather-motion scale (weather_speed rule) times that.
        return Math.max(AtmosTropical.SPEED_MIN, Math.min(AtmosTropical.SPEED_MAX, Math.hypot(windX, windZ))) * AtmosMotion.scale();
    }

    // ---- feasibility and requests (pure) ----------------------------------------------------------------------------

    /** The atmosphere's single soft wind limit, m/s: a requested speed above it is clamped. */
    public static final double WIND_LIMIT_MPS = 45.0;

    /** Blocks upwind of the player at which a kind forms; 0 when it forms over the player. */
    public static double placementDistance(Perturbation.Kind kind) {
        return switch (kind) {
            case STORM, THUNDERSNOW, HAIL, SANDSTORM -> Perturbations.UPWIND_CELL_M;
            case RAIN, BLIZZARD -> Perturbations.UPWIND_LOW_M;
            default -> 0.0;
        };
    }

    /** The point a kind forms at: {@link #placementDistance} upwind of {@code (x, z)}, west when the wind is calm or unknown. */
    public static double[] anchorPoint(double x, double z, Perturbation.Kind kind, double wx, double wz) {
        return anchorPoint(x, z, kind, wx, wz, false);
    }

    /** Blocks upwind at which a command forms: 0 with {@code here} (it forms over the player, as {@code /weather storm here}). */
    public static double placementDistance(Perturbation.Kind kind, boolean here) {
        return here ? 0.0 : placementDistance(kind);
    }

    /** The anchor of a command, or the command point itself with {@code here}. */
    public static double[] anchorPoint(double x, double z, Perturbation.Kind kind, double wx, double wz, boolean here) {
        double d = placementDistance(kind, here);
        if (d <= 0) return new double[] {x, z};
        double sp = Double.isFinite(wx) && Double.isFinite(wz) ? Math.hypot(wx, wz) : 0.0;
        double ux = sp >= Perturbations.CALM_MPS ? -wx / sp : -1.0, uz = sp >= Perturbations.CALM_MPS ? -wz / sp : 0.0;
        return new double[] {x + ux * d, z + uz * d};
    }

    /**
     * Why a command cannot do what it names, or null when it can. A blizzard cools the surface by at most
     * {@link Perturbations#BLIZZARD_MAX_COLD} and thundersnow by {@link Perturbations#THUNDERSNOW_COLD}: either is refused
     * when the surface would stay above freezing. Freezing rain needs precipitation already falling and a surface below 0 C.
     * A sandstorm needs sand to lift. A command the stepper would ignore (no intensity) is refused as well. Without a sample
     * the temperature and precipitation checks are skipped.
     */
    public static String refusal(Perturbation.Kind kind, double intensity, Site site) {
        if (!(intensity > 0.0)) return "an intensity of 0 changes nothing";
        Site st = site == null ? Site.UNKNOWN : site;
        switch (kind) {
            case BLIZZARD -> {
                double cold = Perturbations.BLIZZARD_MAX_COLD * Math.min(1.0, intensity);
                if (st.known() && st.surfaceC() - cold > 0.0) {
                    return String.format(Locale.ROOT, "the surface where it forms is %.1f C and a blizzard cools it by at most %.0f C, so it "
                            + "would stay above freezing (it needs a surface of %.0f C or less)", st.surfaceC(), cold, cold);
                }
            }
            case THUNDERSNOW -> {
                double cold = Perturbations.THUNDERSNOW_COLD;
                if (st.known() && st.surfaceC() - cold > 0.0) {
                    return String.format(Locale.ROOT, "the surface where it forms is %.1f C and thundersnow cools it by %.0f C, so it "
                            + "would stay above freezing (it needs a surface of %.0f C or less)", st.surfaceC(), cold, cold);
                }
            }
            case FREEZING_RAIN -> {
                if (st.known() && !st.precipitating()) {
                    return "there is no precipitation here for the warm layer to turn into freezing rain";
                }
                if (st.known() && !(st.surfaceC() < 0.0)) {
                    return String.format(Locale.ROOT, "the surface is %.1f C; freezing rain needs it below 0 C", st.surfaceC());
                }
            }
            case SANDSTORM -> {
                if (!st.sandSupply()) return "there is no sand supply upwind or under you for a sandstorm to lift";
            }
            default -> {
            }
        }
        return null;
    }

    /**
     * A wind command worked out from the sample. The anomaly is the requested vector minus the sampled wind, so the total at
     * the player starts at the request ({@code Perturbations} adds the anomaly to what blows there).
     *
     * @param requestedMps the speed asked for
     * @param speed        the speed used (clamped to {@link #WIND_LIMIT_MPS})
     * @param degrees      the direction, 0 toward +x
     * @param sampledX     the wind there now, m/s
     * @param sampledZ     the wind there now, m/s
     * @param anomaly      the added speed, m/s
     * @param toward       the added direction, radians
     */
    public record WindPlan(double requestedMps, double speed, double degrees, double sampledX, double sampledZ, double anomaly,
                           double toward) {
        public boolean clamped() {
            return speed < requestedMps;
        }
    }

    public static WindPlan windPlan(double requestedMps, double degrees, double sampledX, double sampledZ) {
        double speed = Math.max(0.0, Math.min(WIND_LIMIT_MPS, requestedMps));
        double rad = Math.toRadians(degrees);
        double ax = speed * Math.cos(rad) - sampledX, az = speed * Math.sin(rad) - sampledZ;
        return new WindPlan(requestedMps, speed, degrees, sampledX, sampledZ, Math.hypot(ax, az), Math.atan2(az, ax));
    }

    /** Why a wind plan changes nothing (the sampled wind already is the request), or null. */
    public static String windRefusal(WindPlan plan) {
        return plan.anomaly() < 0.05 ? String.format(Locale.ROOT, "the wind here already is %.1f m/s toward %.0f degrees", plan.speed(),
                plan.degrees()) : null;
    }

    /** The request of a wind command: kind WIND at the player, extra {@code [anomaly m/s, heading rad]}. */
    public static AtmosphereService.Request windRequest(double x, double z, WindPlan plan, long durationTicks) {
        return new AtmosphereService.Request(Perturbation.Kind.WIND, x, z, 1.0, durationTicks, true, plan.anomaly(), plan.toward());
    }

    // ---- wording (pure) ---------------------------------------------------------------------------------------------

    /**
     * Compass bearing in degrees clockwise from north (0 to 360) of the direction a storm is placed from the player: upwind,
     * i.e. against the wind ({@code windX} east, {@code windZ} south, as Minecraft's axes). A calm or unknown wind places it
     * west (270), as {@link Perturbations} does.
     */
    public static double bearingDegrees(double windX, double windZ) {
        double sp = Math.hypot(windX, windZ);
        if (!(sp >= Perturbations.CALM_MPS)) return 270.0;
        double ux = -windX / sp, uz = -windZ / sp;
        double deg = Math.toDegrees(Math.atan2(ux, -uz));
        return deg < 0 ? deg + 360.0 : deg;
    }

    /** The eight-point compass word of a bearing. */
    public static String compass(double bearing) {
        String[] names = {"north", "north-east", "east", "south-east", "south", "south-west", "west", "north-west"};
        int i = (int) Math.floor(((bearing % 360.0 + 360.0) % 360.0 + 22.5) / 45.0) % 8;
        return names[i];
    }

    /**
     * The reply of {@code /weather storm}: what was injected, where, the arrival estimate and the growth note. {@code here}
     * puts the first cell on the player; otherwise cells are placed 6,000 blocks upwind and drift in with the
     * steering wind, arriving after {@code distance / |wind|} plus the 600-tick ramp. An unknown wind (NaN) gives no ETA.
     */
    public static String stormReply(double intensity, boolean here, double windX, double windZ, boolean evictsOldest) {
        double i = Math.max(0, Math.min(Perturbations.INTENSITY_MAX, intensity));
        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.ROOT, "Storm of intensity %.1f %s.", i, FORMING));
        if (here) {
            sb.append(" Placed on you; it grows through its stages (towering, mature, dissipating).");
        } else {
            double dist = Perturbations.UPWIND_CELL_M;
            double sp = Double.isFinite(windX) && Double.isFinite(windZ) ? Math.hypot(windX, windZ) : Double.NaN;
            double bearing = bearingDegrees(Double.isFinite(windX) ? windX : 0, Double.isFinite(windZ) ? windZ : 0);
            sb.append(String.format(Locale.ROOT, " Placed %.0f blocks %s of you (bearing %.0f), upwind.", dist, compass(bearing),
                    bearing));
            if (sp >= Perturbations.CALM_MPS) {
                // The storm travels the weather-motion scale (the weather_speed rule) times the wind.
                double travel = sp * AtmosMotion.scale();
                double secs = dist / travel + Perturbation.RAMP_TICKS / 20.0;
                sb.append(String.format(Locale.ROOT, " It drifts in at about %.1f m/s: arrival in about %.0f s (travel %.0f s plus the %d s ramp).",
                        travel, secs, dist / travel, Perturbation.RAMP_TICKS / 20));
            } else {
                sb.append(" The steering wind is calm here, so it will form where it was placed rather than travel.");
            }
        }
        if (evictsOldest) sb.append(" The limit of ").append(Perturbations.CAP).append(" commands was full: the oldest was replaced.");
        return sb.toString();
    }

    /**
     * The reply of {@code /weather event <kind>} and the vanilla rain and thunder: what, where (bearing and distance upwind,
     * or over you), the arrival estimate and the forming note. An unknown wind (NaN) gives no ETA.
     */
    public static String eventReply(String what, Perturbation.Kind kind, String detail, long durationTicks, double windX,
                                    double windZ, boolean evictsOldest) {
        return eventReply(what, kind, detail, durationTicks, false, windX, windZ, evictsOldest);
    }

    /** The event reply; with {@code here} an upwind kind is placed on the player and arrives with its ramp (no drift). */
    public static String eventReply(String what, Perturbation.Kind kind, String detail, long durationTicks, boolean here,
                                    double windX, double windZ, boolean evictsOldest) {
        long shown = durationTicks < 1 ? Perturbations.DEFAULT_DURATION_TICKS : durationTicks;
        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.ROOT, "%s%s for %s %s.", capital(what), detail, LocalWeatherCommands.duration(shown), FORMING));
        double dist = placementDistance(kind, here);
        if (here && placementDistance(kind) > 0) {
            sb.append(String.format(Locale.ROOT, " Placed on you, not upwind: it builds over the %d s ramp, then moves with the steering wind.",
                    Perturbation.RAMP_TICKS / 20));
        } else if (dist <= 0) {
            sb.append(" It forms over you");
            sb.append(kind == Perturbation.Kind.FREEZING_RAIN
                    ? String.format(Locale.ROOT, ": warm air builds aloft over about %.0f blocks and the rain freezes on the ground below 0 C.",
                    Perturbations.FREEZING_RADIUS_M)
                    : ".");
        } else {
            double sp = Double.isFinite(windX) && Double.isFinite(windZ) ? Math.hypot(windX, windZ) : Double.NaN;
            double bearing = bearingDegrees(Double.isFinite(windX) ? windX : 0, Double.isFinite(windZ) ? windZ : 0);
            sb.append(String.format(Locale.ROOT, " Placed %.0f blocks %s of you (bearing %.0f), upwind.", dist, compass(bearing), bearing));
            if (sp >= Perturbations.CALM_MPS) {
                // The storm travels the weather-motion scale (the weather_speed rule) times the wind.
                double travel = sp * AtmosMotion.scale();
                double secs = dist / travel + Perturbation.RAMP_TICKS / 20.0;
                sb.append(String.format(Locale.ROOT, " It drifts in at about %.1f m/s: arrival in about %.0f s (travel %.0f s plus the %d s ramp).",
                        travel, secs, dist / travel, Perturbation.RAMP_TICKS / 20));
            } else {
                sb.append(" The steering wind is calm here, so it will form where it was placed rather than travel.");
            }
        }
        if (evictsOldest) sb.append(" The limit of ").append(Perturbations.CAP).append(" commands was full: the oldest was replaced.");
        return sb.toString();
    }

    /** The reply of {@code /weather wind}: the speed the player will have, the added gust, the clamp and the ramp. */
    public static String windReply(WindPlan plan, boolean sampled, long durationTicks, boolean evictsOldest) {
        long shown = durationTicks < 1 ? Perturbations.DEFAULT_DURATION_TICKS : durationTicks;
        StringBuilder sb = new StringBuilder();
        if (plan.clamped()) {
            sb.append(String.format(Locale.ROOT, "Requested %.1f m/s is above the atmosphere's %.0f m/s limit; using %.0f m/s. ",
                    plan.requestedMps(), WIND_LIMIT_MPS, plan.speed()));
        }
        sb.append(String.format(Locale.ROOT, "Wind %.1f m/s toward %.0f degrees (%s) for %s, %s.", plan.speed(), plan.degrees(),
                compass(towardCompass(plan.degrees())), LocalWeatherCommands.duration(shown), FORMING));
        double now = Math.hypot(plan.sampledX(), plan.sampledZ());
        double ramp = Perturbations.WIND_RAMP_TICKS / 20.0;
        if (sampled) {
            sb.append(String.format(Locale.ROOT, " It blows %.1f m/s here now, so a %.1f m/s gust is added; the wind at you reaches %.1f m/s "
                    + "after the %.0f s ramp, within about %.0f blocks of you.", now, plan.anomaly(), plan.speed(), ramp,
                    Perturbations.DEFAULT_RADIUS_M));
        } else {
            sb.append(String.format(Locale.ROOT, " No wind sample exists yet, so %.1f m/s is added over the %.0f s ramp, within about "
                    + "%.0f blocks of you.", plan.anomaly(), ramp, Perturbations.DEFAULT_RADIUS_M));
        }
        if (evictsOldest) sb.append(" The limit of ").append(Perturbations.CAP).append(" commands was full: the oldest was replaced.");
        return sb.toString();
    }

    /** The compass bearing (clockwise from north) of a block-axis direction: 0 degrees points to +x (east), 90 to +z (south). */
    static double towardCompass(double degrees) {
        double b = 90.0 + degrees;
        return ((b % 360.0) + 360.0) % 360.0;
    }

    /** The follow-up line for a command whose cell or system the cap refused, keyed by the perturbation id. */
    public static String refusalLine(long id, Perturbation.Kind kind) {
        return refusalLine(id, kind, 1);
    }

    /**
     * As above for {@code count} refused objects of one command (a storm's three cells make one line, not three). The line
     * names the limit that was hit: the system cap for the kinds that form a synoptic system (rain, blizzard, clear), the
     * cell cap for the rest.
     */
    public static String refusalLine(long id, Perturbation.Kind kind, int count) {
        String what = kind == null ? "command" : kind.name().toLowerCase(Locale.ROOT).replace('_', ' ');
        if (kind == Perturbation.Kind.TROPICAL_CYCLONE || kind == Perturbation.Kind.TORNADO || kind == Perturbation.Kind.WATERSPOUT) {
            // SV-12 on the LW-4 path: the vortex cap, the cell cap or the vortex switch refused the commanded vortex.
            return "Command #" + id + " (" + what + "): the planet's limit of severe vortices or storm cells is reached (or "
                    + "vortices are off), so it could not form"
                    + (count > 1 ? " (" + count + " objects)" : "")
                    + ". Wait for existing storms to die out or use /weather reset.";
        }
        boolean system = kind == Perturbation.Kind.RAIN || kind == Perturbation.Kind.BLIZZARD || kind == Perturbation.Kind.CLEAR;
        String limit = system ? "the planet's weather-system limit is reached, so no new system could form for it"
                : "the planet's storm-cell limit is reached, so no new cell could form for it"
                        + (count > 1 ? " (" + count + " cells)" : "");
        return "Command #" + id + " (" + what + "): " + limit + ". "
                + "Wait for existing storms to die out or use /weather reset.";
    }

    /** The follow-up lines for a batch of refusals: one per command, in the order its first refusal arrived. */
    public static java.util.List<String> refusalLines(java.util.List<AtmosphereService.CellRefusal> refusals) {
        var counts = new java.util.LinkedHashMap<AtmosphereService.CellRefusal, Integer>();
        for (var r : refusals) counts.merge(r, 1, Integer::sum);
        var lines = new java.util.ArrayList<String>(counts.size());
        counts.forEach((r, n) -> lines.add(refusalLine(r.id(), r.kind(), n)));
        return lines;
    }

    private static String capital(String what) {
        return what.isEmpty() ? what : Character.toUpperCase(what.charAt(0)) + what.substring(1);
    }

    /** Ticks for a commanded cyclone to climb from its starting depression to the lower edge of a category, at the {@code Vpot} of its mid. */
    public static double growTicks(int category) {
        int c = Math.max(1, Math.min(5, category));
        double[] lower = {33.0, 43.0, 50.0, 58.0, 70.0};
        double mid = Perturbations.categoryMid(c);
        return -AtmosTropical.TAU_I * Math.log((mid - lower[c - 1]) / (mid - Perturbations.TC_START_VMAX));
    }

    /** The reply when no ocean qualifies within 60 km. */
    public static String noOceanReply() {
        return String.format(Locale.ROOT, "No open ocean (at least %.0f%% open water) within %.0f km of you, so no hurricane was "
                + "started. Move toward a coast or use /weather hurricane here.", OCEAN_SHARE_MIN * 100.0,
                Perturbations.TC_SEARCH_MAX_M / 1000.0);
    }

    /** The reply when no water lies within 500 blocks. */
    public static String noWaterReply() {
        return String.format(Locale.ROOT, "No water within %.0f blocks of you, so no waterspout was started.",
                Perturbations.WATERSPOUT_REACH_M);
    }

    /**
     * The reply of {@code /weather hurricane}: what (category, target wind), where (bearing and distance), the arrival
     * estimate and the growth note. {@code speed} is the steering speed in m/s (NaN gives no estimate); the eye reaches the
     * player only if the storm tracks that way, so the estimate says "if it holds course". With {@code here} over land the
     * reply warns that the storm will weaken quickly.
     */
    public static String hurricaneReply(int category, boolean here, double bearing, double distance, double speed,
                                        boolean overLand, boolean evictsOldest) {
        int cat = Math.max(1, Math.min(5, category));
        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.ROOT, "Hurricane Category %d (held near %.0f m/s for its first 50 minutes) %s as a tropical "
                + "depression.", cat, Perturbations.categoryMid(cat), FORMING));
        sb.append(String.format(Locale.ROOT, " Placed %.1f km %s of you (bearing %.0f), %s.", distance / 1000.0, compass(bearing),
                bearing, here ? "upwind" : "over open ocean"));
        sb.append(String.format(Locale.ROOT, " It grows to Category %d in about %.0f min.", cat, growTicks(cat) / 1200.0));
        if (Double.isFinite(speed)) {
            sb.append(String.format(Locale.ROOT, " If it holds course at about %.0f m/s the eye reaches you in about %.0f min.", speed,
                    distance / speed / 60.0));
        } else {
            sb.append(" The steering wind is unknown here, so there is no arrival estimate.");
        }
        if (here && overLand) sb.append(" You are over land: it will weaken quickly once it crosses the coast.");
        if (evictsOldest) sb.append(" The limit of ").append(Perturbations.CAP).append(" commands was full: the oldest was replaced.");
        return sb.toString();
    }

    /**
     * The reply of {@code /weather tornado}. Without {@code here} a supercell is placed 6,000 blocks upwind with the tornado
     * already down; with {@code here} the tornado touches down 400 blocks upwind and tracks across the player.
     */
    public static String tornadoReply(int rating, boolean here, double bearing, double speed, boolean evictsOldest) {
        int ef = Math.max(0, Math.min(5, rating));
        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.ROOT, "Tornado EF%d (peak gust about %.0f m/s) %s.", ef, Perturbations.efMid(ef), FORMING));
        double distance = here ? Perturbations.TORNADO_HERE_M : Perturbations.UPWIND_CELL_M;
        sb.append(String.format(Locale.ROOT, here
                        ? " It touches down %.0f blocks %s of you (bearing %.0f) and tracks across you; the funnel descends over about "
                        + "%.0f s."
                        : " A supercell with the tornado already down is placed %.0f blocks %s of you (bearing %.0f), upwind.",
                distance, compass(bearing), bearing, Perturbations.hereDescentSeconds(Double.isFinite(speed) ? speed : 0.0)));
        if (speed >= Perturbations.CALM_MPS && Double.isFinite(speed)) {
            sb.append(String.format(Locale.ROOT, " It travels at about %.1f m/s: arrival in about %s.", speed,
                    here ? String.format(Locale.ROOT, "%.0f s", distance / speed) : String.format(Locale.ROOT, "%.0f min",
                            distance / speed / 60.0)));
        } else {
            sb.append(" The steering wind is calm here, so it will barely move.");
        }
        if (evictsOldest) sb.append(" The limit of ").append(Perturbations.CAP).append(" commands was full: the oldest was replaced.");
        return sb.toString();
    }

    /** The reply of {@code /weather waterspout}. */
    public static String waterspoutReply(double bearing, double distance, boolean evictsOldest) {
        String s = String.format(Locale.ROOT, "Waterspout %s over water %.0f blocks %s of you (bearing %.0f), under a shower cell "
                + "that drifts with the wind.", FORMING, distance, compass(bearing), bearing);
        return evictsOldest ? s + " The limit of " + Perturbations.CAP + " commands was full: the oldest was replaced." : s;
    }

    /** The reply of {@code /weather clear}. */
    public static String clearReply(long durationTicks, boolean evictsOldest) {
        String s = String.format(Locale.ROOT, "Clearing a %.0f-block area around you for %s: a high-pressure ridge builds and cloud "
                + "and rain fade out %s.", Perturbations.CLEAR_RADIUS_M, LocalWeatherCommands.duration(durationTicks), FORMING);
        return evictsOldest ? s + " The limit of " + Perturbations.CAP + " commands was full: the oldest was replaced." : s;
    }

    /** The reply of {@code /weather reset} and {@code auto}. */
    public static String resetReply() {
        return "Commanded weather is fading out over about " + Perturbation.RAMP_TICKS / 20
                + " s; the natural atmosphere continues.";
    }
}
