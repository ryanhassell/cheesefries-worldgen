package org.realisticworldgen.fabric;

import net.minecraft.network.chat.ClickEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.Wonders;

import static org.junit.jupiter.api.Assertions.*;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class WonderLocatorTests {
    private final PlanetModel model=new PlanetModel(99,new PlanetConfig(
            4096,48,12,.5,1,.45,63,PlanetConfig.Topology.BOUNDED,true));

    @Test void riftLakeClickClearsWaterAboveSeaLevel() {
        check(Wonders.Kind.RIFT_VALLEY,1322,95,-982);
    }

    @Test void fjordClickClearsTheSea() {
        check(Wonders.Kind.FJORD,-1664,63,1493);
    }

    private void check(Wonders.Kind kind,int x,int level,int z) {
        var wonder=model.wonders.stream().filter(w->w.kind()==kind).findFirst().orElseThrow();
        var sample=model.column(x,z);
        assertEquals(level,sample.water());
        assertTrue(sample.top(63)<level);
        var query=new PlanetSites.Query(model,x+.5,z+.5,16,1,Long.MAX_VALUE);
        var near=PlanetSites.kind("wonder").search().find(query);
        assertTrue(near.complete());
        var hit=near.hits().getFirst();
        assertEquals(0,hit.distance());
        assertEquals(new PlanetSites.Site(x,level+1,z,kind.label),hit.site());

        var text=PlanetCommands.wonderText(model,wonder);
        assertEquals(new ClickEvent.SuggestCommand("/tp @s "+x+" "+(level+1)+" "+z),
                text.getSiblings().getFirst().getStyle().getClickEvent());
    }
}
