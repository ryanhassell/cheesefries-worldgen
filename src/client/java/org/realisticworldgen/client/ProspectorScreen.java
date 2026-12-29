package org.realisticworldgen.client;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.inventory.SlotWidget;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.realisticworldgen.fabric.ProspectorMenu;

/** A study bench beside a book of chart offers. Only the two explicit actions contact the server. */
public final class ProspectorScreen extends AbstractContainerScreen<ProspectorMenu> {
    private static final Identifier MARK = Identifier.fromNamespaceAndPath(
            "realistic_worldgen", "textures/gui/prospector_mark.png");
    private static final int INK = 0xff36271e, EDGE = 0xff33241e, SHADOW = 0xff775238;
    private static final int LIGHT = 0xffffe6ab, PAPER = 0xffffedc6, ERROR = 0xff842b22;
    private static final int LINES = 5, PAPER_WIDTH = 160;
    private final ItemStack chart = new ItemStack(Items.MAP);
    private final ItemStack emerald = new ItemStack(Items.EMERALD);
    private final ItemStack compass = new ItemStack(Items.COMPASS);
    private Slot result;
    private Button study, buy;
    private int selected;
    private Component hint = Component.empty(), status = Component.empty();
    private List<FormattedCharSequence> lines = List.of();
    private ProspectorMenu.Payment shortage;
    private Component tally = Component.empty();

    public ProspectorScreen(ProspectorMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, 294, 220);
    }

    private static Component text(String key, Object... args) {
        return Component.translatable("gui.realistic_worldgen.prospector." + key, args);
    }

    private Component offer(int index) {
        return text("offer", menu.name(index), menu.price(index));
    }

    @Override protected void init() {
        super.init();
        study = addRenderableWidget(Button.builder(menu.action(), b -> {
            if (menu.canStudy()) send(ProspectorMenu.STUDY);
        }).bounds(leftPos + 87, topPos + 31, 80, 20).build());
        study.setTabOrderGroup(BETWEEN_INPUT_OUTPUT_TAB_GROUP);
        for (int i = 0; i < menu.count(); i++) addRenderableWidget(new MineralButton(i));
        buy = addRenderableWidget(Button.builder(text("buy"), b -> {
            if ((result == null || !result.hasItem()) && menu.canBuy(selected)) send(ProspectorMenu.ORDER + selected);
        }).bounds(leftPos + 186, topPos + 148, 96, 20).build());
        buy.setTabOrderGroup(BETWEEN_INPUT_OUTPUT_TAB_GROUP);
        refresh(true);
    }

    @Override public boolean keyPressed(KeyEvent event) {
        // A held selection key can follow focus from a mineral onto Buy.
        if (event.repeat() && event.isSelection() && getFocused() instanceof Button) return true;
        return super.keyPressed(event);
    }

    private void send(int action) {
        if (minecraft.gameMode != null) minecraft.gameMode.handleInventoryButtonClick(menu.containerId, action);
    }

    @Override protected void updateSlotWidgets() {
        var widgets = new ArrayList<SlotWidget>(menu.slots.size());
        var regular = SlotWidget.defaultTooltip(minecraft);
        for (Slot slot : menu.slots) {
            String key = null;
            if (slot.x == 18 && slot.y == 33) key = "sample";
            if (slot.x == 59 && slot.y == 33) key = "reference";
            if (slot.x == 226 && slot.y == 183) {
                key = "result";
                result = slot;
            }
            var tips = key == null ? regular : SlotWidget.defaultTooltipWithCustomEmpty(minecraft, Tooltip.create(text(key)));
            widgets.add(new SlotWidget(slot, minecraft, imageWidth, leftPos, topPos, tips));
        }
        setSlotWidgets(widgets);
    }

    @Override protected void containerTick() {
        super.containerTick();
        refresh(false);
    }

    private void refresh(boolean reset) {
        study.active = menu.canStudy();
        study.setMessage(menu.action());
        Component next = menu.hint(selected);
        if (reset || !next.equals(hint)) {
            hint = next;
            lines = font.split(hint, PAPER_WIDTH);
            study.setTooltip(Tooltip.create(hint));
            if (!reset) scheduleNarration();
        }
        boolean occupied = result != null && result.hasItem();
        boolean holding = !menu.getCarried().isEmpty();
        boolean waiting = menu.ordering();
        var quote = menu.quote(selected);
        boolean shortPayment = quote != null && !quote.ready();
        var nextShortage = shortPayment ? quote : null;
        buy.setMessage(text(waiting ? "searching" : "buy"));
        buy.active = quote != null && quote.ready();
        Component label = text(waiting ? "working" : holding ? "cursor" : occupied ? "collect" : shortPayment ? "payment" : buy.active ? "ready" : "unavailable");
        if (reset || !label.equals(status) || !java.util.Objects.equals(shortage, nextShortage)) {
            status = label;
            shortage = nextShortage;
            tally = shortPayment ? text("tally", quote.emeralds(), quote.price(), quote.compass() ? 1 : 0) : Component.empty();
            Component help = waiting || holding ? hint : occupied || (!buy.active && !shortPayment) ? status
                    : text(shortPayment ? "payment_tip" : "buy_tip");
            var tip = offer(selected).copy().append("\n");
            if (shortPayment) tip.append(tally).append("\n");
            buy.setTooltip(Tooltip.create(tip.append(help)));
        }
    }

    @Override public Component getNarrationMessage() {
        var message = getTitle().copy().append(". ").append(hint).append(" ").append(status);
        return shortage == null ? message : message.append(". ").append(tally);
    }

    private final class MineralButton extends Button {
        private final int index;
        private final ItemStack icon;

        MineralButton(int index) {
            super(leftPos + 184 + 20 * (index % 5), topPos + 26 + 20 * (index / 5),
                    18, 18, menu.name(index), b -> select(index), DEFAULT_NARRATION);
            this.index = index;
            icon = menu.icon(index);
            setTabOrderGroup(BETWEEN_INPUT_OUTPUT_TAB_GROUP);
            setTooltip(Tooltip.create(offer(index)));
        }

        @Override protected MutableComponent createNarrationMessage() {
            return wrapDefaultNarrationMessage(index == selected ? text("selected", getMessage()) : getMessage());
        }

        @Override protected void extractContents(GuiGraphicsExtractor g) {
            int x = getX(), y = getY();
            boolean chosen = index == selected;
            bevel(g, x, y, 18, 18, chosen ? 0xff644228 : LIGHT,
                    chosen ? 0xffffdc6a : 0xffa67b50, chosen ? 0xffefc565 : 0xffd1b580);
            if (chosen) g.outline(x - 1, y - 1, 20, 20, INK);
            if (isHighlighted()) g.outline(x, y, 18, 18, 0xffffffff);
            g.item(SampleDisplay.hidden(icon) ? chart : icon, x + 1, y + 1);
        }
    }

    private void select(int index) {
        if (selected == index) return;
        selected = index;
        refresh(true);
        scheduleNarration();
    }

    private static void bevel(GuiGraphicsExtractor g, int x, int y, int w, int h, int light, int dark, int face) {
        g.fill(x, y, x + w, y + h, dark);
        g.fill(x, y, x + w - 1, y + h - 1, light);
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, face);
    }

    @Override public void extractBackground(GuiGraphicsExtractor g) {
        super.extractBackground(g);
        g.pose().pushMatrix();
        g.pose().translate(leftPos, topPos);
        // Clipped corners, a double lip and a bound spine with brass clasps.
        g.fill(3, 0, 291, 220, EDGE);
        g.fill(0, 3, 294, 217, EDGE);
        bevel(g, 1, 1, 292, 218, 0xffeca961, 0xff54321f, 0xff935837);
        bevel(g, 3, 3, 288, 214, LIGHT, 0xff875538, 0xffdbb77e);
        bevel(g, 177, 5, 112, 209, SHADOW, LIGHT, 0xffb38d58);
        bevel(g, 179, 6, 108, 206, LIGHT, 0xffa97947, 0xfff2d79f);
        g.fill(174, 4, 178, 215, 0xff714331);
        g.fill(174, 4, 175, 215, 0xffab7441);
        for (int y = 17; y <= 200; y += 60)
            bevel(g, 172, y, 8, 5, 0xffffdf80, 0xff68422b, 0xffcd8e37);
        g.blit(GuiPipeline.TEXTURED, MARK, 9, 6, 0, 0, 16, 16, 16, 16);
        g.fill(9, 23, 170, 24, 0xffa97643);
        g.fill(184, 21, 282, 22, 0xffc19a60);
        bevel(g, 7, 55, 165, 58, SHADOW, LIGHT, PAPER);
        // Fold at the bottom right, and a joining mark between the study slots.
        g.fill(166, 109, 171, 112, 0xffdaba7e);
        g.fill(168, 107, 171, 109, 0xffdaba7e);
        g.fill(43, 40, 50, 42, SHADOW);
        g.fill(46, 37, 48, 45, SHADOW);
        bevel(g, 185, 123, 98, 20, 0xffbe955b, LIGHT, PAPER);
        g.fill(238, 129, 239, 137, 0xffcbac76);
        g.fill(235, 132, 242, 133, 0xffcbac76);
        bevel(g, 222, 180, 24, 22, 0xffb88b4a, LIGHT, 0xffcba26c);
        g.fill(194, 190, 215, 191, 0xffbc8a4d);
        g.fill(253, 190, 274, 191, 0xffbc8a4d);
        for (int i = 0; i < 3; i++) {
            g.fill(214 + i, 188 + i, 216 + i, 193 - i, SHADOW);
            g.fill(252 - i, 188 + i, 254 - i, 193 - i, SHADOW);
        }
        for (Slot s : menu.slots) bevel(g, s.x - 1, s.y - 1, 18, 18, 0xff574139, 0xffffefc1, 0xff988571);
        g.pose().popMatrix();
    }

    private void label(GuiGraphicsExtractor g, Component value, int x, int y, int width, boolean centered, int color) {
        int length = font.width(value);
        if (length > width) {
            String shortened = font.plainSubstrByWidth(value.getString(), width - font.width("...")) + "...";
            g.text(font, shortened, x + (centered ? (width - font.width(shortened)) / 2 : 0), y, color, false);
        } else {
            g.text(font, value, x + (centered ? (width - length) / 2 : 0), y, color, false);
        }
    }

    // Larger resource-pack glyphs can keep the price alone. The full count stays in the tooltip.
    private void ingredient(GuiGraphicsExtractor g, int have, int need, int x, int width) {
        String price = Integer.toString(need);
        String label = have < need ? have + "/" + price : price;
        if (font.width(label) > width) label = price;
        g.text(font, label, x + (width - font.width(label)) / 2, 129, have < need ? ERROR : INK, false);
    }

    @Override protected void extractLabels(GuiGraphicsExtractor g) {
        label(g, title, 30, 10, 139, false, INK);
        label(g, playerInventoryTitle, 10, 118, 160, false, INK);
        label(g, text("charts"), 182, 10, 102, true, INK);
        label(g, menu.name(selected), 182, 110, 104, true, INK);
        label(g, status, 182, 171, 104, true, shortage != null ? ERROR : INK);
        g.item(emerald, 187, 125);
        g.item(compass, 244, 125);
        int price = menu.price(selected);
        ingredient(g, shortage == null ? price : shortage.emeralds(), price, 204, 30);
        ingredient(g, shortage == null || shortage.compass() ? 1 : 0, 1, 262, 18);
        for (int i = 0; i < Math.min(lines.size(), LINES); i++)
            g.text(font, lines.get(i), 10, 60 + 10 * i, INK, false);
        if (lines.size() > LINES) {
            for (int x = 157; x <= 163; x += 3) g.fill(x, 110, x + 2, 111, SHADOW);
            if (isHovering(10, 60, PAPER_WIDTH, 50, g.mouseX(), g.mouseY()))
                g.setTooltipForNextFrame(font, font.split(hint, Math.min(240, width - 24)), g.mouseX(), g.mouseY());
        }
    }
}
