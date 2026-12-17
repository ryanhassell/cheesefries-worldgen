package org.realisticworldgen.mixin;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.LevelLoadTracker;
import net.minecraft.network.chat.Component;
import org.realisticworldgen.client.PlanetLoadingRenderer;
import org.realisticworldgen.planet.PlanetProgress;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelLoadingScreen.class)
public abstract class PlanetLoadingScreenMixin extends Screen {
    @Shadow private LevelLoadTracker loadTracker;
    protected PlanetLoadingScreenMixin(Component title) {super(title);}

    @Inject(method="extractRenderState",at=@At("HEAD"),cancellable=true)
    private void realisticWorldgen$planetScreen(GuiGraphicsExtractor g,int mouseX,int mouseY,float delta,CallbackInfo ci) {
        if(PlanetLoadingRenderer.draw(g,font,width,height,loadTracker)) ci.cancel();
    }
    @Inject(method="extractBackground",at=@At("HEAD"),cancellable=true)
    private void realisticWorldgen$planetBackground(GuiGraphicsExtractor g,int mouseX,int mouseY,float delta,CallbackInfo ci) {
        if(PlanetProgress.current()!=null) ci.cancel();
    }
    @Inject(method="onClose",at=@At("HEAD"))
    private void realisticWorldgen$planetReady(CallbackInfo ci) {
        PlanetLoadingRenderer.closed();
    }
}
