package org.realisticworldgen.fabric;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import org.realisticworldgen.planet.Deposits.Ore;
import org.realisticworldgen.planet.HostOreTable;

/** Physical specimens only. A family says nothing about who identified it or where it came from. */
public final class SampleCatalog {
    private SampleCatalog() {}

    private static final Map<Identifier,String> SAMPLES = samples();
    private static final Set<String> IDS = Collections.unmodifiableSet(new LinkedHashSet<>(SAMPLES.values()));

    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, path);
    }

    private static Map<Identifier,String> samples() {
        var items = new LinkedHashMap<Identifier,String>();
        // Only registered host pairs have BlockItems. Vanilla ore blocks and ingots stay visible.
        for (var row : HostOreTable.ROWS) items.put(Identifier.parse(row.blockId()), row.ore().id());
        for (var row : HostOreTable.MOD_ROWS) items.put(Identifier.parse(row.blockId()), row.ore());
        for (var ore : List.of(Ore.TIN, Ore.LEAD, Ore.ZINC, Ore.SILVER, Ore.PLATINUM, Ore.URANIUM))
            items.put(id("raw_" + ore.id()), ore.id());
        for (var ore : List.of(Ore.FLUORITE, Ore.GARNET, Ore.JADE, Ore.OPAL, Ore.RUBY, Ore.SAPPHIRE))
            items.put(id(ore.id()), ore.id());
        items.put(id("gold_flake"), Ore.GOLD.id());
        items.put(id("limonite_speleothem"), Ore.IRON.id());
        items.put(id("malachite_speleothem"), Ore.COPPER.id());
        items.put(id("opal_speleothem"), Ore.OPAL.id());

        // Standalone minerals have no chart. Bauxite is not the iron recovered from blasting it.
        items.put(id("raw_bauxite"), "raw_bauxite");
        items.put(id("bauxite"), "raw_bauxite");
        items.put(id("peridot"), "peridot");
        items.put(id(PeridotContent.ORE_ID), "peridot");
        for (var find : ProspectorGuide.Supplement.values()) items.put(find.item, find.item.getPath());

        // A loose grain from the pan is as much a specimen as a piece of raw ore.
        // Preserve the family's existing save key, including when the drop is a vanilla item.
        for (var ore : List.of(Ore.IRON, Ore.COPPER, Ore.GOLD))
            items.put(Identifier.withDefaultNamespace(ore.id() + "_nugget"), ore.id());
        for (var ore : List.of(Ore.TIN, Ore.LEAD, Ore.ZINC, Ore.SILVER, Ore.PLATINUM))
            items.put(id(ore.id() + "_nugget"), ore.id());
        // Refined byproducts and alloys have their own notes. They cannot attest to an ore deposit.
        for (String nugget : List.of("bronze_nugget", "chromium_nugget", "gallium_nugget"))
            items.put(id(nugget), nugget);
        return Collections.unmodifiableMap(items);
    }

    public static String key(ItemStack stack) {
        return stack == null || stack.isEmpty() ? null : family(BuiltInRegistries.ITEM.getKey(stack.getItem()));
    }

    static String family(Identifier item) {
        return SAMPLES.get(item);
    }

    public static Set<String> ids() {
        return IDS;
    }

    /** Only for a deliberate book entry after the caller has checked the reader's knowledge. */
    public static Component name(String key) {
        if (!IDS.contains(key)) return Component.empty();
        var ore = Ore.byId(key);
        if (ore != null) return ProspectingMap.mineral(ore);
        for (var find : ProspectorGuide.Supplement.values())
            if (find.item.getPath().equals(key)) return find.nameLabel();
        return Component.translatable("item." + RealisticWorldgen.ID + "." + key);
    }
}
