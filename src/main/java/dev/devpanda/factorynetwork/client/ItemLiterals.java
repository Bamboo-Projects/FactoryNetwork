package dev.devpanda.factorynetwork.client;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The item a piece of program text names, as {@code item:stone} or
 * {@code fluid:create/honey}: for the icon beside it in the node view, and
 * for swapping it when an item is dropped from JEI.
 *
 * <p>The written form is the one {@link RecipeText} produces: no namespace
 * for Minecraft's own, otherwise namespace and path joined by a slash.
 */
public final class ItemLiterals {

    private static final Pattern LITERAL = Pattern.compile("\\b(item|fluid|tag):[a-z0-9_.\\-]+(/[a-z0-9_.\\-/]+)?");

    /** Looked up once per name: the node view asks for every row on every frame. */
    private static final Map<String, ItemStack> ICONS = new HashMap<>();

    private ItemLiterals() {
    }

    /** Whether the text names an item, a fluid or a tag. */
    public static boolean contains(String text) {
        return text != null && LITERAL.matcher(text).find();
    }

    /** The text with its first named item replaced by {@code literal}. */
    public static String replaceFirst(String text, String literal) {
        Matcher matcher = LITERAL.matcher(text);
        if (!matcher.find()) {
            return literal;
        }
        return text.substring(0, matcher.start()) + literal + text.substring(matcher.end());
    }

    /**
     * What a field being typed reads after an item is dropped on it: the
     * item it already names is swapped, otherwise the item is added as a
     * word of its own.
     */
    public static String dropInto(String text, String literal) {
        if (contains(text)) {
            return replaceFirst(text, literal);
        }
        if (text.isEmpty() || text.endsWith(" ")) {
            return text + literal;
        }
        return text + " " + literal;
    }

    /** The icon of the first named item, or an empty stack. */
    public static ItemStack icon(String text) {
        if (text == null) {
            return ItemStack.EMPTY;
        }
        Matcher matcher = LITERAL.matcher(text);
        if (!matcher.find()) {
            return ItemStack.EMPTY;
        }
        return ICONS.computeIfAbsent(matcher.group(), ItemLiterals::lookUp);
    }

    private static ItemStack lookUp(String literal) {
        int colon = literal.indexOf(':');
        String kind = literal.substring(0, colon);
        Identifier id = identifier(literal.substring(colon + 1));
        if (id == null) {
            return ItemStack.EMPTY;
        }
        return switch (kind) {
            case "item" -> BuiltInRegistries.ITEM.getOptional(id).map(ItemStack::new).orElse(ItemStack.EMPTY);
            // A fluid shows as its bucket, as in every machine's GUI.
            case "fluid" -> BuiltInRegistries.FLUID.getOptional(id)
                    .map(fluid -> fluid.getBucket() == Items.AIR ? ItemStack.EMPTY : new ItemStack(fluid.getBucket()))
                    .orElse(ItemStack.EMPTY);
            default -> ItemStack.EMPTY;
        };
    }

    /** {@code stone} or {@code create/honey}: the first slash ends the namespace. */
    private static Identifier identifier(String written) {
        int slash = written.indexOf('/');
        String namespace = slash < 0 ? "minecraft" : written.substring(0, slash);
        String path = slash < 0 ? written : written.substring(slash + 1);
        return Identifier.tryBuild(namespace, path);
    }
}
