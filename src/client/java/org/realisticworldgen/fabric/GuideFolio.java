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
            var plate = new Plate(id, entry.nameLabel(), clue(contents, entry, false), entry.hint(),
                    contents.matched().contains(entry) ? clue(contents, entry, true) : null,
                    entry.hosts, ProspectorGuide.ALL.indexOf(entry));
            charted.put(entry, plate);
            minerals.add(plate);
        }
        for (var entry : contents.finds()) {
            String id = entry.item.getPath();
            minerals.add(new Plate(id, entry.nameLabel(), ProspectorGuide.text("find." + id), entry.hint(),
                    contents.compared().contains(entry) ? study(contents, entry) : null,
                    entry.hosts, -1));
        }
        for (String id : contents.other()) {
            // A byproduct can be tested on its own. Name the other end of the recipe
            // only if this volume also records it. Keep the original book data intact.
            String key = "gui.realistic_worldgen.notebook.extra." + id;
            if (id.equals("gallium_nugget") && !contents.other().contains("raw_bauxite")) key += ".unlinked";
            if (id.equals("uranium") && !contents.samples().contains(ProspectorGuide.Entry.LEAD)) key += ".unlinked";
            if (id.equals("chromium_nugget") && !contents.finds().contains(ProspectorGuide.Supplement.RAW_CHROMITE))
                key += ".unlinked";
            var note = Component.translatable(key);
            if (id.equals("raw_bauxite") && contents.samples().contains(ProspectorGuide.Entry.IRON))
                note.append(" ").append(Component.translatable(key + ".iron"));
            minerals.add(new Plate(id, SampleCatalog.name(id), note, null, null, List.of(), -1));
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

    // The original translation keys are also on the written pages. Keep those safe in
    // isolation and expand only the references earned by this particular volume.
    private static Component clue(ProspectorGuide.Collection book, ProspectorGuide.Entry entry, boolean match) {
        String key = (match ? "match." : "field.") + entry.ore.id();
        boolean linked = switch (entry) {
            case COAL -> match && book.finds().contains(ProspectorGuide.Supplement.AMBER);
            case SILVER -> !match && book.samples().contains(ProspectorGuide.Entry.GOLD);
            case DIAMOND -> book.samples().contains(ProspectorGuide.Entry.GARNET);
            case IRON, GOLD, LEAD, ZINC, PLATINUM, JADE, RUBY, SAPPHIRE -> match && ProspectorGuide.PAIRS.stream()
                    .anyMatch(pair -> (pair.first() == entry || pair.second() == entry) && pair.ready(book.samples()));
            default -> false;
        };
        var note = ProspectorGuide.text(linked ? key + ".linked" : key);
        if (!match) return note;

        // The loose stones look alike. Compare only host matches in this copy, without
        // adding serialized pages that would invalidate existing written guides.
        var other = switch (entry) {
            case LAPIS -> ProspectorGuide.Entry.SAPPHIRE;
            case SAPPHIRE -> ProspectorGuide.Entry.LAPIS;
            case GARNET -> ProspectorGuide.Entry.RUBY;
            case RUBY -> ProspectorGuide.Entry.GARNET;
            default -> null;
        };
        if (other == null || !book.matched().contains(other)) return note;
        boolean blue = entry == ProspectorGuide.Entry.LAPIS || entry == ProspectorGuide.Entry.SAPPHIRE;
        return note.copy().append(" ").append(ProspectorGuide.text(blue ? "float.blue" : "float.red"));
    }

    private static Component study(ProspectorGuide.Collection book, ProspectorGuide.Supplement entry) {
        String key = "study." + entry.item.getPath();
        if (entry == ProspectorGuide.Supplement.RAW_CHROMITE) {
            if (book.samples().contains(ProspectorGuide.Entry.FLUORITE)) key += ".flux";
            if (book.other().contains("chromium_nugget")) key += ".nugget";
        }
        return ProspectorGuide.text(key);
    }
}
