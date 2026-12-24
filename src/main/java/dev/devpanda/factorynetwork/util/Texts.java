package dev.devpanda.factorynetwork.util;

import dev.devpanda.factorynetwork.lang.Msg;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

import java.util.List;

/**
 * Puts a {@link Msg} into words, in the language of the side it runs on: the
 * player's own on the client, English on a dedicated server.
 *
 * <p>Whoever shows a text that came from the network, the compiler or a stored
 * world calls {@link #show}. It costs nothing for ordinary text.
 */
public final class Texts {

    private Texts() {
    }

    /** The text as the player should read it. */
    public static String show(String text) {
        return Msg.render(text, key -> Language.getInstance().getOrDefault(key));
    }

    /** A list of texts as the player should read them. */
    public static List<String> show(List<String> texts) {
        return texts.stream().map(Texts::show).toList();
    }

    /** For code that only ever runs where the text is shown. */
    public static String of(String key, Object... values) {
        return show(Msg.of(key, values));
    }

    /**
     * For a server that writes to a player directly, in chat or above the
     * hotbar: the client translates, not the server.
     */
    public static MutableComponent component(String text) {
        if (!Msg.isEncoded(text)) {
            return Component.literal(text);
        }
        return Msg.read(text, new Msg.Builder<>() {
            @Override
            public MutableComponent text(String plain) {
                return Component.literal(plain);
            }

            @Override
            public MutableComponent sentence(String key, List<MutableComponent> values) {
                return Component.translatable(key, values.toArray());
            }

            @Override
            public MutableComponent join(List<MutableComponent> parts) {
                MutableComponent whole = Component.empty();
                parts.forEach(whole::append);
                return whole;
            }
        });
    }
}
