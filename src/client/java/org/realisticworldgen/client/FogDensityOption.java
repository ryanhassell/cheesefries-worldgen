package org.realisticworldgen.client;

import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import net.minecraft.network.chat.Component;

import java.lang.reflect.Method;

/** The Fog Density slider in Video Settings: 0% to 200% in steps of 5%, default 100%, saved in options.txt with the
 *  game's own options and read live every frame (no restart). Scales every fog the mod adds; see {@link FogDensity}.
 *
 *  Asked for from play: "im on top of a mountain and the fog is so dense i cant even see blocks around me". */
public final class FogDensityOption {
    private FogDensityOption() {}
    /** The key in options.txt (a dot, because the file splits each line at its first colon). */
    public static final String KEY = "realistic_worldgen.fogDensity";
    /** The slider's whole-number steps: each is {@link #STEP_PERCENT}%, so 0..40 is 0%..200% and 20 is 100%. */
    public static final int MIN_STEP = 0, MAX_STEP = 40, DEFAULT_STEP = 20, STEP_PERCENT = 5;

    public static final OptionInstance<Integer> OPTION = new OptionInstance<>("options.realistic_worldgen.fogDensity",
            OptionInstance.cachedConstantTooltip(Component.translatable("options.realistic_worldgen.fogDensity.tooltip")),
            (caption, value) -> Options.genericValueLabel(caption,
                    Component.translatable("options.realistic_worldgen.fogDensity.percent", value * STEP_PERCENT)),
            new OptionInstance.IntRange(MIN_STEP, MAX_STEP, true), DEFAULT_STEP, value -> {});

    /** The density a slider step means, 0..2. */
    public static double density(int step) {
        return Math.clamp(step, MIN_STEP, MAX_STEP) * STEP_PERCENT / 100.0;
    }

    /** The live density: 1.0 if the option cannot be read (logged once). */
    public static double density() {
        try {
            return density(OPTION.get());
        } catch (RuntimeException e) {
            if (!readWarned) {
                readWarned = true;
                org.realisticworldgen.fabric.RealisticWorldgen.LOGGER.warn("Fog density option unreadable, using 100%: {}", e.toString());
            }
            return FogDensity.DEFAULT_DENSITY;
        }
    }

    private static Method process;
    private static boolean warned, readWarned;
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
                org.realisticworldgen.fabric.RealisticWorldgen.LOGGER.warn("Fog density option could not be saved: {}", e.toString());
            }
        }
    }
}
