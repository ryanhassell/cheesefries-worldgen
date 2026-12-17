package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.gamerule.v1.GameRuleBuilder;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.gamerules.GameRule;
import net.minecraft.world.level.gamerules.GameRuleCategory;
import org.realisticworldgen.planet.atmosphere.VortexParams;

/**
 * The eight storm game rules (SEVERE-VORTICES-V2 4.8, task SV-20), registered with the RL-43 pattern of
 * {@link RiverLifeContent}: Fabric's {@code GameRuleBuilder.buildAndRegister(Identifier)} from {@link #register()}, never at
 * class initialisation (the builder needs Fabric's game-rule mixin, so a unit-test bootstrap must still be able to load this
 * class). A rule that did not register stays {@code null} and its reader answers the default.
 *
 * <p>The ids live in the mod namespace, so the command is {@code /gamerule realistic_worldgen:storm_block_damage 2} (26.3
 * game rules are registry entries addressed by identifier, and a bare {@code storm_block_damage} resolves to the
 * {@code minecraft} namespace; NOT run in a game here, the QA list carries the syntax to confirm).
 *
 * <p>Only {@link #SEVERE_WEATHER} is read by SV-20 ({@link #naturalGenesisAllowed}); the others are registered now so the
 * later lanes (SV-6 lift and flee, SV-7 damage, SV-11 warnings) only add readers. Defaults never change after shipping: 26.3
 * may save rule values with the world, so a flipped default would leave worlds saved in between at the old value.
 */
public final class StormGameRules {
    private StormGameRules() {}

    /** One rule's contract: path, kind, default and (for an integer rule) the inclusive range. */
    public record Spec(String path, boolean isInt, int defaultValue, int min, int max, GameRuleCategory category) {
        public Identifier id() {
            return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, path);
        }

        /** The translation key of the rule's name (the lang file also carries {@code key + ".description"}). */
        public String langKey() {
            return "gamerule." + RealisticWorldgen.ID + "." + path;
        }

        boolean defaultBool() {
            return defaultValue != 0;
        }

        /** An integer value held to this rule's range. */
        public int clamp(int v) {
            return Math.clamp(v, min, max);
        }
    }

    private static Spec bool(String path, boolean def, GameRuleCategory category) {
        return new Spec(path, false, def ? 1 : 0, 0, 1, category);
    }

    private static Spec integer(String path, int def, int min, int max, GameRuleCategory category) {
        return new Spec(path, true, def, min, max, category);
    }

    /** Natural cyclone, tornado, landspout and waterspout genesis; runs only while {@link VortexParams#NATURAL_SHIPPED}. Default true. */
    public static final Spec SEVERE_WEATHER_SPEC = bool("severe_weather", true, GameRuleCategory.MISC);
    /** 0 none; 1 regrowable nature only; 2 adds persistent leaves, tufts and V1's crops; 3 adds the breakable tag. Default 1. */
    public static final Spec STORM_BLOCK_DAMAGE_SPEC = integer("storm_block_damage", 1, 0, 3, GameRuleCategory.MISC);
    /** Regrowable changes per tick per level, all storms. Default 120. */
    public static final Spec STORM_NATURE_BUDGET_SPEC = integer("storm_nature_budget", 120, 0, 1_000, GameRuleCategory.MISC);
    /** Destructive breaks per second per level (V1). Default 40. */
    public static final Spec STORM_BLOCK_BUDGET_SPEC = integer("storm_block_budget", 40, 0, 400, GameRuleCategory.MISC);
    /** Mobs and items can be lifted and thrown. Default true. */
    public static final Spec TORNADO_LIFT_SPEC = bool("tornado_lift", true, GameRuleCategory.MOBS);
    /** Survival and adventure players can be lifted and thrown. Default true. */
    public static final Spec TORNADO_LIFT_PLAYERS_SPEC = bool("tornado_lift_players", true, GameRuleCategory.PLAYER);
    /** Action-bar warnings and chime (SV-11). Default true. */
    public static final Spec STORM_WARNINGS_SPEC = bool("storm_warnings", true, GameRuleCategory.MISC);
    /** Passive animals flee an approaching tornado (SV-6c). Default true. */
    public static final Spec STORM_ANIMALS_FLEE_SPEC = bool("storm_animals_flee", true, GameRuleCategory.MOBS);

    /** The eight rules in the order of the design's table 4.8. */
    public static final java.util.List<Spec> SPECS = java.util.List.of(SEVERE_WEATHER_SPEC, STORM_BLOCK_DAMAGE_SPEC,
            STORM_NATURE_BUDGET_SPEC, STORM_BLOCK_BUDGET_SPEC, TORNADO_LIFT_SPEC, TORNADO_LIFT_PLAYERS_SPEC,
            STORM_WARNINGS_SPEC, STORM_ANIMALS_FLEE_SPEC);

    // ---------------------------------------------------------------- the registered rules (null until register() ran)

    public static volatile GameRule<Boolean> SEVERE_WEATHER;
    public static volatile GameRule<Integer> STORM_BLOCK_DAMAGE;
    public static volatile GameRule<Integer> STORM_NATURE_BUDGET;
    public static volatile GameRule<Integer> STORM_BLOCK_BUDGET;
    public static volatile GameRule<Boolean> TORNADO_LIFT;
    public static volatile GameRule<Boolean> TORNADO_LIFT_PLAYERS;
    public static volatile GameRule<Boolean> STORM_WARNINGS;
    public static volatile GameRule<Boolean> STORM_ANIMALS_FLEE;

    /** The builder of a boolean rule (default and category from the spec). */
    static GameRuleBuilder.BooleanRuleBuilder boolBuilder(Spec s) {
        return GameRuleBuilder.forBoolean(s.defaultBool()).category(s.category());
    }

    /** The builder of an integer rule (default, range and category from the spec). */
    static GameRuleBuilder.IntegerRuleBuilder intBuilder(Spec s) {
        return GameRuleBuilder.forInteger(s.defaultValue()).range(s.min(), s.max()).category(s.category());
    }

    /**
     * Builds and registers the eight rules. A {@link ClassCastException} means Fabric's game-rule mixin is not applied (a plain
     * unit-test bootstrap); in a running game it is, so this never fires there, and every reader then answers its default.
     */
    static void register() {
        try {
            SEVERE_WEATHER = boolBuilder(SEVERE_WEATHER_SPEC).buildAndRegister(SEVERE_WEATHER_SPEC.id());
            STORM_BLOCK_DAMAGE = intBuilder(STORM_BLOCK_DAMAGE_SPEC).buildAndRegister(STORM_BLOCK_DAMAGE_SPEC.id());
            STORM_NATURE_BUDGET = intBuilder(STORM_NATURE_BUDGET_SPEC).buildAndRegister(STORM_NATURE_BUDGET_SPEC.id());
            STORM_BLOCK_BUDGET = intBuilder(STORM_BLOCK_BUDGET_SPEC).buildAndRegister(STORM_BLOCK_BUDGET_SPEC.id());
            TORNADO_LIFT = boolBuilder(TORNADO_LIFT_SPEC).buildAndRegister(TORNADO_LIFT_SPEC.id());
            TORNADO_LIFT_PLAYERS = boolBuilder(TORNADO_LIFT_PLAYERS_SPEC).buildAndRegister(TORNADO_LIFT_PLAYERS_SPEC.id());
            STORM_WARNINGS = boolBuilder(STORM_WARNINGS_SPEC).buildAndRegister(STORM_WARNINGS_SPEC.id());
            STORM_ANIMALS_FLEE = boolBuilder(STORM_ANIMALS_FLEE_SPEC).buildAndRegister(STORM_ANIMALS_FLEE_SPEC.id());
        } catch (ClassCastException noFabricRuleMixin) {
            SEVERE_WEATHER = null;
            STORM_BLOCK_DAMAGE = null;
            STORM_NATURE_BUDGET = null;
            STORM_BLOCK_BUDGET = null;
            TORNADO_LIFT = null;
            TORNADO_LIFT_PLAYERS = null;
            STORM_WARNINGS = null;
            STORM_ANIMALS_FLEE = null;
            org.slf4j.LoggerFactory.getLogger("realistic_worldgen").error(
                    "Storm game rules not registered: Fabric's game-rule mixin is not applied (defaults apply)", noFabricRuleMixin);
        }
    }

    // ---------------------------------------------------------------- readers

    /** The rule {@code severe_weather} on this server (true when it is not registered). */
    public static boolean severeWeather(MinecraftServer server) {
        GameRule<Boolean> rule = SEVERE_WEATHER;
        return rule == null || server == null ? SEVERE_WEATHER_SPEC.defaultBool() : server.getGameRules().get(rule);
    }

    /**
     * Whether natural vortex births may run now: the compile-time {@link VortexParams#NATURAL_SHIPPED} AND the game rule
     * (SEVERE-VORTICES-V2 3.7). This is what the atmosphere service passes as {@code StepInput.naturalGenesis}; commands
     * never ask it.
     */
    public static boolean naturalGenesisAllowed(MinecraftServer server) {
        return allowed(VortexParams.NATURAL_SHIPPED, severeWeather(server));
    }

    /** The pure combination, for tests: shipped AND rule. */
    static boolean allowed(boolean shipped, boolean rule) {
        return shipped && rule;
    }

    /** {@code storm_block_damage} on this server, held to 0 to 3 (the default 1 when it is not registered). */
    public static int blockDamage(MinecraftServer server) {
        return readInt(STORM_BLOCK_DAMAGE, STORM_BLOCK_DAMAGE_SPEC, server);
    }

    /** {@code storm_nature_budget} on this server, held to 0 to 1,000. */
    public static int natureBudget(MinecraftServer server) {
        return readInt(STORM_NATURE_BUDGET, STORM_NATURE_BUDGET_SPEC, server);
    }

    /** {@code storm_block_budget} on this server, held to 0 to 400. */
    public static int blockBudget(MinecraftServer server) {
        return readInt(STORM_BLOCK_BUDGET, STORM_BLOCK_BUDGET_SPEC, server);
    }

    public static boolean tornadoLift(MinecraftServer server) {
        return readBool(TORNADO_LIFT, TORNADO_LIFT_SPEC, server);
    }

    public static boolean tornadoLiftPlayers(MinecraftServer server) {
        return readBool(TORNADO_LIFT_PLAYERS, TORNADO_LIFT_PLAYERS_SPEC, server);
    }

    public static boolean stormWarnings(MinecraftServer server) {
        return readBool(STORM_WARNINGS, STORM_WARNINGS_SPEC, server);
    }

    public static boolean stormAnimalsFlee(MinecraftServer server) {
        return readBool(STORM_ANIMALS_FLEE, STORM_ANIMALS_FLEE_SPEC, server);
    }

    private static int readInt(GameRule<Integer> rule, Spec spec, MinecraftServer server) {
        return rule == null || server == null ? spec.defaultValue() : spec.clamp(server.getGameRules().get(rule));
    }

    private static boolean readBool(GameRule<Boolean> rule, Spec spec, MinecraftServer server) {
        return rule == null || server == null ? spec.defaultBool() : server.getGameRules().get(rule);
    }
}
