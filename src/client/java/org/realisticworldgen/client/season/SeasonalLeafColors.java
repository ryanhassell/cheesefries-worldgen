package org.realisticworldgen.client.season;

import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import net.minecraft.network.chat.Component;

import java.lang.reflect.Method;

/**
 * The "Seasonal Leaf Colors" toggle in Video Settings (user, 2026-10-26: the colour-changing leaves are an option, off by
 * default). OFF: every leaf wears vanilla's biome foliage colour all year (the tint source, the leaf models, the autumn leaf
 * shedding and the remesh all follow it). ON: the seasonal leaf look of the season system. Saved in options.txt with the game's
 * own options, same pattern as the Fog Density and Water Waves options. Switching it queues the leaf sections for one budgeted
 * rebuild ({@link SeasonRemesh#requeueAll}), not a reload.
 */
public final class SeasonalLeafColors {
    private SeasonalLeafColors() {}

    /** The key in options.txt (a dot, because the file splits each line at its first colon). */
    public static final String KEY = "realistic_worldgen.seasonalLeafColors";
    public static final boolean DEFAULT = false;

    public static final OptionInstance<Boolean> OPTION = OptionInstance.createBoolean("options.realistic_worldgen.seasonalLeafColors",
            OptionInstance.cachedConstantTooltip(Component.translatable("options.realistic_worldgen.seasonalLeafColors.tooltip")),
            DEFAULT, value -> SeasonClient.leafColorsToggled());

    private static boolean readWarned;

    /** Whether the seasonal leaf look is on; false (vanilla foliage) if the option cannot be read (logged once). */
    public static boolean enabled() {
        try {
            return OPTION.get();
        } catch (RuntimeException e) {
            if (!readWarned) {
                readWarned = true;
                org.realisticworldgen.fabric.RealisticWorldgen.LOGGER.warn("Seasonal Leaf Colors option unreadable, using vanilla leaf colours: {}", e.toString());
            }
            return DEFAULT;
        }
    }

    private static Method process;
    private static boolean warned;

    /** Hands the option to the game's own option visitor (package-private type, reached by its one public method). */
    public static void process(Object access) {
        try {
            if (process == null) {
                var type = Class.forName("net.minecraft.client.Options$OptionAccess");
                process = type.getMethod("process", String.class, OptionInstance.class);
                process.setAccessible(true);
            }
            process.invoke(access, KEY, OPTION);
        } catch (ReflectiveOperationException | RuntimeException e) {
            if (!warned) {
                warned = true;
                org.realisticworldgen.fabric.RealisticWorldgen.LOGGER.warn("Seasonal Leaf Colors option could not be saved: {}", e.toString());
            }
        }
    }
}
