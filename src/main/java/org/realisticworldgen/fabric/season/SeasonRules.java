package org.realisticworldgen.fabric.season;

import net.fabricmc.fabric.api.gamerule.v1.GameRuleBuilder;
import net.fabricmc.fabric.api.gamerule.v1.GameRuleEvents;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.gamerules.GameRule;
import net.minecraft.world.level.gamerules.GameRuleCategory;
import org.realisticworldgen.fabric.RealisticWorldgen;

/** The season game rule (SEASONS.md 5.5): {@code realistic_worldgen:rwg_seasons} (boolean, default true; an identifier path
 *  cannot hold capitals, so "rwgSeasons" is written with an underscore). False keeps the calendar and the weather and means
 *  "season effects off"; it is synced to clients in {@code season_clock_v1}.
 *
 *  <p>The post-RL-43 pattern (commit 52b385e35): the rule is built in {@link #register()}, never at class initialisation,
 *  because {@code GameRuleBuilder.buildAndRegister} needs Fabric's game-rule mixin and a unit-test bootstrap has none. It
 *  stays null when the mixin is absent, and every reader then answers the default.</p> */
public final class SeasonRules {
    public static final String SEASONS_PATH = "rwg_seasons";
    public static final boolean DEFAULT_SEASONS = true;
    /** SN-17 (4.9 E12): {@code realistic_worldgen:rwg_seasonal_crops} (default true): cold stops crop and stem growth. */
    public static final String SEASONAL_CROPS_PATH = "rwg_seasonal_crops";
    public static final boolean DEFAULT_SEASONAL_CROPS = true;

    /** Null until {@link #register()} has run, and null when Fabric's game-rule mixin is absent. */
    public static volatile GameRule<Boolean> SEASONS;
    /** Null until {@link #register()} has run, and null when Fabric's game-rule mixin is absent. */
    public static volatile GameRule<Boolean> SEASONAL_CROPS;

    private SeasonRules() {}

    /** The rule's value on a server; the default when the rule is not registered (the server is then not read). */
    public static boolean effectsEnabled(MinecraftServer server) {
        var rule = SEASONS;
        return rule == null || server == null ? DEFAULT_SEASONS : server.getGameRules().get(rule);
    }

    /** The crop rule's value on a server; the default when the rule is not registered. */
    public static boolean cropsEnabled(MinecraftServer server) {
        var rule = SEASONAL_CROPS;
        return rule == null || server == null ? DEFAULT_SEASONAL_CROPS : server.getGameRules().get(rule);
    }

    /** Builds and registers the rule, and syncs a change to every client. A ClassCastException (Fabric's game-rule
     *  mixin is not applied) or an IllegalStateException (a plain unit-test bootstrap has frozen the registry) leaves the rule null;
     *  in a running game neither fires. */
    public static void register() {
        try {
            SEASONS = GameRuleBuilder.forBoolean(DEFAULT_SEASONS).category(GameRuleCategory.MISC)
                    .buildAndRegister(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, SEASONS_PATH));
        } catch (ClassCastException | IllegalStateException noFabricRuleMixin) {
            SEASONS = null;
            org.slf4j.LoggerFactory.getLogger("realistic_worldgen").error(
                    "Season game rule not registered: Fabric's game-rule mixin is not applied (defaults apply)", noFabricRuleMixin);
            return;
        }
        try {
            SEASONAL_CROPS = GameRuleBuilder.forBoolean(DEFAULT_SEASONAL_CROPS).category(GameRuleCategory.MISC)
                    .buildAndRegister(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, SEASONAL_CROPS_PATH));
        } catch (ClassCastException | IllegalStateException noFabricRuleMixin) {
            SEASONAL_CROPS = null;
        }
        GameRuleEvents.changeCallback(SEASONS).register((value, server) -> SeasonClockPackets.broadcastAll(server, value));
    }
}
