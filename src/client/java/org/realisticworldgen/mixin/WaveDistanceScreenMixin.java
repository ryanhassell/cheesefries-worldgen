package org.realisticworldgen.mixin;

import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.OptionsSubScreen;
import net.minecraft.client.gui.screens.options.VideoSettingsScreen;
import net.minecraft.network.chat.Component;
import org.realisticworldgen.client.ParticleSettingsScreen;
import org.realisticworldgen.client.WaveDistance;
import org.realisticworldgen.client.clouds.CloudOptionValues;
import org.realisticworldgen.client.clouds.CloudOptions;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** R379. Puts the water wave options in Video Settings, at the end of the quality options beside the cloud and
 *  entity distances it belongs with. */
@Mixin(VideoSettingsScreen.class)
public abstract class WaveDistanceScreenMixin extends OptionsSubScreen {
    protected WaveDistanceScreenMixin(Screen parent,Options options,Component title) {super(parent,options,title);}

    @Inject(method="qualityOptions",at=@At("RETURN"),cancellable=true)
    private static void realistic_worldgen$waveDistance(Options options,CallbackInfoReturnable<OptionInstance<?>[]> info) {
        // CR19: Cloud Style and Cloud Detail go straight after Cloud Distance, where the cloud options belong.
        var have=CloudOptionValues.<OptionInstance<?>>splice(info.getReturnValue(),CloudOptions.screenOptions(),options.cloudRange());
        var more=java.util.Arrays.copyOf(have,have.length+4);
        more[have.length]=WaveDistance.WATER_WAVES;
        more[have.length+1]=WaveDistance.OPTION;
        more[have.length+2]=org.realisticworldgen.client.FogDensityOption.OPTION;
        more[have.length+3]=org.realisticworldgen.client.season.SeasonalLeafColors.OPTION;
        info.setReturnValue(more);
    }

    @Inject(method="addOptions",at=@At("TAIL"))
    private void realistic_worldgen$particleMenu(org.spongepowered.asm.mixin.injection.callback.CallbackInfo info) {
        var parent=(Screen)(Object)this;
        list.addHeader(Component.translatable("options.realistic_worldgen.video"));
        list.addBig(Button.builder(Component.translatable("options.realistic_worldgen.particles"),
                        button->minecraft.gui.setScreen(new ParticleSettingsScreen(parent,options)))
                .width(310).tooltip(Tooltip.create(Component.translatable("options.realistic_worldgen.particles.tooltip"))).build());
    }
}
