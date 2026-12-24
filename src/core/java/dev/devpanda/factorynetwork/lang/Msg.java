package dev.devpanda.factorynetwork.lang;

import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;

/**
 * A sentence for the player that is only put into words where it is read.
 *
 * <p><b>Why not a finished sentence:</b> the server does not know which
 * language a player reads. So a message travels as a key with its values and
 * the client looks the sentence up in its own language file.
 *
 * <p><b>And why it is still a plain {@code String}:</b> messages are joined,
 * stored in worlds and sent in packets that only know text. The key and its
 * values are therefore written into the text itself, between three control
 * characters that no player can type. Text without them passes through
 * {@link #render} untouched — that is how messages from older worlds and the
 * text of a player's own program stay what they are.
 */
public final class Msg {

    private static final char OPEN = '\1';
    private static final char NEXT = '\2';
    private static final char CLOSE = '\3';

    private Msg() {
    }

    /** The sentence behind {@code key}, with its values in order. */
    public static String of(String key, Object... values) {
        StringBuilder out = new StringBuilder().append(OPEN).append(key);
        for (Object value : values) {
            out.append(NEXT).append(value);
        }
        return out.append(CLOSE).toString();
    }

    /** Whether {@code text} holds a sentence that still has to be looked up. */
    public static boolean isEncoded(String text) {
        return text != null && text.indexOf(OPEN) >= 0;
    }

    /** Whether {@code text} is exactly the sentence behind {@code key}. */
    public static boolean is(String text, String key) {
        return text != null && text.startsWith(OPEN + key)
                && (text.length() == key.length() + 1
                || text.charAt(key.length() + 1) == NEXT
                || text.charAt(key.length() + 1) == CLOSE);
    }

    /**
     * Shortens without tearing a sentence apart.
     *
     * <p>A cut in the middle of a key would leave the player with half a key.
     * So everything from the first sentence that no longer fits is dropped.
     */
    public static String clip(String text, int limit) {
        if (text.length() <= limit) {
            return text;
        }
        int depth = 0;
        int start = 0;
        for (int i = 0; i < limit; i++) {
            char c = text.charAt(i);
            if (c == OPEN && depth++ == 0) {
                start = i;
            } else if (c == CLOSE && depth > 0) {
                depth--;
            }
        }
        return text.substring(0, depth > 0 ? start : limit);
    }

    /**
     * Puts every sentence in {@code text} into words.
     *
     * @param lookup returns the template for a key, with {@code %s} for each
     *               value and {@code %%} for a percent sign
     */
    public static String render(String text, UnaryOperator<String> lookup) {
        if (!isEncoded(text)) {
            return text;
        }
        return read(text, new Builder<>() {
            @Override
            public String text(String plain) {
                return plain;
            }

            @Override
            public String sentence(String key, List<String> values) {
                return fill(lookup.apply(key), values);
            }

            @Override
            public String join(List<String> parts) {
                return String.join("", parts);
            }
        });
    }

    /** What a reader of the encoded form makes out of its pieces. */
    public interface Builder<T> {

        T text(String plain);

        T sentence(String key, List<T> values);

        T join(List<T> parts);
    }

    /**
     * Takes {@code text} apart.
     *
     * <p>A missing end is no error: a packet may have cut the text.
     */
    public static <T> T read(String text, Builder<T> builder) {
        return new Reader<>(text, builder).parts(false);
    }

    private static final class Reader<T> {

        private final String text;
        private final Builder<T> builder;
        private int at;

        Reader(String text, Builder<T> builder) {
            this.text = text;
            this.builder = builder;
        }

        /** Up to the end, or inside a sentence up to the next value. */
        T parts(boolean inside) {
            List<T> parts = new ArrayList<>();
            while (at < text.length()) {
                char c = text.charAt(at);
                if (c == OPEN) {
                    at++;
                    parts.add(sentence());
                } else if (c != NEXT && c != CLOSE) {
                    parts.add(builder.text(plain()));
                } else if (inside) {
                    break;
                } else {
                    at++;
                }
            }
            return parts.size() == 1 ? parts.getFirst() : builder.join(parts);
        }

        private String plain() {
            int from = at;
            while (at < text.length() && !isControl(text.charAt(at))) {
                at++;
            }
            return text.substring(from, at);
        }

        private static boolean isControl(char c) {
            return c == OPEN || c == NEXT || c == CLOSE;
        }

        private T sentence() {
            String key = plain();
            List<T> values = new ArrayList<>();
            while (at < text.length() && text.charAt(at) == NEXT) {
                at++;
                values.add(parts(true));
            }
            if (at < text.length() && text.charAt(at) == CLOSE) {
                at++;
            }
            return builder.sentence(key, values);
        }
    }

    /**
     * {@code %1$s} is understood too: a language may need its values in
     * another order.
     */
    private static String fill(String template, List<String> values) {
        StringBuilder out = new StringBuilder();
        int next = 0;
        for (int i = 0; i < template.length(); i++) {
            char c = template.charAt(i);
            if (c != '%' || i + 1 == template.length()) {
                out.append(c);
                continue;
            }
            char kind = template.charAt(i + 1);
            if (kind == '%') {
                out.append('%');
                i++;
            } else if (kind == 's') {
                out.append(next < values.size() ? values.get(next) : "");
                next++;
                i++;
            } else if (Character.isDigit(kind) && template.startsWith("$s", i + 2)) {
                int index = kind - '1';
                out.append(index >= 0 && index < values.size() ? values.get(index) : "");
                i += 3;
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }
}
