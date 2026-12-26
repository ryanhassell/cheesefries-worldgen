package org.realisticworldgen.client;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.sdl.SDLInit.SDL_INIT_GAMEPAD;
import static org.lwjgl.sdl.SDLInit.SDL_INIT_VIDEO;

class MapGamepadsTests {
    @TempDir Path dir;

    private static class Driver {
        boolean main=true,success=true;
        int flags=SDL_INIT_VIDEO,queries,starts;
        final MapGamepads pads=new MapGamepads(()->main,mask->{
            queries++;
            return flags&mask;
        },flag->{
            assertEquals(SDL_INIT_GAMEPAD,flag);
            starts++;
            return success;
        });
    }

    @Test void bootAndAllLaterMapTicksShareOneScan() {
        var d=new Driver();
        var file=dir.resolve("map.properties");
        assertTrue(d.pads.ready(new MapPreferences(file)));
        var next=new MapPreferences(file);
        for(int i=0;i<200;i++) assertTrue(d.pads.ready(next));
        assertEquals(1,d.queries);
        assertEquals(1,d.starts);
        assertFalse(Files.exists(file));
    }

    @Test void savedOptOutDoesNotTouchSdlAndEnablingLaterStillWorks() throws IOException {
        var d=new Driver();
        var file=dir.resolve("map.properties");
        Files.writeString(file,"format=2\ncontroller=false\n");
        assertFalse(d.pads.ready(new MapPreferences(file)));
        assertEquals(0,d.queries);
        var settings=new MapPreferences(file);
        settings.controller=true;
        assertTrue(d.pads.ready(settings));
        settings.controller=false;
        assertFalse(d.pads.ready(settings));
        assertEquals(1,d.starts);
        assertEquals("format=2\ncontroller=false\n",Files.readString(file));
    }

    @Test void previouslyStartedSubsystemIsReused() {
        var d=new Driver();
        d.flags|=SDL_INIT_GAMEPAD;
        assertTrue(d.pads.ready(new MapPreferences(dir.resolve("map.properties"))));
        assertEquals(1,d.queries);
        assertEquals(0,d.starts);
    }

    @Test void earlyCallbacksDeferUntilTheMainThreadHasVideo() {
        var d=new Driver();
        var settings=new MapPreferences(dir.resolve("map.properties"));
        d.main=false;
        assertFalse(d.pads.ready(settings));
        assertEquals(0,d.queries);
        d.main=true;
        d.flags=0;
        assertFalse(d.pads.ready(settings));
        assertEquals(0,d.starts);
        d.flags=SDL_INIT_VIDEO;
        assertTrue(d.pads.ready(settings));
        assertEquals(1,d.starts);
    }

    @Test void unsupportedControllerDoesNotRescanEveryTick() {
        var d=new Driver();
        d.success=false;
        var settings=new MapPreferences(dir.resolve("map.properties"));
        for(int i=0;i<200;i++) assertFalse(d.pads.ready(settings));
        assertEquals(1,d.starts);
        assertEquals(1,d.queries);
    }

    @Test void missingNativeEntryPointIsNonFatalAndSticky() {
        var settings=new MapPreferences(dir.resolve("map.properties"));
        int[] attempts={0};
        var pads=new MapGamepads(()->true,mask->SDL_INIT_VIDEO,flag->{
            attempts[0]++;
            throw new UnsatisfiedLinkError("test only");
        });
        assertFalse(pads.ready(settings));
        assertFalse(pads.ready(settings));
        assertEquals(1,attempts[0]);
    }
}
