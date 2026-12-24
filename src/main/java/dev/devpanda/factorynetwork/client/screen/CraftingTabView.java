package dev.devpanda.factorynetwork.client.screen;

import dev.devpanda.factorynetwork.util.Texts;
import dev.devpanda.factorynetwork.lang.Msg;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import dev.devpanda.factorynetwork.client.ClientCraftingState;
import dev.devpanda.factorynetwork.network.packet.CraftingActionPacket;
import dev.devpanda.factorynetwork.network.packet.CraftingStatePacket;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * The network's crafting jobs.
 *
 * <p><b>The tab was greyed out from day one.</b> It stood there anyway, so you
 * could see where things were headed — now it holds what it promised.
 *
 * <p>Ordering does not happen here but in the code: {@code craft(64 item:chest)}.
 * That is not thrift but the same stance as everywhere in this mod — a network
 * does nothing on its own, and an order is something you write down. What this
 * tab contributes is the answer to it: what came of it and what it is stuck
 * on.
 */
public class CraftingTabView {

    private static final int LINE = 10;

    /** The plan line for what nobody can make. */
    private static final String MISSING = "msg.factorynetwork.controller_block_entity.missing";

    /** The reason that lists the same as a sentence. */
    private static final String ALL_MISSING = "msg.factorynetwork.recipe_lookup.missing";

    /** Width of the cancel button. */
    private static final int CANCEL = 11;

    private final Font font;
    private final int x;
    private final int y;
    private final int width;
    private final int height;
    private final PaneScroll scroll;
    private final List<Hit> hits = new ArrayList<>();

    private record Hit(int left, int top, int right, long id) {

        boolean covers(double mouseX, double mouseY) {
            return mouseX >= left && mouseX < right && mouseY >= top && mouseY < top + LINE;
        }
    }

    public CraftingTabView(Font font, int x, int y, int width, int height) {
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
        List<CraftingStatePacket.Line> jobs = ClientCraftingState.jobs();
        if (jobs.isEmpty()) {
            graphics.text(font, Component.translatable(
                            "screen.factorynetwork.terminal.crafting.none"),
                    x + 3, y + 3, TerminalScreen.TEXT_DIM, false);
            graphics.text(font, Component.translatable(
                            "screen.factorynetwork.terminal.crafting.how"),
                    x + 3, y + 3 + LINE + 2, TerminalScreen.TEXT_FAINT, false);
            scroll.measure(0, height);
            return;
        }

        // Clipped, otherwise half a line would stand over the tab labels.
        graphics.enableScissor(x, y, x + width, y + height);
        try {
            int end = renderJobs(graphics, jobs, y + 3 - scroll.offset(), mouseX, mouseY);
            scroll.measure(end + scroll.offset() - y, height);
        } finally {
            graphics.disableScissor();
        }
        if (scroll.max() > 0) {
            scroll.draw(graphics, mouseX, mouseY);
        }
    }

    /** Draws the jobs from {@code line} on; returns where they end. */
    private int renderJobs(GuiGraphicsExtractor graphics, List<CraftingStatePacket.Line> jobs,
                           int line, int mouseX, int mouseY) {
        for (CraftingStatePacket.Line job : jobs) {
            // The cancel button at the far right: it is the only choice a job
            // offers, and it must not sit next to the text, whose length
            // changes.
            int right = x + width - PaneScroll.SLIM - 3;
            boolean hovered = mouseX >= right - CANCEL && mouseX < right
                    && mouseY >= line - 1 && mouseY < line + LINE - 1
                    && mouseY >= y && mouseY < y + height;
            graphics.fill(right - CANCEL, line - 1, right, line + 9,
                    hovered ? TerminalScreen.BUTTON_HOVER : TerminalScreen.BUTTON);
            graphics.text(font, "×", right - CANCEL + 4, line,
                    TerminalScreen.TEXT, false);
            if (visible(line - 1, LINE)) {
                hits.add(new Hit(right - CANCEL, line - 1, right, job.id()));
            }

            String head = job.done() + "/" + job.wanted() + " " + job.target();
            graphics.text(font, font.plainSubstrByWidth(head, right - CANCEL - x - 8),
                    x + 3, line, TerminalScreen.TEXT, false);
            line += LINE;

            // The reason sits below it and indented: it belongs to the job
            // and yet is not the job.
            String detail = job.detail().isEmpty() ? statusOf(job) : job.detail();
            // What is missing stands item by item in the plan below; the same
            // list as a sentence above it said everything twice.
            boolean listed = Msg.is(detail, ALL_MISSING)
                    && job.plan().stream().anyMatch(step -> Msg.is(step, MISSING));
            if (!listed) {
                graphics.text(font,
                        font.plainSubstrByWidth("§7" + Texts.show(detail), width - 20),
                        x + 9, line, TerminalScreen.TEXT_DIM, false);
                line += LINE;
            }
            // The plan below the reason: what runs next on top, then the rest,
            // then in red what nobody can make.
            boolean first = true;
            for (String step : job.plan()) {
                boolean missing = Msg.is(step, MISSING);
                String text = (missing ? "" : first ? "» " : "  ") + Texts.show(step);
                int colour = missing ? TerminalScreen.BAD
                        : first ? TerminalScreen.TEXT : TerminalScreen.TEXT_FAINT;
                graphics.text(font, font.plainSubstrByWidth(text, width - 26),
                        x + 15, line, colour, false);
                if (!missing) {
                    first = false;
                }
                line += LINE;
            }
            line += 4;
        }
        return line;
    }

    /** Without a reason of its own, the status stands there. */
    private static String statusOf(CraftingStatePacket.Line job) {
        return Component.translatable(
                "screen.factorynetwork.terminal.crafting.status."
                        + job.status().toLowerCase(java.util.Locale.ROOT)).getString();
    }

    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (mouseY < y || mouseY >= y + height) {
            return false;
        }
        for (Hit hit : hits) {
            if (hit.covers(mouseX, mouseY)) {
                ClientPacketDistributor.sendToServer(new CraftingActionPacket(hit.id()));
                return true;
            }
        }
        return false;
    }
}
