package dev.devpanda.factorynetwork.lang.graph;

import dev.devpanda.factorynetwork.lang.Span;
import dev.devpanda.factorynetwork.lang.ast.Decl;
import dev.devpanda.factorynetwork.lang.ast.Expr;
import dev.devpanda.factorynetwork.lang.ast.Program;
import dev.devpanda.factorynetwork.lang.print.ManifoldPrinter;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The factory level of the node editor: one node per declaration, one per
 * device, and the wires between them.
 *
 * <p><b>Built from the tree, never stored.</b> The program is text; this is
 * a view of it. Every node keeps the declaration it stands for, every row the
 * place of its value in the text, so that a change in the graph goes back
 * into exactly that place ({@link GraphEdit}).
 *
 * <p>Pin ids and row labels are words of the language ({@code from},
 * {@code filter}), not sentences: the client translates them. That keeps
 * this class free of anything Minecraft and testable on its own.
 */
public record FactoryGraph(List<Node> nodes, List<Wire> wires) {

    public enum Kind {
        DEVICE, BUILTIN, PATTERN, WORKER, GROUP, STORE, RECIPE, STOCK, DISPLAY, FILTER,
        GLOBAL, CONST, EVENT, FN, ON, MULTIBLOCK
    }

    /**
     * A line of a node: a field and what it holds, as written in the program.
     *
     * @param line  the whole entry in the text, for removing it; {@code null}
     *              where the row is not an entry of its own
     * @param edit  the value's place in the text, for replacing it;
     *              {@code null} where the value cannot be typed over
     */
    public record Row(String label, String value, Span line, Span edit) {

        public Row(String label, String value) {
            this(label, value, null, null);
        }
    }

    /**
     * @param key         stable across edits: the kind and the name, not the
     *                    line. The layout block remembers positions by it.
     * @param declaration what the node stands for, or {@code null} for a
     *                    device, which has no declaration
     */
    public record Node(String key, Kind kind, String title, List<Row> rows,
                       List<String> inputs, List<String> outputs, Decl declaration) {

        public Span span() {
            return declaration == null ? null : declaration.span();
        }

        /** The name the program uses for it: the device's or the declaration's. */
        public String name() {
            return declaration == null ? title : declaration.name();
        }
    }

    public record Wire(String from, String fromPin, String to, String toPin) {
    }

    public Node node(String key) {
        for (Node node : nodes) {
            if (node.key().equals(key)) {
                return node;
            }
        }
        return null;
    }

    public static FactoryGraph of(Program program) {
        return of(program, "", List.of());
    }

    /**
     * @param source  the text the program was read from, for the places of
     *                values that the tree does not keep
     * @param devices connectors the network has; each gets a node even when
     *                nothing in the program names it yet, so it can be wired
     */
    public static FactoryGraph of(Program program, String source, Collection<String> devices) {
        return new Builder(program, Normalizer.normalize(source, Normalizer.Form.NFC), devices).build();
    }

    // ---- Building ---------------------------------------------------------

    private static final class Builder {

        private final Program program;
        private final String source;
        private final Collection<String> devices;
        private final Map<String, Node> nodes = new LinkedHashMap<>();
        private final List<Wire> wires = new ArrayList<>();
        private final Set<String> groups = new HashSet<>();
        private final Map<String, Integer> seen = new HashMap<>();

        Builder(Program program, String source, Collection<String> devices) {
            this.program = program;
            this.source = source;
            this.devices = devices;
            for (Decl declaration : program.declarations()) {
                if (declaration instanceof Decl.Group group) {
                    groups.add(group.name());
                }
            }
        }

        FactoryGraph build() {
            for (Decl declaration : program.declarations()) {
                declaration(declaration);
            }
            for (String device : devices) {
                device(device);
            }
            return new FactoryGraph(List.copyOf(nodes.values()), List.copyOf(wires));
        }

        private void declaration(Decl declaration) {
            switch (declaration) {
                case Decl.Worker worker -> worker(worker);
                case Decl.Group group -> group(group);
                case Decl.Store store -> {
                    List<Row> rows = new ArrayList<>();
                    rows.add(wordRow(store, "priority", Long.toString(store.priority())));
                    if (store.filter() != null) {
                        rows.addAll(amountRows("filter", store.filter(), store.filter().span()));
                    }
                    String key = add(Kind.STORE, store.device(), store.device(), rows,
                            List.of("device"), List.of(), store);
                    wire(device(store.device()), "out", key, "device");
                }
                case Decl.Recipe recipe -> {
                    List<Row> rows = new ArrayList<>();
                    for (Decl.Recipe.Part part : recipe.inputs()) {
                        rows.add(keywordRow("in", part.amount() + " " + ManifoldPrinter.print(part.selection()),
                                part.span()));
                    }
                    for (Decl.Recipe.Part part : recipe.outputs()) {
                        rows.add(keywordRow("out", part.amount() + " " + ManifoldPrinter.print(part.selection()),
                                part.span()));
                    }
                    String key = add(Kind.RECIPE, recipe.name(), recipe.name(), rows, List.of(),
                            List.of("at"), recipe);
                    wire(key, "at", device(recipe.device()), "in");
                }
                case Decl.Stock stock -> add(Kind.STOCK, ManifoldPrinter.print(stock.amount()),
                        ManifoldPrinter.print(stock.amount()),
                        amountRows("stock", stock.amount(), null),
                        List.of(), List.of(), stock);
                case Decl.Display display -> {
                    List<Row> rows = new ArrayList<>();
                    for (Decl.Display.Entry entry : display.entries()) {
                        rows.add(displayRow(entry));
                    }
                    add(Kind.DISPLAY, display.name(), display.name(), rows, List.of(), List.of(), display);
                }
                case Decl.FilterTemplate template -> {
                    List<Row> rows = new ArrayList<>();
                    for (Expr include : template.includes()) {
                        rows.addAll(amountRows("", include, include.span()));
                    }
                    for (Expr exclude : template.excludes()) {
                        rows.add(new Row("except", ManifoldPrinter.print(exclude),
                                lineOf(exclude.span()), exclude.span()));
                    }
                    add(Kind.FILTER, template.name(), template.name(), rows, List.of(), List.of(), template);
                }
                case Decl.Global global -> add(Kind.GLOBAL, global.name(), global.name(),
                        List.of(new Row("=", ManifoldPrinter.print(global.value()), null, global.value().span())),
                        List.of(), List.of(), global);
                case Decl.Const constant -> add(Kind.CONST, constant.name(), constant.name(),
                        List.of(new Row("=", ManifoldPrinter.print(constant.value()), null,
                                constant.value().span())),
                        List.of(), List.of(), constant);
                case Decl.Event event -> {
                    List<Row> rows = new ArrayList<>();
                    for (Decl.Param parameter : event.parameters()) {
                        rows.add(new Row(parameter.name(), parameter.type() == null ? "" : parameter.type()));
                    }
                    add(Kind.EVENT, event.name(), event.name(), rows, List.of(), List.of(), event);
                }
                case Decl.Fn fn -> add(Kind.FN, fn.name(), fn.name() + "(" + parameterList(fn.parameters()) + ")",
                        List.of(new Row("statements", Integer.toString(fn.body().statements().size()))),
                        List.of(), List.of(), fn);
                case Decl.On on -> {
                    String key = add(Kind.ON, on.name(), on.name() + "(" + String.join(", ", on.parameters()) + ")",
                            List.of(new Row("statements", Integer.toString(on.body().statements().size()))),
                            List.of("listen"), List.of(), on);
                    for (String device : on.devices()) {
                        wire(device(device), "out", key, "listen");
                    }
                }
                case Decl.Multiblock multiblock -> {
                    List<Row> rows = new ArrayList<>();
                    rows.add(new Row("devices", String.join(", ", multiblock.devices())));
                    for (Decl.Fn fn : multiblock.functions()) {
                        rows.add(new Row("fn", fn.name() + "(" + parameterList(fn.parameters()) + ")"));
                    }
                    add(Kind.MULTIBLOCK, multiblock.name(), multiblock.name(), rows, List.of(), List.of(),
                            multiblock);
                }
                case Decl.Invalid ignored -> {
                    // Text that does not read: it has no node until it does.
                }
            }
        }

        private void worker(Decl.Worker worker) {
            List<Row> rows = new ArrayList<>();
            boolean overflow = false;
            for (Decl.Worker.Entry entry : worker.entries()) {
                switch (entry.kind()) {
                    case FROM, TO -> {
                    }
                    case OVERFLOW -> overflow = true;
                    case RATE -> rows.add(new Row("rate", ManifoldPrinter.print(entry.value())
                            + " per " + ManifoldPrinter.print(entry.second()), entry.span(),
                            new Span(entry.value().span().start(), entry.span().end(), 0, 0)));
                    default -> rows.add(new Row(entry.kind().name().toLowerCase(Locale.ROOT),
                            ManifoldPrinter.print(entry.value()), entry.span(), entry.value().span()));
                }
            }
            String key = add(Kind.WORKER, worker.name(), worker.name(), rows, List.of("from"),
                    overflow ? List.of("to", "overflow") : List.of("to"), worker);
            for (Decl.Worker.Entry entry : worker.entries()) {
                switch (entry.kind()) {
                    case FROM -> wire(target(entry.value()), "out", key, "from");
                    case TO -> wire(key, "to", target(entry.value()), "in");
                    case OVERFLOW -> wire(key, "overflow", target(entry.value()), "in");
                    default -> {
                    }
                }
            }
        }

        private void group(Decl.Group group) {
            String key = add(Kind.GROUP, group.name(), group.name(),
                    group.strategy() == null ? List.of() : List.of(wordRow(group, "strategy", group.strategy())),
                    List.of("members", "in"), List.of("out"), group);
            // A group is a device of its own in the graph: what names it is
            // wired to it, and the group to what it stands in for.
            for (Expr member : group.members()) {
                String source = switch (member) {
                    case Expr.Name name -> device(name.value());
                    case Expr.NamePattern pattern -> ensure(Kind.PATTERN, pattern.pattern(),
                            List.of(), List.of("out"));
                    default -> null;
                };
                wire(source, "out", key, "members");
            }
        }

        /** A display row: everything after the keyword can be typed over. */
        private Row displayRow(Decl.Display.Entry entry) {
            String word = entry.kind().name().toLowerCase(Locale.ROOT);
            String value = entry.value() == null ? "" : ManifoldPrinter.print(entry.value());
            String label = entry.label() == null ? "" : "\"" + entry.label() + "\" ";
            String icon = entry.icon() == null ? "" : ManifoldPrinter.print(entry.icon()) + " ";
            String every = entry.every() == null ? "" : " per " + ManifoldPrinter.print(entry.every());
            return keywordRow(word, (icon + label + value + every).strip(), entry.span());
        }

        /**
         * A row for a line the tree keeps no span for ({@code priority 5} in a
         * store, {@code strategy x} in a group): the line is found in the text.
         */
        private Row wordRow(Decl declaration, String word, String value) {
            if (!source.isEmpty()) {
                java.util.regex.Matcher matcher = java.util.regex.Pattern
                        .compile("(?m)^[ \\t]*(" + word + "\\b[^\\n]*?)[ \\t]*(//.*)?$")
                        .matcher(source);
                matcher.region(declaration.span().start(), declaration.span().end());
                if (matcher.find()) {
                    return keywordRow(word, value, new Span(matcher.start(1), matcher.end(1), 0, 0));
                }
            }
            return new Row(word, value);
        }

        /** A row whose entry starts with a keyword; the value is what follows it. */
        private Row keywordRow(String word, String value, Span entry) {
            int start = entry.start() + word.length();
            while (start < entry.end() && start < source.length() && source.charAt(start) == ' ') {
                start++;
            }
            Span edit = source.isEmpty() ? null : new Span(start, entry.end(), 0, 0);
            return new Row(word, value, lineOf(entry), edit);
        }

        private Row valueRow(String label, Expr value, Span line) {
            return new Row(label, ManifoldPrinter.print(value), lineOf(line), value.span());
        }

        /**
         * A value such as {@code 64 item:iron_ingot} as two fields under each
         * other, the amount and the item, each edited on its own; any other
         * value as one field.
         */
        private List<Row> amountRows(String label, Expr value, Span line) {
            if (value instanceof Expr.Amount amount && amount.count() != null && !source.isEmpty()) {
                int start = amount.span().start();
                int end = start;
                while (end < amount.selection().span().start() && end < source.length()
                        && !Character.isWhitespace(source.charAt(end))) {
                    end++;
                }
                Span lineSpan = line == null ? null : lineOf(line);
                return List.of(
                        new Row("amount", source.substring(start, end), lineSpan, new Span(start, end, 0, 0)),
                        new Row("item", ManifoldPrinter.print(amount.selection()), lineSpan,
                                amount.selection().span()));
            }
            return List.of(line == null
                    ? new Row(label, ManifoldPrinter.print(value), null, value.span())
                    : valueRow(label, value, line));
        }

        /** The entry including a leading keyword ({@code except}, {@code filter}) on its line. */
        private Span lineOf(Span span) {
            if (source.isEmpty()) {
                return span;
            }
            int lineStart = source.lastIndexOf('\n', span.start() - 1) + 1;
            int start = lineStart;
            while (start < span.start() && (source.charAt(start) == ' ' || source.charAt(start) == '\t')) {
                start++;
            }
            return new Span(start, span.end(), span.line(), span.column());
        }

        /** The node a worker's target stands for. */
        private String target(Expr expr) {
            return switch (expr) {
                case Expr.Name name -> device(name.value());
                case Expr.Builtin builtin -> ensure(Kind.BUILTIN,
                        builtin.kind().name().toLowerCase(Locale.ROOT), List.of("in"), List.of("out"));
                // brecher_1.slots(2..3): the device is the one at the root.
                case Expr.Member member -> target(member.target());
                case Expr.Call call -> target(call.callee());
                default -> null;
            };
        }

        /** The node for a name: the group if it is one, else the device. */
        private String device(String name) {
            if (groups.contains(name)) {
                return key(Kind.GROUP, name);
            }
            return ensure(Kind.DEVICE, name, List.of("in"), List.of("out"));
        }

        private String ensure(Kind kind, String name, List<String> inputs, List<String> outputs) {
            String key = key(kind, name);
            nodes.putIfAbsent(key, new Node(key, kind, name, List.of(), inputs, outputs, null));
            return key;
        }

        /** The key comes from the name, what the box says from the title. */
        private String add(Kind kind, String name, String title, List<Row> rows, List<String> inputs,
                           List<String> outputs, Decl declaration) {
            String key = key(kind, name);
            // Two on blocks for the same event are allowed; their keys must
            // still differ, and must stay the same across edits elsewhere.
            int count = seen.merge(key, 1, Integer::sum);
            if (count > 1) {
                key = key + "#" + count;
            }
            nodes.put(key, new Node(key, kind, title, List.copyOf(rows), inputs, outputs, declaration));
            return key;
        }

        private void wire(String from, String fromPin, String to, String toPin) {
            if (from != null && to != null) {
                wires.add(new Wire(from, fromPin, to, toPin));
            }
        }

        private static String parameterList(List<Decl.Param> parameters) {
            List<String> parts = new ArrayList<>();
            for (Decl.Param parameter : parameters) {
                parts.add(parameter.type() == null ? parameter.name()
                        : parameter.name() + ": " + parameter.type());
            }
            return String.join(", ", parts);
        }
    }

    /** The key of a node: its kind and its name, with no blanks in it. */
    public static String key(Kind kind, String name) {
        return kind.name().toLowerCase(Locale.ROOT) + ":" + name.replace(" ", "%20");
    }
}
