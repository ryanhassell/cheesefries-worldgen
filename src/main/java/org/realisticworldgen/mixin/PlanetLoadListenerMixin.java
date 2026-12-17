package org.realisticworldgen.mixin;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.progress.LevelLoadListener;
import org.realisticworldgen.fabric.LoadingProgress;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** R472. Every server, dedicated or single-player, reports its chunk loading to the level-load listener it is built with;
 *  the planet world's loading screen hears the same reports, alongside whatever listener the server was given. Silent for a
 *  world that is not a planet's: the listener publishes only while a planet's creation is being recorded. */
@Mixin(MinecraftServer.class)
public abstract class PlanetLoadListenerMixin {
    @ModifyVariable(method="<init>",at=@At("HEAD"),argsOnly=true)
    private static LevelLoadListener realisticWorldgen$planetStages(LevelLoadListener listener) {
        return LevelLoadListener.compose(listener,LoadingProgress.LISTENER);
    }
}
