package org.realisticworldgen.mixin;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.commands.WeatherCommand;
import org.realisticworldgen.fabric.AtmosphereCommands;
import org.realisticworldgen.fabric.PlanetChunkGenerator;
import org.realisticworldgen.planet.atmosphere.Perturbation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Vanilla {@code /weather clear|rain|thunder} on a planet level makes real atmosphere weather: {@code setClear} a clear
 * perturbation, {@code setRain} a RAIN one and {@code setThunder} a STORM one at intensity 1 for the vanilla duration (LW-4).
 * None of them writes the legacy override store; on any other level vanilla's command runs untouched.
 */
@Mixin(WeatherCommand.class)
public abstract class WeatherCommandMixin {
    /** The longest duration a command may ask for, ticks (10 days). */
    private static final int MAX_DURATION = 240_000;

    @Inject(method = "setClear", at = @At("HEAD"), cancellable = true)
    private static void clear(CommandSourceStack s, int d, CallbackInfoReturnable<Integer> c) {
        apply(s, d, null, c);
    }

    @Inject(method = "setRain", at = @At("HEAD"), cancellable = true)
    private static void rain(CommandSourceStack s, int d, CallbackInfoReturnable<Integer> c) {
        apply(s, d, Perturbation.Kind.RAIN, c);
    }

    @Inject(method = "setThunder", at = @At("HEAD"), cancellable = true)
    private static void thunder(CommandSourceStack s, int d, CallbackInfoReturnable<Integer> c) {
        apply(s, d, Perturbation.Kind.STORM, c);
    }

    /** {@code kind} null is clear. */
    private static void apply(CommandSourceStack s, int duration, Perturbation.Kind kind, CallbackInfoReturnable<Integer> c) {
        if (!(s.getLevel().getChunkSource().getGenerator() instanceof PlanetChunkGenerator)) return;
        if (duration > MAX_DURATION) {
            s.sendFailure(Component.literal("Duration must be at most 240000 ticks (12000s or 10d)."));
            c.setReturnValue(0);
            return;
        }
        long d = duration < 1 ? 12000 : duration;
        if (kind == null) AtmosphereCommands.clear(s, d);
        else AtmosphereCommands.vanilla(s, kind, d);
        c.setReturnValue((int) d);
    }
}
