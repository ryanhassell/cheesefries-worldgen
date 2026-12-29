package org.realisticworldgen.mixin;

import net.minecraft.client.gui.screens.worldselection.*;
import org.realisticworldgen.client.PlanetSettingsScreen;
import org.realisticworldgen.fabric.PlanetChunkGenerator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Vanilla's editor table is immutable. Bind only planet presets to its existing Customize button. */
@Mixin(WorldCreationUiState.class)
public abstract class PlanetEditorMixin {
    @Shadow public abstract WorldCreationContext getSettings();
    @Inject(method="getPresetEditor",at=@At("HEAD"),cancellable=true)
    private void planetEditor(CallbackInfoReturnable<PresetEditor> result) {
        if(getSettings().selectedDimensions().overworld() instanceof PlanetChunkGenerator)
            result.setReturnValue((parent,context)->{
                var generator=(PlanetChunkGenerator)context.selectedDimensions().overworld();
                var state=parent.getUiState();
                // The generator is the authority on what it accepts; asking it keeps the screen's validation from drifting.
                return new PlanetSettingsScreen(parent,generator.config,config->state.updateDimensions((registries,dimensions)->
                        dimensions.replaceOverworldGenerator(registries,generator.withCreationConfig(config))),
                        config->{try {generator.withCreationConfig(config);return "";} catch(IllegalArgumentException e) {return e.getMessage();}},
                        state::getSeed,state::setSeed);
            });
    }
}
