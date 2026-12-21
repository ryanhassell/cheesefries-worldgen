package org.realisticworldgen.fabric;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class AtlasSettingsUpgradeTests {
    @TempDir Path folder;

    @Test void unknownOrBrokenSettingsDoNotExposeSharedTerrainOrTriggerMigration() throws IOException {
        Path file=folder.resolve("settings.properties");
        String access="shared=true\nplayer_tracking=explored\ncreation=survival\nreveal_all=true\n";
        for(String text:List.of("format=3\n"+access,"format=3\nshared=true\nfuture_policy=keep\n",
                "format=2\nshared=true\n","format=2\ncreation=survival\nshared=true\n",
                "format=2\n"+access+"bad=\\u00XX\n","format=2\nshared=true\ncreation=survival\nreveal_all=tr","format=bad\n"+access)) {
            Files.writeString(file,text);
            var warnings=new ArrayList<String>();
            var settings=AtlasService.readSettings(file,warnings::add);
            assertTrue(settings.locked());
            assertNotNull(settings.creation(),"must not enter the first-creation branch");
            assertFalse(settings.shared());
            assertFalse(settings.revealAll());
            assertEquals(AtlasService.Tracking.SELF,settings.tracking());
            assertEquals(1,warnings.size());
            assertEquals(text,Files.readString(file));
        }
    }

    @Test void missingLegacyAndCurrentFilesKeepTheirDistinctUpgradeRules() throws IOException {
        Path file=folder.resolve("settings.properties");
        var absent=AtlasService.readSettings(file,message->fail(message));
        assertFalse(absent.locked());
        assertNull(absent.creation());
        assertTrue(Files.notExists(file));
        for(String header:List.of("","format=1\n")) {
            Files.writeString(file,header+"shared=true\nplayer_tracking=operators\n");
            var legacy=AtlasService.readSettings(file,message->fail(message));
            assertFalse(legacy.locked());
            assertTrue(legacy.shared());
            assertEquals(AtlasService.Tracking.OPERATORS,legacy.tracking());
            assertNull(legacy.creation());
            assertFalse(legacy.revealAll());
        }
        Files.writeString(file,"format=2\nshared=true\nplayer_tracking=explored\ncreation=survival\nreveal_all=true\n");
        var current=AtlasService.readSettings(file,message->fail(message));
        assertFalse(current.locked());
        assertTrue(current.shared());
        assertEquals(AtlasService.Tracking.EXPLORED,current.tracking());
        assertEquals("survival",current.creation());
        assertTrue(current.revealAll());
    }
}
