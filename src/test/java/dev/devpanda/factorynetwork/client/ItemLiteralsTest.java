package dev.devpanda.factorynetwork.client;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Finding and swapping the item a value names, for a drop from JEI. */
class ItemLiteralsTest {

    @Test
    @DisplayName("Items, fluids and tags count, plain values do not")
    void contains() {
        assertTrue(ItemLiterals.contains("64 item:torch"));
        assertTrue(ItemLiterals.contains("1000 fluid:create/honey"));
        assertTrue(ItemLiterals.contains("tag:c/ingots"));
        assertFalse(ItemLiterals.contains("1 per 1t"));
        assertFalse(ItemLiterals.contains("round_robin"));
    }

    @Test
    @DisplayName("The amount stays, the item is swapped")
    void replace() {
        assertEquals("64 item:mekanism/ingot_osmium",
                ItemLiterals.replaceFirst("64 item:torch", "item:mekanism/ingot_osmium"));
        assertEquals("filter item:dirt except item:stone",
                ItemLiterals.replaceFirst("filter item:cobblestone except item:stone", "item:dirt"));
        assertEquals("storage.count(item:coal) + 1",
                ItemLiterals.replaceFirst("storage.count(item:iron_ingot) + 1", "item:coal"));
    }

    @Test
    void droppingIntoAFieldSwapsItsItemOrAddsAWord() {
        assertEquals("4 item:birch_fence", ItemLiterals.dropInto("4 item:chest", "item:birch_fence"));
        assertEquals("4 item:birch_fence", ItemLiterals.dropInto("4", "item:birch_fence"));
        assertEquals("4 item:birch_fence", ItemLiterals.dropInto("4 ", "item:birch_fence"));
        assertEquals("item:birch_fence", ItemLiterals.dropInto("", "item:birch_fence"));
    }
}
