package dev.devpanda.factorynetwork.client.screen;

import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.function.IntConsumer;

/**
 * A scroll position with its bar, for everything in the terminal that can be
 * longer than the pane.
 *
 * <p>Units are the caller's: the storage grid counts rows, the lists count
 * pixels. The thumb shows by its height how much of the content is visible.
 */
final class PaneScroll {

    /** Width of the bar the text tabs leave free on the right. */
    static final int SLIM = 4;

    private static final int MIN_THUMB = 10;
    /** So far beside the bar a click still counts: four pixels are hard to hit. */
    private static final int REACH = 2;
    private static final int GROOVE_EDGE = 0xFF2A332E;
    private static final int GROOVE = 0xFF0B0F0D;

    private final int left;
    private final int top;
    private final int width;
    private final int height;
    /** Told about moves made with the mouse on the bar. */
    private final IntConsumer onMove;

    private int offset;
    private int content;
    private int view;
    /** Where on the thumb the mouse holds it, or -1. */
    private int grab = -1;

    PaneScroll(int left, int top, int width, int height) {
        this(left, top, width, height, moved -> { });
    }

    PaneScroll(int left, int top, int width, int height, IntConsumer onMove) {
        this.left = left;
        this.top = top;
        this.width = width;
        this.height = height;
        this.onMove = onMove;
    }

    /** Says how much there is and how much fits; pulls the offset back into range. */
    void measure(int content, int view) {
        this.content = content;
        this.view = view;
        setOffset(offset);
    }

    int offset() {
        return offset;
    }

    int max() {
        return Math.max(0, content - view);
    }

    void setOffset(int wanted) {
        offset = Math.max(0, Math.min(max(), wanted));
    }

    /** One notch of the mouse wheel; up is positive, as Minecraft sends it. */
    void wheel(double delta, int step) {
        setOffset(offset - (int) Math.signum(delta) * step);
    }

    int thumbHeight() {
        if (max() == 0) {
            return height;
        }
        return Math.max(Math.min(MIN_THUMB, height), (int) ((long) height * view / content));
    }

    int thumbTop() {
        return max() == 0 ? top : top + (int) ((long) (height - thumbHeight()) * offset / max());
    }

    boolean mouseClicked(double mouseX, double mouseY) {
        if (max() == 0 || mouseX < left - REACH || mouseX >= left + width + REACH
                || mouseY < top || mouseY >= top + height) {
            return false;
        }
        boolean onThumb = mouseY >= thumbTop() && mouseY < thumbTop() + thumbHeight();
        // Beside the thumb it jumps under the cursor and is held there.
        grab = onThumb ? (int) mouseY - thumbTop() : thumbHeight() / 2;
        if (!onThumb) {
            moveTo(mouseY);
        }
        return true;
    }

    boolean mouseDragged(double mouseY) {
        if (grab < 0) {
            return false;
        }
        moveTo(mouseY);
        return true;
    }

    void release() {
        grab = -1;
    }

    private void moveTo(double mouseY) {
        int travel = height - thumbHeight();
        if (travel > 0) {
            setOffset((int) Math.round((mouseY - grab - top) * max() / travel));
            onMove.accept(offset);
        }
    }

    void draw(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        graphics.fill(left, top, left + width, top + height, GROOVE_EDGE);
        graphics.fill(left + 1, top + 1, left + width - 1, top + height - 1, GROOVE);
        if (max() == 0) {
            return;
        }
        boolean hot = grab >= 0 || mouseX >= left && mouseX < left + width
                && mouseY >= thumbTop() && mouseY < thumbTop() + thumbHeight();
        graphics.fill(left + 1, thumbTop(), left + width - 1, thumbTop() + thumbHeight(),
                hot ? TerminalScreen.TEXT_DIM : TerminalScreen.TEXT_FAINT);
    }
}
