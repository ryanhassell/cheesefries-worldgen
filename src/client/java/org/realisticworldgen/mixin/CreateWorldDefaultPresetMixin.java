package org.realisticworldgen.mixin;

import java.util.function.Function;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.WorldLoader;
import net.minecraft.world.level.levelgen.WorldGenSettings;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPreset;
import org.realisticworldgen.fabric.DefaultPreset;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/** MB-167 item 4. A new world starts on the realistic MEDIUM preset. {@code openFresh} hands {@code openCreateWorldScreen} the
 *  settings function (argument 2) and the picker's key (argument 4); both are swapped so the label and the world agree. */
@Mixin(CreateWorldScreen.class)
public abstract class CreateWorldDefaultPresetMixin {
    private static final String OPEN_FRESH="openFresh(Lnet/minecraft/client/Minecraft;Ljava/lang/Runnable;Lnet/minecraft/client/gui/screens/worldselection/CreateWorldCallback;)V";
    private static final String OPEN_SCREEN="Lnet/minecraft/client/gui/screens/worldselection/CreateWorldScreen;openCreateWorldScreen(Lnet/minecraft/client/Minecraft;Ljava/lang/Runnable;Ljava/util/function/Function;Lnet/minecraft/client/gui/screens/worldselection/WorldCreationContextMapper;Lnet/minecraft/resources/ResourceKey;Lnet/minecraft/client/gui/screens/worldselection/CreateWorldCallback;)V";

    @ModifyArg(method=OPEN_FRESH,at=@At(value="INVOKE",target=OPEN_SCREEN),index=2)
    private static Function<WorldLoader.DataLoadContext,WorldGenSettings> realisticWorldgen$settings(Function<WorldLoader.DataLoadContext,WorldGenSettings> vanilla) {
        return context->new WorldGenSettings(WorldOptions.defaultWithRandomSeed(),DefaultPreset.dimensions(context.datapackWorldRegistries()));
    }

    @ModifyArg(method=OPEN_FRESH,at=@At(value="INVOKE",target=OPEN_SCREEN),index=4)
    private static ResourceKey<WorldPreset> realisticWorldgen$key(ResourceKey<WorldPreset> vanilla) {
        return DefaultPreset.KEY;
    }
}
