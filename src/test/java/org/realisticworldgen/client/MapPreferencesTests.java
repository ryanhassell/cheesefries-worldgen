package org.realisticworldgen.client;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class MapPreferencesTests {
    @Test void olderCloudPreferenceDoesNotSuppressTheNewHalo(@TempDir Path dir) throws IOException {
        var path=dir.resolve("map.properties");
        var fresh=new MapPreferences(path);
        assertTrue(fresh.atmosphere);
        assertTrue(fresh.glow);
        Files.writeString(path,"format=2\natmosphere=false\natlas_labels=false\n");
        var old=new MapPreferences(path);
        assertFalse(old.atmosphere);
        assertTrue(old.glow);
        assertFalse(old.atlasLabels);
    }

    @Test void globeControlsSurviveIndependentChangesAndAtlasSaves(@TempDir Path dir) {
        var path=dir.resolve("map.properties");
        for(boolean clouds:new boolean[]{true,false}) for(boolean glow:new boolean[]{false,true}) {
            var settings=new MapPreferences(path);
            settings.atmosphere=clouds;
            settings.glow=glow;
            settings.save();
            var atlas=new MapPreferences(path);
            atlas.atlasLabels=!atlas.atlasLabels;
            atlas.save();
            var reopened=new MapPreferences(path);
            assertEquals(clouds,reopened.atmosphere);
            assertEquals(glow,reopened.glow);
            assertEquals(atlas.atlasLabels,reopened.atlasLabels);
        }
    }
}
