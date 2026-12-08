package dev.devpanda.factorynetwork.lang.graph;

import dev.devpanda.factorynetwork.lang.Span;
import dev.devpanda.factorynetwork.lang.ast.Decl;
import dev.devpanda.factorynetwork.lang.ast.Expr;
import dev.devpanda.factorynetwork.lang.ast.Program;
import dev.devpanda.factorynetwork.lang.print.ManifoldPrinter;

import java.util.ArrayList;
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
 * a view of it. Every node keeps the span of the declaration it stands for,
 * so that a change in the graph can go back into exactly that place.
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

    /** A line of a node: a field and what it holds, as written in the program. */
    public record Row(String label, String value) {
    }

    /**
     * @param key     stable across edits: the kind and the name, not the line.
     *                The layout block remembers positions by it.
     * @param span    the declaration in the text, or {@code null} for a
     *                device, which has no declaration
     */
    public record Node(String key, Kind kind, String title, List<Row> rows,
                       List<String> inputs, List<String> outputs, Span span) {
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
        return new Builder(program).build();
    }

    // ---- Building ---------------------------------------------------------

    private static final class Builder {

        private final Program program;
        private final Map<String, Node> nodes = new LinkedHashMap<>();
        private final List<Wire> wires = new ArrayList<>();
        private final Set<String> groups = new HashSet<>();
        private final Map<String, Integer> seen = new HashMap<>();

        Builder(Program program) {
            this.program = program;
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
            return new FactoryGraph(List.copyOf(nodes.values()), List.copyOf(wires));
        }

        private void declaration(Decl declaration) {
            switch (declaration) {
                case Decl.Worker worker -> worker(worker);
                case Decl.Group group -> group(group);
                case Decl.Store store -> {
                    List<Row> rows = new ArrayList<>();
                    rows.add(row("priority", Long.toString(store.priority())));
                    if (store.filter() != null) {
                        rows.add(row("filter", ManifoldPrinter.print(store.filter())));
                    }
                    String key = add(Kind.STORE, store.device(), rows,
                            List.of("device"), List.of(), store.span());
                    wire(device(store.device()), "out", key, "device");
                }
                case Decl.Recipe recipe -> {
                    List<Row> rows = new ArrayList<>();
                    for (Decl.Recipe.Part part : recipe.inputs()) {
                        rows.add(row("in", part.amount() + " " + ManifoldPrinter.print(part.selection())));
                    }
                    for (Decl.Recipe.Part part : recipe.outputs()) {
                        rows.add(row("out", part.amount() + " " + ManifoldPrinter.print(part.selection())));
                    }
                    String key = add(Kind.RECIPE, recipe.name(), rows, List.of(), List.of("at"),
                            recipe.span());
                    wire(key, "at", device(recipe.device()), "in");
                }
                case Decl.Stock stock -> add(Kind.STOCK, ManifoldPrinter.print(stock.amount()),
                        List.of(row("stock", ManifoldPrinter.print(stock.amount()))),
                        List.of(), List.of(), stock.span());
                case Decl.Display display -> {
                    List<Row> rows = new ArrayList<>();
                    for (Decl.Display.Entry entry : display.entries()) {
                        rows.add(displayRow(entry));
                    }
                    add(Kind.DISPLAY, display.name(), rows, List.of(), List.of(), display.span());
                }
                case Decl.FilterTemplate template -> {
                    List<Row> rows = new ArrayList<>();
                    for (Expr include : template.includes()) {
                        rows.add(row("", ManifoldPrinter.print(include)));
                    }
                    for (Expr exclude : template.excludes()) {
                        rows.add(row("except", ManifoldPrinter.print(exclude)));
                    }
                    add(Kind.FILTER, template.name(), rows, List.of(), List.of(), template.span());
                }
                case Decl.Global global -> add(Kind.GLOBAL, global.name(),
                        List.of(row("=", ManifoldPrinter.print(global.value()))),
                        List.of(), List.of(), global.span());
                case Decl.Const constant -> add(Kind.CONST, constant.name(),
                        List.of(row("=", ManifoldPrinter.print(constant.value()))),
                        List.of(), List.of(), constant.span());
                case Decl.Event event -> {
                    List<Row> rows = new ArrayList<>();
                    for (Decl.Param parameter : event.parameters()) {
                        rows.add(row(parameter.name(), parameter.type() == null ? "" : parameter.type()));
                    }
                    add(Kind.EVENT, event.name(), rows, List.of(), List.of(), event.span());
                }
                case Decl.Fn fn -> add(Kind.FN, fn.name(), fn.name() + "(" + parameterList(fn.parameters()) + ")",
                        List.of(row("statements", Integer.toString(fn.body().statements().size()))),
                        List.of(), List.of(), fn.span());
                case Decl.On on -> {
                    String key = add(Kind.ON, on.name(), on.name() + "(" + String.join(", ", on.parameters()) + ")",
                            List.of(row("statements", Integer.toString(on.body().statements().size()))),
                            on.devices().isEmpty() ? List.of() : List.of("listen"), List.of(),
                            on.span());
                    for (String device : on.devices()) {
                        wire(device(device), "out", key, "listen");
                    }
                }
                case Decl.Multiblock multiblock -> {
                    List<Row> rows = new ArrayList<>();
                    rows.add(row("devices", String.join(", ", multiblock.devices())));
                    for (Decl.Fn fn : multiblock.functions()) {
                        rows.add(row("fn", fn.name() + "(" + parameterList(fn.parameters()) + ")"));
                    }
                    add(Kind.MULTIBLOCK, multiblock.name(), rows, List.of(), List.of(),
                            multiblock.span());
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
                    case RATE -> rows.add(row("rate", ManifoldPrinter.print(entry.value())
                            + " per " + ManifoldPrinter.print(entry.second())));
                    default -> rows.add(row(entry.kind().name().toLowerCase(Locale.ROOT),
                            ManifoldPrinter.print(entry.value())));
                }
            }
            String key = add(Kind.WORKER, worker.name(), rows, List.of("from"),
                    overflow ? List.of("to", "overflow") : List.of("to"), worker.span());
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
            String key = add(Kind.GROUP, group.name(),
                    group.strategy() == null ? List.of() : List.of(row("strategy", group.strategy())),
                    List.of("members", "in"), List.of("out"), group.span());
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

        private Row displayRow(Decl.Display.Entry entry) {
            String word = entry.kind().name().toLowerCase(Locale.ROOT);
            String value = entry.value() == null ? "" : ManifoldPrinter.print(entry.value());
            String label = entry.label() == null ? "" : "\"" + entry.label() + "\" ";
            String icon = entry.icon() == null ? "" : ManifoldPrinter.print(entry.icon()) + " ";
            return row(word, (icon + label + value).strip());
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

        private String add(Kind kind, String name, List<Row> rows, List<String> inputs,
                           List<String> outputs, Span span) {
            return add(kind, name, name, rows, inputs, outputs, span);
        }

        /** The key comes from the name, what the box says from the title. */
        private String add(Kind kind, String name, String title, List<Row> rows, List<String> inputs,
                           List<String> outputs, Span span) {
            String key = key(kind, name);
            // Two on blocks for the same event are allowed; their keys must
            // still differ, and must stay the same across edits elsewhere.
            int count = seen.merge(key, 1, Integer::sum);
            if (count > 1) {
                key = key + "#" + count;
            }
            List<Row> kept = new ArrayList<>();
            for (Row row : rows) {
                if (row != null) {
                    kept.add(row);
                }
            }
            nodes.put(key, new Node(key, kind, title, List.copyOf(kept), inputs, outputs, span));
            return key;
        }

        private void wire(String from, String fromPin, String to, String toPin) {
            if (from != null && to != null) {
                wires.add(new Wire(from, fromPin, to, toPin));
            }
        }

        private static Row row(String label, String value) {
            return new Row(label, value);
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
