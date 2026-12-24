package dev.devpanda.factorynetwork.runtime;

import dev.devpanda.factorynetwork.lang.Msg;
import dev.devpanda.factorynetwork.block.entity.DisplayLine;
import dev.devpanda.factorynetwork.platform.Names;
import dev.devpanda.factorynetwork.lang.ast.Decl;
import dev.devpanda.factorynetwork.lang.ast.Expr;
import dev.devpanda.factorynetwork.network.FactoryGraph;
import dev.devpanda.factorynetwork.network.NetworkStorage;
import net.minecraft.world.item.Item;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Evaluates what a display shows.
 *
 * <p><b>A display reads values and does arithmetic on them — nothing more.</b>
 * Readable are a stock level, a redstone signal, a worker state, a global
 * value. Those may be computed with and compared. Anything not listed here
 * the display reports instead of guessing: no calls, no loops, no
 * assignments. This is not an interpreter.
 *
 * <p>The arithmetic is necessary, not a convenience. A progress bar without a
 * stated upper bound is a guess — {@code storage.count(item:coal) / 640.0}
 * says what the bar refers to, and only the user knows that. Without the
 * division the bar stayed empty while the docs explained why the dot in
 * {@code 640.0} was so important.
 *
 * <p>The boundary stays the same as for {@code when}: only what the system
 * can observe appears here. A wall quickly holds thirty displays, and none
 * of them may start a program.
 */
public final class DisplayValues {

    /**
     * A fully evaluated entry, as it is shown.
     *
     * @param icon the item drawn in front of the line, or {@code null}
     * @param grid the cells of an {@code items} grid, empty otherwise
     */
    public record Line(Decl.Display.Entry.Kind kind, String label, String value, double fraction,
                       boolean flag, Item icon, List<DisplayLine.Cell> grid) {

        public Line(Decl.Display.Entry.Kind kind, String label, String value, double fraction,
                    boolean flag) {
            this(kind, label, value, fraction, flag, null, List.of());
        }

        public static Line text(Decl.Display.Entry.Kind kind, String label, String value) {
            return new Line(kind, label, value, 0, false);
        }

        static Line withIcon(Decl.Display.Entry.Kind kind, String label, String value,
                             Item icon) {
            return new Line(kind, label, value, 0, false, icon, List.of());
        }
    }

    /**
     * One entry of a stock listing.
     *
     * @param item the item behind it, or {@code null} for a fluid — a fluid
     *             has no item whose icon could stand there
     */
    private record Stock(java.util.function.Supplier<String> naming, long amount, Item item) {

        /** Asked only for the few entries that are shown, not for the whole store. */
        String name() {
            return naming.get();
        }
    }

    private final FactoryGraph graph;
    private final NetworkStorage storage;
    private final WorkerRuntime runtime;

    /**
     * The network's global values, or empty.
     *
     * <p><b>A global value is exactly what is stated above: a value one
     * names.</b> It costs no computation, only a lookup in a map — which is
     * why it belongs here, while {@code storage.count(…) / 640.0} still does
     * not.
     */
    private final java.util.Map<String, Value> globals;

    /**
     * The world, for reading redstone — or {@code null}.
     *
     * <p>Reading a signal is a look at the neighbouring blocks, nothing more.
     * Without a world, {@code redstone()} stays unanswered instead of
     * guessing: a display that claims "0" where it could not look sends the
     * player to the wrong machine.
     */
    private final net.minecraft.world.level.Level level;
    /** The stores of every kind, for counts that are not items; null in tests without them. */
    private dev.devpanda.factorynetwork.network.NetworkStores stores;

    public DisplayValues(FactoryGraph graph, NetworkStorage storage, WorkerRuntime runtime) {
        this(graph, storage, runtime, java.util.Map.of(), null);
    }

    public DisplayValues(FactoryGraph graph, NetworkStorage storage, WorkerRuntime runtime,
                         java.util.Map<String, Value> globals) {
        this(graph, storage, runtime, globals, null);
    }

    public DisplayValues(FactoryGraph graph, NetworkStorage storage, WorkerRuntime runtime,
                         java.util.Map<String, Value> globals,
                         net.minecraft.world.level.Level level) {
        this.graph = graph;
        this.storage = storage;
        this.runtime = runtime;
        this.globals = globals == null ? java.util.Map.of() : globals;
        this.level = level;
    }

    /**
     * How many entries a listing shows at most.
     *
     * <p>A panel holds six lines, a wall more — how many, only the client
     * that draws it knows. Eight is the number that fits a two-row wall
     * evenly and is honestly cut off on a single panel: the last line then
     * says how many are missing.
     */
    private static final int LIST_LIMIT = 8;

    public List<Line> evaluate(Decl.Display display) {
        List<Line> lines = new ArrayList<>();
        for (Evaluated entry : evaluateEntries(display)) {
            lines.addAll(entry.lines());
        }
        return lines;
    }

    /**
     * The lines of one entry, with the entry's place in the declaration.
     *
     * @param entry index into {@code display.entries()}, scale entries counted
     */
    public record Evaluated(int entry, List<Line> lines) {
    }

    /**
     * The lines grouped by the entry they come from.
     *
     * <p>A button press names its entry by this index. Counting lines instead
     * went wrong twice: a list brings several lines, and a scale none.
     */
    public List<Evaluated> evaluateEntries(Decl.Display display) {
        List<Evaluated> out = new ArrayList<>();
        List<Decl.Display.Entry> entries = display.entries();
        for (int i = 0; i < entries.size(); i++) {
            Decl.Display.Entry entry = entries.get(i);
            // scale is not a line but a statement about the panel. It sits
            // in the block because it belongs to this display — but it
            // writes nothing.
            if (entry.kind() == Decl.Display.Entry.Kind.SCALE) {
                continue;
            }
            // A listing is more than one line — that is its whole point and
            // the difference from row.
            if (entry.kind() == Decl.Display.Entry.Kind.CHART) {
                out.add(new Evaluated(i, List.of(chart(display.name(), i, entry))));
            } else if (entry.kind() == Decl.Display.Entry.Kind.LIST) {
                out.add(new Evaluated(i, listing(entry)));
            } else if (entry.kind() == Decl.Display.Entry.Kind.ITEMS) {
                out.add(new Evaluated(i, List.of(grid(entry))));
            } else {
                out.add(new Evaluated(i, List.of(evaluate(entry))));
            }
        }
        return out;
    }

    /**
     * A listing: a heading and one line per entry.
     *
     * <p>Descending by amount, because whoever looks at a wall is usually
     * looking for what there is too much or too little of. Whatever exceeds
     * {@link #LIST_LIMIT} is counted rather than dropped — a list that ends
     * silently reads like a complete inventory.
     */
    private List<Line> listing(Decl.Display.Entry entry) {
        List<Line> lines = new ArrayList<>();
        List<Stock> posten = entries(entry.value());
        if (posten == null) {
            // Not a stock level but something else — then a single line as
            // before, including the message describe() knows for it.
            lines.add(Line.text(entry.kind(), entry.label(), describe(entry.value())));
            return lines;
        }
        posten.sort(BY_AMOUNT);
        lines.add(Line.text(entry.kind(), entry.label(),
                posten.isEmpty() ? Msg.of("msg.factorynetwork.device_snapshot_packet.empty") : Msg.of("msg.factorynetwork.display_values.kinds", posten.size())));
        for (int i = 0; i < Math.min(posten.size(), LIST_LIMIT); i++) {
            // The icon comes along wherever there is an item behind the
            // entry. A fluid line stays as it was: no item, no icon.
            Stock stock = posten.get(i);
            lines.add(Line.withIcon(Decl.Display.Entry.Kind.ROW,
                    stock.name(), shorten(stock.amount()), stock.item()));
        }
        if (posten.size() > LIST_LIMIT) {
            lines.add(Line.text(Decl.Display.Entry.Kind.TEXT, null,
                    Msg.of("msg.factorynetwork.display_values.more",
                            posten.size() - LIST_LIMIT)));
        }
        return lines;
    }

    /** Most first: whoever looks at a wall looks for what there is too much of. */
    private static final java.util.Comparator<Stock> BY_AMOUNT =
            java.util.Comparator.comparingLong(Stock::amount).reversed();

    /**
     * An {@code items} grid: one cell per item, most first.
     *
     * <p><b>Items only.</b> A fluid has no item icon, and a cell without an
     * icon is a number nobody can place. A machine's fluids stay in
     * {@code list}, where they have a name.
     *
     * <p>How many cells fit only the client knows, from the size of the wall
     * and the scale. The server sends up to {@link DisplayLine#GRID_LIMIT};
     * what the wall cannot hold the client counts in its last cell.
     */
    private Line grid(Decl.Display.Entry entry) {
        List<Stock> found = entries(entry.value());
        if (found == null) {
            // Not a stock listing: the same message any other line gets.
            return Line.text(entry.kind(), null, describe(entry.value()));
        }
        found.removeIf(stock -> stock.item() == null);
        found.sort(BY_AMOUNT);
        List<DisplayLine.Cell> cells = new ArrayList<>();
        for (int i = 0; i < Math.min(found.size(), DisplayLine.GRID_LIMIT); i++) {
            cells.add(new DisplayLine.Cell(found.get(i).item(), found.get(i).amount()));
        }
        String summary = found.isEmpty() ? Msg.of("msg.factorynetwork.device_snapshot_packet.empty") : Msg.of("msg.factorynetwork.display_values.kinds", found.size());
        return new Line(entry.kind(), null, summary, 0, false, null, cells);
    }

    /**
     * The entries behind {@code storage.items()} or {@code brecher.items()},
     * or {@code null} if something else is there.
     *
     * <p>Only these two. A display does not compute — it reads, and the
     * boundary is the same as everywhere else in this class.
     */
    private List<Stock> entries(Expr expr) {
        if (!(expr instanceof Expr.Call call)
                || !(call.callee() instanceof Expr.Member member)
                || !"items".equals(member.name())
                || !call.arguments().isEmpty()) {
            return null;
        }
        if (member.target() instanceof Expr.Builtin builtin
                && builtin.kind() == Expr.Builtin.Kind.STORAGE) {
            return named(storage.byItem(), item -> Names.of(item), item -> item);
        }
        if (!(member.target() instanceof Expr.Name device) || level == null) {
            return null;
        }
        var connector = connectorNamed(device.value());
        if (connector == null) {
            return null;
        }
        var amounts = dev.devpanda.factorynetwork.block.entity.DeviceAmounts.of(connector);
        List<Stock> found = named(amounts.items(), item -> Names.of(item), item -> item);
        // A machine can hold both. Counting them separately and showing them
        // together is exactly what one wants to know standing in front of it.
        found.addAll(named(amounts.fluids(), fluid -> fluid.getFluidType()
                .getDescription().getString(), fluid -> null));
        return found;
    }

    private static <T> List<Stock> named(
            Map<T, Long> contents, java.util.function.Function<T, String> naming,
            java.util.function.Function<T, Item> icon) {
        List<Stock> found = new ArrayList<>(contents.size());
        contents.forEach((key, amount) -> {
            if (amount > 0) {
                found.add(new Stock(() -> naming.apply(key), amount, icon.apply(key)));
            }
        });
        return found;
    }

    private Line evaluate(Decl.Display.Entry entry) {
        return switch (entry.kind()) {
            case TITLE -> Line.text(entry.kind(), entry.label(), "");
            case TEXT -> Line.text(entry.kind(), null, describe(entry.value()));
            case ROW -> entry.icon() == null
                    ? Line.text(entry.kind(), entry.label(), describe(entry.value()))
                    : itemRow(entry);
            case PROGRESS -> new Line(entry.kind(), entry.label(),
                    progressText(entry.value()), fraction(entry.value()), false);
            case INDICATOR -> new Line(entry.kind(), entry.label(), "",
                    0, truth(entry.value()));
            case LIST -> Line.text(entry.kind(), entry.label(), describe(entry.value()));
            case BUTTON -> Line.text(entry.kind(), entry.label(), "");
            case ITEMS -> grid(entry);
            // Drawn by evaluateEntries, which knows the display's name.
            case CHART -> Line.text(entry.kind(), entry.label(), describe(entry.value()));
            // Never reached: evaluate(Decl.Display) skips it. The case is
            // there anyway so that the compiler complains again at the next
            // new building block.
            case SCALE -> Line.text(entry.kind(), null, "");
        };
    }

    /**
     * {@code row item:iron_ingot …} — the item's icon, its name, the value.
     *
     * <p>An item the game does not know keeps its line, without an icon and
     * with the selector as its label: an empty line would hide the typo, a
     * line with the written name shows it.
     */
    private Line itemRow(Decl.Display.Entry entry) {
        List<Item> items = ItemSelection.resolve(entry.icon());
        String value = describe(entry.value());
        if (items.isEmpty()) {
            String written = entry.icon() instanceof Expr.Selector selector
                    ? selector.prefix() + ":" + (selector.hasNamespace()
                            ? selector.namespace() + ":" : "") + selector.path()
                    : "?";
            return Line.text(entry.kind(),
                    entry.label() != null ? entry.label() : Msg.of("msg.factorynetwork.display_values.unknown", written), value);
        }
        Item item = items.get(0);
        return Line.withIcon(entry.kind(),
                entry.label() != null ? entry.label() : Names.of(item), value, item);
    }

    /**
     * What an expression displays.
     *
     * <p>Deliberately few cases. Whatever is not listed here appears as a
     * hint on the display itself — an empty line would be worse, because
     * one would then look for the fault in the network instead of the
     * program.
     */
    private String describe(Expr expr) {
        if (expr == null) {
            return "";
        }
        if (expr instanceof Expr.StringLit text) {
            return text.value();
        }
        if (expr instanceof Expr.IntLit number) {
            return String.valueOf(number.value());
        }
        if (expr instanceof Expr.FloatLit number) {
            return String.format(Locale.GERMAN, "%.1f", number.value());
        }
        Long count = storageCount(expr);
        if (count == null) {
            count = deviceCount(expr);
        }
        if (count != null) {
            return shorten(count);
        }
        Double measured = deviceMeasure(expr);
        if (measured != null) {
            return round(measured);
        }
        String worker = workerState(expr);
        if (worker != null) {
            return worker;
        }
        if (expr instanceof Expr.Member member && member.target() instanceof Expr.Name device) {
            return switch (member.name()) {
                case "online" -> graph.connector(device.value()).isPresent() ? Msg.of("msg.factorynetwork.display_values.on") : Msg.of("msg.factorynetwork.display_values.off");
                case "name" -> device.value();
                default -> "?";
            };
        }
        // A global value stands on its own — no call, no computation.
        if (expr instanceof Expr.Name name) {
            Value value = globals.get(name.value());
            if (value != null) {
                return value.describe();
            }
        }
        Double number = number(expr);
        if (number != null) {
            return round(number);
        }
        return "?";
    }

    /**
     * What is written next to the bar.
     *
     * <p>For a stock level the amount, for a fraction the percentage. "0.5"
     * next to a half-filled bar says the same thing twice and does not answer
     * the one question one has for a bar.
     */
    private String progressText(Expr expr) {
        if (expr == null) {
            return "";
        }
        if (storageCount(expr) != null) {
            return describe(expr);
        }
        Double number = number(expr);
        if (number == null) {
            return describe(expr);
        }
        return Math.round(Math.max(0, Math.min(1, number)) * 100) + " %";
    }

    /**
     * The number behind an expression, or {@code null}.
     *
     * <p>This is the entire arithmetic of a display: the four basic
     * operations over values that can be read. The recursion runs over the
     * parsed expression and therefore cannot get deeper than what the player
     * wrote.
     *
     * <p><b>{@code null} means "don't know", not "zero".</b> The display
     * relies on the difference: an unknown expression becomes "?", an empty
     * storage becomes "0".
     */
    private Double number(Expr expr) {
        if (expr == null) {
            return null;
        }
        if (expr instanceof Expr.IntLit number) {
            return (double) number.value();
        }
        if (expr instanceof Expr.FloatLit number) {
            return number.value();
        }
        Long count = storageCount(expr);
        if (count == null) {
            count = deviceCount(expr);
        }
        if (count != null) {
            return (double) count;
        }
        Integer signal = redstone(expr);
        if (signal != null) {
            return (double) signal;
        }
        if (expr instanceof Expr.Name name
                && globals.get(name.value()) instanceof Value.Int number) {
            return (double) number.value();
        }
        if (expr instanceof Expr.Unary unary && unary.op() == Expr.Unary.Op.NEGATE) {
            Double operand = number(unary.operand());
            return operand == null ? null : -operand;
        }
        if (expr instanceof Expr.Binary binary) {
            Double left = number(binary.left());
            Double right = number(binary.right());
            if (left == null || right == null) {
                return null;
            }
            return switch (binary.op()) {
                case ADD -> left + right;
                case SUB -> left - right;
                case MUL -> left * right;
                // Dividing by zero is not a number, and "infinity" on a bar
                // is worse than a question mark.
                case DIV -> right == 0 ? null : left / right;
                case MOD -> right == 0 ? null : left % right;
                default -> null;
            };
        }
        return null;
    }

    /** {@code depot.redstone()} — the signal strength at the connector, or {@code null}. */
    private Integer redstone(Expr expr) {
        if (level == null
                || !(expr instanceof Expr.Call call)
                || !(call.callee() instanceof Expr.Member member)
                || !"redstone".equals(member.name())
                || !(member.target() instanceof Expr.Name device)
                || !call.arguments().isEmpty()) {
            return null;
        }
        // Without a connector there is no answer — same as with online.
        return graph.connector(device.value())
                .map(where -> {
                    var at = where.level(level);
                    return at == null || !at.isLoaded(where.pos()) ? null : at.getBestNeighborSignal(where.pos());
                })
                .orElse(null);
    }

    /** Whole numbers without a decimal point, everything else with one digit. */
    private static String round(double value) {
        if (value == Math.rint(value) && !Double.isInfinite(value)) {
            return String.valueOf((long) value);
        }
        return String.format(Locale.GERMAN, "%.1f", value);
    }

    /** {@code storage.count(item:…)} — the most common case on a display. */
    /**
     * {@code brecher.count(item:iron_ore)} — what is inside the machine.
     *
     * <p>One look into a BlockEntity per panel per second. The display reads
     * the network stock at that rate anyway; a {@code ?} on the panel that
     * nobody can explain would be the worse trade.
     *
     * <p>Without a world — in the tests — it stays at {@code null}: an
     * invented zero would send the player to the wrong machine.
     */
    private Long deviceCount(Expr expr) {
        if (!(expr instanceof Expr.Call call)
                || !(call.callee() instanceof Expr.Member member)
                || !"count".equals(member.name())
                || !(member.target() instanceof Expr.Name device)
                || level == null) {
            return null;
        }
        var connector = connectorNamed(device.value());
        if (connector == null) {
            return null;
        }
        var amounts = dev.devpanda.factorynetwork.block.entity.DeviceAmounts.of(connector);
        if (call.arguments().isEmpty()) {
            return amounts.items().values().stream().mapToLong(Long::longValue).sum();
        }
        Expr wanted = call.arguments().get(0).value();
        List<Item> items = ItemSelection.resolve(wanted);
        if (!items.isEmpty()) {
            return items.stream()
                    .mapToLong(item -> amounts.items().getOrDefault(item, 0L))
                    .sum();
        }
        return FluidSelection.resolve(wanted).stream()
                .mapToLong(fluid -> amounts.fluids().getOrDefault(fluid, 0L))
                .sum();
    }

    /**
     * {@code kessel.measure("vis")} — a value another mod measures at the
     * machine. One look into the world per panel per second, like
     * {@code count}; without a world, or for a name nobody measures, it stays
     * {@code null} and the panel says {@code ?}.
     */
    private Double deviceMeasure(Expr expr) {
        if (!(expr instanceof Expr.Call call)
                || !(call.callee() instanceof Expr.Member member)
                || !"measure".equals(member.name())
                || !(member.target() instanceof Expr.Name device)
                || call.arguments().size() != 1
                || !(call.arguments().get(0).value() instanceof Expr.StringLit what)
                || level == null) {
            return null;
        }
        DeviceMeasures.Measure measure = DeviceMeasures.get(what.value());
        var connector = connectorNamed(device.value());
        if (measure == null || connector == null) {
            return null;
        }
        return measure.at(connector.level(), connector.pos().relative(connector.facing()));
    }

    /** Gives the display the network's other stores, so fluids and essentia can be counted too. */
    /** The points of a chart: display name and entry index to the samples, oldest first. */
    private java.util.function.BiFunction<String, Integer, List<Double>> charts = (name, index) -> List.of();

    public DisplayValues withCharts(java.util.function.BiFunction<String, Integer, List<Double>> source) {
        this.charts = source;
        return this;
    }

    /** One sample for a chart: the number the expression gives now, or {@code null}. */
    public Double sample(Expr expr) {
        return number(expr);
    }

    /** How many points a chart shows. */
    public static final int CHART_POINTS = 24;

    /** The default interval of a chart without per: a point a minute. */
    public static final long CHART_DEFAULT_TICKS = 1200;

    private static final String BARS = "▁▂▃▄▅▆▇█";

    /**
     * {@code chart "Eisen" storage.count(item:iron_ingot) per 1min} — the last
     * points as a row of bars, scaled to their own low and high, and the
     * current value behind them.
     */
    private Line chart(String display, int index, Decl.Display.Entry entry) {
        List<Double> points = charts.apply(display, index);
        StringBuilder bars = new StringBuilder();
        if (points.isEmpty()) {
            bars.append("…");
        } else {
            double low = points.stream().mapToDouble(Double::doubleValue).min().orElse(0);
            double high = points.stream().mapToDouble(Double::doubleValue).max().orElse(0);
            for (double point : points) {
                int level = high <= low ? 0
                        : (int) Math.round((point - low) / (high - low) * (BARS.length() - 1));
                bars.append(BARS.charAt(level));
            }
        }
        return Line.text(entry.kind(), entry.label(), bars + " §f" + describe(entry.value()));
    }

    public DisplayValues withStores(dev.devpanda.factorynetwork.network.NetworkStores stores) {
        this.stores = stores;
        return this;
    }

    private Long storageCount(Expr expr) {
        if (!(expr instanceof Expr.Call call)
                || !(call.callee() instanceof Expr.Member member)
                || !"count".equals(member.name())
                || !(member.target() instanceof Expr.Builtin builtin)
                || builtin.kind() != Expr.Builtin.Kind.STORAGE
                || call.arguments().size() != 1) {
            return null;
        }
        Expr wanted = call.arguments().get(0).value();
        Expr selector = wanted instanceof Expr.Amount amount ? amount.selection() : wanted;
        if (selector instanceof Expr.Selector written && stores != null) {
            ResourceKind kind = ResourceKinds.byPrefix(written.prefix());
            if (kind != null && kind != ResourceKinds.ITEM) {
                var store = stores.of(kind);
                return kind.resolve(selector).stream().mapToLong(store::count).sum();
            }
        }
        List<Item> items = ItemSelection.resolve(wanted);
        return items.stream().mapToLong(storage::count).sum();
    }

    /** {@code ore_import.status} or a worker name on its own. */
    private String workerState(Expr expr) {
        String name = null;
        if (expr instanceof Expr.Name plain) {
            name = plain.value();
        } else if (expr instanceof Expr.Member member
                && member.target() instanceof Expr.Name owner
                && ("status".equals(member.name()) || "progress".equals(member.name()))) {
            name = owner.value();
        }
        if (name == null) {
            return null;
        }
        WorkerRuntime.WorkerState state = runtime.states().get(name);
        if (state == null) {
            return null;
        }
        return switch (state.status) {
            case RUNNING -> Msg.of("msg.factorynetwork.display_values.running");
            case IDLE -> Msg.of("msg.factorynetwork.display_values.waiting");
            case WAITING_TARGET -> Msg.of("msg.factorynetwork.display_values.target_full");
            case WAITING_CONDITION -> Msg.of("msg.factorynetwork.flow.sleeping");
            case WAITING_SOURCE -> Msg.of("msg.factorynetwork.display_values.source_delivers_nothing");
            case WAITING_BANDWIDTH -> Msg.of("msg.factorynetwork.display_values.cable_at_capacity");
            case WAITING_ENERGY -> Msg.of("msg.factorynetwork.display_values.energy_missing");
            case WAITING_PATH -> Msg.of("msg.factorynetwork.display_values.route_being_built");
            case HALTED -> Msg.of("msg.factorynetwork.display_values.stopped");
        };
    }

    /** For progress bars: a value between zero and one. */
    private double fraction(Expr expr) {
        Long count = storageCount(expr);
        if (count != null) {
            // A bare stock level does not state its upper bound. A full
            // stack counts as full — whoever needs it more precise divides
            // themselves, and that is exactly what the arithmetic is for.
            return Math.min(1.0, count / 64.0);
        }
        Double value = number(expr);
        return value == null ? 0 : Math.max(0, Math.min(1, value));
    }

    private boolean truth(Expr expr) {
        if (expr instanceof Expr.BoolLit bool) {
            return bool.value();
        }
        if (expr instanceof Expr.Member member && "online".equals(member.name())
                && member.target() instanceof Expr.Name device) {
            return graph.connector(device.value()).isPresent();
        }
        if (expr instanceof Expr.Unary unary && unary.op() == Expr.Unary.Op.NOT) {
            return !truth(unary.operand());
        }
        if (expr instanceof Expr.Binary binary) {
            Boolean compared = compare(binary);
            if (compared != null) {
                return compared;
            }
        }
        if (expr instanceof Expr.Name name
                && globals.get(name.value()) instanceof Value.Bool flag) {
            return flag.value();
        }
        Long count = storageCount(expr);
        if (count != null) {
            return count > 0;
        }
        Double value = number(expr);
        return value != null && value != 0;
    }

    /**
     * A comparison for an indicator, or {@code null}.
     *
     * <p>Numbers like {@code depot.redstone() > 0}, text like
     * {@code modus == "tag"}. The text comparison is no luxury: a global
     * value usually holds a word, and an indicator that cannot check that
     * word stays dark forever.
     */
    private Boolean compare(Expr.Binary binary) {
        switch (binary.op()) {
            case AND -> {
                return truth(binary.left()) && truth(binary.right());
            }
            case OR -> {
                return truth(binary.left()) || truth(binary.right());
            }
            case EQ, NEQ, LT, LTE, GT, GTE -> { }
            default -> {
                return null;
            }
        }
        Double left = number(binary.left());
        Double right = number(binary.right());
        if (left != null && right != null) {
            return switch (binary.op()) {
                case EQ -> left.doubleValue() == right.doubleValue();
                case NEQ -> left.doubleValue() != right.doubleValue();
                case LT -> left < right;
                case LTE -> left <= right;
                case GT -> left > right;
                case GTE -> left >= right;
                default -> null;
            };
        }
        if (binary.op() != Expr.Binary.Op.EQ && binary.op() != Expr.Binary.Op.NEQ) {
            return null;
        }
        String leftText = comparableText(binary.left());
        String rightText = comparableText(binary.right());
        if (leftText == null || rightText == null) {
            return null;
        }
        return binary.op() == Expr.Binary.Op.EQ
                ? leftText.equals(rightText)
                : !leftText.equals(rightText);
    }

    /** Text that can be compared against: a literal or a global value. */
    private String comparableText(Expr expr) {
        if (expr instanceof Expr.StringLit text) {
            return text.value();
        }
        if (expr instanceof Expr.Name name
                && globals.get(name.value()) instanceof Value.Text text) {
            return text.value();
        }
        return null;
    }

    private static String shorten(long amount) {
        if (amount < 1000) {
            return String.valueOf(amount);
        }
        if (amount < 1_000_000) {
            return String.format(Locale.GERMAN, "%.1fk", amount / 1000.0);
        }
        return String.format(Locale.GERMAN, "%.1fM", amount / 1_000_000.0);
    }

    /** The connector with this name, or {@code null}. */
    private dev.devpanda.factorynetwork.block.entity.ConnectorPart connectorNamed(
            String device) {
        var where = graph.connector(device).orElse(null);
        // The controller's world is the home of every name; a connector
        // behind a bridge or a hall port stands in its own.
        var at = where == null || level == null ? null : where.level(level);
        if (where == null || where.side() == null || at == null || !at.isLoaded(where.pos())) {
            return null;
        }
        return dev.devpanda.factorynetwork.block.entity.Connectors
                .at(at, where.pos(), where.side());
    }
}
