package org.realisticworldgen.fabric;

import java.util.List;
import java.util.Set;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.HostOreTable;
import org.realisticworldgen.planet.HostOres;

import static org.junit.jupiter.api.Assertions.*;

class SampleCatalogTests {
    private static String family(String path) {
        return SampleCatalog.family(Identifier.fromNamespaceAndPath("realistic_worldgen", path));
    }

    @Test void allCarriableHostOresUseTheirExistingFamilyIncludingVanillaMinerals() {
        for (var row : HostOreTable.ROWS) checkHost(row.blockId());
        for (var row : HostOreTable.MOD_ROWS) checkHost(row.blockId());
        assertEquals("diamond", family("serpentinite_diamond_ore"));
        assertEquals("emerald", family("marble_emerald_ore"));
        assertEquals("iron", family("peridotite_iron_ore"));
        assertEquals("peridot", family("peridotite_peridot_ore"));
        assertEquals("uranium", family("red_sandstone_uranium_ore"));
    }

    private static void checkHost(String block) {
        assertEquals(HostOres.oreOf(block).id(), SampleCatalog.family(Identifier.parse(block)), block);
    }

    @Test void dropsAndMineralSpecimensShareTheRightPage() {
        for (var metal : List.of("platinum", "silver", "tin", "lead", "zinc", "uranium"))
            assertEquals(metal, family("raw_" + metal));
        for (var gem : List.of("fluorite", "ruby", "sapphire", "garnet", "jade", "opal", "peridot"))
            assertEquals(gem, family(gem));
        assertEquals("raw_bauxite", family("raw_bauxite"));
        assertEquals("gold", family("gold_flake"));
        assertEquals("iron", family("limonite_speleothem"));
        assertEquals("copper", family("malachite_speleothem"));
        assertEquals("opal", family("opal_speleothem"));
    }

    private static final List<String> NEW_FINDS = List.of(
            "cobaltite", "graphite", "kyanite", "barite", "celestine", "rhodochrosite", "pyrolusite",
            "magnesite", "zircon", "monazite", "molybdenite", "bismuthinite", "topaz",
            "spodumene", "columbite", "tourmaline");

    @Test void onlyLooseMineralsJoinTheCatalogInFieldOrder() {
        assertEquals(NEW_FINDS, SampleCatalog.ids().stream().skip(30).limit(NEW_FINDS.size()).toList());
        for (var path : NEW_FINDS) {
            assertEquals(path, family(path));
            assertEquals(Component.translatable("item.realistic_worldgen." + path), SampleCatalog.name(path));
            assertNull(family("raw_" + path));
            assertNull(SampleCatalog.family(Identifier.parse("other:" + path)));
        }
        for (var host : List.of("mica_schist", "dolostone", "dunite", "sandstone", "granite",
                "rhyolite", "granitic_pegmatite")) {
            assertNull(family(host));
            for (var path : NEW_FINDS) assertNull(family(host + "_" + path + "_ore"));
        }
    }

    @Test void bookNamesUseCanonicalKeysAndRejectUnknownData() {
        var expected = new java.util.HashSet<>(Set.of("peridot", "raw_bauxite", "uranium"));
        for (var page : ProspectorGuide.ALL) {
            assertTrue(expected.add(page.ore.id()));
            assertEquals(page.nameLabel(), SampleCatalog.name(page.ore.id()));
        }
        for (var page : ProspectorGuide.FINDS) {
            var key = page.item.getPath();
            assertTrue(expected.add(key));
            assertEquals(key, family(key));
            assertEquals(page.nameLabel(), SampleCatalog.name(key));
            assertNull(family(page.key()));
        }
        for (var key : List.of("raw_chromite", "manganese_nodule", "saltpeter", "amber",
                "pentlandite", "ilmenite", "apatite", "scheelite")) assertEquals(key, family(key));
        assertEquals(NEW_FINDS,List.copyOf(AdditionalMinerals.ids()));
        for (String id : NEW_FINDS) {
            var page = ProspectorGuide.Supplement.valueOf(id.toUpperCase(java.util.Locale.ROOT));
            assertEquals(AdditionalMinerals.host(id), page.hosts.getFirst().getPath());
            assertTrue(expected.contains(id), id);
        }
        expected.addAll(Set.of("bronze_nugget", "chromium_nugget", "gallium_nugget"));
        assertEquals(expected, SampleCatalog.ids());
        assertThrows(UnsupportedOperationException.class, () -> SampleCatalog.ids().clear());
        assertEquals(Component.translatable("item.realistic_worldgen.raw_bauxite"), SampleCatalog.name("raw_bauxite"));
        assertEquals(Component.translatable("item.realistic_worldgen.peridot"), SampleCatalog.name("peridot"));
        assertEquals(Component.translatable("map.realistic_worldgen.prospector.uranium"), SampleCatalog.name("uranium"));
        assertEquals(Component.empty(), SampleCatalog.name("field.amber"));
        assertEquals(Component.empty(), SampleCatalog.name(null));
    }

    @Test void nuggetsUseTheMetalDiscoveryWithoutConfusingAlloysOrOtherNamespaces() {
        for (var metal : List.of("gold","copper","iron")) {
            assertEquals(metal, SampleCatalog.family(Identifier.parse("minecraft:" + metal + "_nugget")));
            assertNull(family(metal + "_nugget"));
            assertNull(SampleCatalog.family(Identifier.parse("minecraft:" + metal + "_ingot")));
        }
        for (var metal : List.of("silver","lead","zinc","tin","platinum"))
            assertEquals(metal, family(metal + "_nugget"));
        for (var item : List.of("bronze_nugget","chromium_nugget","gallium_nugget")) {
            assertEquals(item, family(item));
            assertEquals(Component.translatable("item.realistic_worldgen." + item), SampleCatalog.name(item));
        }
        assertNull(SampleCatalog.family(Identifier.parse("other:silver_nugget")));
        assertNull(family("unknown_nugget"));
    }

    @Test void noCurrencyFinishedGoodsHostsOtherModsOrItemlessFaces() {
        for (var key : List.of("minecraft:diamond", "minecraft:emerald", "minecraft:raw_gold",
                "minecraft:diamond_ore", "minecraft:deepslate_copper_ore", "minecraft:brick",
                "other:raw_tin", "other:apatite", "other:shale_iron_ore", "c:gems/ruby"))
            assertNull(SampleCatalog.family(Identifier.parse(key)), key);
        for (var path : List.of("silver_ingot", "raw_gold", "nickel_ingot", "silver_cut", "silver_block",
                "uranium_glass", "peridotite", "gabbro", "anorthosite", "phosphorite", "skarn", "oxide_rock",
                "calcite_speleothem", "ore_float_iron", "massive_chromite", "gabbro_nickel_ore",
                "anorthosite_titanium_ore", "phosphorite_apatite_ore", "skarn_tungsten_ore",
                "fake_lead_ore", "cut_ruby", "amber_leaf", "amber_seam", "hand_lens"))
            assertNull(family(path), path);
    }
}
