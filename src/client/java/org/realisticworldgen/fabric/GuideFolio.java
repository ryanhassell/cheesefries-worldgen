package org.realisticworldgen.fabric;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

/**
 * A read-only snapshot of the opened volume. The only names and comparisons available
 * to the screen come from records in this copy, even when it belongs to a different player.
 */
public record GuideFolio(List<Plate> minerals, int total, int compared, int comparable,
                         List<Comparison> pairs, int pairCount) {
    public record Plate(String key, Component name, Component field, Component host, Component notes,
                        List<Identifier> rocks, int survey) {
        public boolean matched() { return notes != null; }
        public ItemStack specimen() {
            if (survey >= 0) return ProspectorOrders.icon(survey);
            String item = key.equals("uranium") ? "raw_uranium" : key;
            return stack(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, item));
        }
        public ItemStack rock() {
            for (var host : rocks) {
                var sample = stack(host);
                if (!sample.isEmpty()) return sample;
            }
            return ItemStack.EMPTY;
        }
        private static ItemStack stack(Identifier id) {
            var item = BuiltInRegistries.ITEM.getValue(id);
            return item == null ? ItemStack.EMPTY : new ItemStack(item);
        }
    }

    public record Comparison(Plate first, Plate second, Component page) {}

    public static GuideFolio open(ItemStack book) {
        if (book == null || book.isEmpty() || !ProspectorGuide.marked(book)) return null;
        // This compares the exact registered edition, including the title, author and all
        // filtered and unfiltered pages. Neither the item's name nor a marker alone suffices.
        var contents = ProspectorGuide.read(book);
        if (contents == null) return null;

        var minerals = new ArrayList<Plate>();
        var charted = new java.util.EnumMap<ProspectorGuide.Entry, Plate>(ProspectorGuide.Entry.class);
        for (var entry : contents.samples()) {
            String id = entry.ore.id();
            var plate = new Plate(id, entry.nameLabel(), ProspectorGuide.text("field." + id), entry.hint(),
                    contents.matched().contains(entry) ? ProspectorGuide.text("match." + id) : null,
                    entry.hosts, ProspectorGuide.ALL.indexOf(entry));
            charted.put(entry, plate);
            minerals.add(plate);
        }
        for (var entry : contents.finds()) {
            String id = entry.item.getPath();
            minerals.add(new Plate(id, entry.nameLabel(), ProspectorGuide.text("find." + id), entry.hint(),
                    contents.compared().contains(entry) ? ProspectorGuide.text("study." + id) : null,
                    entry.hosts, -1));
        }
        for (String id : contents.other()) {
            minerals.add(new Plate(id, SampleCatalog.name(id),
                    Component.translatable("gui.realistic_worldgen.notebook.extra." + id), null, null, List.of(), -1));
        }
        var pairs = new ArrayList<Comparison>();
        for (var pair : ProspectorGuide.PAIRS) {
            if (pair.ready(contents.matched())) {
                pairs.add(new Comparison(charted.get(pair.first()), charted.get(pair.second()), pair.page()));
            }
        }
        return new GuideFolio(List.copyOf(minerals), SampleCatalog.ids().size(), contents.matches(),
                ProspectorGuide.ALL.size() + ProspectorGuide.FINDS.size(), List.copyOf(pairs), ProspectorGuide.PAIRS.size());
    }
}
