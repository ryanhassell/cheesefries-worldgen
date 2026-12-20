package org.realisticworldgen.fabric;

import net.minecraft.commands.arguments.DoubleArgument;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.CommandPermissionLevels;
import net.minecraft.network.chat.Component;
import org.realisticworldgen.planet.MagmaReservoir;
import org.realisticworldgen.planet.VolcanicGas;
import org.realisticworldgen.planet.VolcanoClock;
import org.realisticworldgen.planet.VolcanoClock.State;
import org.realisticworldgen.planet.Volcanoes;

import java.util.Locale;

/**
 * VOLCANOES-V2 2.5, card VO-5b: {@code /volcano}.
 * <ul>
 * <li>{@code status} the nearest edifice: type, size, state and how long it has been in it (never when the next state comes),
 * and its magma chamber ({@link #chamberLine}: how full it is, its overpressure, how fast it refills; VC-5);</li>
 * <li>{@code nearest [active|gas]} where the nearest edifice (the nearest one whose clock runs; the nearest whose crater holds
 * carbon dioxide) stands;</li>
 * <li>{@code set <sleeping|restless|erupting|cooling> [days]} (operators, level 2) forces the nearest edifice into a state for
 * {@code days} game days (default 1); the clock resumes after; {@code set clear} drops the override.</li>
 * </ul>
 * VO-12's {@code nearest gas} is a real node of the tree (never looked up softly) and asks the planet's gas field for the
 * edifices whose craters pool CO2; a planet with none still answers with the youngest crater-bearing edifice (the field's rule).
 */
public final class VolcanoCommand {
    private VolcanoCommand() {}

    /** Game days a {@code set} lasts when no length is given. */
    public static final double DEFAULT_DAYS = 1;

    public static void register() {
        CommandRegistrationCallback.EVENT.register((dispatcher, access, environment) -> dispatcher.register(tree()));
    }

    /** The tree, separate from registration so it can be parsed without a server. */
    public static LiteralArgumentBuilder<CommandSourceStack> tree() {
        var root = Commands.literal("volcano");
        root.then(Commands.literal("status").executes(c -> status(c.getSource())));
        root.then(Commands.literal("nearest")
                .executes(c -> nearest(c.getSource(), false))
                .then(Commands.literal("active").executes(c -> nearest(c.getSource(), true)))
                .then(Commands.literal("gas").executes(c -> nearestGas(c.getSource()))));
        var set = Commands.literal("set").requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_GAMEMASTERS));
        for(State s : State.values()) {
            set.then(Commands.literal(s.name().toLowerCase(Locale.ROOT))
                    .executes(c -> set(c.getSource(), s, DEFAULT_DAYS))
                    .then(Commands.argument("days", DoubleArgument.doubleArg(.01, 60))
                            .executes(c -> set(c.getSource(), s, DoubleArgument.getDouble(c, "days")))));
        }
        set.then(Commands.literal("clear").executes(c -> clear(c.getSource())));
        root.then(set);
        return root;
    }

    // ---------------------------------------------------------------- the pure wording

    public static String kindName(Volcanoes.Kind kind) {
        return switch(kind) {
            case STRATO -> "stratovolcano";
            case CALDERA -> "caldera";
            case SHIELD -> "shield volcano";
            case CINDER -> "cinder cone";
            case FIELD -> "volcanic field";
            case DOME -> "lava dome";
            case MAAR -> "maar";
        };
    }

    /** "1.2 days" from a day up, else "15 minutes" (a minute is 1200 ticks, a real minute; a game day is 24000 ticks). */
    public static String duration(long ticks) {
        if(ticks < 0) ticks = 0;
        if(ticks >= VolcanoClock.DAY) return String.format(Locale.ROOT, "%.1f days", ticks / (double) VolcanoClock.DAY);
        if(ticks < VolcanoClock.MINUTE) return "under a minute";
        long minutes = ticks / VolcanoClock.MINUTE;
        return minutes + (minutes == 1 ? " minute" : " minutes");
    }

    /** A compass point (eight of them) for the offset (dx east, dz south) of a volcano from the speaker. */
    public static String compass(double dx, double dz) {
        String[] names = {"east", "south-east", "south", "south-west", "west", "north-west", "north", "north-east"};
        int i = (int) Math.floorMod(Math.round(Math.atan2(dz, dx) / (Math.PI / 4)), 8L);
        return names[i];
    }

    /** One line about an edifice as {@code status} and {@code nearest} give it. */
    public static String describe(VolcanoWorlds.World world, Volcanoes.Edifice e, double fromX, double fromZ, long tick) {
        var clock = world.clock(e.id());
        var view = world.view(e, tick);
        double dx = world.delta(e.x(), fromX), dz = world.delta(e.z(), fromZ);
        String where = String.format(Locale.ROOT, "%d blocks %s at x %d, z %d", Math.round(Math.hypot(dx, dz)), compass(dx, dz),
                Math.round(fromX + dx), Math.round(fromZ + dz));
        String size = String.format(Locale.ROOT, "radius %d, rises %d", Math.round(e.radius()), Math.round(e.height()));
        String state;
        if(view.overridden()) state = view.state().name().toLowerCase(Locale.ROOT) + " for " + duration(view.ticksIn(tick)) + " (set by an operator)";
        else if(!view.timed()) state = clock.activity().name().toLowerCase(Locale.ROOT) + (clock.activity() == VolcanoClock.Activity.DORMANT ? ", fumaroles only" : ", long dead");
        else state = view.state().name().toLowerCase(Locale.ROOT) + " for " + duration(view.ticksIn(tick));
        String chamber = chamberLine(clock, tick);
        return kindName(e.kind()) + " (" + size + "), " + where + ". State: " + state + ". "
                + Character.toUpperCase(chamber.charAt(0)) + chamber.substring(1) + ".";
    }

    /** ".40" for .4 (a leading zero dropped), "1.00" for 1. */
    static String shareText(double x) {
        String s = String.format(Locale.ROOT, "%.2f", x);
        return s.startsWith("0.") ? s.substring(1) : s;
    }

    /** What the speaker is told of the chamber under an edifice (VC-5): an ACTIVE one "magma chamber: 87% full, overpressure .40,
     *  refills 2.1% a day"; a DORMANT one "solidified chamber"; an edifice with none (extinct, a flank cone, a dome, a maar)
     *  "no chamber". Read from the clock alone, so an operator's {@code set} (which only changes the state) leaves the chamber
     *  as the clock has it. Pure. */
    public static String chamberLine(VolcanoClock clock, long tick) {
        var res = clock.reservoir();
        if(!res.exists() || clock.activity() == VolcanoClock.Activity.EXTINCT) return "no chamber";
        if(clock.activity() != VolcanoClock.Activity.ACTIVE) return "solidified chamber";
        double fill = clock.fill(tick);
        return String.format(Locale.ROOT, "magma chamber: %d%% full, overpressure %s, refills %.1f%% a day",
                Math.round(100 * fill), shareText(MagmaReservoir.overpressure(fill)), 100 * res.recharge());
    }

    // ---------------------------------------------------------------- the commands

    private static VolcanoWorlds.World world(CommandSourceStack source) {
        var world = VolcanoWorlds.of(source.getLevel());
        if(world == null) {source.sendFailure(Component.literal("This dimension has no planet volcanoes.")); return null;}
        if(world.edifices().isEmpty()) {source.sendFailure(Component.literal("This world has no volcanoes.")); return null;}
        return world;
    }

    private static int status(CommandSourceStack source) {
        var world = world(source);
        if(world == null) return 0;
        var p = source.getPosition();
        var e = world.nearest(p.x, p.z, false);
        String line = "Nearest volcano: " + describe(world, e, p.x, p.z, source.getLevel().getGameTime());
        source.sendSuccess(() -> Component.literal(line), false);
        return 1;
    }

    private static int nearest(CommandSourceStack source, boolean activeOnly) {
        var world = world(source);
        if(world == null) return 0;
        var p = source.getPosition();
        var e = world.nearest(p.x, p.z, activeOnly);
        if(e == null) {source.sendFailure(Component.literal("No active volcano in this world.")); return 0;}
        String line = (activeOnly ? "Nearest active volcano: " : "Nearest volcano: ") + describe(world, e, p.x, p.z, source.getLevel().getGameTime());
        source.sendSuccess(() -> Component.literal(line), false);
        return 1;
    }

    /** What the gas of an edifice is, in words: its strength, never the time. Pure. */
    public static String gasWording(Volcanoes.Edifice e) {
        return String.format(Locale.ROOT, "Carbon dioxide pools in its crater and closed hollows (strength %d %%); every fumarole vents sulfur gas.",
                Math.round(100 * VolcanicGas.strengthOf(e)));
    }

    private static int nearestGas(CommandSourceStack source) {
        var world = world(source);
        if(world == null) return 0;
        var gas = VolcanicGasMobs.gasOf(source.getLevel());
        var p = source.getPosition();
        var e = gas == null ? null : world.nearestAmong(gas.gassyEdifices(), p.x, p.z);
        if(e == null) {source.sendFailure(Component.literal("No volcano in this world holds gas.")); return 0;}
        String line = "Nearest gassy volcano: " + describe(world, e, p.x, p.z, source.getLevel().getGameTime()) + " " + gasWording(e);
        source.sendSuccess(() -> Component.literal(line), false);
        return 1;
    }

    private static int set(CommandSourceStack source, State state, double days) {
        var world = world(source);
        if(world == null) return 0;
        var p = source.getPosition();
        var e = world.nearest(p.x, p.z, false);
        long now = source.getLevel().getGameTime();
        long until = now + Math.max(1, Math.round(days * VolcanoClock.DAY));
        if(!world.overrides().set(e.id(), state, now, until)) {source.sendFailure(Component.literal("Too many volcano overrides.")); return 0;}
        VolcanoStatesService.sweep(source.getLevel());
        String line = "Set the " + kindName(e.kind()) + " at x " + Math.round(world.image(e.x(), p.x)) + ", z " + Math.round(world.image(e.z(), p.z)) + " to "
                + state.name().toLowerCase(Locale.ROOT) + " for " + duration(until - now) + "; its clock resumes after.";
        source.sendSuccess(() -> Component.literal(line), true);
        return 1;
    }

    private static int clear(CommandSourceStack source) {
        var world = world(source);
        if(world == null) return 0;
        var p = source.getPosition();
        var e = world.nearest(p.x, p.z, false);
        if(!world.overrides().clear(e.id())) {source.sendFailure(Component.literal("The nearest volcano has no override.")); return 0;}
        VolcanoStatesService.sweep(source.getLevel());
        source.sendSuccess(() -> Component.literal("Cleared the override: its clock runs again."), true);
        return 1;
    }
}
