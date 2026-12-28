package org.realisticworldgen.client;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.ProspectingLog;
import org.realisticworldgen.planet.Deposits.Ore;

import static org.junit.jupiter.api.Assertions.*;

class AtlasKnowledgeTests {
    private static final String WORLD="minecraft:overworld";

    @Test void readerChangesDoNotCacheTheSpecimenOrReplaceTheNamedTarget() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        for(var item:List.of(net.minecraft.world.item.Items.MAP,net.minecraft.world.item.Items.DIAMOND)) {
            var holder=item.builtInRegistryHolder();
            if(!holder.areComponentsBound())holder.bindComponents(net.minecraft.core.component.DataComponents.COMMON_ITEM_COMPONENTS);
        }
        var book=new AtlasMinerals();
        book.bind(List.of(new org.realisticworldgen.fabric.AtlasProspects.Mark("diamond",-104,-104)));
        var target=book.nextChart(WORLD,false);
        // Vanilla bootstrap has no mod item registry. Exercise the viewer predicate
        // with the same cached master-chart icon, alternating unknown and identified.
        var learned=book.picture(target.ore(),true,stack->false);
        assertTrue(learned.is(net.minecraft.world.item.Items.DIAMOND));
        var paper=book.picture(target.ore(),true,stack->stack==learned);
        assertTrue(paper.is(net.minecraft.world.item.Items.MAP));
        assertSame(learned,book.picture(target.ore(),true,stack->false));
        assertSame(paper,book.picture(target.ore(),true,stack->true));
        assertSame(learned,book.picture(target.ore(),false,stack->fail("verified pin already filtered")));
        assertEquals(target,book.nextChart(WORLD,false));
        assertEquals("?",AtlasMinerals.mark(AtlasMinerals.Mode.ICONS,""));
    }

    @Test void chartFocusIsPerAtlasNewestFirstAndOverworldOnly() {
        var book=new AtlasMinerals();
        assertNull(book.nextChart(WORLD,false));
        book.bind(List.of(new org.realisticworldgen.fabric.AtlasProspects.Mark("iron",20,90),
                new org.realisticworldgen.fabric.AtlasProspects.Mark("copper",-3100,4000)));
        book.mode=AtlasMinerals.Mode.OFF;
        assertNull(book.nextChart("minecraft:the_nether",false));
        assertEquals(AtlasMinerals.Mode.OFF,book.mode);
        var newest=book.nextChart(WORLD,false);
        assertEquals(-3100,newest.x());
        assertEquals(AtlasMinerals.Mode.ELEMENTS,book.mode);
        assertEquals("iron",book.nextChart(WORLD,false).ore());
        assertEquals(newest,book.nextChart(WORLD,true));
        assertEquals("iron",book.nextChart(WORLD,true).ore());
        assertNull(new AtlasMinerals().nextChart(WORLD,false));
        book.bind(List.of());
        assertNull(book.nextChart(WORLD,false));
    }

    @Test void bothModesConcealTheSymbolIconSealAndBookMarginUntilKnown() {
        var raw=Arrays.stream(Ore.values()).map(o->new ProspectingLog.Site(o.id(),WORLD,-40,90)).toList();
        var sites=new ProspectingSites(new ProspectingLog(raw));
        var hidden=sites.visible(Set.of());
        assertEquals(raw.size(),hidden.size());
        for(int i=0;i<raw.size();i++) {
            var source=raw.get(i);
            var pin=hidden.get(i);
            if(Ore.byId(source.ore()).isOriginal()) {
                assertEquals(source.ore(),pin.ore());
                continue;
            }
            assertEquals("",pin.ore(),source.ore());
            assertEquals("?",AtlasMinerals.mark(AtlasMinerals.Mode.ELEMENTS,pin.ore()));
            assertEquals("?",AtlasMinerals.mark(AtlasMinerals.Mode.ICONS,pin.ore()));
            assertEquals(0,AtlasMinerals.seal(pin.ore()));
            var label=AtlasMinerals.name(pin.ore());
            assertFalse(label.isBlank());
            assertNotEquals(AtlasMinerals.name(source.ore()),label);
        }
        assertEquals("Fe",AtlasMinerals.mark(AtlasMinerals.Mode.ELEMENTS,"iron"));
        assertEquals("",AtlasMinerals.mark(AtlasMinerals.Mode.ICONS,"copper"));
        assertEquals(2,AtlasMinerals.seal("gold"));
    }

    @Test void knowledgeChangesWithoutResurveyAndNeverMutatesHistoricalFinds() {
        var raw=new ProspectingLog(List.of(
                new ProspectingLog.Site("silver",WORLD,-47,123),
                new ProspectingLog.Site("ruby",WORLD,-47,123),
                new ProspectingLog.Site("silver","minecraft:the_nether",800,-50)));
        var sites=new ProspectingSites(raw);
        var keys=new HashSet<String>();
        var masked=sites.visible(keys);
        assertSame(masked,sites.visible(Set.of()));
        assertThrows(UnsupportedOperationException.class,masked::clear);
        keys.add("silver");
        var silver=sites.visible(keys);
        assertEquals(List.of(new ProspectingSites.Site("silver",WORLD,-47,123),
                new ProspectingSites.Site("",WORLD,-47,123),
                new ProspectingSites.Site("silver","minecraft:the_nether",800,-50)),silver);
        assertSame(silver,sites.visible(Set.of("silver")));
        assertEquals("Ag",AtlasMinerals.mark(AtlasMinerals.Mode.ELEMENTS,silver.getFirst().ore()));
        assertEquals("",AtlasMinerals.mark(AtlasMinerals.Mode.ICONS,silver.getFirst().ore()));
        assertEquals("",masked.getFirst().ore());
        assertEquals(silver,new ProspectingSites(raw).visible(keys));
        var other=sites.visible(Set.of("ruby"));
        assertEquals("",other.getFirst().ore());
        assertEquals("ruby",other.get(1).ore());
        assertEquals("",AtlasMinerals.mark(AtlasMinerals.Mode.ELEMENTS,other.get(1).ore()));
        assertEquals(masked,sites.visible(Set.of()));
        assertEquals("silver",raw.sites().getFirst().ore());
        assertEquals("ruby",raw.sites().get(1).ore());
    }

    @Test void replacementHistoryWithUnchangedKnowledgeCannotReuseAnotherConnectionsPins() {
        var known=Set.of("tin");
        var first=new ProspectingSites(new ProspectingLog(List.of(new ProspectingLog.Site("tin",WORLD,7,8))));
        assertEquals("tin",first.visible(known).getFirst().ore());
        var second=new ProspectingSites(new ProspectingLog(List.of(new ProspectingLog.Site("uranium",WORLD,-9,0))));
        assertEquals(List.of(new ProspectingSites.Site("",WORLD,-9,0)),second.visible(known));
        assertEquals("uranium",second.visible(Set.of("uranium")).getFirst().ore());
        assertTrue(new ProspectingSites(new ProspectingLog(List.of())).visible(known).isEmpty());
    }
}
