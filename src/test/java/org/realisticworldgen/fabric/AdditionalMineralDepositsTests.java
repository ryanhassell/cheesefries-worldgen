package org.realisticworldgen.fabric;

import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Geology.Province;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.PlanetConfig;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.AdditionalMineralDeposits.*;

final class AdditionalMineralDepositsTests {
    @Test void everyMineralUsesItsRegisteredHost() {
        var ids=new LinkedHashSet<String>();
        for(var m:Mineral.values()) {
            assertTrue(ids.add(m.id));
            var host=switch(m.setting) {
                case SCHIST -> "mica_schist";
                case CARBONATE -> "dolostone";
                case MANTLE -> "dunite";
                case PLACER -> "sandstone";
                case VEIN -> "granite";
                case FELSIC -> "rhyolite";
                case PEGMATITE -> "granitic_pegmatite";
            };
            assertEquals(host,AdditionalMinerals.host(m.id));
        }
        assertEquals(16,ids.size());
        assertEquals(AdditionalMinerals.ids(),ids);
    }

    @Test void oneDrawPerChunkKeepsTheOriginalFieldSlotsAndTheRarestDistrictsDistinct() {
        var chosen=EnumSet.noneOf(Mineral.class);
        for(var p:Province.values()) {
            int count=0;
            for(long k=0;k<65536;k++) {
                var m=select(p,k);
                if(m==null) continue;
                assertEquals(1,k&1); // FieldMineralDeposits.district rejects every odd key.
                assertTrue(m.setting.province(p));
                assertSame(m,select(p,k|0x2c4300000000L));
                chosen.add(m);
                count++;
            }
            int expected=switch(p) {
                case METAMORPHIC,ULTRAMAFIC -> 16384;
                case CARBONATE,CRATON -> 8192;
                case SANDSTONE,SEDIMENTARY -> 4096;
                case VOLCANIC -> 2048;
                default -> 0;
            };
            assertEquals(expected,count,p.name());
        }
        assertEquals(EnumSet.allOf(Mineral.class),chosen);
    }

    @Test void everyCrossSectionLeavesCollectibleBarrenRockTouchingEachOre() {
        for(var m:Mineral.values()) {
            var lengths=new LinkedHashSet<Integer>();
            var counts=new LinkedHashSet<Integer>();
            for(int i=0;i<512;i++) {
                var l=new Lens(m,3,100,8,1,0,Noise.mix(i));
                int ores=0,volume=0;
                lengths.add(l.length());
                assertTrue(l.rich(0,0,0));
                for(int d=0;d<l.length();d++) {
                    int radius=l.width(d);
                    assertTrue(radius==1||radius==2);
                    if(m.setting==Setting.PLACER) assertEquals(0,l.dip(d));
                    for(int w=-radius;w<=radius;w++) {
                        int half=l.height(d,w);
                        if(m.setting==Setting.PLACER) assertEquals(0,half);
                        for(int h=-half;h<=half;h++) {
                            volume++;
                            if(!l.rich(d,w,h))continue;
                            ores++;
                            assertNotEquals(l.length()-1,d);
                            assertTrue(barren(l,d,w+1,h)||barren(l,d,w-1,h));
                        }
                    }
                }
                assertTrue(ores>=2&&ores<=11);
                assertTrue(2*ores<volume);
                counts.add(ores);
            }
            assertEquals(Set.of(4,5,6,7),lengths);
            assertTrue(counts.size()>=3);
        }
    }

    private static boolean barren(Lens l,int d,int w,int h) {
        return Math.abs(w)<=l.width(d)&&Math.abs(h)<=l.height(d,w)&&!l.rich(d,w,h);
    }

    @Test void manganeseOxideStaysShallowAndMineralSettingsAreSpecific() {
        assertEquals(10,Mineral.PYROLUSITE.depth());
        assertEquals(24,Mineral.RHODOCHROSITE.depth());
        assertFalse(Setting.MANTLE.province(Province.VOLCANIC));
        assertFalse(Setting.PLACER.province(Province.ALLUVIUM));
        assertFalse(Setting.SCHIST.province(Province.CRATON));
        assertFalse(Setting.PEGMATITE.province(Province.METAMORPHIC));
        assertFalse(Setting.CARBONATE.province(Province.SEDIMENTARY));
    }

    @Test void repeatedWrappedChunksUseOnePhysicalOriginAndOtherLayoutsKeepTheirCoordinates() {
        for(var topology:PlanetConfig.Topology.values()) {
            var config=new PlanetConfig(16384,256,32,.70,1,.45,63,topology,true);
            for(int x=-8192;x<8192;x+=16) for(int copies=-2;copies<=2;copies++) {
                int shifted=x+copies*config.side();
                assertEquals(topology==PlanetConfig.Topology.WRAPPED?x:shifted,origin(config,shifted));
            }
        }
    }
}
