package org.realisticworldgen.fabric.season;

import net.minecraft.commands.arguments.DoubleArgument;
import net.minecraft.commands.arguments.IntegerArgument;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.CommandPermissionLevels;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.realisticworldgen.fabric.PlanetChunkGenerator;
import org.realisticworldgen.fabric.RealisticWorldgen;
import org.realisticworldgen.fabric.SeasonalIceService;
import org.realisticworldgen.fabric.mob.MobSpawns;
import org.realisticworldgen.planet.Year;
import org.realisticworldgen.planet.season.SeasonCalendar;
import org.realisticworldgen.planet.season.SeasonCalendar.Part;
import org.realisticworldgen.planet.season.SeasonCalendar.Season;
import org.realisticworldgen.planet.PlanetConfig.Topology;
import org.realisticworldgen.planet.season.SeasonHemisphere;
import org.realisticworldgen.planet.season.SeasonHemisphere.Request;
import org.realisticworldgen.planet.season.SeasonHemisphere.Target;
import org.realisticworldgen.planet.season.SeasonFieldReport;
import org.realisticworldgen.planet.season.SeasonSetPlan;
import org.realisticworldgen.planet.season.SeasonWindow;

import java.util.Locale;
import java.util.function.Function;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

/** {@code /season} (SEASONS.md 3.2), a new top-level literal registered through {@code CommandRegistrationCallback}; replies are
 *  literal text. Operator level 2 for every changing node, {@code query} for everyone; refused off planet levels.
 *
 *  <p>{@code set} and {@code skip} plan through {@link SeasonSetPlan} (pure) and move the default day clock forward by whole
 *  days with {@code ServerClockManager.setTotalTicks}; the weather clock sees a JUMPED observation and accrues it, which also
 *  sends {@code season_clock_v1} to everyone on the level. {@code speed}, {@code lock}, {@code unlock} and {@code auto} parse and
 *  answer "available after the atmosphere update" (SN-22). {@code set <season> [<part>] [north|south|here]} aims at a compass side
 *  (default here, SN-2 {@link SeasonHemisphere}); {@code set phase} and {@code set day} name the compass north's phase and day.</p> */
public final class SeasonCommands {
    /** Operator level for every changing node. */
    static final int OPERATOR_LEVEL = 2;
    static final String LATER = "available after the atmosphere update";
    /** The atmosphere's catch-up for one year on VERY_LARGE (3.2: 240 s, 262,144 cells), scaled by cell count for other planets. */
    static final double ATMOSPHERE_SECONDS_PER_CELL = 240.0 / 262_144.0;

    private SeasonCommands() {}

    public static void register() {
        CommandRegistrationCallback.EVENT.register((dispatcher, access, environment) -> dispatcher.register(tree()));
    }

    static LiteralArgumentBuilder<CommandSourceStack> tree() {
        java.util.function.Predicate<CommandSourceStack> op = Commands.hasPermission(CommandPermissionLevels.LEVEL_GAMEMASTERS);
        var root = literal("season");
        root.then(literal("query").executes(c -> query(c.getSource(), null))
                .then(argument("pos", BlockPosArgument.blockPos())
                        .executes(c -> query(c.getSource(), BlockPosArgument.getBlockPos(c, "pos")))));

        var set = literal("set").requires(op);
        for (Season season : Season.values()) {
            for (String name : names(season)) {
                var node = literal(name);
                finish(node, c -> set(c.getSource(), season, null, Request.HERE, false),
                        c -> set(c.getSource(), season, null, Request.HERE, true));
                sides(node, (side, confirm) -> c -> set(c.getSource(), season, null, side, confirm));
                for (Part part : Part.values()) {
                    var partNode = literal(part.label);
                    finish(partNode, c -> set(c.getSource(), season, part, Request.HERE, false),
                            c -> set(c.getSource(), season, part, Request.HERE, true));
                    sides(partNode, (side, confirm) -> c -> set(c.getSource(), season, part, side, confirm));
                    node.then(partNode);
                }
                set.then(node);
            }
        }
        var phase = argument("phase", DoubleArgument.doubleArg(0.0, 1.0));
        finish(phase, c -> setPhase(c.getSource(), DoubleArgument.getDouble(c, "phase"), false),
                c -> setPhase(c.getSource(), DoubleArgument.getDouble(c, "phase"), true));
        set.then(literal("phase").then(phase));
        var day = argument("day", IntegerArgument.integer(1, Year.DAYS));
        finish(day, c -> setDay(c.getSource(), IntegerArgument.getInteger(c, "day"), false),
                c -> setDay(c.getSource(), IntegerArgument.getInteger(c, "day"), true));
        set.then(literal("day").then(day));
        root.then(set);

        var skip = argument("days", IntegerArgument.integer(1, SeasonSetPlan.SKIP_MAX_DAYS));
        finish(skip, c -> skip(c.getSource(), IntegerArgument.getInteger(c, "days"), false),
                c -> skip(c.getSource(), IntegerArgument.getInteger(c, "days"), true));
        root.then(literal("skip").requires(op).then(skip));

        root.then(literal("speed").requires(op).then(argument("multiplier", DoubleArgument.doubleArg(0.25, 4.0))
                .executes(c -> later(c.getSource(), "speed"))));
        for (String name : new String[]{"lock", "unlock", "auto"}) {
            root.then(literal(name).requires(op).executes(c -> later(c.getSource(), name)));
        }
        return root;
    }

    /** The names a season answers to: autumn is also "fall". */
    private static String[] names(Season season) {
        return season == Season.AUTUMN ? new String[]{"autumn", "fall"} : new String[]{season.label};
    }

    /** {@code node} runs {@code plain}; its trailing literal {@code confirm} runs {@code confirmed}. */
    private static void finish(ArgumentBuilder<CommandSourceStack, ?> node,
                               com.mojang.brigadier.Command<CommandSourceStack> plain,
                               com.mojang.brigadier.Command<CommandSourceStack> confirmed) {
        node.executes(plain);
        node.then(literal("confirm").executes(confirmed));
    }

    /** The side of {@code set <season> [<part>]} (SN-2): {@code north}, {@code south} or {@code here} (the default), each with confirm. */
    private static void sides(ArgumentBuilder<CommandSourceStack, ?> node,
                              java.util.function.BiFunction<Request, Boolean, com.mojang.brigadier.Command<CommandSourceStack>> run) {
        for (Request side : Request.values()) {
            var sideNode = literal(side.name().toLowerCase(Locale.ROOT));
            finish(sideNode, run.apply(side, false), run.apply(side, true));
            node.then(sideNode);
        }
    }

    // ---------------------------------------------------------------- guards

    /** The planet level the command runs on, or null after telling the executor why not. */
    private static ServerLevel planetLevel(CommandSourceStack s) {
        if (!Seasons.serviceEnabled()) {
            s.sendFailure(Component.literal("Seasons are disabled (the JVM flag -Drwg.seasons=off is set)."));
            return null;
        }
        ServerLevel level = s.getLevel();
        if (!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator)) {
            s.sendFailure(Component.literal("The season calendar is available only in a planet dimension."));
            return null;
        }
        if (Seasons.snapshotOf(level) == null) {
            s.sendFailure(Component.literal("The season clock has not started yet; try again in a moment."));
            return null;
        }
        return level;
    }

    private static int later(CommandSourceStack s, String what) {
        s.sendSuccess(() -> Component.literal("/season " + what + " is " + LATER + "."), false);
        return 0;
    }

    // ---------------------------------------------------------------- query

    private static int query(CommandSourceStack s, BlockPos at) {
        ServerLevel level = planetLevel(s);
        if (level == null) return 0;
        var snap = Seasons.snapshotOf(level);
        BlockPos pos = at != null ? at : BlockPos.containing(s.getPosition());
        var model = MobSpawns.planet(level);
        Topology topology = topologyOf(model);
        var here = Target.of(topology, Request.HERE, Seasons.seasonLatitude(level, pos));
        var sb = new StringBuilder(queryCalendar(topology, snap, here, pos.getX(), pos.getZ()));
        if (model != null) {
            sb.append(String.format(Locale.ROOT, "%nAir at Y=%d is %.1f °C.", pos.getY(), SurfaceAir.celsius(level, pos)));
        }
        for (String line : fieldLines(level, model, pos)) sb.append(String.format(Locale.ROOT, "%n%s", line));
        var player = s.getPlayer();
        if (model != null && player != null && player.level() == level && player.isWithinBlockInteractionRange(pos, 0)) {
            boolean lake = model.lakes.lake(model.grid.cellAt(pos.getX(), pos.getZ())) >= 0;
            String surface = SeasonalIceService.surfaceReport(level, pos, lake);
            if (surface != null) sb.append('\n').append(surface);
        }
        if (snap.catchingUp()) {
            sb.append(String.format(Locale.ROOT, "%nCatching up, about %d s left.", Math.round(snap.drainSecondsLeft())));
        }
        String text = sb.toString();
        s.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    /** Day and phase use the same compass north as set. Local labels still take the original calendar phase. */
    static String queryCalendar(Topology topology, Seasons.Snapshot snap, Target here, int x, int z) {
        double phase = snap.calendar().phaseExact(snap.processedWeatherTick());
        // Six decimals keep the final tick of the year below 1, the set-phase command's exclusive limit.
        return String.format(Locale.ROOT, "In the north, it is day %d of %d, phase %.6f (%s).%nAt %d %d, %s.",
                SeasonHemisphere.northDay(topology, phase), Year.DAYS, SeasonHemisphere.northPhase(topology, phase),
                rateWords(snap.rateMilli()), x, z, SeasonHemisphere.queryLine(topology, phase, here));
    }

    /** The season field's lines at a position (SN-7b): what a client's display reads there, through the same packet window. */
    private static java.util.List<String> fieldLines(ServerLevel level, org.realisticworldgen.planet.PlanetModel model, BlockPos pos) {
        var published = SeasonService.published(level);
        if (model == null || published == null || !SeasonService.ready(level)) {
            return java.util.List.of("Season field: still spinning up (the looks stay vanilla meanwhile).");
        }
        var cfg = model.config;
        if (cfg.topology() == org.realisticworldgen.planet.PlanetConfig.Topology.CUBE) {
            return java.util.List.of("Season field: not sent on a cube planet (the looks stay vanilla).");
        }
        boolean wrapped = cfg.topology() == org.realisticworldgen.planet.PlanetConfig.Topology.WRAPPED;
        int n = cfg.resolution();
        int cx = SeasonWindow.cellCoordinate(pos.getX(), cfg.side(), n), cz = SeasonWindow.cellCoordinate(pos.getZ(), cfg.side(), n);
        var payload = SeasonFieldPackets.encode(level.dimension().identifier(), published.field(), published.landIndexOfCell(),
                model::height, cfg.side(), n, wrapped, cx, cz, 2, published.seasonTick());
        var window = payload.toWindow();
        var local = window.sample(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
        int ice = 0;
        int cell = model.grid.cellAt(pos.getX(), pos.getZ());
        int li = published.landIndexOfCell()[cell];
        if (li >= 0) ice = (int) Math.round(published.field().ice(li));
        var near = window.nearestCell(pos.getX() + 0.5, pos.getZ() + 0.5);
        return SeasonFieldReport.lines(local, ice, near != null && near.frost());
    }

    private static Topology topologyOf(org.realisticworldgen.planet.PlanetModel model) {
        return model == null ? Topology.BOUNDED : model.config.topology();
    }

    private static String rateWords(int rateMilli) {
        if (rateMilli == 0) return "calendar locked";
        if (rateMilli == SeasonCalendar.PLAY_RATE_MILLI) return "80 Minecraft days per season";
        return rateMilli == SeasonCalendar.RATE_NORMAL_MILLI ? "normal speed"
                : String.format(Locale.ROOT, "%.2fx speed", rateMilli / 1000.0);
    }

    // ---------------------------------------------------------------- set and skip

    /** What a command plans with: the base state of the snapshot, the snapshot, the topology and the executor's season latitude. */
    private record Ctx(SeasonSetPlan.State base, Seasons.Snapshot snap, Topology topology, double hereLat) {}

    private static int set(CommandSourceStack s, Season season, Part part, Request request, boolean confirm) {
        return plan(s, ctx -> {
            Target target = Target.of(ctx.topology(), request, ctx.hereLat());
            var state = SeasonSetPlan.stateFor(ctx.base(), ctx.snap().calendar(), ctx.snap().processedWeatherTick(), target);
            return SeasonSetPlan.planSet(state, season, part, confirm, target);
        });
    }

    /** {@code set phase} and {@code set day} name the compass north's phase and day (SN-2). */
    private static int setPhase(CommandSourceStack s, double phase, boolean confirm) {
        return plan(s, ctx -> SeasonSetPlan.planSetNorthPhase(northState(ctx), phase, confirm));
    }

    private static int setDay(CommandSourceStack s, int day, boolean confirm) {
        return plan(s, ctx -> SeasonSetPlan.planSetNorthDay(northState(ctx), day, confirm));
    }

    private static SeasonSetPlan.State northState(Ctx ctx) {
        return SeasonSetPlan.northStateFor(ctx.base(), ctx.snap().calendar(), ctx.snap().processedWeatherTick(), ctx.topology());
    }

    private static int skip(CommandSourceStack s, int days, boolean confirm) {
        return plan(s, ctx -> SeasonSetPlan.planSkip(ctx.base(), days, confirm));
    }

    // The public catch-up indicator covers only backlogs over a day. A temporary full-speed
    // segment is already visible on the command tick, even before the clock observes its jump.
    static boolean movePending(Seasons.Snapshot snap) {
        return snap.pendingTicks() > 0
                || snap.calendar().segments().getLast().fromWeatherTick() > snap.processedWeatherTick();
    }

    /** Builds the {@link SeasonSetPlan.State} from the published snapshot, asks the planner, and carries the answer out. */
    private static int plan(CommandSourceStack s, Function<Ctx, SeasonSetPlan.Plan> planner) {
        ServerLevel level = planetLevel(s);
        if (level == null) return 0;
        var snap = Seasons.snapshotOf(level);
        var model = MobSpawns.planet(level);
        if (!snap.catchingUp() && movePending(snap)) {
            s.sendFailure(Component.literal("Wait for the current season change to finish."));
            return 0;
        }
        var base = stateFor(snap, false, model == null ? 0 : model.grid.count);
        var ctx = new Ctx(base, snap, topologyOf(model), Seasons.seasonLatitude(level, BlockPos.containing(s.getPosition())));
        var plan = planner.apply(ctx);
        if (plan instanceof SeasonSetPlan.Move move) return move(s, level, move);
        if (plan instanceof SeasonSetPlan.AlreadyThere) {
            s.sendSuccess(() -> Component.literal("Season: " + plan.message() + "; nothing moved."), false);
            return 0;
        }
        s.sendFailure(Component.literal("Season: " + plan.message() + "."));
        return 0;
    }

    /** The planning state of a snapshot: the calendar phase of the northern reference, or half a year later for the executor on the
     *  far side of the equator; the atmosphere's catch-up scaled from VERY_LARGE by cell count (0 when there is no model). */
    static SeasonSetPlan.State stateFor(Seasons.Snapshot snap, boolean farSide, int cellCount) {
        double phaseNow = snap.calendar().phaseExact(snap.processedWeatherTick());
        if (farSide) phaseNow = SeasonCalendar.wrap(phaseNow + 0.5);
        return new SeasonSetPlan.State(phaseNow, snap.rateMilli(), snap.catchingUp(), snap.drainSecondsLeft(),
                snap.processedWeatherTick(), snap.calendar().size(), cellCount * ATMOSPHERE_SECONDS_PER_CELL);
    }

    private static int move(CommandSourceStack s, ServerLevel level, SeasonSetPlan.Move move) {
        if (!move.ready()) {
            s.sendFailure(Component.literal("Season: " + move.message() + "."));
            return 0;
        }
        if (!(level.clockManager() instanceof net.minecraft.world.clock.ServerClockManager clocks)
                || level.dimensionType().defaultClock().isEmpty()) {
            s.sendFailure(Component.literal("Season: this dimension has no day clock to move."));
            return 0;
        }
        long to = level.getDefaultClockTime() + move.ticks();
        // The command moves calendar days, independent of the normal play speed. The planner
        // supplies a full-rate interval for exactly the requested skip, then restores the old rate.
        var before = Seasons.snapshotOf(level).calendar();
        var calendar = before;
        for (var change : move.rateChanges()) {
            calendar = calendar.withRate(change.atWeatherTick(), change.rateMilli());
        }
        clocks.setTotalTicks(level.dimensionType().defaultClock().get(), to);
        if (calendar != before) Seasons.setCalendar(level, calendar);
        String text = "Season: " + move.message() + ". Crops and furnaces do not run during the skip (vanilla /time behaviour); "
                + "the sky holds until the weather has caught up.";
        RealisticWorldgen.LOGGER.info("[season] {} moved the day clock {} days ({} ticks) to {}; estimated catch-up {} s",
                s.getTextName(), move.days(), move.ticks(), to, Math.round(move.catchUpSeconds()));
        s.sendSuccess(() -> Component.literal(text), true);
        // Everyone else on the level is told too, so nobody is surprised by the sky holding (advisor edit 8).
        ServerPlayer executor = s.getPlayer();
        var note = Component.literal(s.getTextName() + " moved the season. " + text.substring("Season: ".length()));
        for (ServerPlayer other : level.players()) {
            if (other != executor) other.sendSystemMessage(note);
        }
        return move.days();
    }
}
