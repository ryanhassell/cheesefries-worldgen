package org.realisticworldgen.mixin;

import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import net.minecraft.client.gui.components.AbstractCycleButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.OptionsSubScreen;
import net.minecraft.client.gui.screens.options.VideoSettingsScreen;
import net.minecraft.network.chat.Component;
import org.realisticworldgen.client.ParticleSettingsScreen;
import org.realisticworldgen.client.clouds.CloudOptionValues;
import org.realisticworldgen.client.clouds.CloudOptions;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Additional visual settings for the planet client. */
@Mixin(VideoSettingsScreen.class)
public abstract class WaveDistanceScreenMixin extends OptionsSubScreen {
    protected WaveDistanceScreenMixin(Screen parent,Options options,Component title) {super(parent,options,title);}

    @Inject(method="qualityOptions",at=@At("RETURN"),cancellable=true)
    private static void realistic_worldgen$waveDistance(Options options,CallbackInfoReturnable<OptionInstance<?>[]> info) {
        // Keep all planet cloud settings together after Cloud Distance.
        var have=CloudOptionValues.<OptionInstance<?>>splice(info.getReturnValue(),CloudOptions.screenOptions(),options.cloudRange());
        var more=java.util.Arrays.copyOf(have,have.length+2);
        more[have.length]=org.realisticworldgen.client.FogDensityOption.OPTION;
        more[have.length+1]=org.realisticworldgen.client.season.SeasonalLeafColors.OPTION;
        info.setReturnValue(more);
    }

    @Unique private CloudOptions.TransitionStatus realistic_worldgen$previousTransitions;
    @Unique private boolean realistic_worldgen$previousSmooth;

    /** Refresh the vanilla cycle button when cloud settings or render targets change in this screen.
     *  setValue updates the label and tooltip without invoking the option's change listener. */
    @Inject(method="tick",at=@At("TAIL"))
    private void realistic_worldgen$transitionState(org.spongepowered.asm.mixin.injection.callback.CallbackInfo info) {
        realistic_worldgen$refreshTransitions();
    }

    @Unique
    @SuppressWarnings("unchecked")
    private void realistic_worldgen$refreshTransitions() {
        if (list == null) return;
        var state = CloudOptions.transitionStatus();
        boolean saved = CloudOptions.SMOOTH_TRANSITIONS.get();
        if (state == realistic_worldgen$previousTransitions && saved == realistic_worldgen$previousSmooth) return;
        var widget = list.findOption(CloudOptions.SMOOTH_TRANSITIONS);
        if (widget == null) return;
        realistic_worldgen$previousTransitions = state;
        realistic_worldgen$previousSmooth = saved;
        widget.active = state.editable(saved);
        if (widget instanceof AbstractCycleButton<?> cycle) ((AbstractCycleButton<Boolean>) cycle).setValue(saved);
    }

    @Inject(method="addOptions",at=@At("TAIL"))
    private void realistic_worldgen$particleMenu(org.spongepowered.asm.mixin.injection.callback.CallbackInfo info) {
        realistic_worldgen$previousTransitions = null;
        realistic_worldgen$refreshTransitions();
        var parent=(Screen)(Object)this;
        list.addHeader(Component.translatable("options.realistic_worldgen.video"));
        list.addBig(Button.builder(Component.translatable("options.realistic_worldgen.particles"),
                        button->minecraft.gui.setScreen(new ParticleSettingsScreen(parent,options)))
                .width(310).tooltip(Tooltip.create(Component.translatable("options.realistic_worldgen.particles.tooltip"))).build());
    }
}
