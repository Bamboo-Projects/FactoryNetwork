package dev.devpanda.factorynetwork.lang.graph;

import dev.devpanda.factorynetwork.lang.Msg;
import dev.devpanda.factorynetwork.lang.Lexer;
import dev.devpanda.factorynetwork.lang.Span;
import dev.devpanda.factorynetwork.lang.Token;
import dev.devpanda.factorynetwork.lang.TokenType;
import dev.devpanda.factorynetwork.lang.ast.Decl;
import dev.devpanda.factorynetwork.lang.ast.Expr;
import dev.devpanda.factorynetwork.lang.ast.Program;
import dev.devpanda.factorynetwork.lang.parse.Parser;
import dev.devpanda.factorynetwork.lang.print.Comments;
import dev.devpanda.factorynetwork.lang.print.ManifoldPrinter;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What the node editor does to the text.
 *
 * <p><b>Every change is a change of text</b>, and as small as it can be: a
 * value is replaced where it stands, a field goes in as one line, a wire
 * changes one word in a header. Only where the shape of a declaration
 * changes — a member more in a group — is the declaration printed anew, and
 * then {@link ManifoldPrinter#replace} keeps its comments.
 *
 * <p>Each method takes the source and gives back the new source. Nothing
 * here holds state; the editor applies the result as one undoable step.
 */
public final class GraphEdit {

    private static final String INDENT = "    ";

    private GraphEdit() {
    }

    // ---- Values -----------------------------------------------------------

    /** The text of a value, replaced by what was typed. */
    public static String setValue(String source, Span value, String text) {
        String src = nfc(source);
        return src.substring(0, value.start()) + text.strip() + src.substring(value.end());
    }

    /**
     * Removes an entry. If it is alone on its line, the line goes too, so
     * that no blank line is left in the declaration.
     */
    public static String removeEntry(String source, Span entry) {
        String src = nfc(source);
        int lineStart = src.lastIndexOf('\n', entry.start() - 1) + 1;
        int lineEnd = src.indexOf('\n', entry.end());
        if (lineEnd < 0) {
            lineEnd = src.length();
        }
        String before = src.substring(lineStart, entry.start());
        String after = src.substring(entry.end(), lineEnd);
        if (before.isBlank() && (after.isBlank() || after.strip().startsWith("//"))) {
            int cut = lineEnd < src.length() ? lineEnd + 1 : lineEnd;
            return src.substring(0, lineStart) + src.substring(cut);
        }
        return src.substring(0, entry.start()) + src.substring(entry.end());
    }

    /**
     * Adds a line to a declaration with braces, right before its closing
     * brace, indented like the lines already in it.
     */
    public static String addLine(String source, Decl declaration, String line) {
        String src = nfc(source);
        int close = declaration.span().end() - 1;
        if (close < 0 || close >= src.length() || src.charAt(close) != '}') {
            throw new IllegalArgumentException(Msg.of("msg.factorynetwork.graph_edit.declaration_does_not_end_with_brace"));
        }
        int closeLineStart = src.lastIndexOf('\n', close - 1) + 1;
        String outer = leading(src, declaration.span().start());
        if (!src.substring(closeLineStart, close).isBlank()) {
            // "worker x { from a }" on one line: the brace gets a line of its own.
            return src.substring(0, close).stripTrailing() + "\n" + outer + INDENT + line + "\n"
                    + outer + src.substring(close);
        }
        String indent = outer + INDENT;
        return src.substring(0, closeLineStart) + indent + line + "\n" + src.substring(closeLineStart);
    }

    // ---- Wires ------------------------------------------------------------

    /**
     * A worker's {@code from}, {@code to} or {@code overflow} set to a
     * device: the word replaced if the entry is there, a line added if not.
     */
    public static String setTarget(String source, Decl.Worker worker, Decl.Worker.Entry.Kind kind,
                                   String target) {
        Decl.Worker.Entry entry = worker.entry(kind);
        if (entry != null) {
            return setValue(source, entry.value().span(), target);
        }
        String word = switch (kind) {
            case FROM -> "from ";
            case TO -> "to ";
            case OVERFLOW -> "overflow to ";
            default -> throw new IllegalArgumentException(Msg.of("msg.factorynetwork.graph_edit.not_target", kind));
        };
        return addLine(source, worker, word + target);
    }

    public static String removeTarget(String source, Decl.Worker worker, Decl.Worker.Entry.Kind kind) {
        Decl.Worker.Entry entry = worker.entry(kind);
        return entry == null ? nfc(source) : removeEntry(source, entry.span());
    }

    /** One more member in a group. The group is printed anew; its comments stay. */
    public static String addMember(String source, Decl.Group group, Expr member) {
        for (Expr existing : group.members()) {
            if (ManifoldPrinter.print(existing).equals(ManifoldPrinter.print(member))) {
                return nfc(source);
            }
        }
        List<Expr> members = new ArrayList<>(group.members());
        members.add(member);
        return ManifoldPrinter.replace(source, group,
                new Decl.Group(group.name(), members, group.strategy(), group.span()));
    }

    public static String removeMember(String source, Decl.Group group, String member) {
        List<Expr> members = new ArrayList<>();
        for (Expr existing : group.members()) {
            if (!ManifoldPrinter.print(existing).equals(member)) {
                members.add(existing);
            }
        }
        return ManifoldPrinter.replace(source, group,
                new Decl.Group(group.name(), members, group.strategy(), group.span()));
    }

    /** {@code on event[a, b](…)}: only the header changes, the body stays as written. */
    public static String setListeners(String source, Decl.On on, List<String> devices) {
        String src = nfc(source);
        int bodyStart = on.body().span().start();
        StringBuilder header = new StringBuilder("on " + ManifoldPrinter.name(on.name()));
        if (!devices.isEmpty()) {
            List<String> names = new ArrayList<>();
            for (String device : devices) {
                names.add(ManifoldPrinter.name(device));
            }
            header.append('[').append(String.join(", ", names)).append(']');
        }
        List<String> parameters = new ArrayList<>();
        for (String parameter : on.parameters()) {
            parameters.add(ManifoldPrinter.name(parameter));
        }
        header.append('(').append(String.join(", ", parameters)).append(") ");
        return src.substring(0, on.span().start()) + header + src.substring(bodyStart);
    }

    /** The machine a recipe runs at: the word after {@code at}. */
    public static String setRecipeDevice(String source, Decl.Recipe recipe, String device) {
        String src = nfc(source);
        int brace = src.indexOf('{', recipe.span().start());
        String header = "recipe " + ManifoldPrinter.name(recipe.name()) + " at "
                + ManifoldPrinter.name(device) + " ";
        return src.substring(0, recipe.span().start()) + header + src.substring(brace);
    }

    /** The device whose inventory a store adds: the word after {@code store}. */
    public static String setStoreDevice(String source, Decl.Store store, String device) {
        String src = nfc(source);
        int brace = src.indexOf('{', store.span().start());
        return src.substring(0, store.span().start()) + "store " + ManifoldPrinter.name(device) + " "
                + src.substring(brace);
    }

    // ---- Declarations -----------------------------------------------------

    /**
     * A new declaration at the end of the file, above the layout block,
     * separated by a blank line.
     */
    public static String addDeclaration(String source, String declaration) {
        String src = nfc(source);
        int layout = layoutStart(src);
        String before = src.substring(0, layout).stripTrailing();
        String after = src.substring(layout);
        String joined = (before.isEmpty() ? "" : before + "\n\n") + declaration.strip() + "\n";
        return after.isEmpty() ? joined : joined + "\n" + after;
    }

    /** Removes a declaration and the blank line it leaves behind. */
    public static String removeDeclaration(String source, Decl declaration) {
        String src = nfc(source);
        int start = src.lastIndexOf('\n', declaration.span().start() - 1) + 1;
        int end = declaration.span().end();
        // The rest of its last line goes with it, if there is only blank left.
        int lineEnd = src.indexOf('\n', end);
        if (lineEnd < 0) {
            lineEnd = src.length();
        }
        if (src.substring(end, lineEnd).isBlank()) {
            end = Math.min(src.length(), lineEnd + 1);
        }
        // And one blank line after it, so that two declarations do not end
        // up with two blank lines between them.
        int next = src.indexOf('\n', end);
        if (next >= 0 && src.substring(end, next).isBlank()) {
            end = next + 1;
        }
        return src.substring(0, start) + src.substring(end);
    }

    /**
     * Every use of a name, renamed: the lexer finds them, so a name inside
     * a longer one or inside a text stays as it is.
     */
    public static String rename(String source, String from, String to) {
        String src = nfc(source);
        List<Token> tokens = Lexer.tokenize(src).tokens();
        StringBuilder out = new StringBuilder();
        int at = 0;
        for (Token token : tokens) {
            if ((token.is(TokenType.NAME) || token.is(TokenType.ESCAPED_NAME)) && token.text().equals(from)) {
                out.append(src, at, token.span().start()).append(ManifoldPrinter.name(to));
                at = token.span().end();
            }
        }
        return out.append(src.substring(at)).toString();
    }

    /** A name of this kind that the program does not use yet: worker_1, worker_2, … */
    public static String freshName(Program program, String stem) {
        Set<String> taken = new HashSet<>();
        for (Decl declaration : program.declarations()) {
            taken.add(declaration.name());
        }
        int number = 1;
        while (taken.contains(stem + "_" + number)) {
            number++;
        }
        return stem + "_" + number;
    }

    // ---- Statements -------------------------------------------------------

    /** A statement below another one, at its indentation. */
    public static String insertAfter(String source, dev.devpanda.factorynetwork.lang.ast.Stmt after,
                                     String statement) {
        String src = nfc(source);
        int lineEnd = src.indexOf('\n', after.span().end());
        if (lineEnd < 0) {
            lineEnd = src.length();
        }
        String indent = leading(src, after.span().start());
        return src.substring(0, lineEnd) + "\n" + indented(statement, indent) + src.substring(lineEnd);
    }

    /** A statement at the top of a block, also of an empty one. */
    public static String insertFirst(String source, dev.devpanda.factorynetwork.lang.ast.Block block,
                                     String statement) {
        String src = nfc(source);
        if (!block.statements().isEmpty()) {
            dev.devpanda.factorynetwork.lang.ast.Stmt first = block.statements().getFirst();
            int lineStart = src.lastIndexOf('\n', first.span().start() - 1) + 1;
            String indent = leading(src, first.span().start());
            return src.substring(0, lineStart) + indented(statement, indent) + "\n" + src.substring(lineStart);
        }
        int open = block.span().start();
        int close = block.span().end() - 1;
        String outer = leading(src, open);
        String inner = outer + INDENT;
        if (src.substring(open + 1, close).indexOf('\n') < 0) {
            // "{}" or "{ }": the braces get lines of their own.
            return src.substring(0, open + 1) + "\n" + indented(statement, inner) + "\n" + outer
                    + src.substring(close);
        }
        int closeLineStart = src.lastIndexOf('\n', close - 1) + 1;
        return src.substring(0, closeLineStart) + indented(statement, inner) + "\n"
                + src.substring(closeLineStart);
    }

    /** A statement out, with its line. */
    public static String removeStatement(String source, dev.devpanda.factorynetwork.lang.ast.Stmt statement) {
        return removeEntry(source, statement.span());
    }

    /** Two statements that stand one after the other change places. */
    public static String swap(String source, dev.devpanda.factorynetwork.lang.ast.Stmt first,
                              dev.devpanda.factorynetwork.lang.ast.Stmt second) {
        String src = nfc(source);
        Span a = first.span();
        Span b = second.span();
        if (a.start() > b.start()) {
            Span swap = a;
            a = b;
            b = swap;
        }
        return src.substring(0, a.start()) + src.substring(b.start(), b.end())
                + src.substring(a.end(), b.start()) + src.substring(a.start(), a.end())
                + src.substring(b.end());
    }

    /** Every line of a text, indented; the first one too. */
    private static String indented(String text, String indent) {
        StringBuilder out = new StringBuilder();
        String[] lines = text.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) {
                out.append('\n');
            }
            out.append(indent).append(lines[i]);
        }
        return out.toString();
    }

    // ---- Layout -----------------------------------------------------------

    /** The layout block replaced: old lines out, the new block at the end. */
    public static String writeLayout(String source, Map<String, GraphLayout.Point> positions) {
        return writeLayout(source, positions, GraphLayout.frames(nfc(source)));
    }

    /** The layout block with these positions and these frames. */
    public static String writeLayout(String source, Map<String, GraphLayout.Point> positions,
                                     List<GraphLayout.Frame> frames) {
        String src = nfc(source);
        StringBuilder kept = new StringBuilder();
        int at = 0;
        for (Comments.Comment line : GraphLayout.lines(src)) {
            int lineStart = src.lastIndexOf('\n', line.start() - 1) + 1;
            if (!src.substring(lineStart, line.start()).isBlank()) {
                continue;
            }
            kept.append(src, at, lineStart);
            at = Math.min(src.length(), line.end() + 1);
        }
        kept.append(src.substring(at));
        String body = kept.toString().stripTrailing();
        String block = GraphLayout.writeFrames(frames) + GraphLayout.write(positions);
        return block.isEmpty() ? body + "\n" : body + "\n\n" + block;
    }

    /** Where the layout block begins, or the end of the text. */
    private static int layoutStart(String src) {
        List<Comments.Comment> lines = GraphLayout.lines(src);
        if (lines.isEmpty()) {
            return src.length();
        }
        return src.lastIndexOf('\n', lines.getFirst().start() - 1) + 1;
    }

    // ---- Reading ----------------------------------------------------------

    /** An expression from its text, or {@code null} if it does not read. */
    public static Expr expression(String text) {
        Parser.ParseResult parsed = Parser.parse("fn probe() {\n    let value = " + text + "\n}\n");
        if (parsed.hasErrors() || parsed.program().declarations().size() != 1
                || !(parsed.program().declarations().getFirst() instanceof Decl.Fn fn)
                || fn.body().statements().size() != 1
                || !(fn.body().statements().getFirst() instanceof dev.devpanda.factorynetwork.lang.ast.Stmt.Let let)) {
            return null;
        }
        return let.value();
    }

    private static String leading(String src, int offset) {
        int lineStart = src.lastIndexOf('\n', offset - 1) + 1;
        int end = lineStart;
        while (end < src.length() && (src.charAt(end) == ' ' || src.charAt(end) == '\t')) {
            end++;
        }
        return src.substring(lineStart, end);
    }

    private static String nfc(String source) {
        return Normalizer.normalize(source, Normalizer.Form.NFC);
    }
}
