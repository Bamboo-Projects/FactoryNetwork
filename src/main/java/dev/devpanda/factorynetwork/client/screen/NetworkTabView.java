package dev.devpanda.factorynetwork.client.screen;

import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import dev.devpanda.factorynetwork.client.ClientFlowState;
import dev.devpanda.factorynetwork.client.ClientNetworkState;
import dev.devpanda.factorynetwork.network.packet.FlowActionPacket;
import dev.devpanda.factorynetwork.network.packet.FlowStatePacket;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;


import java.util.ArrayList;
import java.util.List;

/**
 * What the network is doing right now.
 *
 * <p>Read-only, and from data that is transferred on open anyway. The value
 * lies in a stalled worker becoming visible — until now you only learned of
 * it when a machine stopped getting anything.
 */
import dev.devpanda.factorynetwork.client.ClientTraffic;
import dev.devpanda.factorynetwork.network.Bandwidth;
import dev.devpanda.factorynetwork.network.packet.TrafficPacket;

public class NetworkTabView {

    private static final int LINE = 10;

    /** Width of the buttons on a line that is waiting for a choice. */
    private static final int BUTTON = 34;

    private final List<Button> buttons = new ArrayList<>();

    private final Font font;
    private final int x;
    private final int y;
    private final int width;
    private final int height;

    public NetworkTabView(Font font, int x, int y, int width, int height) {
        this.font = font;
        this.x = x;
        this.y = y;
        this.width = width;
        this.height = height;
    }

    /**
     * By how many lines the content is pushed up.
     *
     * <p><b>The tab was already too long before the chart came along.</b>
     * Connectors, displays, workers, fluids, plants, flows, globals, storage
     * — on a grown network the window has room for half. Before, the list
     * simply stopped; now you can scroll on.
     */
    private int scroll;

    /**
     * How far the content reached at the last draw.
     *
     * <p>Measured, not computed: how tall this tab becomes depends on eight
     * lists and a chart — a formula for it would be a second truth beside the
     * drawing code and would drift apart at the next line.
     */
    private int contentHeight;

    /**
     * Scrolls, if there is anything to scroll.
     *
     * <p>The limit comes from the last drawn height. On the first frame it is
     * zero, so nothing scrolls — and then everything is in the window anyway.
     */
    public boolean mouseScrolled(double delta) {
        int ueberhang = Math.max(0, contentHeight - height + LINE);
        int max = (ueberhang + LINE - 1) / LINE;
        scroll = Math.max(0, Math.min(max, scroll - (int) Math.signum(delta)));
        return true;
    }

    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        // Clip, otherwise the scrolled content draws over the tab bar and the
        // status line below it.
        graphics.enableScissor(x, y, x + width, y + height);
        try {
            renderContent(graphics, mouseX, mouseY);
        } finally {
            // Even on an error: an open clip makes the whole screen invisible,
            // not just this tab.
            graphics.disableScissor();
        }
    }

    /**
     * How tall the head is: one line of numbers and the curve below it.
     *
     * <p>It was first eleven pixels tall and sat beside the numbers — at
     * sixty pixels wide that looked like a bar, not a chart. Now it gets its
     * own line across the full width: five minutes of history are five
     * minutes, and you only see them when they have room.
     */
    private static final int HEAD_HEIGHT = 40;

    /** How tall the curve itself is. */
    private static final int SPARK_HEIGHT = 24;

    private void renderContent(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        int top = y + 3 - scroll * LINE;

        // <b>The head carries what always holds.</b> Power and throughput sit
        // in the same place, no matter how the network looks — whoever looks
        // doesn't have to search first.
        int line = head(graphics, top);

        // <b>On the left, what works. On the right, what is there.</b> Two
        // questions, two columns: "is it running" and "what is attached".
        // Before, eight sections stood one below the other, all weighted the
        // same.
        int gap = 8;
        int columnWidth = (width - 6 - gap) / 2;
        int leftX = x + 3;
        int rightX = leftX + columnWidth + gap;

        int leftEnd = working(graphics, leftX, line, columnWidth);
        int rightEnd = present(graphics, rightX, line, columnWidth);

        // <b>And at the bottom, what is stuck.</b> Warnings belong together
        // and at the end: scatter them among the lists up top and you have to
        // read the whole tab to know whether something is missing.
        remember(warnings(graphics, Math.max(leftEnd, rightEnd) + 4));
    }

    /**
     * The head: power, throughput with a mini-curve, total amount.
     *
     * <p><b>The big curve was dropped for this.</b> It took a third of the
     * area and showed an empty box on a quiet network. Sixty pixels are
     * enough to see a spike — and whoever wants the numbers reads them beside
     * it.
     */
    private int head(GuiGraphicsExtractor graphics, int line) {
        int right = x + width - 3;

        // Power on the left: whoever sees that nothing is running asks about that first.
        var supply = ClientFlowState.supply();
        String power = Component.translatable(
                        "screen.factorynetwork.terminal.network.power_short",
                        supply.stored(), supply.capacity(), supply.draw())
                .getString();
        // Red when the reserve drops below a tenth: this is the moment when
        // devices are about to fail — and the only power state you have to
        // see at once.
        int powerColour = supply.capacity() > 0
                && supply.stored() * 10 < supply.capacity()
                        ? TerminalScreen.BAD : TerminalScreen.TEXT;
        graphics.text(font, power, x + 3, line + 3, powerColour, false);

        // The numbers on the right in the header: now and in total.
        List<Integer> verlauf = ClientTraffic.perSecond();
        int peak = ClientTraffic.peak();
        int jetzt = verlauf.isEmpty() ? 0 : verlauf.get(verlauf.size() - 1);
        // Not only what flows, but out of how much. A number without a scale
        // doesn't answer the question you have in mind: is that a lot?
        int capacity = ClientTraffic.capacity();
        String rate = capacity > 0
                ? Bandwidth.usage(jetzt / Bandwidth.TICKS_PER_SECOND, capacity).getString()
                : Bandwidth.perSecond(jetzt / Bandwidth.TICKS_PER_SECOND);
        // In a narrow window the head row cannot hold all three: the total
        // goes first, and if the rate still touches the power it moves into
        // the curve below, where it belongs anyway.
        int powerEnd = x + 3 + font.width(power) + 8;
        boolean rateInCurve = right - font.width(rate) < powerEnd;
        if (!rateInCurve) {
            graphics.text(font, rate, right - font.width(rate), line + 3,
                    TerminalScreen.TEXT, false);
            String gesamt = Bandwidth.total(ClientTraffic.total());
            int gesamtX = right - 8 - font.width(rate) - font.width(gesamt);
            if (gesamtX >= powerEnd) {
                graphics.text(font, gesamt, gesamtX, line + 3, TerminalScreen.TEXT_DIM, false);
            }
        }

        // And below it the curve across the full width.
        int sparkLeft = x + 3;
        int sparkTop = line + LINE + 3;
        int sparkBottom = sparkTop + SPARK_HEIGHT;
        graphics.fill(sparkLeft, sparkTop, right, sparkBottom, 0x22000000);

        // A fine line at half height: without it there is no seeing whether a
        // bar reaches a quarter or half of the peak.
        int middle = (sparkTop + sparkBottom) / 2;
        graphics.fill(sparkLeft, middle, right, middle + 1, 0x18FFFFFF);

        // And the controller's limit as its own line — but only if it fits in
        // the frame. A network that uses one percent of its limit would
        // otherwise get a line at the top edge that explains nothing.
        int limit = capacity * Bandwidth.TICKS_PER_SECOND;
        if (capacity > 0 && limit <= peak) {
            int y = sparkBottom - Math.max(1, limit * SPARK_HEIGHT / peak);
            graphics.fill(sparkLeft, y, right, y + 1, 0x66FF5555);
        }

        int columns = Math.min(verlauf.size(), right - sparkLeft);
        for (int i = 0; i < columns; i++) {
            int wert = verlauf.get(verlauf.size() - 1 - i);
            int hoehe = Math.max(wert > 0 ? 1 : 0, wert * SPARK_HEIGHT / peak);
            int cx = right - 1 - i;
            graphics.fill(cx, sparkBottom - hoehe, cx + 1, sparkBottom, 0xFF57C97A);
        }

        // The peak at the left edge of the curve: the scale, without which a
        // bar has no height.
        // Nothing has flowed yet: say so, instead of a scale over an empty box.
        String spitze = ClientTraffic.total() == 0
                ? Component.translatable("screen.factorynetwork.terminal.network.traffic.quiet").getString()
                : Bandwidth.perSecond(peak / Bandwidth.TICKS_PER_SECOND);
        graphics.text(font, spitze, sparkLeft + 2, sparkTop + 1,
                TerminalScreen.TEXT_FAINT, false);
        if (rateInCurve) {
            graphics.text(font, rate, right - 2 - font.width(rate), sparkTop + 1,
                    TerminalScreen.TEXT, false);
        }

        // A line below it separates the head from the content.
        graphics.fill(x + 3, line + HEAD_HEIGHT, x + width - 3, line + HEAD_HEIGHT + 1,
                0x33FFFFFF);
        return line + HEAD_HEIGHT + 5;
    }

    /**
     * The left column: what works.
     *
     * <p>Workers with their consumption, and below them the flows. Both
     * answer the same question — is it running, and if not, what is it stuck
     * on.
     */
    private int working(GuiGraphicsExtractor graphics, int cx, int line, int cw) {
        List<FlowStatePacket.WorkerLine> workers = ClientFlowState.workers();
        line = columnHead(graphics, cx, line, cw,
                "screen.factorynetwork.terminal.network.workers", workers.size());

        if (workers.isEmpty()) {
            line = dim(graphics, cx, line, "—");
        } else {
            // The consumption per worker sits next to the worker: a separate
            // ranking would have named the same names a second time.
            var verbrauch = new java.util.HashMap<String, Long>();
            var verlaeufe = new java.util.HashMap<String, List<Integer>>();
            for (TrafficPacket.Consumer one : ClientTraffic.top()) {
                verbrauch.put(one.name(), one.bytes());
                verlaeufe.put(one.name(), one.recent());
            }
            for (FlowStatePacket.WorkerLine worker : workers) {
                int colour = worker.status().equals("HALTED") ? TerminalScreen.BAD
                        : worker.status().startsWith("WAITING") ? TerminalScreen.WARN
                        : worker.status().equals("RUNNING") ? TerminalScreen.GOOD
                        : TerminalScreen.TEXT_DIM;
                String name = worker.name();
                String menge = verbrauch.containsKey(name)
                        ? Bandwidth.total(verbrauch.get(name)) : "";
                // The last minute as a small line: who stood still, and when.
                List<Integer> verlauf = verlaeufe.getOrDefault(name, List.of());
                // The name comes first: in a narrow window the line gets what
                // is left, and below a quarter of a minute it says nothing.
                int spark = verlauf.isEmpty() ? 0
                        : Math.min(60, cw - 10 - font.width(menge) - font.width(name));
                if (spark < 15) {
                    spark = 0;
                }
                int platz = cw - 6 - font.width(menge) - (spark > 0 ? spark + 4 : 0);
                graphics.text(font, font.plainSubstrByWidth(name, Math.max(10, platz)),
                        cx, line, colour, false);
                if (spark > 0) {
                    sparkline(graphics, cx + cw - font.width(menge) - spark - 4, line, spark, verlauf);
                }
                if (!menge.isEmpty()) {
                    graphics.text(font, menge, cx + cw - font.width(menge), line,
                            TerminalScreen.TEXT_DIM, false);
                }
                line += LINE;
                String reason = Component.translatable(worker.translationKey()).getString();
                if (!worker.detail().isBlank()) reason += ": " + worker.detail();
                // Do not truncate the very reason the player opened this tab.
                // The surrounding scissor handles visibility; counting every
                // wrapped line lets scrolling reach workers below the viewport.
                for (var wrapped : font.split(Component.literal(reason), Math.max(10, cw - 4))) {
                    graphics.text(font, wrapped, cx + 4, line, colour, false);
                    line += LINE;
                }
                line += 3;
            }
        }

        List<FlowStatePacket.Line> flows = ClientFlowState.flows();
        line += 5;
        line = columnHead(graphics, cx, line, cw,
                "screen.factorynetwork.terminal.network.flows", flows.size());
        line = flows(graphics, cx, line, cw);

        // The globals belong to the program like the flows — and only here,
        // if there are any.
        List<String> werte = ClientFlowState.globals();
        if (!werte.isEmpty()) {
            line += 5;
            line = columnHead(graphics, cx, line, cw,
                    "screen.factorynetwork.terminal.network.globals", werte.size());
            for (String wert : werte) {
                if (line > y + height - LINE) {
                    break;
                }
                graphics.text(font, font.plainSubstrByWidth(wert, cw),
                        cx, line, TerminalScreen.TEXT_DIM, false);
                line += LINE;
            }
        }
        return line;
    }

    /**
     * The right column: what is there.
     *
     * <p>Connectors and displays, plus fluids and plants — but only if they
     * exist. A heading with "none" beneath it costs two lines and says
     * nothing.
     */
    private int present(GuiGraphicsExtractor graphics, int cx, int line, int cw) {
        List<String> connectors = ClientNetworkState.connectors();
        line = columnHead(graphics, cx, line, cw,
                "screen.factorynetwork.terminal.network.connectors", connectors.size());
        line = names(graphics, cx, line, cw, connectors);

        List<String> displays = ClientNetworkState.displays();
        if (!displays.isEmpty()) {
            line += 5;
            line = columnHead(graphics, cx, line, cw,
                    "screen.factorynetwork.terminal.network.displays", displays.size());
            line = names(graphics, cx, line, cw, displays);
        }

        List<String> fluids = ClientNetworkState.fluids();
        if (!fluids.isEmpty()) {
            line += 5;
            line = columnHead(graphics, cx, line, cw,
                    "screen.factorynetwork.terminal.network.fluids", fluids.size());
            line = names(graphics, cx, line, cw, fluids);
        }

        List<String> plants = ClientNetworkState.plants();
        if (!plants.isEmpty()) {
            line += 5;
            line = columnHead(graphics, cx, line, cw,
                    "screen.factorynetwork.terminal.network.plants", plants.size());
            for (String plant : plants) {
                if (line > y + height - LINE) {
                    break;
                }
                // What is missing or ambiguous stands out — that is what you
                // look for when a plant does nothing.
                int colour = plant.contains("?") || plant.contains("!")
                        ? TerminalScreen.WARN : TerminalScreen.TEXT;
                graphics.text(font, font.plainSubstrByWidth(plant, cw),
                        cx, line, colour, false);
                line += LINE;
            }
        }

        // Memory and disk: they say what the network can hold — the same
        // question as the lists above.
        line = capacity(graphics, cx, line, cw);
        return line;
    }

    /**
     * A heading with a number.
     *
     * <p>"WORKER 3" says at a glance what three lines of list would say — and
     * you see it without reading the list.
     */
    private int columnHead(GuiGraphicsExtractor graphics, int cx, int line, int cw,
                           String key, int count) {
        graphics.text(font, Component.translatable(key), cx, line,
                TerminalScreen.TEXT_DIM, false);
        String zahl = String.valueOf(count);
        graphics.text(font, zahl, cx + cw - font.width(zahl), line,
                TerminalScreen.TEXT_DIM, false);
        // A fine line below it sums up the column.
        graphics.fill(cx, line + LINE, cx + cw, line + LINE + 1, 0x22FFFFFF);
        return line + LINE + 3;
    }

    /** A list of names, single-column — the column is already a column. */
    private int names(GuiGraphicsExtractor graphics, int cx, int line, int cw, List<String> items) {
        if (items.isEmpty()) {
            return dim(graphics, cx, line, "—");
        }
        for (String item : items) {
            if (line > y + height - LINE) {
                break;
            }
            graphics.text(font, font.plainSubstrByWidth(item, cw),
                    cx, line, TerminalScreen.TEXT, false);
            line += LINE;
        }
        return line;
    }

    /** A line in a column, cut to its width. */
    private int columnLine(GuiGraphicsExtractor graphics, int cx, int line, int cw,
                           String content, int colour) {
        // Wrapped, not cut: "4096 instructio" left the reader guessing.
        for (var wrapped : font.split(Component.literal(content), Math.max(10, cw))) {
            graphics.text(font, wrapped, cx, line, colour, false);
            line += LINE;
        }
        return line;
    }

    private int dim(GuiGraphicsExtractor graphics, int cx, int line, String content) {
        graphics.text(font, content, cx, line, 0xFF8B8B8B, false);
        return line + LINE;
    }

    /**
     * The foot: what is stuck.
     *
     * <p>Collected, and only when there is something. Before, "No server
     * rack" — the reason nothing runs at all — stood in the same type as a
     * list of plant names.
     */
    private int warnings(GuiGraphicsExtractor graphics, int line) {
        List<Component> found = new ArrayList<>();
        if (ClientFlowState.threads() == 0) {
            found.add(Component.translatable(
                    "screen.factorynetwork.terminal.network.no_server"));
        } else if (ClientFlowState.queued() > 0) {
            found.add(Component.translatable(
                    "screen.factorynetwork.terminal.network.threads",
                    ClientFlowState.occupied(), ClientFlowState.threads(),
                    ClientFlowState.queued()));
        }
        if (found.isEmpty()) {
            return line;
        }
        graphics.fill(x + 3, line, x + width - 3, line + 1, 0x33FFFFFF);
        line += 4;
        for (Component one : found) {
            graphics.text(font, one, x + 3, line,
                    ClientFlowState.threads() == 0 ? TerminalScreen.BAD
                            : TerminalScreen.WARN, false);
            line += LINE;
        }
        return line;
    }

    private int globals(GuiGraphicsExtractor graphics, int line) {
        List<String> werte = dev.devpanda.factorynetwork.client.ClientFlowState.globals();
        if (werte.isEmpty()) {
            return line;
        }
        line += 3;
        line = section(graphics, line, "screen.factorynetwork.terminal.network.globals");
        for (String wert : werte) {
            line = text(graphics, line, wert, TerminalScreen.TEXT_DIM);
        }
        return line;
    }

    /**
     * Remembers how far the content reached.
     *
     * <p>Computed without the offset: how much room the content needs does
     * not change just because you shift it.
     */
    private void remember(int line) {
        contentHeight = line - (y + 3 - scroll * LINE);
    }

    /**
     * Memory and disk.
     *
     * <p>Only if there is a server at all — otherwise the same zero would
     * stand there three times, and the line before it already says so.
     *
     * <p>The program size sits next to the space, because it is the only
     * limit you exceed while writing without noticing: whoever adds a
     * function does not count the instructions along the way.
     */
    private int capacity(GuiGraphicsExtractor graphics, int cx, int line, int cw) {
        var rechen = dev.devpanda.factorynetwork.client.ClientFlowState.compute();
        if (rechen.threads() == 0) {
            return line;
        }
        line += 5;
        line = columnLine(graphics, cx, line, cw, Component.translatable(
                "screen.factorynetwork.terminal.network.memory",
                rechen.occupied() + rechen.queued(), rechen.memory()).getString(),
                TerminalScreen.TEXT_DIM);
        return columnLine(graphics, cx, line, cw, Component.translatable(
                "screen.factorynetwork.terminal.network.disk",
                rechen.program(), rechen.disk()).getString(),
                rechen.program() > rechen.disk() ? TerminalScreen.BAD : TerminalScreen.TEXT_DIM);
    }

    /**
     * The network's power.
     *
     * <p>How much power a plant draws you can't tell by looking at it — and a
     * network that has stalled because the reserve is empty looks like one
     * with a bug in the program. That is why it stands right at the top here.
     */
    private int supply(GuiGraphicsExtractor graphics, int line) {
        var strom = dev.devpanda.factorynetwork.client.ClientFlowState.supply();
        var zustand = dev.devpanda.factorynetwork.network.NetworkPower.State
                .values()[Math.min(strom.state(),
                        dev.devpanda.factorynetwork.network.NetworkPower.State.values().length - 1)];
        String schluessel = switch (zustand) {
            case RUNNING -> "screen.factorynetwork.terminal.network.power";
            case BOOTING -> "screen.factorynetwork.terminal.network.power_booting";
            case OFF -> "screen.factorynetwork.terminal.network.power_off";
        };
        int colour = switch (zustand) {
            case RUNNING -> TerminalScreen.TEXT_DIM;
            case BOOTING -> TerminalScreen.WARN;
            case OFF -> TerminalScreen.BAD;
        };
        // The output is shown only on the running line: a network that is
        // booting or stalled gives nothing off, and a zero there would be a
        // number that says nothing.
        if (zustand == dev.devpanda.factorynetwork.network.NetworkPower.State.RUNNING) {
            return text(graphics, line, Component.translatable(schluessel, strom.draw(),
                    strom.supplied(), grouped(strom.stored()),
                    grouped(strom.capacity())).getString(), colour);
        }
        return text(graphics, line, Component.translatable(schluessel, strom.draw(),
                grouped(strom.stored()), grouped(strom.capacity())).getString(), colour);
    }

    private static String grouped(int value) {
        return String.format(java.util.Locale.GERMANY, "%,d", value);
    }

    /**
     * The flows that are currently waiting.
     *
     * <p>A flow that has reported in gets two buttons: let it run on or abort
     * it. That is the choice the language promises, and it has to sit where
     * the player sees the state — not in a command they must first look up.
     */
    private int flows(GuiGraphicsExtractor graphics, int cx, int line, int cw) {
        buttons.clear();
        List<FlowStatePacket.Line> flows = ClientFlowState.flows();
        if (flows.isEmpty()) {
            return dim(graphics, cx, line, "—");
        }
        for (FlowStatePacket.Line flow : flows) {
            if (line > y + height - LINE) {
                break;
            }
            boolean stale = "STALE".equals(flow.status()) || "PAUSED".equals(flow.status());
            int colour = stale ? TerminalScreen.WARN
                    : "FAILED".equals(flow.status()) ? TerminalScreen.BAD
                    : "QUEUED".equals(flow.status()) ? TerminalScreen.WARN
                    : "RUNNING".equals(flow.status()) ? TerminalScreen.GOOD
                    : TerminalScreen.TEXT_DIM;
            String label = flow.entry() + " — " + describe(flow);
            int room = stale ? cw - 2 * BUTTON - 6 : cw;
            graphics.text(font, font.plainSubstrByWidth(label, room), cx, line,
                    colour, false);
            if (stale) {
                int right = cx + cw;
                button(graphics, right - BUTTON, line, "keep", flow.id(), true);
                button(graphics, right - 2 * BUTTON - 3, line, "abort", flow.id(), false);
            }
            line += LINE;
        }
        return line;
    }

    /** One worker's last minute, a bar per second, scaled to its own peak. */
    private static void sparkline(GuiGraphicsExtractor graphics, int left, int top, int width,
                                  List<Integer> values) {
        int peak = 1;
        for (int value : values) {
            peak = Math.max(peak, value);
        }
        int height = 7;
        graphics.fill(left, top + height, left + width, top + height + 1, TerminalScreen.TEXT_DIM);
        int count = values.size();
        for (int i = 0; i < count; i++) {
            int value = values.get(i);
            if (value <= 0) {
                continue;
            }
            int x = left + (width - count) + i;
            if (x < left) {
                // Narrower than the history: the oldest seconds drop out.
                continue;
            }
            int bar = Math.max(1, value * height / peak);
            graphics.fill(x, top + height - bar, x + 1, top + height, TerminalScreen.GOOD);
        }
    }

    /** What the line shows: the reason, otherwise the state. */
    private static String describe(FlowStatePacket.Line flow) {
        return flow.detail().isBlank() ? flow.status().toLowerCase(java.util.Locale.ROOT)
                : flow.detail();
    }

    private void button(GuiGraphicsExtractor graphics, int left, int top, String key, long id,
            boolean keep) {
        String label = Component.translatable(
                "screen.factorynetwork.terminal.network.flow." + key).getString();
        graphics.fill(left, top - 1, left + BUTTON, top + 9, TerminalScreen.BUTTON);
        graphics.text(font, font.plainSubstrByWidth(label, BUTTON - 4),
                left + 2, top, TerminalScreen.TEXT, false);
        buttons.add(new Button(left, top - 1, id, keep));
    }

    /** A button on a STALE line, remembered for the click. */
    private record Button(int left, int top, long id, boolean keep) {

        boolean hit(double mouseX, double mouseY) {
            return mouseX >= left && mouseX < left + BUTTON
                    && mouseY >= top && mouseY < top + 10;
        }
    }

    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        for (Button candidate : buttons) {
            if (candidate.hit(mouseX, mouseY)) {
                ClientPacketDistributor.sendToServer(
                        new FlowActionPacket(candidate.id(), candidate.keep()));
                return true;
            }
        }
        return false;
    }

    private int section(GuiGraphicsExtractor graphics, int line, String key) {
        graphics.text(font, Component.translatable(key), x + 3, line,
                TerminalScreen.TEXT_DIM, false);
        return line + LINE + 1;
    }

    private int text(GuiGraphicsExtractor graphics, int line, String content, int colour) {
        graphics.text(font, content, x + 3, line, colour, false);
        return line + LINE;
    }
}
