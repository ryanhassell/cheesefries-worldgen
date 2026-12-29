package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import java.io.IOException;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.SampleDisplay;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.ProspectorGuideTests.plain;
import static org.realisticworldgen.fabric.ProspectorGuideTests.reload;

final class BrushDiscoveryTests {
    private static final Map<String,String> PRIVATE = Map.of(
            "realistic_worldgen:amber", "amber", "realistic_worldgen:fluorite", "fluorite",
            "realistic_worldgen:silver_nugget", "silver", "minecraft:iron_nugget", "iron",
            "minecraft:gold_nugget", "gold");

    @BeforeAll static void setup() {
        ProspectorGuideTests.setup();
        for (var item : List.of(Items.GOLD_NUGGET, Items.IRON_NUGGET, Items.FLINT)) {
            var holder = item.builtInRegistryHolder();
            if (!holder.areComponentsBound()) holder.bindComponents(DataComponents.COMMON_ITEM_COMPONENTS);
        }
    }

    @Test void brushTablesUseThePhysicalFindAndNeverTheDepositAsTheDiscovery() throws IOException {
        assertEquals(Set.of("amber"), families("amber"));
        assertEquals(Set.of("fluorite"), families("rock_pocket"));
        assertEquals(Set.of("gold"), families("peat_bog"));
        assertEquals(Set.of("gold"), families("placer_diamond"));
        for (String grade : List.of("", "_lean", "_black_sand", "_pocket")) {
            assertEquals(Set.of("gold", "iron"), families("placer_gold" + grade));
            assertEquals(Set.of("gold", "iron", "silver"), families("placer_gold" + grade + "_silver"));
        }
    }

    private static Set<String> families(String table) throws IOException {
        var file = ProspectorTests.DATA.resolve("loot_table/archaeology/" + table + ".json");
        var loot = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        var keys = new HashSet<String>();
        for (var pool : loot.getAsJsonArray("pools")) {
            for (var raw : pool.getAsJsonObject().getAsJsonArray("entries")) {
                var entry = raw.getAsJsonObject();
                String id = entry.get("name").getAsString();
                String family = SampleCatalog.family(Identifier.parse(id));
                assertEquals(PRIVATE.get(id), family, table + " / " + id);
                if (family != null) keys.add(family);
            }
        }
        return keys;
    }

    @Test void nuggetNamesAndSearchStayPrivateEvenWithAnExplicitItemName() {
        for (var item : List.of(Items.GOLD_NUGGET, Items.IRON_NUGGET)) {
            var stack = new ItemStack(item);
            var metal = SampleCatalog.key(stack);
            var name = Component.literal(metal + " nugget");
            stack.set(DataComponents.ITEM_NAME, name);
            assertTrue(SampleKnowledge.unknown(null, stack));
            assertEquals(SampleDisplay.unidentifiedLines(), SampleDisplay.lines(stack, TooltipFlag.ADVANCED));
            var hit = List.of(stack);
            assertTrue(SampleDisplay.search(hit, hit, metal, s -> SampleKnowledge.unknown(null, s)).isEmpty());
            assertEquals(hit, SampleDisplay.search(hit, hit, metal, s -> !Set.of(metal).contains(SampleCatalog.key(s))));
            assertEquals(name, stack.getItemName());
        }
    }

    @Test void eitherNuggetStaysQuietInBothSlotsUntilATestIsChosen() {
        var menu = new ProspectorMenu(7, new Inventory(null, new EntityEquipment()));
        var gold = new ItemStack(Items.GOLD_NUGGET);
        var iron = new ItemStack(Items.IRON_NUGGET);
        for (var nugget : List.of(gold, iron)) {
            menu.getSlot(0).set(nugget);
            assertFalse(menu.canStudy());
            assertEquals(Component.empty(), menu.hint());
            for (var tool : List.of(new ItemStack(Items.FLINT), plain())) {
                menu.getSlot(1).set(tool);
                assertTrue(menu.canStudy());
                assertEquals(Component.translatable("menu.realistic_worldgen.prospector.act.assay"), menu.action());
                assertEquals(Component.empty(), menu.hint());
            }
            menu.getSlot(1).set(nugget == gold ? iron : gold);
            assertFalse(menu.canStudy());
            assertEquals(Component.empty(), menu.hint());
            menu.getSlot(0).set(ItemStack.EMPTY);
            assertFalse(menu.canStudy());
            assertEquals(Component.empty(), menu.hint());
            menu.getSlot(1).set(ItemStack.EMPTY);
        }
    }

    @Test void eachRecordSurvivesReloadWithoutClaimingAHostOrRepeatingAnUpdate() {
        for (String key : PRIVATE.values()) {
            var saved = SampleKnowledge.CODEC.encodeStart(JsonOps.INSTANCE, Set.of(key)).getOrThrow();
            var learned = SampleKnowledge.CODEC.parse(JsonOps.INSTANCE, saved).getOrThrow();
            assertEquals(Set.of(key), learned);
            var book = reload(GuideDiscoveries.merge(plain(), learned));
            var folio = GuideFolio.open(book);
            assertEquals(List.of(key), folio.minerals().stream().map(GuideFolio.Plate::key).toList());
            assertFalse(folio.minerals().getFirst().matched());
            assertEquals(0, folio.compared());
            assertTrue(folio.pairs().isEmpty());
            var bag = new Inventory(null, new EntityEquipment());
            var earlier = GuideDiscoveries.merge(plain(), Set.of("coal"));
            bag.setItem(Inventory.SLOT_OFFHAND, earlier);
            assertEquals(-1, GuideDiscoveries.update(bag, Set.of()));
            assertSame(earlier, bag.getItem(Inventory.SLOT_OFFHAND));
            assertEquals(Inventory.SLOT_OFFHAND, GuideDiscoveries.update(bag, learned));
            var refreshed = bag.getItem(Inventory.SLOT_OFFHAND);
            var pages = GuideFolio.open(reload(refreshed)).minerals();
            assertEquals(Set.of("coal", key), Set.of(pages.getFirst().key(), pages.getLast().key()));
            assertEquals(2, pages.size());
            assertEquals(-1, GuideDiscoveries.update(bag, learned));
            assertSame(refreshed, bag.getItem(Inventory.SLOT_OFFHAND));
        }
    }
}
