package org.realisticworldgen.client;

import java.util.function.BooleanSupplier;
import java.util.function.IntPredicate;
import java.util.function.IntUnaryOperator;
import org.lwjgl.sdl.SDLInit;
import org.realisticworldgen.fabric.RealisticWorldgen;

/** SDL startup belongs to the client thread. A map can also be the first caller if controllers were disabled at boot. */
final class MapGamepads {
    static final MapGamepads SHARED=new MapGamepads(SDLInit::SDL_IsMainThread,SDLInit::SDL_WasInit,SDLInit::SDL_InitSubSystem);

    private final BooleanSupplier mainThread;
    private final IntUnaryOperator active;
    private final IntPredicate start;
    private boolean ready,failed;

    MapGamepads(BooleanSupplier mainThread,IntUnaryOperator active,IntPredicate start) {
        this.mainThread=mainThread;
        this.active=active;
        this.start=start;
    }

    boolean ready(MapPreferences settings) {
        if(!settings.controller||failed) return false;
        if(ready) return true;
        try {
            if(!mainThread.getAsBoolean()) return false;
            int flags=active.applyAsInt(SDLInit.SDL_INIT_GAMEPAD|SDLInit.SDL_INIT_VIDEO);
            // Initializing an active subsystem would increment its reference count.
            if((flags&SDLInit.SDL_INIT_GAMEPAD)!=0) ready=true;
            else if((flags&SDLInit.SDL_INIT_VIDEO)==0) return false;
            else {
                ready=start.test(SDLInit.SDL_INIT_GAMEPAD);
                failed=!ready;
            }
        } catch(LinkageError|RuntimeException e) {
            failed=true;
            RealisticWorldgen.LOGGER.warn("Controller input unavailable for the Atlas and globe",e);
        }
        return ready;
    }
}
