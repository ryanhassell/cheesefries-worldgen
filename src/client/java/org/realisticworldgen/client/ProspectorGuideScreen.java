package org.realisticworldgen.client;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.realisticworldgen.client.GuideSelection.Rect;
import org.realisticworldgen.client.ProspectingSites.Site;
import org.realisticworldgen.client.season.SeasonClientField;
import org.realisticworldgen.fabric.GuideFolio;
import org.realisticworldgen.fabric.GuideFolio.Plate;

import static org.realisticworldgen.client.GuideSelection.*;

/** The volume supplies the notes. Only the reader's own Atlas can supply a return trip. */
public final class ProspectorGuideScreen extends Screen {
    private static final int INK = 0xff362621, VERDIGRIS = 0xff17554e, OXIDE = 0xff8c3b24;
    private static final int CREAM = 0xffffefd0, GOLD = 0xffffcd78, GHOST = 0xff44736b;
    private static final int BRASS = 0xffba8346, RUBBING = 0xffac7840;
    private static final int EDGE = 173, MID = 234, TEXT_WIDTH = 122, COMPACT_LINES = 15;
    private static final FontDescription TYPE = new FontDescription.Resource(
            Identifier.fromNamespaceAndPath("realistic_worldgen", "assay"));

    private final GuideFolio book;
    private final GuideSelection selection;
    private final Map<String, ItemStack> icons = new HashMap<>();
    private final ItemStack chartIcon = new ItemStack(Items.MAP);
    private float scale;
    private int left, top, line;
    private double mx, my;
    private Leaf leaf;

    public static Screen open(ItemStack volume) {
        var book = GuideFolio.open(volume);
        return book == null ? null : new ProspectorGuideScreen(book);
    }

    private ProspectorGuideScreen(GuideFolio book) {
        super(label("title"));
        this.book = book;
        selection = new GuideSelection(book.total(), book.pairCount());
    }

    private static Component label(String key, Object... args) {
        return Component.translatable("gui.realistic_worldgen.notebook." + key, args);
    }

    private static Component stamped(String s) {
        return Component.literal(s.toUpperCase(Locale.ROOT)).withStyle(style -> style.withFont(TYPE));
    }

    private int found() { return selection.pairs() ? book.pairs().size() : book.minerals().size(); }
    private ItemStack icon(Plate specimen) { return icons.computeIfAbsent(specimen.key(), ignored -> specimen.specimen()); }

    @Override protected void init() {
        float fit = Math.min(width / 320f, height / 224f);
        scale = fit < 1 ? fit : (float) Math.floor(fit);
        left = Math.round((width - WIDTH * scale) / 2);
        top = Math.round((height - HEIGHT * scale) / 2);
        leaf = describe();
        line = Math.min(line, leaf.limit());
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override public void extractBackground(GuiGraphicsExtractor g) {
        g.fill(0, 0, width, height, 0xb4101313);
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g) {
        mx = (g.mouseX() - left) / scale;
        my = (g.mouseY() - top) / scale;
        var pose = g.pose();
        pose.pushMatrix();
        pose.translate(left, top);
        pose.scale(scale, scale);
        GuideBinding.spread(g, over(CLOSE));
        tray(g);
        notes(g);
        pose.popMatrix();
        var tip = tooltip();
        if (tip != null) g.setTooltipForNextFrame(tip, g.mouseX(), g.mouseY());
    }

    private void heading(GuiGraphicsExtractor g, String text, int center, int y, int ink, int width) {
        var type = stamped(text);
        int length = font.width(type);
        if (length <= width) {
            g.text(font, type, center - length / 2, y, ink, false);
            return;
        }
        // Long translated headings may shrink. The body always uses the full font size.
        var pose = g.pose();
        pose.pushMatrix();
        pose.translate(center - width / 2, y);
        pose.scale((float) width / length, 1);
        g.text(font, type, 0, 0, ink, false);
        pose.popMatrix();
    }

    private void plaque(GuiGraphicsExtractor g, Rect rect, String name, boolean current, boolean active) {
        GuideBinding.tab(g, rect, current, active && over(rect));
        heading(g, name, rect.cx(), rect.y() + 4, current ? INK : active ? CREAM : GHOST, rect.w() - 8);
    }

    private void tray(GuiGraphicsExtractor g) {
        heading(g, getTitle().getString(), 77, 16, GOLD, 122);
        g.fill(20, 28, 134, 29, BRASS);
        plaque(g, MINERALS, label("minerals").getString(), !selection.pairs(), true);
        plaque(g, PAIRS, label("pairs").getString(), selection.pairs(), true);

        var counter = stamped(label(selection.pairs() ? "pair_count" : "recorded").getString());
        g.text(font, counter, 18, 54, CREAM, false);
        var total = stamped(label("pages", found(), selection.size()).getString());
        g.text(font, total, 136 - font.width(total), 54, GOLD, false);
        for (int i = selection.start(); i < selection.end(); i++) {
            var cell = selection.cell(i);
            boolean hot = over(cell), active = i == selection.selected();
            GuideBinding.cell(g, cell, i < found(), active, hot);
            int x = cell.cx(), y = cell.cy();
            if (i >= found()) {
                heading(g, "?", x, y - 4, active || hot ? RUBBING : GHOST, 15);
            } else if (selection.pairs()) {
                var pair = book.pairs().get(i);
                g.item(icon(pair.first()), x - 21, y - 8);
                heading(g, "+", x, y - 4, OXIDE, 7);
                g.item(icon(pair.second()), x + 5, y - 8);
            } else {
                var plate = book.minerals().get(i);
                g.item(icon(plate), x - 8, y - 8);
                if (plate.matched()) {
                    int r = cell.x() + cell.w() - 7, b = cell.y() + cell.h() - 7;
                    g.fill(r - 1, b + 1, r + 4, b + 2, VERDIGRIS);
                    g.fill(r, b, r + 3, b + 3, VERDIGRIS);
                    g.fill(r + 1, b + 1, r + 2, b + 2, GOLD);
                }
            }
        }

        if (selection.pages() > 1) {
            plaque(g, BACK, "<", false, selection.page() > 0);
            plaque(g, NEXT, ">", false, selection.page() + 1 < selection.pages());
            heading(g, label("pages", selection.page() + 1, selection.pages()).getString(), 77, 186, CREAM, 70);
        } else {
            heading(g, label("compared").getString() + "  " + label("pages", book.compared(), book.comparable()).getString(),
                    77, 186, CREAM, 116);
        }
    }

    // Lines are split on opening or selection, never whilst drawing. Reserve space for
    // scroll controls only if a translation or a resource pack needs extra lines.
    private record Leaf(String title, ItemStack first, ItemStack second, ItemStack rock,
                        Component field, Component host, Component detail, boolean matched,
                        List<FormattedCharSequence> lines, int divider, int after, int visible, Rect chart,
                        List<Example> examples) {
        int limit() { return Math.max(0, lines.size() - visible); }
        boolean compact() { return visible == COMPACT_LINES; }
        int step() { return compact() ? 9 : 10; }
        int startY() { return first.isEmpty() || compact() ? 68 : 83; }
    }

    private static int mountY(boolean compact) { return compact ? 49 : 56; }

    // Use only the selected record in this volume. A chart, an untested find or a tray slot
    // alone must never reveal a use. These are illustrations, not stacks the reader can take.
    enum Example {
        SWITCH("realistic_worldgen:gallium_switch", 181),
        CELL("realistic_worldgen:gallium_solar_cell", 271),
        THERMOMETER("realistic_worldgen:fever_thermometer", 181),
        BRUSH("minecraft:brush", 247);

        final Identifier item;
        final int x;
        Example(String item, int x) { this.item = Identifier.parse(item); this.x = x; }
        Rect area(boolean compact) { return new Rect(x, mountY(compact) - 8, 16, 16); }
        Component tip() {
            return this == THERMOMETER ? Component.translatable("tooltip.realistic_worldgen.fever_thermometer")
                    : label("use." + item.getPath());
        }
    }

    static List<Example> examples(GuideFolio book, GuideSelection selection) {
        if (selection.pairs() || selection.selected() >= book.minerals().size()) return List.of();
        var plate = book.minerals().get(selection.selected());
        return switch (plate.key()) {
            case "gallium_nugget" -> List.of(Example.SWITCH, Example.CELL);
            // The instrument checks dose. Both tested ingredients must also be in this copy.
            case "uranium" -> book.minerals().stream().anyMatch(p -> p.key().equals("tin"))
                    && book.minerals().stream().anyMatch(p -> p.key().equals("gallium_nugget"))
                    ? List.of(Example.THERMOMETER) : List.of();
            case "tin" -> plate.matched() ? List.of(Example.BRUSH) : List.of();
            default -> List.of();
        };
    }

    static Component useNote(List<Example> examples, Component detail) {
        if (examples.contains(Example.SWITCH)) return label("use.devices");
        if (examples.contains(Example.THERMOMETER)) return label("use.fever_thermometer");
        if (examples.contains(Example.BRUSH)) return detail.copy().append(" ").append(label("use.pocket"));
        return detail;
    }

    // Use the recorded plate, never its position in the tray. A first find can be any mineral.
    static Rect chartArea(GuideFolio book, GuideSelection selection, boolean compact) {
        if (selection.pairs() || selection.selected() >= book.minerals().size()) return null;
        var plate = book.minerals().get(selection.selected());
        return plate.survey() < 0 ? null : new Rect(270, mountY(compact) - 8, 16, 16);
    }

    static Rect atlasArea(boolean compact) {
        return new Rect(173, mountY(compact) - 8, 32, 16);
    }

    // Use the Atlas's already filtered history. A chart or a borrowed entry alone proves nothing.
    static Site latestFind(GuideFolio book, GuideSelection selection, String dimension, List<Site> sites) {
        if (selection.pairs() || selection.selected() >= book.minerals().size()) return null;
        var plate = book.minerals().get(selection.selected());
        if (plate.survey() < 0) return null;
        for (int i = sites.size() - 1; i >= 0; i--) {
            var site = sites.get(i);
            if (!site.ore().isEmpty() && site.ore().equals(plate.key()) && site.dimension().equals(dimension))
                return site;
        }
        return null;
    }

    private Site latestFind() {
        if (leaf == null || leaf.chart() == null || minecraft.player == null || minecraft.level == null) return null;
        var dimension = minecraft.level.dimension().identifier();
        if (SeasonClientField.windowFor(dimension) == null) return null;
        return latestFind(book, selection, dimension.toString(), ProspectingSites.entries());
    }

    private boolean revisit() {
        var site = latestFind();
        if (site == null) return false;
        minecraft.gui.setScreen(new PlanetMapScreen(this, site));
        return true;
    }

    private Leaf describe() {
        String title;
        ItemStack first = ItemStack.EMPTY, second = ItemStack.EMPTY, rock = ItemStack.EMPTY;
        Component field, host = null, detail = null;
        boolean matched = false;
        if (selection.selected() >= found()) {
            title = label(selection.pairs() ? "unpaired" : "locked").getString();
            field = label(selection.pairs() ? "unlinked" : "untested");
            detail = label(selection.pairs() ? "link_help" : "update");
        } else if (selection.pairs()) {
            var pair = book.pairs().get(selection.selected());
            first = icon(pair.first());
            second = icon(pair.second());
            String[] text = pair.page().getString().split("\n\n", 2);
            title = text.length == 2 ? text[0] : label("pairs").getString();
            field = Component.literal(text[text.length - 1]);
        } else {
            var plate = book.minerals().get(selection.selected());
            title = plate.name().getString();
            field = plate.field();
            first = icon(plate);
            if (plate.host() != null) {
                rock = plate.rock();
                String rockLabel = plate.host().getString();
                host = rockLabel.isEmpty() ? plate.host()
                        : Component.literal(rockLabel.substring(0, 1).toUpperCase(Locale.ROOT) + rockLabel.substring(1));
                matched = plate.matched();
                detail = matched ? plate.notes() : label("match_tip");
            }
        }
        var examples = examples(book, selection);
        detail = useNote(examples, detail);
        int visible = first.isEmpty() ? 13 : 12;
        var lines = new ArrayList<FormattedCharSequence>();
        int divider, after;
        for (int pass = 0; ; pass++) {
            lines.clear();
            int width = TEXT_WIDTH - (pass == 0 ? 0 : 7);
            lines.addAll(font.split(field, width));
            divider = lines.size();
            if (detail != null) {
                lines.add(FormattedCharSequence.EMPTY);
                if (host != null) {
                    lines.add(FormattedCharSequence.EMPTY);
                    lines.addAll(font.split(host, width - 21));
                }
            }
            after = lines.size();
            if (detail != null) lines.addAll(font.split(detail, width));
            // Reserve a little more writing space on long pages before allowing scroll.
            // The type stays full size, only the specimen mount and leading change.
            if (lines.size() > visible) visible = COMPACT_LINES;
            if (lines.size() <= visible || pass > 0) break;
        }
        return new Leaf(title, first, second, rock, field, host, detail, matched,
                List.copyOf(lines), divider, after, visible, chartArea(book, selection, visible == COMPACT_LINES), examples);
    }

    private void enlarged(GuiGraphicsExtractor g, ItemStack stack, int cx, int cy, int size) {
        var pose = g.pose();
        pose.pushMatrix();
        pose.translate(cx - 8 * size, cy - 8 * size);
        pose.scale(size, size);
        g.item(stack, 0, 0);
        pose.popMatrix();
    }

    private void notes(GuiGraphicsExtractor g) {
        heading(g, leaf.title(), MID, 19, VERDIGRIS, TEXT_WIDTH);
        g.fill(EDGE, 31, EDGE + TEXT_WIDTH, 32, RUBBING);
        int centre = mountY(leaf.compact());
        if (leaf.first().isEmpty()) {
            GuideBinding.outcrop(g, MID - 28, 39);
        } else if (leaf.second().isEmpty()) {
            // Tin still needs both the Atlas link and the chart, so keep its brush inside the mount.
            boolean brush = leaf.examples().contains(Example.BRUSH);
            enlarged(g, leaf.first(), brush ? MID - 10 : MID, centre, brush || leaf.compact() ? 2 : 3);
            if (latestFind() != null) {
                var link = atlasArea(leaf.compact());
                heading(g, label("atlas").getString(), link.cx(), centre - 4, over(link) ? OXIDE : VERDIGRIS, link.w());
                g.fill(link.x(), centre + 5, link.x() + link.w(), centre + 6, over(link) ? OXIDE : BRASS);
            } else if (leaf.examples().isEmpty() || brush) g.fill(EDGE + 5, centre, MID - 31, centre + 1, BRASS);
            if (leaf.chart() != null) g.item(chartIcon, leaf.chart().x(), leaf.chart().y());
            else if (!leaf.examples().contains(Example.CELL)) g.fill(MID + 31, centre, EDGE + TEXT_WIDTH - 5, centre + 1, BRASS);
            for (var example : leaf.examples()) {
                var stack = icons.computeIfAbsent(example.item.toString(),
                        ignored -> new ItemStack(BuiltInRegistries.ITEM.getValue(example.item)));
                g.item(stack, example.x, centre - 8);
            }
        } else {
            enlarged(g, leaf.first(), MID - 27, centre, 2);
            heading(g, "&", MID, centre - 4, OXIDE, 10);
            enlarged(g, leaf.second(), MID + 27, centre, 2);
        }

        int end = Math.min(line + leaf.visible(), leaf.lines().size());
        for (int n = line; n < end; n++) {
            int y = leaf.startY() + leaf.step() * (n - line);
            if (n == leaf.divider()) {
                g.fill(EDGE, y + 3, EDGE + TEXT_WIDTH - (leaf.limit() > 0 ? 8 : 0), y + 4, BRASS);
            } else if (n > leaf.divider() && n < leaf.after()) {
                if (n == leaf.divider() + 1) {
                    if (!leaf.rock().isEmpty() && n + 1 < end) g.item(leaf.rock(), EDGE, y);
                    g.text(font, stamped(label(leaf.matched() ? "matched" : "host").getString()), EDGE + 21, y - 1,
                            leaf.matched() ? VERDIGRIS : OXIDE, false);
                } else {
                    g.text(font, leaf.lines().get(n), EDGE + 21, y - 1, INK, false);
                }
            } else {
                g.text(font, leaf.lines().get(n), EDGE, y, n < leaf.divider() ? INK : VERDIGRIS, false);
            }
        }

        if (leaf.limit() > 0) {
            noteArrow(g, PREVIOUS_LINE, -1, line > 0);
            noteArrow(g, NEXT_LINE, 1, line < leaf.limit());
        } else if (!leaf.first().isEmpty() && leaf.startY() + leaf.step() * end <= 180) {
            GuideBinding.outcrop(g, MID - 28, 180);
        }
    }

    private void noteArrow(GuiGraphicsExtractor g, Rect r, int step, boolean enabled) {
        int tint = !enabled ? 0xffcba673 : over(r) ? OXIDE : VERDIGRIS;
        int x = r.cx(), y = r.cy();
        for (int i = 0; i < 3; i++) {
            int row = y + step * i;
            g.fill(x - 2 + i, row, x + 3 - i, row + 1, tint);
        }
    }

    private boolean over(Rect r) { return r.hit(mx, my); }

    private Component tooltip() {
        if (over(CLOSE)) return label("close");
        if (over(MINERALS)) return label("section_hint");
        if (over(PAIRS)) return label("pair_hint");
        if (selection.page() > 0 && over(BACK)) return label("prev");
        if (selection.page() + 1 < selection.pages() && over(NEXT)) return label("next");
        if (leaf.limit() > 0 && (over(PREVIOUS_LINE) || over(NEXT_LINE))) return label("more");
        if (leaf.chart() != null && over(leaf.chart())) return label("chart_tip");
        if (over(atlasArea(leaf.compact())) && latestFind() != null) return label("atlas_tip");
        for (var example : leaf.examples())
            if (over(example.area(leaf.compact()))) return example.tip();
        int hit = selection.hit(mx, my);
        if (hit == -1) return null;
        if (hit >= found()) return label("empty_tip");
        if (selection.pairs()) {
            var pair = book.pairs().get(hit);
            return label("pair_read", pair.first().name(), pair.second().name());
        }
        var note = book.minerals().get(hit);
        return note.matched() ? label("tip_match", note.name()) : note.name();
    }

    @Override public Component getNarrationMessage() {
        if (leaf == null) return super.getNarrationMessage();
        var voice = getTitle().copy().append(". ").append(label(selection.pairs() ? "pairs" : "minerals"))
                .append(". ").append(label("page_read", selection.page() + 1, selection.pages()))
                .append(". ").append(leaf.title()).append(". ").append(leaf.field());
        if (leaf.host() != null)
            voice.append(" ").append(label(leaf.matched() ? "matched" : "host")).append(" ").append(leaf.host()).append(".");
        if (leaf.detail() != null) voice.append(" ").append(leaf.detail());
        for (var example : leaf.examples()) voice.append(" ").append(example.tip());
        if (leaf.chart() != null) voice.append(" ").append(label("chart_tip"));
        if (latestFind() != null) voice.append(" ").append(label("atlas_tip"));
        return voice.append(" ").append(label("key_help"));
    }

    private boolean change(boolean changed) {
        if (changed) {
            line = 0;
            leaf = describe();
            minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.BOOK_PAGE_TURN, 1.0f, 0.32f));
            scheduleNarration();
        }
        return true;
    }

    private boolean scroll(int amount) {
        line = Math.clamp(line + amount, 0, leaf.limit());
        return true;
    }

    @Override public boolean mouseClicked(MouseButtonEvent event, boolean twice) {
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return super.mouseClicked(event, twice);
        double x = (event.x() - left) / scale, y = (event.y() - top) / scale;
        if (CLOSE.hit(x, y)) { onClose(); return true; }
        if (atlasArea(leaf.compact()).hit(x, y) && revisit()) return true;
        if (MINERALS.hit(x, y)) return change(selection.show(false));
        if (PAIRS.hit(x, y)) return change(selection.show(true));
        if (selection.pages() > 1 && BACK.hit(x, y)) return change(selection.turn(-1));
        if (selection.pages() > 1 && NEXT.hit(x, y)) return change(selection.turn(1));
        if (leaf.limit() > 0 && PREVIOUS_LINE.hit(x, y)) return scroll(-1);
        if (leaf.limit() > 0 && NEXT_LINE.hit(x, y)) return scroll(1);
        int hit = selection.hit(x, y);
        return hit >= 0 ? change(selection.select(hit)) : super.mouseClicked(event, twice);
    }

    @Override public boolean mouseScrolled(double x, double y, double dx, double dy) {
        if (dy == 0) return false;
        int delta = dy > 0 ? -1 : 1;
        if ((x - left) / scale >= WIDTH / 2) {
            return leaf.limit() > 0 ? scroll(delta) : change(selection.move(delta));
        }
        return change(selection.turn(delta));
    }

    @Override public boolean keyPressed(KeyEvent key) {
        if (key.key() == InputConstants.KEY_A && !key.hasControlDown() && !key.hasAltDown() && revisit()) return true;
        return switch (key.key()) {
            case InputConstants.KEY_LEFT -> change(selection.move(-1));
            case InputConstants.KEY_RIGHT -> change(selection.move(1));
            case InputConstants.KEY_UP -> key.hasShiftDown() ? scroll(-1) : change(selection.move(-selection.columns()));
            case InputConstants.KEY_DOWN -> key.hasShiftDown() ? scroll(1) : change(selection.move(selection.columns()));
            case InputConstants.KEY_HOME -> change(selection.select(0));
            case InputConstants.KEY_END -> change(selection.select(selection.size() - 1));
            case InputConstants.KEY_PAGEUP -> change(selection.turn(-1));
            case InputConstants.KEY_PAGEDOWN -> change(selection.turn(1));
            case InputConstants.KEY_TAB -> change(selection.show(!selection.pairs()));
            case InputConstants.KEY_RETURN -> scroll(line == leaf.limit() ? -line : leaf.visible());
            default -> super.keyPressed(key);
        };
    }
}
