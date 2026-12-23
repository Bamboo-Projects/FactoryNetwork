package dev.devpanda.factorynetwork.crafting;

import java.lang.ref.WeakReference;
import java.util.function.Supplier;

/**
 * Keeps an index for as long as the recipes it was built from.
 *
 * <p>The source is compared by identity: a {@code /reload} and a new world
 * both bring a new {@code RecipeMap}, so nothing has to be invalidated by
 * hand. Building the index took 10 ms at 2,400 crafting recipes, and every
 * waiting job caused it once per second.
 *
 * <p>The source is held weakly, so a world that was left does not stay in
 * memory because of its recipes.
 */
final class RecipeCache<T> {

    private record Entry<T>(WeakReference<Object> source, T index) {
    }

    private volatile Entry<T> entry;

    T get(Object source, Supplier<T> build) {
        Entry<T> known = entry;
        if (known != null && known.source().get() == source) {
            return known.index();
        }
        T built = build.get();
        entry = new Entry<>(new WeakReference<>(source), built);
        return built;
    }
}
