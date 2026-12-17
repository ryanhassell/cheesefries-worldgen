package org.realisticworldgen.fabric;

import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.gamerules.GameRule;
import net.minecraft.world.level.gamerules.GameRuleCategory;

import java.util.List;

/**
 * The two volcano game rules (VOLCANOES-V2 2.6, card VO-6), registered with the {@link StormGameRules} pattern: Fabric's
 * {@code GameRuleBuilder.buildAndRegister(Identifier)} from {@link #register()}, never at class initialisation. A rule that did
 * not register stays {@code null} and its reader answers the default.
 *
 * <p>{@code /gamerule realistic_worldgen:volcano_changes_blocks false} turns every eruption into a visual show: flows, ash layers,
 * bombs and lahars then place or break no block. {@code realistic_worldgen:volcano_block_budget} caps the block writes all
 * eruptions of a level may make in one tick ({@link EruptionWrites}). Defaults never change after shipping (26.3 may save rule
 * values with the world).
 */
public final class VolcanoGameRules {
    private VolcanoGameRules() {}

    /** Eruptions may change blocks (they still also need {@code mob_griefing}). Default true. */
    public static final StormGameRules.Spec VOLCANO_CHANGES_BLOCKS_SPEC =
            new StormGameRules.Spec("volcano_changes_blocks", false, 1, 0, 1, GameRuleCategory.MISC);
    /** Block writes per tick per level, all eruptions. Default 256, 0 to 4096. */
    public static final StormGameRules.Spec VOLCANO_BLOCK_BUDGET_SPEC =
            new StormGameRules.Spec("volcano_block_budget", true, 256, 0, 4_096, GameRuleCategory.MISC);

    public static final List<StormGameRules.Spec> SPECS = List.of(VOLCANO_CHANGES_BLOCKS_SPEC, VOLCANO_BLOCK_BUDGET_SPEC);

    public static volatile GameRule<Boolean> VOLCANO_CHANGES_BLOCKS;
    public static volatile GameRule<Integer> VOLCANO_BLOCK_BUDGET;

    /** Builds and registers the two rules; a {@link ClassCastException} means no Fabric rule mixin (a unit-test bootstrap). */
    static void register() {
        try {
            VOLCANO_CHANGES_BLOCKS = StormGameRules.boolBuilder(VOLCANO_CHANGES_BLOCKS_SPEC)
                    .buildAndRegister(VOLCANO_CHANGES_BLOCKS_SPEC.id());
            VOLCANO_BLOCK_BUDGET = StormGameRules.intBuilder(VOLCANO_BLOCK_BUDGET_SPEC)
                    .buildAndRegister(VOLCANO_BLOCK_BUDGET_SPEC.id());
        } catch (ClassCastException noFabricRuleMixin) {
            VOLCANO_CHANGES_BLOCKS = null;
            VOLCANO_BLOCK_BUDGET = null;
            org.slf4j.LoggerFactory.getLogger("realistic_worldgen").error(
                    "Volcano game rules not registered: Fabric's game-rule mixin is not applied (defaults apply)", noFabricRuleMixin);
        }
    }

    /** The rule {@code volcano_changes_blocks} on this server (true when it is not registered). */
    public static boolean changesBlocks(MinecraftServer server) {
        GameRule<Boolean> rule = VOLCANO_CHANGES_BLOCKS;
        return rule == null || server == null ? VOLCANO_CHANGES_BLOCKS_SPEC.defaultValue() != 0 : server.getGameRules().get(rule);
    }

    /** {@code volcano_block_budget} on this server, held to 0 to 4,096 (256 when it is not registered). */
    public static int blockBudget(MinecraftServer server) {
        GameRule<Integer> rule = VOLCANO_BLOCK_BUDGET;
        return rule == null || server == null
                ? VOLCANO_BLOCK_BUDGET_SPEC.defaultValue()
                : VOLCANO_BLOCK_BUDGET_SPEC.clamp(server.getGameRules().get(rule));
    }
}
