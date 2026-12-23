package dev.devpanda.factorynetwork.client.screen;

import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import dev.devpanda.factorynetwork.client.ClientLogState;
import dev.devpanda.factorynetwork.network.packet.ClearLogPacket;
import dev.devpanda.factorynetwork.network.packet.LogStatePacket;
import dev.devpanda.factorynetwork.runtime.LogLevel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * What the network had to say.
 *
 * <p><b>The occasion:</b> {@code log()} existed from day one, and the lines
 * went into a list nobody read. The same went for the runtime's hints —
 * "maintain ohne filter", "Der Knopf nennt keine Funktion". A program that can
 * say nothing is reduced to guesswork when hunting for a fault.
 *
 * <p>The most recent stands at the bottom, as in every log: whoever looks
 * wants to know what happened last, and finds it where the text ends.
 */
public class LogTabView {

    private static final int LINE = 10;


    /**
     * The time of day, without a date.
     *
     * <p>Two hundred lines rarely span more than a day; where they do, the
     * date line in between separates them.
     */
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    /** For the clipboard: with the date, because the text travels on by itself. */
    private static final DateTimeFormatter STAMP =
            DateTimeFormatter.ofPattern("dd.MM. HH:mm:ss");

    private final List<Filter> filters = new ArrayList<>();

    /** The lines as they were last drawn — for the click. */
    private final List<Row> rows = new ArrayList<>();

    /** The two buttons on the right in the filter row. */
    private final List<Action> actions = new ArrayList<>();

    /**
     * What happened last, and how long it stays on screen.
     *
     * <p>Copying visibly does nothing. Without feedback you click a second and
     * a third time and still do not know whether it worked.
     */
    private String note = "";
    private long noteUntil;

    private final Font font;
    private final int x;
    private final int y;
    private final int width;
    private final int height;

    /** By how many lines the view has been scrolled up. */
    private int scroll;

    /** The bar counts from the oldest line, {@link #scroll} from the newest. */
    private final PaneScroll bar;

    public LogTabView(Font font, int x, int y, int width, int height) {
        this.font = font;
        this.x = x;
        this.y = y;
        this.width = width;
        this.height = height;
        this.bar = new PaneScroll(x + width - PaneScroll.SLIM, y, PaneScroll.SLIM, height,
                this::scrollToOldest);
    }

    private void scrollToOldest(int offset) {
        scroll = bar.max() - offset;
    }

    PaneScroll scroll() {
        return bar;
    }

    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        filters.clear();
        actions.clear();
        rows.clear();
        int line = y + 3;
        line = renderFilters(graphics, line, mouseX, mouseY);

        List<LogStatePacket.Line> visible = ClientLogState.visible();
        if (visible.isEmpty()) {
            graphics.text(font, Component.translatable(
                            "screen.factorynetwork.terminal.log.empty"),
                    x + 3, line + 4, TerminalScreen.TEXT_FAINT, false);
            return;
        }

        int room = (y + height - line) / LINE;
        // The oldest page holds fewer entries where date lines take rows;
        // counted without them, the first lines could never be reached.
        int page = Math.min(visible.size(), room);
        if (page < visible.size()) {
            while (page > 1 && linesNeeded(visible, 0, page, true) > room) {
                page--;
            }
        }
        bar.measure(visible.size(), page);
        scroll = Math.max(0, Math.min(bar.max(), scroll));
        bar.setOffset(bar.max() - scroll);
        int last = Math.max(0, visible.size() - scroll);
        int first = Math.max(0, last - room);
        // A date line takes a row too; without counting it the newest line
        // ended up under the status row.
        while (first < last && linesNeeded(visible, first, last, scroll > 0) > room) {
            first++;
        }
        String lastDay = "";
        for (int i = first; i < last; i++) {
            LogStatePacket.Line entry = visible.get(i);
            String day = format(entry.time(), DAY);
            if (!day.equals(lastDay)) {
                lastDay = day;
                // Only on a change: a date above every line would be noise.
                if (i > first || scroll > 0) {
                    graphics.text(font, day, x + 3, line, TerminalScreen.TEXT_FAINT, false);
                    line += LINE;
                }
            }
            rows.add(new Row(line, entry));
            line = renderEntry(graphics, line, entry);
        }
        renderNote(graphics);
        renderTooltip(graphics, mouseX, mouseY);
        if (bar.max() > 0) {
            bar.draw(graphics, mouseX, mouseY);
        }
    }

    /** Rows the entries from {@code first} to {@code last} take, date lines included. */
    private int linesNeeded(List<LogStatePacket.Line> visible, int first, int last,
                            boolean scrolled) {
        int lines = last - first;
        String lastDay = "";
        for (int i = first; i < last; i++) {
            String day = format(visible.get(i).time(), DAY);
            if (!day.equals(lastDay)) {
                if (i > first || scrolled) {
                    lines++;
                }
                lastDay = day;
            }
        }
        return lines;
    }

    /** A line cut at the edge is whole on hover: errors are the longest ones. */
    private void renderTooltip(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        if (mouseX < x || mouseX >= x + width - PaneScroll.SLIM - 3) {
            return;
        }
        for (Row row : rows) {
            if (mouseY >= row.top() && mouseY < row.top() + LINE
                    && font.width(row.entry().text()) > textRoom(row.entry())) {
                graphics.setTooltipForNextFrame(font,
                        font.split(Component.literal(row.entry().text()), 240), mouseX, mouseY);
                return;
            }
        }
    }

    /** How wide the message of a line may be, right of the time and the origin. */
    private int textRoom(LogStatePacket.Line entry) {
        String source = entry.source().isBlank() ? "" : "[" + entry.source() + "] ";
        return Math.max(20, width - PaneScroll.SLIM - 6 - font.width("00:00:00") - 5 - font.width(source));
    }

    /** The feedback at the bottom, for a few seconds. */
    private void renderNote(GuiGraphicsExtractor graphics) {
        if (note.isEmpty() || System.currentTimeMillis() > noteUntil) {
            return;
        }
        graphics.text(font, note, x + 3, y + height - LINE,
                TerminalScreen.ACCENT, false);
    }

    private int renderEntry(GuiGraphicsExtractor graphics, int line, LogStatePacket.Line entry) {
        LogLevel level = LogLevel.of(entry.level());
        graphics.text(font, format(entry.time(), CLOCK), x + 3, line,
                TerminalScreen.TEXT_FAINT, false);

        // Measured: a fixed width was narrower than the time in this font.
        int textX = x + 3 + font.width("00:00:00") + 5;
        // The origin in brackets in front, muted: it is the information you
        // search for, not the one you read.
        if (!entry.source().isBlank()) {
            String source = "[" + entry.source() + "] ";
            graphics.text(font, source, textX, line, TerminalScreen.TEXT_DIM, false);
            textX += font.width(source);
        }
        graphics.text(font, font.plainSubstrByWidth(entry.text(), textRoom(entry)),
                textX, line, colourOf(level), false);
        return line + LINE;
    }

    private static int colourOf(LogLevel level) {
        if (level == null) {
            return TerminalScreen.TEXT;
        }
        return switch (level) {
            case DEBUG -> TerminalScreen.TEXT_FAINT;
            case INFO -> TerminalScreen.TEXT;
            case WARN -> TerminalScreen.WARN;
            case ERROR -> 0xFFE05C5C;
        };
    }

    /**
     * The four filter buttons.
     *
     * <p>They do not switch individual levels on and off, but set a lower
     * bound: whoever wants to see warnings wants the errors too. Four buttons
     * with two states each would be sixteen views, fifteen of which nobody
     * means.
     */
    private int renderFilters(GuiGraphicsExtractor graphics, int line, int mouseX, int mouseY) {
        int left = x + 3;
        for (LogLevel level : LogLevel.values()) {
            boolean active = ClientLogState.minimum() == level;
            long count = ClientLogState.count(level);
            String label = Component.translatable(
                    "screen.factorynetwork.terminal.log." + level.key()).getString();
            if (count > 0) {
                label = label + " " + count;
            }
            // As wide as the label: a fixed width cut "Warning" to "Warnin".
            int wide = font.width(label) + 6;
            boolean hovered = mouseX >= left && mouseX < left + wide
                    && mouseY >= line - 1 && mouseY < line + 9;
            graphics.fill(left, line - 1, left + wide, line + 9,
                    hovered ? TerminalScreen.BUTTON_HOVER : TerminalScreen.BUTTON);
            graphics.text(font, label,
                    left + 3, line, active ? TerminalScreen.ACCENT : TerminalScreen.TEXT_DIM,
                    false);
            filters.add(new Filter(left, line - 1, wide, level));
            left += wide + 2;
        }

        // Right-aligned and away from the filters: "Clear" is the only button
        // here that takes something away, and it should not sit next to the
        // one you press often. In a narrow window they would touch the
        // filters; then they get a row of their own.
        int actionsWide = PaneScroll.SLIM + actionWidth("clear") + 2 + actionWidth("copy");
        if (left + 4 > x + width - 3 - actionsWide) {
            line += LINE + 2;
        }
        int right = x + width - PaneScroll.SLIM - 3;
        right = renderAction(graphics, right, line, "clear", mouseX, mouseY);
        renderAction(graphics, right - 2, line, "copy", mouseX, mouseY);
        return line + LINE + 4;
    }

    /** A button on the right; returns where the next one may end. */
    private int actionWidth(String key) {
        return font.width(Component.translatable("screen.factorynetwork.terminal.log." + key)) + 6;
    }

    private int renderAction(GuiGraphicsExtractor graphics, int right, int line,
                             String key, int mouseX, int mouseY) {
        String label = Component.translatable(
                "screen.factorynetwork.terminal.log." + key).getString();
        int wide = font.width(label) + 6;
        int left = right - wide;
        boolean hovered = mouseX >= left && mouseX < right
                && mouseY >= line - 1 && mouseY < line + 9;
        graphics.fill(left, line - 1, right, line + 9,
                hovered ? TerminalScreen.BUTTON_HOVER : TerminalScreen.BUTTON);
        graphics.text(font, label, left + 3, line, TerminalScreen.TEXT_DIM, false);
        actions.add(new Action(left, line - 1, right, key));
        return left;
    }

    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        for (Filter filter : filters) {
            if (filter.hit(mouseX, mouseY)) {
                ClientLogState.setMinimum(filter.level());
                scroll = 0;
                return true;
            }
        }
        for (Action action : actions) {
            if (!action.hit(mouseX, mouseY)) {
                continue;
            }
            if ("clear".equals(action.key())) {
                ClientPacketDistributor.sendToServer(new ClearLogPacket());
                scroll = 0;
                say("screen.factorynetwork.terminal.log.cleared");
            } else {
                copyAll();
            }
            return true;
        }
        // A click on a line takes it along. When reporting a fault it is
        // exactly the line you need, and nobody wants to type it out by hand.
        for (Row row : rows) {
            if (mouseY >= row.top() && mouseY < row.top() + LINE
                    && mouseX >= x && mouseX < x + width) {
                Minecraft.getInstance().keyboardHandler.setClipboard(plain(row.entry()));
                say("screen.factorynetwork.terminal.log.copied_line");
                return true;
            }
        }
        return false;
    }

    /** The whole visible log, line by line. */
    private void copyAll() {
        StringBuilder out = new StringBuilder();
        for (LogStatePacket.Line entry : ClientLogState.visible()) {
            out.append(plain(entry)).append(System.lineSeparator());
        }
        Minecraft.getInstance().keyboardHandler.setClipboard(out.toString());
        say("screen.factorynetwork.terminal.log.copied");
    }

    /**
     * A line as text.
     *
     * <p>With a date, unlike on screen: what ends up in a message to someone
     * else has no tab above it that gives away the day.
     */
    private static String plain(LogStatePacket.Line entry) {
        String stamp = format(entry.time(), STAMP);
        String source = entry.source().isBlank() ? "" : " [" + entry.source() + "]";
        return stamp + " " + entry.level() + source + " " + entry.text();
    }

    private void say(String key) {
        note = Component.translatable(key).getString();
        noteUntil = System.currentTimeMillis() + 3000;
    }

    public boolean mouseScrolled(double delta) {
        scroll = Math.max(0, Math.min(bar.max(), scroll + (int) Math.signum(delta)));
        return true;
    }

    private static String format(long time, DateTimeFormatter formatter) {
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(time), ZoneId.systemDefault())
                .format(formatter);
    }

    /** A drawn line, remembered for the click. */
    private record Row(int top, LogStatePacket.Line entry) {
    }

    /** A button on the right, remembered for the click. */
    private record Action(int left, int top, int right, String key) {

        boolean hit(double mouseX, double mouseY) {
            return mouseX >= left && mouseX < right
                    && mouseY >= top && mouseY < top + 10;
        }
    }

    /** A filter button, remembered for the click. */
    private record Filter(int left, int top, int wide, LogLevel level) {

        boolean hit(double mouseX, double mouseY) {
            return mouseX >= left && mouseX < left + wide
                    && mouseY >= top && mouseY < top + 10;
        }
    }
}
