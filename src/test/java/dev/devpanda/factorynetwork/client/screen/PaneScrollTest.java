package dev.devpanda.factorynetwork.client.screen;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PaneScrollTest {

    private static PaneScroll bar(int content, int view) {
        PaneScroll bar = new PaneScroll(10, 20, 4, 100);
        bar.measure(content, view);
        return bar;
    }

    @Test
    void whatFitsDoesNotScroll() {
        PaneScroll bar = bar(50, 100);
        bar.wheel(-1, 10);
        assertEquals(0, bar.offset());
        assertFalse(bar.mouseClicked(11, 60));
    }

    @Test
    void wheelStopsAtBothEnds() {
        PaneScroll bar = bar(125, 100);
        bar.wheel(-1, 20);
        bar.wheel(-1, 20);
        assertEquals(25, bar.offset());
        bar.wheel(1, 40);
        assertEquals(0, bar.offset());
    }

    @Test
    void shrinkingContentPullsTheOffsetBack() {
        PaneScroll bar = bar(400, 100);
        bar.setOffset(300);
        bar.measure(150, 100);
        assertEquals(50, bar.offset());
    }

    @Test
    void draggingTheThumbToTheEndReachesTheEnd() {
        PaneScroll bar = bar(400, 100);
        assertTrue(bar.mouseClicked(11, 25));
        assertEquals(0, bar.offset(), "grabbing the thumb must not move it");
        assertTrue(bar.mouseDragged(100));
        assertEquals(300, bar.offset());
        bar.release();
        assertFalse(bar.mouseDragged(20));
        assertEquals(300, bar.offset());
    }

    @Test
    void clickBesideTheThumbJumpsThere() {
        PaneScroll bar = bar(400, 100);
        assertTrue(bar.mouseClicked(11, 70));
        assertEquals(150, bar.offset(), 5);
    }
}
