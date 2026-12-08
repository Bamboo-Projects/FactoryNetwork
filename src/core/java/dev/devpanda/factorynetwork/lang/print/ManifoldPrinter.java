package dev.devpanda.factorynetwork.lang.print;

import dev.devpanda.factorynetwork.lang.Span;
import dev.devpanda.factorynetwork.lang.TokenType;
import dev.devpanda.factorynetwork.lang.ast.Block;
import dev.devpanda.factorynetwork.lang.ast.Decl;
import dev.devpanda.factorynetwork.lang.ast.Expr;
import dev.devpanda.factorynetwork.lang.ast.Program;
import dev.devpanda.factorynetwork.lang.ast.Stmt;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Writes the syntax tree back as Manifold text.
 *
 * <p><b>The node editor's way back.</b> The graph is a view of the program,
 * and the program is text: every change in the graph becomes a declaration
 * printed here and put in place of the old one ({@link #replace}). Whatever
 * the graph did not touch stays as it was written, character for character.
 *
 * <p><b>What it promises:</b> parsing the printed text gives the same tree
 * again, spans aside. Parentheses the tree no longer has are put back where
 * the order of operations needs them, and nowhere else.
 *
 * <p><b>Comments come back.</b> When a declaration is printed together with
 * its source text, every comment inside it stands again in front of the
 * entry or statement it stood in front of, or behind the line it ended.
 * Formatting does not: indentation and line breaks are the printer's own.
 */
public final class ManifoldPrinter {

    private static final String INDENT = "    ";

    /** What the lexer reads as a plain name; everything else needs backticks. */
    private static final Pattern PLAIN_NAME = Pattern.compile("[\\p{L}_][\\p{L}\\p{N}_]*");

    // How tightly an expression binds, from loose to tight. An operand that
    // binds looser than its place demands gets parentheses.
    private static final int TOP = 0;
    private static final int RANGE = 1;
    private static final int OR = 2;
    private static final int AND = 3;
    private static final int COMPARISON = 4;
    private static final int ADDITIVE = 5;
    private static final int MULTIPLICATIVE = 6;
    private static final int UNARY = 7;
    /**
     * An amount, an {@code except}, a {@code move}: they end in an open
     * expression, so a dot behind them would reach into that expression.
     * As a target they need parentheses.
     */
    private static final int OPEN_POSTFIX = 8;
    private static final int POSTFIX = 9;

    private final List<StringBuilder> lines = new ArrayList<>();
    private StringBuilder current;
    private int depth;

    private final List<Comments.Comment> comments;
    private int nextComment;
    private final int[] lineStarts;
    /** The source line the last printed entry ended on, for comments behind it. */
    private int lastEndLine = -1;

    private ManifoldPrinter(String source, List<Comments.Comment> comments, int depth) {
        this.comments = comments;
        this.lineStarts = source == null ? new int[0] : lineStarts(source);
        this.depth = depth;
    }

    // ---- Entry points -----------------------------------------------------

    /** A whole program, one blank line between the declarations. */
    public static String print(Program program) {
        List<String> parts = new ArrayList<>();
        for (Decl declaration : program.declarations()) {
            parts.add(print(declaration));
        }
        return String.join("\n\n", parts) + (parts.isEmpty() ? "" : "\n");
    }

    /** One expression, on one line where it can be. */
    public static String print(Expr expression) {
        return new ManifoldPrinter(null, List.of(), 0).expr(expression, TOP);
    }

    /** One declaration, without comments. */
    public static String print(Decl declaration) {
        ManifoldPrinter printer = new ManifoldPrinter(null, List.of(), 0);
        printer.declaration(declaration);
        return printer.text();
    }

    /**
     * One declaration, with the comments that stand inside {@code within} in
     * {@code source}. {@code within} is the span of the declaration as it was
     * parsed; the printed one may differ from it.
     */
    public static String print(Decl declaration, String source, Span within) {
        String text = Normalizer.normalize(source, Normalizer.Form.NFC);
        List<Comments.Comment> inside = Comments.of(text).stream()
                .filter(comment -> comment.start() >= within.start() && comment.start() < within.end())
                .toList();
        ManifoldPrinter printer = new ManifoldPrinter(text, inside, 0);
        printer.declaration(declaration);
        printer.flushComments(Integer.MAX_VALUE);
        return printer.text();
    }

    /**
     * {@code source} with {@code old} replaced by {@code replacement}.
     *
     * <p>Only the span of {@code old} changes. Its comments are carried into
     * the new text; everything before and after stays untouched.
     */
    public static String replace(String source, Decl old, Decl replacement) {
        String text = Normalizer.normalize(source, Normalizer.Form.NFC);
        Span span = old.span();
        String printed = print(replacement, text, span);
        return text.substring(0, span.start()) + printed + text.substring(span.end());
    }

    // ---- Lines and comments -----------------------------------------------

    private String text() {
        StringBuilder all = new StringBuilder();
        for (int i = 0; i < lines.size(); i++) {
            if (i > 0) {
                all.append('\n');
            }
            all.append(lines.get(i));
        }
        return all.toString();
    }

    private void newLine() {
        current = new StringBuilder(INDENT.repeat(depth));
        lines.add(current);
    }

    private void append(String text) {
        if (current == null) {
            newLine();
        }
        current.append(text);
    }

    /**
     * Before an entry with this span: the comments in front of it. One that
     * stood on the line the previous entry ended goes behind that line again.
     */
    private void before(Span span) {
        if (span == null || span.start() < 0) {
            return;
        }
        flushComments(span.start());
    }

    private void after(Span span) {
        if (span == null || span.start() < 0 || lineStarts.length == 0) {
            return;
        }
        lastEndLine = lineOf(Math.max(span.start(), span.end() - 1));
        // A comment behind it goes behind it now, before the next line
        // starts: that next line may be one the tree keeps no place for.
        while (nextComment < comments.size() && current != null
                && lineOf(comments.get(nextComment).start()) == lastEndLine
                && comments.get(nextComment).start() >= span.end()) {
            current.append(' ').append(comments.get(nextComment++).text());
        }
    }

    private void flushComments(int upTo) {
        while (nextComment < comments.size() && comments.get(nextComment).start() < upTo) {
            Comments.Comment comment = comments.get(nextComment++);
            if (current != null && lineOf(comment.start()) == lastEndLine) {
                current.append(' ').append(comment.text());
            } else {
                newLine();
                current.append(comment.text());
            }
        }
    }

    private int lineOf(int offset) {
        int low = 0;
        int high = lineStarts.length - 1;
        while (low < high) {
            int mid = (low + high + 1) >>> 1;
            if (lineStarts[mid] <= offset) {
                low = mid;
            } else {
                high = mid - 1;
            }
        }
        return low;
    }

    private static int[] lineStarts(String text) {
        List<Integer> starts = new ArrayList<>();
        starts.add(0);
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                starts.add(i + 1);
            }
        }
        return starts.stream().mapToInt(Integer::intValue).toArray();
    }

    // ---- Declarations -----------------------------------------------------

    private void declaration(Decl declaration) {
        newLine();
        switch (declaration) {
            case Decl.Worker worker -> worker(worker);
            case Decl.Group group -> group(group);
            case Decl.Multiblock multiblock -> multiblock(multiblock);
            case Decl.Event event -> append("event " + name(event.name()) + typedParams(event.parameters()));
            case Decl.Display display -> display(display);
            case Decl.Store store -> store(store);
            case Decl.Stock stock -> append("stock " + expr(stock.amount(), TOP));
            case Decl.Recipe recipe -> recipe(recipe);
            case Decl.Fn fn -> fn(fn);
            case Decl.On on -> on(on);
            case Decl.Global global -> append("global " + name(global.name()) + " = " + expr(global.value(), TOP));
            case Decl.Const constant -> append("const " + name(constant.name()) + " = " + expr(constant.value(), TOP));
            case Decl.FilterTemplate template -> filterTemplate(template);
            case Decl.Invalid invalid -> throw new IllegalArgumentException(
                    "Eine Deklaration, die nicht gelesen werden konnte, lässt sich nicht drucken: "
                            + invalid.name());
        }
    }

    /** {@code name {}, the entries, and the closing brace on a line of its own. */
    private void open(String header) {
        append(header + " {");
        depth++;
    }

    private void close(Span span) {
        if (span != null && span.start() >= 0) {
            // Comments after the last entry still belong inside.
            flushComments(span.end() - 1);
        }
        depth--;
        newLine();
        append("}");
    }

    private void worker(Decl.Worker worker) {
        open("worker " + name(worker.name()));
        for (Decl.Worker.Entry entry : worker.entries()) {
            before(entry.span());
            newLine();
            append(switch (entry.kind()) {
                case FROM -> "from " + expr(entry.value(), TOP);
                case TO -> "to " + expr(entry.value(), TOP);
                case FILTER -> "filter " + expr(entry.value(), TOP);
                case MAINTAIN -> "maintain " + expr(entry.value(), TOP);
                case RATE -> "rate " + expr(entry.value(), TOP) + " per " + expr(entry.second(), TOP);
                case WHEN -> "when " + expr(entry.value(), TOP);
                case PRIORITY -> "priority " + expr(entry.value(), TOP);
                // The distribution is a word, and "priority" is one of them:
                // after strategy the parser reads it without backticks.
                case STRATEGY -> "strategy " + (entry.value() instanceof Expr.Name word
                        ? word.value() : expr(entry.value(), TOP));
                case OVERFLOW -> "overflow to " + expr(entry.value(), TOP);
            });
            after(entry.span());
        }
        close(worker.span());
    }

    private void group(Decl.Group group) {
        open("group " + name(group.name()));
        if (!group.members().isEmpty()) {
            before(group.members().getFirst().span());
            newLine();
            List<String> members = new ArrayList<>();
            for (Expr member : group.members()) {
                members.add(expr(member, TOP));
            }
            append("members " + String.join(", ", members));
            for (int i = group.members().size() - 1; i >= 0; i--) {
                Span placed = group.members().get(i).span();
                if (placed != null && placed.start() >= 0) {
                    after(placed);
                    break;
                }
            }
        }
        if (group.strategy() != null) {
            newLine();
            append("strategy " + group.strategy());
        }
        close(group.span());
    }

    private void multiblock(Decl.Multiblock multiblock) {
        open("multiblock " + name(multiblock.name()));
        if (!multiblock.devices().isEmpty()) {
            newLine();
            open("devices");
            for (String device : multiblock.devices()) {
                newLine();
                append(name(device));
            }
            depth--;
            newLine();
            append("}");
        }
        for (Decl.Fn fn : multiblock.functions()) {
            before(fn.span());
            newLine();
            fn(fn);
            after(fn.span());
        }
        close(multiblock.span());
    }

    private void display(Decl.Display display) {
        open("display " + name(display.name()));
        for (Decl.Display.Entry entry : display.entries()) {
            before(entry.span());
            newLine();
            append(displayEntry(entry));
            after(entry.span());
        }
        close(display.span());
    }

    private String displayEntry(Decl.Display.Entry entry) {
        String word = entry.kind().name().toLowerCase(java.util.Locale.ROOT);
        return switch (entry.kind()) {
            case TITLE -> "title " + string(entry.label());
            case SCALE, TEXT, ITEMS -> word + " " + expr(entry.value(), TOP);
            case ROW -> {
                if (entry.icon() != null) {
                    yield "row " + expr(entry.icon(), TOP)
                            + (entry.label() != null ? " " + string(entry.label()) : "")
                            + " " + expr(entry.value(), TOP);
                }
                yield "row " + string(entry.label()) + " " + expr(entry.value(), TOP);
            }
            case CHART -> "chart " + string(entry.label()) + " " + expr(entry.value(), TOP)
                    + (entry.every() != null ? " per " + expr(entry.every(), TOP) : "");
            default -> word + " " + string(entry.label()) + " " + expr(entry.value(), TOP);
        };
    }

    private void store(Decl.Store store) {
        open("store " + name(store.device()));
        if (store.priority() != 0) {
            newLine();
            append("priority " + store.priority());
        }
        if (store.filter() != null) {
            before(store.filter().span());
            newLine();
            append("filter " + expr(store.filter(), TOP));
            after(store.filter().span());
        }
        close(store.span());
    }

    private void recipe(Decl.Recipe recipe) {
        open("recipe " + name(recipe.name()) + " at " + name(recipe.device()));
        for (Decl.Recipe.Part part : recipe.inputs()) {
            recipePart("in", part);
        }
        for (Decl.Recipe.Part part : recipe.outputs()) {
            recipePart("out", part);
        }
        close(recipe.span());
    }

    private void recipePart(String word, Decl.Recipe.Part part) {
        before(part.span());
        newLine();
        append(word + " " + part.amount() + " " + expr(part.selection(), TOP));
        after(part.span());
    }

    private void filterTemplate(Decl.FilterTemplate template) {
        open("filter " + name(template.name()));
        for (Expr include : template.includes()) {
            before(include.span());
            newLine();
            append(expr(include, TOP));
            after(include.span());
        }
        for (Expr exclude : template.excludes()) {
            before(exclude.span());
            newLine();
            append("except " + expr(exclude, TOP));
            after(exclude.span());
        }
        close(template.span());
    }

    private void fn(Decl.Fn fn) {
        append("fn " + name(fn.name()) + typedParams(fn.parameters()) + " ");
        block(fn.body());
    }

    private void on(Decl.On on) {
        StringBuilder header = new StringBuilder("on " + name(on.name()));
        if (!on.devices().isEmpty()) {
            header.append(names(on.devices(), "[", "]"));
        }
        header.append(names(on.parameters(), "(", ")"));
        append(header + " ");
        block(on.body());
    }

    private String typedParams(List<Decl.Param> parameters) {
        List<String> parts = new ArrayList<>();
        for (Decl.Param parameter : parameters) {
            parts.add(name(parameter.name())
                    + (parameter.type() != null ? ": " + parameter.type() : ""));
        }
        return "(" + String.join(", ", parts) + ")";
    }

    private static String names(List<String> names, String open, String close) {
        List<String> parts = new ArrayList<>();
        for (String name : names) {
            parts.add(name(name));
        }
        return open + String.join(", ", parts) + close;
    }

    // ---- Statements -------------------------------------------------------

    private void block(Block block) {
        append("{");
        depth++;
        for (Stmt statement : block.statements()) {
            before(statement.span());
            newLine();
            statement(statement);
            after(statement.span());
        }
        if (block.span() != null && block.span().start() >= 0) {
            flushComments(block.span().end() - 1);
        }
        depth--;
        newLine();
        append("}");
    }

    private void statement(Stmt statement) {
        switch (statement) {
            case Stmt.Let let -> append("let " + name(let.name()) + " = " + expr(let.value(), TOP));
            case Stmt.Assign assign -> append(expr(assign.target(), TOP) + " = " + expr(assign.value(), TOP));
            case Stmt.If branch -> ifStatement(branch);
            case Stmt.For loop -> {
                append("for " + name(loop.variable()) + " in " + expr(loop.iterable(), TOP) + " ");
                block(loop.body());
            }
            case Stmt.While loop -> {
                append("while " + expr(loop.condition(), TOP) + " ");
                block(loop.body());
            }
            case Stmt.Return ret -> append(ret.value() == null ? "return" : "return " + expr(ret.value(), TOP));
            case Stmt.Break ignored -> append("break");
            case Stmt.Continue ignored -> append("continue");
            case Stmt.Move move -> append(move(move.amount(), move.from(), move.to()));
            case Stmt.Emit emit -> append("emit " + name(emit.eventName()) + arguments(emit.arguments()));
            case Stmt.Sleep sleep -> append("sleep " + expr(sleep.duration(), TOP));
            case Stmt.ExprStmt expression -> append(expr(expression.expr(), TOP));
            case Stmt.Invalid invalid -> throw new IllegalArgumentException(
                    "Eine Anweisung, die nicht gelesen werden konnte, lässt sich nicht drucken.");
        }
    }

    private void ifStatement(Stmt.If branch) {
        append("if " + expr(branch.condition(), TOP) + " ");
        block(branch.thenBody());
        if (branch.elseIf() != null) {
            append(" else ");
            ifStatement(branch.elseIf());
        } else if (branch.elseBlock() != null) {
            append(" else ");
            block(branch.elseBlock());
        }
    }

    // ---- Expressions ------------------------------------------------------

    private String expr(Expr expr, int place) {
        String text = exprText(expr);
        return levelOf(expr) < place ? "(" + text + ")" : text;
    }

    private static int levelOf(Expr expr) {
        return switch (expr) {
            case Expr.Await ignored -> TOP;
            case Expr.Lambda ignored -> TOP;
            case Expr.Range ignored -> RANGE;
            case Expr.Binary binary -> switch (binary.op()) {
                case OR -> OR;
                case AND -> AND;
                case EQ, NEQ, LT, LTE, GT, GTE -> COMPARISON;
                case ADD, SUB -> ADDITIVE;
                case MUL, DIV, MOD -> MULTIPLICATIVE;
            };
            case Expr.Unary ignored -> UNARY;
            case Expr.Amount ignored -> OPEN_POSTFIX;
            case Expr.Except ignored -> OPEN_POSTFIX;
            case Expr.Move ignored -> OPEN_POSTFIX;
            default -> POSTFIX;
        };
    }

    private String exprText(Expr expr) {
        return switch (expr) {
            case Expr.IntLit literal -> Long.toString(literal.value());
            case Expr.FloatLit literal -> floating(literal.value());
            case Expr.StringLit literal -> string(literal.value());
            case Expr.BoolLit literal -> literal.value() ? "true" : "false";
            case Expr.DurationLit literal -> literal.written();
            case Expr.ListLit list -> {
                List<String> entries = new ArrayList<>();
                for (Expr entry : list.entries()) {
                    entries.add(expr(entry, TOP));
                }
                yield "[" + String.join(", ", entries) + "]";
            }
            case Expr.Selector selector -> selector(selector);
            case Expr.Condition condition -> expr(condition.base(), POSTFIX) + " " + condition(condition);
            case Expr.Except except -> {
                StringBuilder text = new StringBuilder(expr(except.base(), POSTFIX));
                for (Expr exclusion : except.exclusions()) {
                    // The exclusion reads on as far as it can: another except
                    // behind it would belong to it, so a nested one is closed off.
                    text.append(" except ").append(expr(exclusion, POSTFIX));
                }
                yield text.toString();
            }
            case Expr.Amount amount -> amount.count() == null
                    ? expr(amount.selection(), OPEN_POSTFIX)
                    : amount.count() + " " + expr(amount.selection(), OPEN_POSTFIX);
            case Expr.Range range -> expr(range.from(), OR) + ".." + expr(range.to(), OR);
            case Expr.Move move -> move(move.amount(), move.from(), move.to());
            case Expr.Name name -> name(name.value());
            case Expr.Builtin builtin -> builtin.kind().name().toLowerCase(java.util.Locale.ROOT);
            case Expr.It ignored -> "it";
            case Expr.NamePattern pattern -> pattern.pattern();
            case Expr.Member member -> expr(member.target(), POSTFIX) + "." + member.name();
            case Expr.Call call -> expr(call.callee(), POSTFIX) + arguments(call.arguments());
            case Expr.Binary binary -> binary(binary);
            case Expr.Unary unary -> unary(unary);
            case Expr.Await await -> await(await);
            case Expr.Lambda lambda -> name(lambda.parameter()) + " => " + expr(lambda.body(), TOP);
            case Expr.Invalid ignored -> throw new IllegalArgumentException(
                    "Ein Ausdruck, der nicht gelesen werden konnte, lässt sich nicht drucken.");
        };
    }

    private String binary(Expr.Binary binary) {
        int level = levelOf(binary);
        // Left to right: the left operand may bind as loosely as the
        // operator itself, the right one must bind tighter. Comparisons do
        // not chain at all, so both sides must bind tighter.
        int left = level == COMPARISON ? level + 1 : level;
        return expr(binary.left(), left) + " " + binary.op().written() + " "
                + expr(binary.right(), level + 1);
    }

    private String unary(Expr.Unary unary) {
        String operand = expr(unary.operand(), UNARY);
        if (unary.operand() instanceof Expr.Unary) {
            // "--x" or "!!x" would be read as something else, or not at all.
            operand = "(" + operand + ")";
        }
        return (unary.op() == Expr.Unary.Op.NOT ? "!" : "-") + operand;
    }

    private String await(Expr.Await await) {
        StringBuilder text = new StringBuilder("await " + name(await.eventName()));
        if (!await.devices().isEmpty()) {
            text.append(names(await.devices(), "[", "]"));
        }
        if (await.where() != null) {
            text.append(" where ").append(expr(await.where(), OR));
        }
        if (await.timeout() != null) {
            text.append(" timeout ").append(expr(await.timeout(), OR));
            if (await.elseBody() != null) {
                ManifoldPrinter inner = new ManifoldPrinter(null, List.of(), depth);
                inner.current = new StringBuilder();
                inner.lines.add(inner.current);
                inner.block(await.elseBody());
                text.append(" else ").append(inner.text());
            }
        }
        return text.toString();
    }

    private String move(Expr amount, Expr from, Expr to) {
        StringBuilder text = new StringBuilder("move ").append(expr(amount, TOP));
        if (from != null) {
            text.append(" from ").append(expr(from, POSTFIX));
        }
        return text.append(" to ").append(expr(to, POSTFIX)).toString();
    }

    private String arguments(List<Expr.Argument> arguments) {
        List<String> parts = new ArrayList<>();
        for (Expr.Argument argument : arguments) {
            String value = expr(argument.value(), TOP);
            parts.add(argument.isNamed() ? argument.name() + ": " + value : value);
        }
        return "(" + String.join(", ", parts) + ")";
    }

    private static String selector(Expr.Selector selector) {
        return switch (selector.kind()) {
            case POWER -> "power";
            case ALL -> "all";
            default -> {
                if (!selector.hasNamespace()) {
                    yield selector.prefix() + ":" + selector.path();
                }
                // The slash is how people write it. Where the parser would not
                // split at it — a namespace with a wildcard — the colon form is
                // the unambiguous one.
                boolean slashSplits = !selector.namespace().startsWith("*")
                        || selector.kind() == Expr.Selector.Kind.TAG
                        || selector.kind() == Expr.Selector.Kind.FLUIDTAG;
                yield selector.prefix() + ":" + selector.namespace()
                        + (slashSplits ? "/" : ":") + selector.path();
            }
        };
    }

    private static String condition(Expr.Condition condition) {
        return switch (condition.kind()) {
            case ENCHANTED -> condition.id() == null ? "enchanted" : "enchanted:" + condition.id();
            case POTION -> "potion:" + condition.id();
            case COMPONENT -> "component:" + condition.id();
            case NAMED -> condition.text() == null ? "named" : "named " + string(condition.text());
            case DAMAGED -> condition.percent() == null ? "damaged"
                    : "damaged " + (condition.above() ? ">" : "<") + " "
                            + floatingOrWhole(condition.percent()) + "%";
        };
    }

    // ---- Words ------------------------------------------------------------

    /** A name, in backticks where the lexer would read something else. */
    public static String name(String name) {
        if (PLAIN_NAME.matcher(name).matches() && !TokenType.isKeyword(name)) {
            return name;
        }
        return "`" + name + "`";
    }

    private static String string(String text) {
        return "\"" + text + "\"";
    }

    private static String floating(double value) {
        String text = BigDecimal.valueOf(value).toPlainString();
        return text.indexOf('.') >= 0 ? text : text + ".0";
    }

    private static String floatingOrWhole(double value) {
        return value == Math.rint(value) && !Double.isInfinite(value)
                ? Long.toString((long) value) : floating(value);
    }
}
