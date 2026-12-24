package dev.devpanda.factorynetwork.test;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.devpanda.factorynetwork.lang.Msg;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

/**
 * Reads messages the way a German player does.
 *
 * <p>The test server itself speaks English. These tests check whole sentences
 * in the language they were written in.
 */
final class German {

    private static final JsonObject SENTENCES = load();

    private German() {
    }

    static String of(Object text) {
        return Msg.render(String.valueOf(text), key -> SENTENCES.has(key) ? SENTENCES.get(key).getAsString() : key);
    }

    private static JsonObject load() {
        try (var in = Msg.class.getClassLoader()
                .getResourceAsStream("assets/factorynetwork/lang/de_de.json")) {
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (IOException broken) {
            throw new UncheckedIOException(broken);
        }
    }
}
