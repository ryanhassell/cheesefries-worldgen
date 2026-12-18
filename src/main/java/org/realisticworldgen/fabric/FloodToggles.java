package org.realisticworldgen.fabric;

import net.minecraft.server.level.ServerLevel;

import java.util.function.Predicate;

/** The switches of the flash-flood hazards (PHASE3 section 3). A pure seam, bound later.
 *
 *  {@link #pushEnabled} answers whether a flood may push and drown what stands in it in this level. It defaults to true,
 *  so nothing changes until a binding is installed; P3-3 binds it to the per-level saved toggle behind
 *  {@code /planet hydrology set rwgFlashFloods} (the game rule is opt-in, -Drwg.hydrology.gamerule=true, because registering
 *  it writes a key into every world's game_rules). Off keeps the roar
 *  and the spray and removes the push and the drowning: slot canyons, dry washes and cave rivers ask here.
 *  A sealed cave basin withdraws its own water when the level rule is off. */
public final class FloodToggles {
    private FloodToggles() {}

    private static final Predicate<ServerLevel> ALWAYS=level->true;
    private static volatile Predicate<ServerLevel> push=ALWAYS;

    /** Whether floods in this level push and drown living things. True unless a binding says otherwise. */
    public static boolean pushEnabled(ServerLevel level) {
        try {
            return push.test(level);
        } catch(RuntimeException broken) {
            // A broken binding must not turn a hazard off or take the tick down: the default is the old behaviour.
            return true;
        }
    }

    /** Installs the binding (P3-3). A null binding restores the default. */
    public static void bindPush(Predicate<ServerLevel> binding) {push=binding==null?ALWAYS:binding;}
}
