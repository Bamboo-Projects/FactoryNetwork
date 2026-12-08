package dev.devpanda.factorynetwork.lang.print;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;

/**
 * The {@code //} comments of a source text, with their place.
 *
 * <p>The lexer drops comments on the way to the tokens, and it should: the
 * parser has nothing to do with them. The printer does — when the node
 * editor changes one declaration, its comments have to come back with it.
 * So they are found here, on their own, with the same rules the lexer uses:
 * a {@code //} inside a text or a name in backticks is not a comment.
 *
 * <p>Offsets are into the NFC-normalized text, like the spans of the parser.
 */
public final class Comments {

    /**
     * One comment.
     *
     * @param start where the {@code //} stands
     * @param end   the end of the line, without the line break
     * @param text  the comment including {@code //}, without trailing blanks
     */
    public record Comment(int start, int end, String text) {
    }

    private Comments() {
    }

    public static List<Comment> of(String source) {
        String text = Normalizer.normalize(source, Normalizer.Form.NFC);
        List<Comment> found = new ArrayList<>();
        int pos = 0;
        while (pos < text.length()) {
            char c = text.charAt(pos);
            if (c == '"' || c == '`') {
                // Up to the closing mark or the line end, as the lexer reads it.
                pos++;
                while (pos < text.length() && text.charAt(pos) != c && text.charAt(pos) != '\n') {
                    pos++;
                }
                if (pos < text.length() && text.charAt(pos) == c) {
                    pos++;
                }
            } else if (c == '/' && pos + 1 < text.length() && text.charAt(pos + 1) == '/') {
                int start = pos;
                while (pos < text.length() && text.charAt(pos) != '\n') {
                    pos++;
                }
                found.add(new Comment(start, pos, text.substring(start, pos).stripTrailing()));
            } else {
                pos++;
            }
        }
        return List.copyOf(found);
    }
}
