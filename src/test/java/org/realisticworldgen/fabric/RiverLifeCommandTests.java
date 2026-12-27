package org.realisticworldgen.fabric;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.SharedConstants;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.RiverCurrents;
import org.realisticworldgen.planet.SalmonRuns;
import org.realisticworldgen.planet.riverform.ChannelLayer;
import org.realisticworldgen.planet.riverform.RiverType;

import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

class RiverLifeCommandTests {
    @Test void salmonRapidIsAPlanetLocateLiteral() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var dispatcher=new CommandDispatcher<CommandSourceStack>();
        dispatcher.register(PlanetCommands.tree());
        var locate=dispatcher.getRoot().getChild("planet").getChild("locate");
        var literal=locate.getChild("salmon_rapid");
        assertNotNull(literal);
        assertNotNull(literal.getCommand());
        assertFalse(PlanetCommands.OWN_REPORT.contains("salmon_rapid"));
    }

    @Test void riverLocatorSkipsTheRetiredDryBedButKeepsModifierTypes() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var types=PlanetCommands.tree().build().getChild("locate").getChild("river_type");
        assertNull(types.getChild("ephemeral"));
        assertNull(PlanetSites.kind(PlanetSites.RIVER_TYPE+"ephemeral"));
        for(var type:RiverType.values()) {
            if(type==RiverType.EPHEMERAL) continue;
            String id=type.name().toLowerCase(Locale.ROOT);
            assertNotNull(types.getChild(id),id);
            assertNotNull(types.getChild(id).getCommand(),id);
        }
    }

    @Test void locatesRunWaterBeforeTheFirstFishAndRejectsOtherRapids() {
        // A small model, no level, mobs, recent leaps or loaded chunks.
        var m=new PlanetModel(847,new PlanetConfig(4096,96,12,.50,.65,.45,63,
                PlanetConfig.Topology.BOUNDED,true,1.2,.5));
        var search=PlanetSites.kind("salmon_rapid").search();
        var all=search.find(new PlanetSites.Query(m,0,0,PlanetSites.wholePlanet(m),4,Long.MAX_VALUE));
        var runs=SalmonRuns.of(m);
        assertTrue(all.complete());
        assertFalse(all.hits().isEmpty());
        assertTrue(all.candidates()<m.rivers.rapids().size());
        for(var hit:all.hits()) {
            var s=hit.site();
            var flow=RiverCurrents.of(m).flow(s.x(),s.z());
            assertTrue(flow.rapid()>0&&flow.maxY()>flow.minY());
            assertEquals(flow.maxY()+1,s.y());
            assertTrue(runs.reaches(ChannelLayer.reachOf(m.channelOwner(s.x(),s.z()))));
            var here=search.find(new PlanetSites.Query(m,s.x()+.5,s.z()+.5,0,1,Long.MAX_VALUE));
            assertEquals(s,here.hits().getFirst().site());
        }
        var other=m.rivers.rapids().stream().filter(r->!runs.reaches(r.from())).findFirst().orElseThrow();
        var pt=m.rivers.point(other.from(),(other.startParameter()+other.endParameter())*.5);
        var pos=m.grid.block(m.grid.face(other.from()),pt.x(),pt.z());
        assertTrue(search.find(new PlanetSites.Query(m,pos[0],pos[1],1,1,Long.MAX_VALUE)).hits().isEmpty());
        var expired=search.find(new PlanetSites.Query(m,0,0,PlanetSites.wholePlanet(m),1,Long.MIN_VALUE));
        assertFalse(expired.complete());
        assertTrue(expired.hits().isEmpty());
    }
}
