package dev.devpanda.factorynetwork.lang;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Messages that are only put into words where they are read. */
class MsgTest {

    private static final Map<String, String> SENTENCES = Map.of(
            "missing", "missing: %s %s",
            "waits", "waits for %s",
            "swapped", "%2$s before %1$s",
            "half", "50%% of %s",
            "plain", "nothing");

    private static String render(String text) {
        return Msg.render(text, key -> SENTENCES.getOrDefault(key, key));
    }

    @Test
    @DisplayName("Values land in their places")
    void fillsValues() {
        assertEquals("missing: 12 Iron", render(Msg.of("missing", 12, "Iron")));
        assertEquals("b before a", render(Msg.of("swapped", "a", "b")));
        assertEquals("50% of all", render(Msg.of("half", "all")));
        assertEquals("nothing", render(Msg.of("plain")));
    }

    @Test
    @DisplayName("A sentence inside a sentence is translated too")
    void nests() {
        assertEquals("waits for missing: 1 nothing",
                render(Msg.of("waits", Msg.of("missing", 1, Msg.of("plain")))));
    }

    @Test
    @DisplayName("Text around it and ordinary text stay as they are")
    void keepsOrdinaryText() {
        assertEquals("§7nothing, waits for x.", render("§7" + Msg.of("plain") + ", " + Msg.of("waits", "x") + "."));
        assertEquals("fehlt: 12 100% %s", render("fehlt: 12 100% %s"));
        assertEquals("missing: 100% %s", render(Msg.of("missing", "100%", "%s")));
        assertEquals("missing:  x", render(Msg.of("missing", "", "x")));
        assertEquals(null, render(null));
    }

    @Test
    @DisplayName("A text cut anywhere still renders")
    void survivesACut() {
        String whole = "a " + Msg.of("waits", Msg.of("missing", 1, "x")) + " b";
        for (int i = 0; i <= whole.length(); i++) {
            String shown = render(whole.substring(0, i));
            assertFalse(shown.chars().anyMatch(c -> c < 4), shown);
        }
    }

    @Test
    @DisplayName("Clipping drops a sentence that does not fit instead of tearing it")
    void clips() {
        String text = "first " + Msg.of("waits", "x");
        assertEquals("first ", Msg.clip(text, text.length() - 1));
        assertEquals(text, Msg.clip(text, text.length()));
        assertEquals("fir", Msg.clip(text, 3));
        assertEquals("ab", Msg.clip("abc", 2));
    }

    @Test
    @DisplayName("A key is recognised, a longer one with the same beginning is not")
    void recognisesItsKey() {
        assertTrue(Msg.is(Msg.of("missing", 1), "missing"));
        assertTrue(Msg.is(Msg.of("missing"), "missing"));
        assertFalse(Msg.is(Msg.of("missing_2", 1), "missing"));
        assertFalse(Msg.is("missing", "missing"));
    }

    @Test
    @DisplayName("Every key in the code stands in both language files, with the same values")
    void bothLanguagesKnowEveryKey() throws IOException {
        JsonObject german = German.file("de_de");
        JsonObject english = German.file("en_us");
        Pattern written = Pattern.compile("\"(msg\\.factorynetwork\\.[a-z0-9_.]+)\"");
        TreeSet<String> wrong = new TreeSet<>();
        TreeSet<String> used = new TreeSet<>();
        try (var files = Files.walk(Path.of("src"))) {
            for (Path file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
                Matcher found = written.matcher(Files.readString(file));
                while (found.find()) {
                    used.add(found.group(1));
                }
            }
        }
        for (String key : used) {
            if (!german.has(key) || !english.has(key)
                    || values(german, key) != values(english, key)) {
                wrong.add(key);
            }
        }
        for (String key : german.keySet()) {
            if (key.startsWith("msg.factorynetwork.") && !used.contains(key)) {
                wrong.add("unused: " + key);
            }
        }
        assertTrue(used.size() > 500, "only " + used.size() + " keys found");
        assertEquals(new TreeSet<>(), wrong);
    }

    private static long values(JsonObject language, String key) {
        return Pattern.compile("%(\\d\\$)?s").matcher(
                language.get(key).getAsString().replace("%%", "")).results().count();
    }
}
