package dev.devpanda.factorynetwork.client.screen;

import dev.devpanda.factorynetwork.util.Texts;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import dev.devpanda.factorynetwork.block.entity.DisplayLine;
import dev.devpanda.factorynetwork.client.ClientDisplayState;
import dev.devpanda.factorynetwork.client.ClientStorageView;
import dev.devpanda.factorynetwork.network.packet.DisplayActionPacket;
import dev.devpanda.factorynetwork.network.packet.DisplayStatePacket;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * The program's displays, from afar.
 *
 * <p>The same lines as on the display on the wall — the server sent them
 * already evaluated. The point is the trip it saves: someone who has spread a
 * plant across several rooms does not want to walk to every sign to see
 * whether something is stuck.
 *
 * <p>Buttons act here as they do there. What sits behind one only the server
 * knows; from here only the number goes out.
 */
public class DashboardsTabView {

    private static final int LINE = 10;
    /** A grid cell, the same size as in the storage tab. */
    private static final int SLOT = 18;

    private final Font font;
    private final int x;
    private final int y;
    private final int width;
    private final int height;
    private final PaneScroll scroll;
    private final List<Hit> hits = new ArrayList<>();

    /** A button at its place, remembered for the click. */
    private record Hit(int left, int top, int right, String display, int entry) {

        boolean covers(double mouseX, double mouseY) {
            return mouseX >= left && mouseX < right && mouseY >= top && mouseY < top + LINE;
        }
    }

    public DashboardsTabView(Font font, int x, int y, int width, int height) {
        this.font = font;
        this.x = x;
        this.y = y;
        this.width = width;
        this.height = height;
        this.scroll = new PaneScroll(x + width - PaneScroll.SLIM, y, PaneScroll.SLIM, height);
    }

    PaneScroll scroll() {
        return scroll;
    }

    public boolean mouseScrolled(double delta) {
        scroll.wheel(delta, 2 * LINE);
        return true;
    }

    /** Whether a line at this height shows at all; the rest is only counted. */
    private boolean visible(int top, int tall) {
        return top + tall > y && top < y + height;
    }

    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        hits.clear();
        List<DisplayStatePacket.Panel> panels = ClientDisplayState.panels();
        if (panels.isEmpty()) {
            graphics.text(font, Component.translatable(
                            "screen.factorynetwork.terminal.dashboards.none"),
                    x + 3, y + 3, 0xFF8B8B8B, false);
            scroll.measure(0, height);
            return;
        }

        // Clipped, otherwise half a line would stand over the tab labels.
        graphics.enableScissor(x, y, x + width, y + height);
        try {
            int end = renderPanels(graphics, panels, y + 3 - scroll.offset(), mouseX, mouseY);
            scroll.measure(end + scroll.offset() - y, height);
        } finally {
            graphics.disableScissor();
        }
        if (scroll.max() > 0) {
            scroll.draw(graphics, mouseX, mouseY);
        }
    }

    /** Draws the displays from {@code line} on; returns where they end. */
    private int renderPanels(GuiGraphicsExtractor graphics, List<DisplayStatePacket.Panel> panels,
                             int line, int mouseX, int mouseY) {
        for (DisplayStatePacket.Panel panel : panels) {
            // The name as a heading with a rule, like the columns of the
            // network tab: in dark grey alone it could hardly be read.
            int right = x + width - PaneScroll.SLIM - 3;
            graphics.text(font, font.plainSubstrByWidth(panel.name(), right - x - 3), x + 3, line,
                    TerminalScreen.TEXT_DIM, false);
            graphics.fill(x + 3, line + LINE, right, line + LINE + 1, 0x22FFFFFF);
            line += LINE + 4;
            for (int i = 0; i < panel.shown().size(); i++) {
                DisplayLine shown = panel.shown().get(i);
                if (shown.isGrid()) {
                    line = drawGrid(graphics, shown, line);
                    continue;
                }
                String content = Texts.show(shown.text());
                final int lineIndex = i;
                DisplayStatePacket.Button button = panel.buttons().stream()
                        .filter(candidate -> candidate.line() == lineIndex)
                        .findFirst().orElse(null);
                if (!visible(line - 1, LINE)) {
                    line += LINE;
                    continue;
                }
                if (button != null) {
                    // Without the wall's dark grey: on a button here it read
                    // as switched off.
                    content = font.plainSubstrByWidth(
                            net.minecraft.ChatFormatting.stripFormatting(content), width - 18);
                    int textWidth = font.width(content);
                    boolean hovered = mouseX >= x + 6 && mouseX < x + 9 + textWidth
                            && mouseY >= line - 1 && mouseY < line + LINE - 1
                            && mouseY >= y && mouseY < y + height;
                    graphics.fill(x + 6, line - 1, x + 9 + textWidth, line + 9,
                            hovered ? TerminalScreen.BUTTON_HOVER : TerminalScreen.BUTTON);
                    // The line is what gets hit, the entry is what gets sent.
                    hits.add(new Hit(x + 6, line - 1, x + 9 + textWidth, panel.name(),
                            button.entry()));
                    graphics.text(font, content, x + 8, line, TerminalScreen.TEXT, false);
                } else if (shown.icon() != null) {
                    // Half the size of an inventory icon, so it fits the
                    // line — the same icon as on the wall.
                    graphics.pose().pushMatrix();
                    graphics.pose().translate(x + 6, line);
                    graphics.pose().scale(0.5F, 0.5F);
                    graphics.item(new ItemStack(shown.icon()), 0, 0);
                    graphics.pose().popMatrix();
                    graphics.text(font, font.plainSubstrByWidth(content, width - 26),
                            x + 16, line, TerminalScreen.TEXT, false);
                } else {
                    graphics.text(font, font.plainSubstrByWidth(content, width - 16),
                            x + 6, line, TerminalScreen.TEXT, false);
                }
                line += LINE;
            }
            line += 6;
        }
        return line;
    }

    /**
     * An {@code items} grid, whole: the tab scrolls.
     *
     * <p>The same cells as the storage tab — icon and amount at the bottom
     * right.
     *
     * @return where the next line starts
     */
    private int drawGrid(GuiGraphicsExtractor graphics, DisplayLine shown, int top) {
        int columns = Math.max(1, (width - 12 - PaneScroll.SLIM) / SLOT);
        int fit = shown.grid().size();
        for (int c = 0; c < fit; c++) {
            int cellX = x + 6 + (c % columns) * SLOT;
            int cellY = top + (c / columns) * SLOT;
            if (!visible(cellY, SLOT)) {
                continue;
            }
            DisplayLine.Cell cell = shown.grid().get(c);
            graphics.item(new ItemStack(cell.item()), cellX, cellY);
            Widgets.cellAmount(graphics, font, ClientStorageView.shortAmount(cell.amount()),
                    cellX, cellY);
        }
        return top + (fit + columns - 1) / columns * SLOT;
    }

    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (mouseY < y || mouseY >= y + height) {
            return false;
        }
        for (Hit hit : hits) {
            if (hit.covers(mouseX, mouseY)) {
                ClientPacketDistributor.sendToServer(
                        new DisplayActionPacket(hit.display(), hit.entry()));
                return true;
            }
        }
        return false;
    }
}
