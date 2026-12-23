package dev.devpanda.factorynetwork.crafting;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The index is built once per set of recipes, and anew for another set. */
class RecipeCacheTest {

    @Test
    void theSameRecipesBuildOnce() {
        var cache = new RecipeCache<Integer>();
        var builds = new AtomicInteger();
        Object recipes = new Object();
        assertEquals(1, cache.get(recipes, builds::incrementAndGet));
        assertEquals(1, cache.get(recipes, builds::incrementAndGet));
    }

    @Test
    void otherRecipesBuildAnewEvenIfTheyAreEqual() {
        var cache = new RecipeCache<Integer>();
        var builds = new AtomicInteger();
        // A reload without changes brings an equal but different map.
        var before = new java.util.ArrayList<String>();
        var after = new java.util.ArrayList<String>();
        assertEquals(1, cache.get(before, builds::incrementAndGet));
        assertEquals(2, cache.get(after, builds::incrementAndGet));
        assertEquals(2, cache.get(after, builds::incrementAndGet));
    }
}
