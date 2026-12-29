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

    // Paws are painted after personal flags. Keep the final screen positions
    // for this frame, including any displacement around the player arrow.
    static final class Paws {
        private record Paw(int x,int y,boolean selected) {}
        private final java.util.List<Paw> marks=new java.util.ArrayList<>();

        void clear() {marks.clear();}
        void stamp(int x,int y,boolean selected) {marks.add(new Paw(x,y,selected));}

        AtlasBook.Cover cover(int[] paw,AtlasBook.Cover minerals) {
            if(marks.isEmpty()) return minerals;
            return (x,y)->{
                if(minerals!=null&&minerals.covers(x,y)) return true;
                for(int i=marks.size()-1;i>=0;i--) {
                    var mark=marks.get(i);
                    int u=x-mark.x(),v=y-mark.y();
                    // The selected paw has a solid 20px backing and a one-pixel outline.
                    if(mark.selected()&&u>=-11&&u<11&&v>=-11&&v<11) return true;
                    if(u>=-8&&u<8&&v>=-8&&v<8&&(paw==null||(paw[(v+8)*16+u+8]>>>24)!=0)) return true;
                }
                return false;
            };
        }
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
