package dev.devpanda.factorynetwork.lang;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import net.minecraft.locale.Language;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.util.FormattedCharSequence;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Reads messages the way a German player does.
 *
 * <p>The tests check whole sentences, and they check them in the language the
 * messages were written in. This puts a {@link Msg} into the sentence from
 * {@code de_de.json} — so a missing or mangled entry there fails them too.
 */
public final class German {

    private static final JsonObject SENTENCES = file("de_de");

    private German() {
    }

    public static String of(String text) {
        return Msg.render(text, key -> {
            if (!SENTENCES.has(key)) {
                throw new AssertionError("de_de.json fehlt: " + key);
            }
            return SENTENCES.get(key).getAsString();
        });
    }

    /** For lists, diagnostics and everything else that prints its texts. */
    public static String of(Object value) {
        return of(String.valueOf(value));
    }

    /** Sets the game itself to German, for code that shows a text at once. */
    public static void speak() {
        Language english = Language.getInstance();
        Language.inject(new Language() {
            @Override
            public String getOrDefault(String key, String fallback) {
                return SENTENCES.has(key) ? SENTENCES.get(key).getAsString()
                        : english.getOrDefault(key, fallback);
            }

            @Override
            public boolean has(String key) {
                return SENTENCES.has(key) || english.has(key);
            }

            @Override
            public boolean isDefaultRightToLeft() {
                return false;
            }

            @Override
            public FormattedCharSequence getVisualOrder(FormattedText text) {
                return english.getVisualOrder(text);
            }
        });
    }

    static JsonObject file(String language) {
        try {
            return JsonParser.parseString(Files.readString(Path.of("src", "main", "resources", "assets",
                    "factorynetwork", "lang", language + ".json"))).getAsJsonObject();
        } catch (IOException broken) {
            throw new UncheckedIOException(broken);
        }
    }
}
