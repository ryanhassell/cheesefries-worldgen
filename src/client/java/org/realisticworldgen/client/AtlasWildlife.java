package org.realisticworldgen.client;

import org.realisticworldgen.atlas.WildlifeMap;
import net.minecraft.client.Minecraft;
import org.realisticworldgen.client.season.SeasonClientField;

/** Optional client bridge. Worldgen can run without the Mobs registry. */
public final class AtlasWildlife {
    private AtlasWildlife() {}
    // A full journal refresh can revoke a form or replace a first location while the Atlas is open.
    static WildlifeMap.Sighting retain(WildlifeMap.Sighting selected, String dimension,
                                       java.util.List<WildlifeMap.Sighting> sightings) {
        return selected.dimension().equals(dimension) && sightings.contains(selected) ? selected : null;
    }
    static void install() {
        WildlifeMap.install(AtlasWildlife::available,AtlasWildlife::show);
    }
    public static boolean available() {
        var client=Minecraft.getInstance();
        return client.level!=null&&client.player!=null&&SeasonClientField.windowFor(client.level.dimension().identifier())!=null;
    }
    private static void show(WildlifeMap.Sighting mark) {
        var client=Minecraft.getInstance();
        if(!mark.dimension().equals(client.level.dimension().identifier().toString())) return;
        var map=new PlanetMapScreen(client.gui.screen(),true);
        map.highlight(mark);
        client.gui.setScreen(map);
    }
}
