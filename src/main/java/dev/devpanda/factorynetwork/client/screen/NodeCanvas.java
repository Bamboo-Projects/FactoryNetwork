package dev.devpanda.factorynetwork.client.screen;

import dev.devpanda.factorynetwork.util.Texts;
import dev.devpanda.factorynetwork.lang.Span;
import dev.devpanda.factorynetwork.lang.ast.Decl;
import dev.devpanda.factorynetwork.lang.ast.Expr;
import dev.devpanda.factorynetwork.lang.ast.Program;
import dev.devpanda.factorynetwork.lang.graph.FactoryGraph;
import dev.devpanda.factorynetwork.lang.graph.GraphEdit;
import dev.devpanda.factorynetwork.lang.graph.GraphLayout;
import dev.devpanda.factorynetwork.lang.parse.Parser;
import dev.devpanda.factorynetwork.lang.print.ManifoldPrinter;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The node view of a file: a surface to pan and zoom, with a box per
 * declaration and per device, and the wires between them.
 *
 * <p><b>A view, not a second program.</b> What it shows is built from the
 * text each time the text changes ({@link #show}). Whatever one does here —
 * a wire, a value, a new box — becomes a change of text through
 * {@link GraphEdit} and goes to the editor as one step, so Ctrl+Z takes it
 * back like a typed one.
 *
 * <p><b>Fixed zoom steps.</b> Minecraft's font is drawn from pixels, and at
 * an odd factor it smears. Three steps — half, whole, one and a half — stay
 * readable.
 */
public class NodeCanvas {

    /** What the canvas needs from the window around it. */
    public interface Host {

        /** The text of the open file as it is now. */
        String text();

        /** The open file's new text, as one step that can be undone. */
        void apply(String text);

        /** A declaration renamed in every file of the project. */
        void rename(String from, String to);

        /** To the declaration in the text. */
        void openInText(Span span);

        /** Into the flow of an {@code on} or a {@code fn}. */
        void openFlow(Decl declaration);
    }

    private static final float[] ZOOMS = {0.5F, 1.0F, 1.5F};

    private static final int HEADER = GraphLayout.HEADER;
    private static final int ROW = GraphLayout.ROW;
    private static final int MIN_WIDTH = GraphLayout.NODE_WIDTH;
    private static final int MAX_WIDTH = 240;
    private static final int PIN = 4;

    private static final int MAP_WIDTH = 110;
    private static final int MAP_HEIGHT = 70;

    private final Font font;
    private final int x;
    private final int y;
    private final int width;
    private final int height;
    private final Host host;

    private String source = "";
    private Program program = new Program(List.of());
    private FactoryGraph graph = new FactoryGraph(List.of(), List.of());
    /** Where each box stands, in surface units; kept across rebuilds. */
    private final Map<String, double[]> positions = new HashMap<>();
    private final Map<String, Integer> widths = new HashMap<>();
    /** The boxes whose place the text remembers: moved by hand or made here. */
    private final Set<String> pinned = new HashSet<>();

    private double panX = 20;
    private double panY = 20;
    private int zoom = 1;
    private boolean fitted;

    private String selected;
    private String dragging;
    private boolean moved;
    private double grabX;
    private double grabY;
    private boolean panning;
    private double lastX;
    private double lastY;
    private long lastClick;
    private String lastClicked;

    /** A wire being drawn: from this output, to wherever the pointer is. */
    private String wiringFrom;
    private String wiringPin;
    private double wiringX;
    private double wiringY;

    /** A value or a name being typed into a box. */
    private String editingNode;
    private int editingRow;
    private StringBuilder editingText;

    private ContextMenu menu;
    private double menuSurfaceX;
    private double menuSurfaceY;

    /** Frames around boxes that belong together, from the layout block. */
    private List<GraphLayout.Frame> frames = new ArrayList<>();
    /** A frame being moved (-1 for none), and whether by its corner. */
    private int frameDragging = -1;
    private boolean frameResizing;
    /** The boxes inside the frame being moved: they move with it. */
    private final List<String> frameCarries = new ArrayList<>();

    /** The compiler's messages for this file, to mark the boxes they are about. */
    private List<dev.devpanda.factorynetwork.lang.Diagnostic> problems = List.of();

    /** A short note at the bottom of the surface, for a wire that cannot be. */
    private Component note;
    private long noteUntil;

    public NodeCanvas(Font font, int x, int y, int width, int height, Host host) {
        this.font = font;
        this.x = x;
        this.y = y;
        this.width = width;
        this.height = height;
        this.host = host;
    }

    // ---- Building ---------------------------------------------------------

    /**
     * Builds the graph from this text. Boxes already on the surface stay
     * where they are; new ones go where the text remembers them, or into
     * their column.
     */
    public void show(String text) {
        source = text;
        Parser.ParseResult parsed = Parser.parse(text);
        program = parsed.program();
        List<String> devices = dev.devpanda.factorynetwork.client.ClientNetworkView.INSTANCE.knowsNetwork()
                ? dev.devpanda.factorynetwork.client.ClientNetworkView.INSTANCE.connectors() : List.of();
        graph = FactoryGraph.of(program, text, devices);
        Map<String, GraphLayout.Point> remembered = GraphLayout.read(text);
        pinned.addAll(remembered.keySet());
        frames = new ArrayList<>(GraphLayout.frames(text));
        for (Map.Entry<String, double[]> entry : positions.entrySet()) {
            remembered.put(entry.getKey(), new GraphLayout.Point(
                    (int) Math.round(entry.getValue()[0]), (int) Math.round(entry.getValue()[1])));
        }
        Map<String, GraphLayout.Point> arranged = GraphLayout.arrange(graph, remembered);
        positions.clear();
        widths.clear();
        for (FactoryGraph.Node node : graph.nodes()) {
            GraphLayout.Point point = arranged.get(node.key());
            positions.put(node.key(), new double[] {point.x(), point.y()});
            widths.put(node.key(), measure(node));
        }
        if (!fitted && !graph.nodes().isEmpty()) {
            fit();
            fitted = true;
        }
    }

    /** Another file: its own positions, and the view fitted anew. */
    public void reset() {
        positions.clear();
        pinned.clear();
        fitted = false;
        selected = null;
        editingNode = null;
        menu = null;
    }

    /** The largest zoom step at which everything is in view, and centred. */
    private void fit() {
        double[] bounds = bounds();
        double wide = bounds[2] - bounds[0] + 40;
        double tall = bounds[3] - bounds[1] + 40;
        // Never smaller than full size to begin with: at half size the text
        // and the icons can't be read. What doesn't fit is reached by
        // panning, the map or the wheel.
        zoom = 1;
        for (int step = ZOOMS.length - 1; step > 1; step--) {
            if (wide * ZOOMS[step] <= width && tall * ZOOMS[step] <= height) {
                zoom = step;
                break;
            }
        }
        boolean fits = wide * scale() <= width && tall * scale() <= height;
        panX = fits ? (width - (bounds[2] - bounds[0]) * scale()) / 2 - bounds[0] * scale()
                : 20 - bounds[0] * scale();
        panY = Math.min(20, (height - (bounds[3] - bounds[1]) * scale()) / 2) - bounds[1] * scale();
    }

    private int measure(FactoryGraph.Node node) {
        int wanted = font.width(node.title()) + font.width(kindLabel(node.kind())) + 20;
        for (FactoryGraph.Row row : node.rows()) {
            int slot = GraphLayout.rowHeight(row) > ROW ? 21 : 0;
            wanted = Math.max(wanted, font.width(rowLabel(row.label())) + font.width(row.value()) + 16 + slot);
        }
        int pins = 0;
        for (int i = 0; i < GraphLayout.pinLines(node); i++) {
            String in = i < node.inputs().size() ? pinLabel(node.inputs().get(i)) : "";
            String out = i < node.outputs().size() ? pinLabel(node.outputs().get(i)) : "";
            pins = Math.max(pins, font.width(in) + font.width(out) + 24);
        }
        return Math.max(MIN_WIDTH, Math.min(MAX_WIDTH, Math.max(wanted, pins)));
    }

    // ---- Changing the text ------------------------------------------------

    private void apply(String text) {
        if (!text.equals(source)) {
            host.apply(text);
        }
    }

    /** The places of the pinned boxes, written into the layout block. */
    private void saveLayout(String text) {
        Map<String, GraphLayout.Point> kept = new LinkedHashMap<>();
        for (FactoryGraph.Node node : graph.nodes()) {
            if (pinned.contains(node.key())) {
                double[] at = positions.get(node.key());
                kept.put(node.key(), new GraphLayout.Point((int) Math.round(at[0]), (int) Math.round(at[1])));
            }
        }
        // A box made a moment ago is not in the graph yet, but in positions.
        for (String key : pinned) {
            if (!kept.containsKey(key) && positions.containsKey(key)) {
                double[] at = positions.get(key);
                kept.put(key, new GraphLayout.Point((int) Math.round(at[0]), (int) Math.round(at[1])));
            }
        }
        apply(GraphEdit.writeLayout(text, kept, frames));
    }

    public void setProblems(List<dev.devpanda.factorynetwork.lang.Diagnostic> problems) {
        this.problems = problems;
    }

    /** The first message about this box, errors before warnings, or null. */
    private dev.devpanda.factorynetwork.lang.Diagnostic problemOf(FactoryGraph.Node node) {
        if (node.span() == null) {
            return null;
        }
        dev.devpanda.factorynetwork.lang.Diagnostic found = null;
        for (dev.devpanda.factorynetwork.lang.Diagnostic problem : problems) {
            int at = problem.span().start();
            if (at >= node.span().start() && at < node.span().end()
                    && (found == null || problem.isError() && !found.isError())) {
                found = problem;
            }
        }
        return found;
    }

    private void say(String key) {
        note = Component.translatable(key);
        noteUntil = System.currentTimeMillis() + 3000;
    }

    /** A wire dropped on an input: what it means in the program. */
    private void connect(FactoryGraph.Node from, String fromPin, FactoryGraph.Node to, String toPin) {
        String text = null;
        boolean feeds = switch (from.kind()) {
            case DEVICE, BUILTIN, GROUP, PATTERN -> "out".equals(fromPin);
            default -> false;
        };
        if (feeds && to.declaration() instanceof Decl.Worker worker && "from".equals(toPin)
                && from.kind() != FactoryGraph.Kind.PATTERN) {
            text = GraphEdit.setTarget(source, worker, Decl.Worker.Entry.Kind.FROM, targetText(from));
        } else if (feeds && to.declaration() instanceof Decl.Group group && "members".equals(toPin)
                && (from.kind() == FactoryGraph.Kind.DEVICE || from.kind() == FactoryGraph.Kind.PATTERN)) {
            Expr member = from.kind() == FactoryGraph.Kind.PATTERN
                    ? new Expr.NamePattern(from.title(), null) : new Expr.Name(from.title(), null);
            text = GraphEdit.addMember(source, group, member);
        } else if (feeds && to.declaration() instanceof Decl.On on && "listen".equals(toPin)
                && (from.kind() == FactoryGraph.Kind.DEVICE || from.kind() == FactoryGraph.Kind.GROUP)) {
            List<String> devices = new ArrayList<>(on.devices());
            if (!devices.contains(from.name())) {
                devices.add(from.name());
            }
            text = GraphEdit.setListeners(source, on, devices);
        } else if (feeds && to.declaration() instanceof Decl.Store store && "device".equals(toPin)
                && from.kind() == FactoryGraph.Kind.DEVICE) {
            text = GraphEdit.setStoreDevice(source, store, from.name());
        } else if (from.declaration() instanceof Decl.Worker worker && "in".equals(toPin)
                && (to.kind() == FactoryGraph.Kind.DEVICE || to.kind() == FactoryGraph.Kind.BUILTIN
                        || to.kind() == FactoryGraph.Kind.GROUP)) {
            Decl.Worker.Entry.Kind kind = "overflow".equals(fromPin)
                    ? Decl.Worker.Entry.Kind.OVERFLOW : Decl.Worker.Entry.Kind.TO;
            text = GraphEdit.setTarget(source, worker, kind, targetText(to));
        } else if (from.declaration() instanceof Decl.Recipe recipe && "in".equals(toPin)
                && to.kind() == FactoryGraph.Kind.DEVICE) {
            text = GraphEdit.setRecipeDevice(source, recipe, to.name());
        }
        if (text == null) {
            say("screen.factorynetwork.nodes.wire.invalid");
            return;
        }
        apply(text);
    }

    private static String targetText(FactoryGraph.Node node) {
        return node.kind() == FactoryGraph.Kind.BUILTIN ? node.title() : ManifoldPrinter.name(node.name());
    }

    /** A wire taken away: the line or the word it stands for. */
    private void disconnect(FactoryGraph.Wire wire) {
        FactoryGraph.Node from = graph.node(wire.from());
        FactoryGraph.Node to = graph.node(wire.to());
        if (from == null || to == null) {
            return;
        }
        String text = null;
        if (to.declaration() instanceof Decl.Worker worker && "from".equals(wire.toPin())) {
            text = GraphEdit.removeTarget(source, worker, Decl.Worker.Entry.Kind.FROM);
        } else if (from.declaration() instanceof Decl.Worker worker) {
            text = GraphEdit.removeTarget(source, worker, "overflow".equals(wire.fromPin())
                    ? Decl.Worker.Entry.Kind.OVERFLOW : Decl.Worker.Entry.Kind.TO);
        } else if (to.declaration() instanceof Decl.Group group && "members".equals(wire.toPin())) {
            String member = from.kind() == FactoryGraph.Kind.PATTERN
                    ? from.title() : ManifoldPrinter.name(from.name());
            text = GraphEdit.removeMember(source, group, member);
        } else if (to.declaration() instanceof Decl.On on && "listen".equals(wire.toPin())) {
            List<String> devices = new ArrayList<>(on.devices());
            devices.remove(from.name());
            text = GraphEdit.setListeners(source, on, devices);
        }
        if (text == null) {
            // A store or a recipe without a device would not read at all.
            say("screen.factorynetwork.nodes.wire.needed");
            return;
        }
        apply(text);
    }

    /** A box out of the program, and its line out of the layout block. */
    private void delete(FactoryGraph.Node node) {
        selected = null;
        positions.remove(node.key());
        boolean remembered = pinned.remove(node.key());
        String text = GraphEdit.removeDeclaration(source, node.declaration());
        if (remembered) {
            saveLayout(text);
        } else {
            apply(text);
        }
    }

    /** A new box of this kind where the menu was opened. */
    private void create(FactoryGraph.Kind kind) {
        String stem = kind.name().toLowerCase(Locale.ROOT);
        String name = GraphEdit.freshName(program, stem);
        String declaration = switch (kind) {
            case WORKER -> "worker " + name + " {\n}";
            case GROUP -> "group " + name + " {\n}";
            case STORE -> "store " + name + " {\n}";
            case RECIPE -> "recipe " + name + " at " + Texts.of("msg.factorynetwork.sample.machine")
                    + " {\n    in 1 item:stone\n    out 1 item:cobblestone\n}";
            case STOCK -> "stock 64 item:torch";
            case DISPLAY -> "display " + name + " {\n    title \"" + name + "\"\n}";
            case FILTER -> "filter " + name + " {\n    item:stone\n}";
            case GLOBAL -> "global " + name + " = 0";
            case CONST -> "const " + name + " = 0";
            case EVENT -> "event " + name + "()";
            case FN -> "fn " + name + "() {\n}";
            case ON -> "on redstone_changed(" + Texts.of("msg.factorynetwork.sample.strength") + ") {\n}";
            default -> null;
        };
        if (declaration == null) {
            return;
        }
        String key = switch (kind) {
            case STOCK -> FactoryGraph.key(kind, "64 item:torch");
            case ON -> FactoryGraph.key(kind, "redstone_changed");
            default -> FactoryGraph.key(kind, name);
        };
        positions.put(key, new double[] {Math.round(menuSurfaceX), Math.round(menuSurfaceY)});
        pinned.add(key);
        selected = key;
        saveLayout(GraphEdit.addDeclaration(source, declaration));
    }

    /** The lines a box can get, with the text each one starts with. */
    private static Map<String, String> fieldsFor(FactoryGraph.Node node) {
        Map<String, String> fields = new LinkedHashMap<>();
        switch (node.declaration()) {
            case Decl.Worker worker -> {
                Map<Decl.Worker.Entry.Kind, String> all = new LinkedHashMap<>();
                all.put(Decl.Worker.Entry.Kind.FILTER, "filter item:stone");
                all.put(Decl.Worker.Entry.Kind.MAINTAIN, "maintain 64");
                all.put(Decl.Worker.Entry.Kind.RATE, "rate 1 per 20t");
                all.put(Decl.Worker.Entry.Kind.WHEN, "when true");
                all.put(Decl.Worker.Entry.Kind.PRIORITY, "priority 1");
                all.put(Decl.Worker.Entry.Kind.STRATEGY, "strategy round_robin");
                for (Map.Entry<Decl.Worker.Entry.Kind, String> entry : all.entrySet()) {
                    if (worker.entry(entry.getKey()) == null) {
                        fields.put(entry.getKey().name().toLowerCase(Locale.ROOT), entry.getValue());
                    }
                }
            }
            case Decl.Display ignored -> {
                fields.put("row", "row \"" + Texts.of("msg.factorynetwork.sample.label_value") + "\" 0");
                fields.put("text", "text \"Text\"");
                fields.put("progress", "progress \"" + Texts.of("msg.factorynetwork.sample.share") + "\" 0.5");
                fields.put("indicator", "indicator \"" + Texts.of("msg.factorynetwork.sample.on") + "\" true");
                fields.put("chart", "chart \"" + Texts.of("msg.factorynetwork.sample.history") + "\" 0 per 1min");
                fields.put("title", "title \"" + Texts.of("msg.factorynetwork.sample.title") + "\"");
                fields.put("scale", "scale 2");
            }
            case Decl.Recipe ignored -> {
                fields.put("in", "in 1 item:stone");
                fields.put("out", "out 1 item:stone");
            }
            case Decl.Store store -> {
                if (store.filter() == null) {
                    fields.put("filter", "filter item:stone");
                }
                if (store.priority() == 0) {
                    fields.put("priority", "priority 1");
                }
            }
            case Decl.Group group -> {
                if (group.strategy() == null) {
                    fields.put("strategy", "strategy round_robin");
                }
            }
            case Decl.FilterTemplate ignored -> {
                fields.put("item", "item:stone");
                fields.put("except", "except item:stone");
            }
            case null, default -> {
            }
        }
        return fields;
    }

    // ---- Coordinates ------------------------------------------------------

    private float scale() {
        return ZOOMS[zoom];
    }

    private double toSurfaceX(double screenX) {
        return (screenX - x - panX) / scale();
    }

    private double toSurfaceY(double screenY) {
        return (screenY - y - panY) / scale();
    }

    private boolean inside(double mouseX, double mouseY) {
        return mouseX >= x && mouseX < x + width && mouseY >= y && mouseY < y + height;
    }

    private int nodeHeight(FactoryGraph.Node node) {
        return GraphLayout.height(node);
    }

    /** The box under this surface point, the topmost one first. */
    private FactoryGraph.Node nodeAt(double surfaceX, double surfaceY) {
        for (int i = graph.nodes().size() - 1; i >= 0; i--) {
            FactoryGraph.Node node = graph.nodes().get(i);
            double[] at = positions.get(node.key());
            if (surfaceX >= at[0] && surfaceX < at[0] + widths.get(node.key())
                    && surfaceY >= at[1] && surfaceY < at[1] + nodeHeight(node)) {
                return node;
            }
        }
        return null;
    }

    /** The row of a box under this height, or -1. */
    private int rowAt(FactoryGraph.Node node, double surfaceY) {
        double top = positions.get(node.key())[1];
        for (int i = 0; i < node.rows().size(); i++) {
            double start = top + GraphLayout.rowTop(node, i);
            if (surfaceY >= start && surfaceY < start + GraphLayout.rowHeight(node.rows().get(i))) {
                return i;
            }
        }
        return -1;
    }

    /** Where a pin sits on the surface: the middle of its square. */
    private double[] pin(String key, String pin, boolean output) {
        FactoryGraph.Node node = graph.node(key);
        double[] at = positions.get(key);
        if (node == null || at == null) {
            return null;
        }
        List<String> pins = output ? node.outputs() : node.inputs();
        int index = Math.max(0, pins.indexOf(pin));
        double px = output ? at[0] + widths.get(key) : at[0];
        double py = at[1] + HEADER + 1 + index * ROW + 2 + PIN / 2.0;
        return new double[] {px, py};
    }

    /** The pin under this surface point: node key and pin id, or null. */
    private String[] pinAt(double surfaceX, double surfaceY, boolean output) {
        double reach = 5 / Math.min(1, scale());
        for (FactoryGraph.Node node : graph.nodes()) {
            for (String id : output ? node.outputs() : node.inputs()) {
                double[] at = pin(node.key(), id, output);
                if (Math.abs(at[0] - surfaceX) <= reach && Math.abs(at[1] - surfaceY) <= reach) {
                    return new String[] {node.key(), id};
                }
            }
        }
        return null;
    }

    /** The wire passing close to this surface point, or null. */
    private FactoryGraph.Wire wireAt(double surfaceX, double surfaceY) {
        for (FactoryGraph.Wire wire : graph.wires()) {
            double[][] points = curve(pin(wire.from(), wire.fromPin(), true), pin(wire.to(), wire.toPin(), false));
            if (points == null) {
                continue;
            }
            for (int i = 1; i < points.length; i++) {
                if (distanceToSegment(surfaceX, surfaceY, points[i - 1], points[i]) < 4) {
                    return wire;
                }
            }
        }
        return null;
    }

    private static double distanceToSegment(double px, double py, double[] a, double[] b) {
        double dx = b[0] - a[0];
        double dy = b[1] - a[1];
        double length = dx * dx + dy * dy;
        double t = length == 0 ? 0 : Math.max(0, Math.min(1, ((px - a[0]) * dx + (py - a[1]) * dy) / length));
        return Math.hypot(px - (a[0] + t * dx), py - (a[1] + t * dy));
    }

    /** A wire's curve as 33 points; the GUI has no curve to draw. */
    private static double[][] curve(double[] from, double[] to) {
        if (from == null || to == null) {
            return null;
        }
        double reach = Math.max(30, Math.abs(to[0] - from[0]) / 2);
        double c1x = from[0] + reach;
        double c2x = to[0] - reach;
        double[][] points = new double[33][];
        for (int i = 0; i <= 32; i++) {
            double t = i / 32.0;
            double u = 1 - t;
            points[i] = new double[] {
                    u * u * u * from[0] + 3 * u * u * t * c1x + 3 * u * t * t * c2x + t * t * t * to[0],
                    u * u * u * from[1] + 3 * u * u * t * from[1] + 3 * u * t * t * to[1] + t * t * t * to[1]};
        }
        return points;
    }

    // ---- Drawing ----------------------------------------------------------

    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        graphics.fill(x, y, x + width, y + height, 0xFF111614);
        graphics.enableScissor(x, y, x + width, y + height);
        drawGrid(graphics);

        graphics.pose().pushMatrix();
        graphics.pose().translate((float) (x + panX), (float) (y + panY));
        graphics.pose().scale(scale(), scale());
        for (int i = 0; i < frames.size(); i++) {
            drawFrame(graphics, i);
        }
        FactoryGraph.Wire hoveredWire = menu == null && wiringFrom == null && dragging == null
                && inside(mouseX, mouseY) && nodeAt(toSurfaceX(mouseX), toSurfaceY(mouseY)) == null
                ? wireAt(toSurfaceX(mouseX), toSurfaceY(mouseY)) : null;
        for (FactoryGraph.Wire wire : graph.wires()) {
            drawCurve(graphics, curve(pin(wire.from(), wire.fromPin(), true), pin(wire.to(), wire.toPin(), false)),
                    wire.equals(hoveredWire) ? TerminalScreen.ACCENT : 0xFF8FA89A);
        }
        if (wiringFrom != null) {
            drawCurve(graphics, curve(pin(wiringFrom, wiringPin, true), new double[] {wiringX, wiringY}),
                    TerminalScreen.ACCENT);
        }
        double viewLeft = toSurfaceX(x);
        double viewTop = toSurfaceY(y);
        double viewRight = toSurfaceX(x + width);
        double viewBottom = toSurfaceY(y + height);
        for (FactoryGraph.Node node : graph.nodes()) {
            double[] at = positions.get(node.key());
            // What lies outside the view is not drawn: a big file has hundreds.
            if (at[0] > viewRight || at[1] > viewBottom
                    || at[0] + widths.get(node.key()) < viewLeft
                    || at[1] + nodeHeight(node) < viewTop) {
                continue;
            }
            drawNode(graphics, node, (int) Math.round(at[0]), (int) Math.round(at[1]));
        }
        graphics.pose().popMatrix();

        drawMap(graphics);
        drawSearch(graphics);
        if (graph.nodes().isEmpty()) {
            Component empty = Component.translatable("screen.factorynetwork.nodes.empty");
            graphics.text(font, empty, x + (width - font.width(empty)) / 2, y + height / 2,
                    TerminalScreen.TEXT_FAINT, false);
        }
        if (note != null && System.currentTimeMillis() < noteUntil) {
            graphics.fill(x + 6, y + height - 20, x + 12 + font.width(note), y + height - 6, 0xF0101412);
            graphics.text(font, note, x + 9, y + height - 17, TerminalScreen.WARN, false);
        }
        graphics.disableScissor();
        if (menu != null) {
            menu.extractRenderState(graphics, mouseX, mouseY);
        }
    }

    /** Faint dots every forty units: without them a pan has nothing to move against. */
    private void drawGrid(GuiGraphicsExtractor graphics) {
        float step = 40 * scale();
        double startX = x + ((panX % step) + step) % step;
        double startY = y + ((panY % step) + step) % step;
        for (double gx = startX; gx < x + width; gx += step) {
            for (double gy = startY; gy < y + height; gy += step) {
                graphics.fill((int) gx, (int) gy, (int) gx + 1, (int) gy + 1, 0xFF262E2A);
            }
        }
    }

    private void drawNode(GuiGraphicsExtractor graphics, FactoryGraph.Node node, int left, int top) {
        int nodeWidth = widths.get(node.key());
        int bottom = top + nodeHeight(node);
        int colour = colourOf(node.kind());
        boolean hit = query != null && !query.isEmpty()
                && node.title().toLowerCase(Locale.ROOT).contains(query.toString().toLowerCase(Locale.ROOT));
        dev.devpanda.factorynetwork.lang.Diagnostic problem = problemOf(node);
        int frame = hit || node.key().equals(selected) ? TerminalScreen.ACCENT
                : problem == null ? 0xFF080A09 : problem.isError() ? TerminalScreen.BAD : TerminalScreen.WARN;
        graphics.fill(left - 1, top - 1, left + nodeWidth + 1, bottom + 1, frame);
        graphics.fill(left, top, left + nodeWidth, bottom, 0xFF1E2522);
        graphics.fill(left, top, left + nodeWidth, top + HEADER, colour);

        String kind = kindLabel(node.kind());
        if (node.key().equals(editingNode) && editingRow < 0) {
            drawInput(graphics, left + 2, top + 2, nodeWidth - 4);
        } else {
            graphics.text(font, font.plainSubstrByWidth(node.title(),
                            nodeWidth - font.width(kind) - 12), left + 4, top + 3,
                    TerminalScreen.TEXT, false);
            graphics.text(font, kind, left + nodeWidth - font.width(kind) - 4, top + 3,
                    TerminalScreen.TEXT_DIM, false);
        }

        int line = top + HEADER + 1;
        for (int i = 0; i < GraphLayout.pinLines(node); i++) {
            if (i < node.inputs().size()) {
                graphics.fill(left - PIN / 2, line + 2, left + PIN / 2, line + 2 + PIN, 0xFFD3DBD5);
                graphics.text(font, pinLabel(node.inputs().get(i)), left + 5, line,
                        TerminalScreen.TEXT_DIM, false);
            }
            if (i < node.outputs().size()) {
                String label = pinLabel(node.outputs().get(i));
                graphics.fill(left + nodeWidth - PIN / 2, line + 2, left + nodeWidth + PIN / 2,
                        line + 2 + PIN, 0xFFD3DBD5);
                graphics.text(font, label, left + nodeWidth - 5 - font.width(label), line,
                        TerminalScreen.TEXT_DIM, false);
            }
            line += ROW;
        }
        for (int i = 0; i < node.rows().size(); i++) {
            FactoryGraph.Row row = node.rows().get(i);
            int rowHeight = GraphLayout.rowHeight(row);
            // Text sits in the middle of a tall field, beside the icon.
            int textLine = line + (rowHeight - ROW) / 2;
            String rowLabel = rowLabel(row.label());
            int labelWidth = font.width(rowLabel);
            graphics.text(font, rowLabel, left + 4, textLine, TerminalScreen.TEXT_FAINT, false);
            if (node.key().equals(editingNode) && editingRow == i) {
                drawInput(graphics, left + 6 + labelWidth, textLine - 1, nodeWidth - labelWidth - 8);
            } else {
                int valueX = left + 8 + labelWidth;
                if (rowHeight > ROW) {
                    valueX += drawSlot(graphics, row.value(), valueX, line);
                }
                graphics.text(font, font.plainSubstrByWidth(row.value(), left + nodeWidth - valueX - 4),
                        valueX, textLine, TerminalScreen.TEXT, false);
            }
            line += rowHeight;
        }
    }

    /**
     * The icon of the item a value names, at full size in a slot as in an
     * inventory; returns the room it took.
     */
    private static int drawSlot(GuiGraphicsExtractor graphics, String value, int left, int top) {
        net.minecraft.world.item.ItemStack icon = dev.devpanda.factorynetwork.client.ItemLiterals.icon(value);
        if (icon.isEmpty()) {
            return 0;
        }
        graphics.fill(left, top, left + 18, top + 18, 0xFF141A17);
        CodeScreen.outline(graphics, left, top, left + 18, top + 18, 0xFF39443D);
        graphics.item(icon, left + 1, top + 1);
        return 21;
    }

    /**
     * The icon of the item a value names, at half the size of an inventory
     * icon so that it fits a line of the flow view; returns the room it took.
     */
    static int drawIcon(GuiGraphicsExtractor graphics, String value, int left, int line) {
        net.minecraft.world.item.ItemStack icon = dev.devpanda.factorynetwork.client.ItemLiterals.icon(value);
        if (icon.isEmpty()) {
            return 0;
        }
        graphics.pose().pushMatrix();
        graphics.pose().translate(left, line - 0.5F);
        graphics.pose().scale(0.5F, 0.5F);
        graphics.item(icon, 0, 0);
        graphics.pose().popMatrix();
        return 10;
    }

    /**
     * Where an item dragged from JEI can land: on every value that already
     * names one, which it then replaces, and while a field is being typed,
     * anywhere, into that field.
     */
    public void itemDrops(List<CodeScreen.Drop> out) {
        if (editingNode != null && !editingNode.startsWith("frame:")) {
            out.add(new CodeScreen.Drop(x, y, x + width, y + height, this::dropIn));
            return;
        }
        for (FactoryGraph.Node node : graph.nodes()) {
            double[] at = positions.get(node.key());
            int nodeWidth = widths.get(node.key());
            for (int i = 0; i < node.rows().size(); i++) {
                FactoryGraph.Row row = node.rows().get(i);
                Span edit = row.edit();
                if (edit == null || edit.end() > source.length()
                        || !dev.devpanda.factorynetwork.client.ItemLiterals.contains(row.value())) {
                    continue;
                }
                double top = at[1] + GraphLayout.rowTop(node, i);
                int left = (int) Math.floor(x + panX + at[0] * scale());
                int right = (int) Math.ceil(x + panX + (at[0] + nodeWidth) * scale());
                int upper = (int) Math.floor(y + panY + top * scale());
                int lower = (int) Math.ceil(y + panY + (top + GraphLayout.rowHeight(row)) * scale());
                // Only what can be seen can be hit.
                if (right <= x || left >= x + width || lower <= y || upper >= y + height) {
                    continue;
                }
                out.add(new CodeScreen.Drop(Math.max(x, left), Math.max(y, upper),
                        Math.min(x + width, right), Math.min(y + height, lower), literal -> {
                            String written = source.substring(edit.start(), edit.end());
                            apply(GraphEdit.setValue(source, edit,
                                    dev.devpanda.factorynetwork.client.ItemLiterals.replaceFirst(written, literal)));
                        }));
            }
        }
    }

    private void drawFrame(GuiGraphicsExtractor graphics, int index) {
        GraphLayout.Frame frame = frames.get(index);
        int left = frame.x();
        int top = frame.y();
        int right = left + frame.width();
        int bottom = top + frame.height();
        graphics.fill(left, top, right, bottom, 0x30A8C8B0);
        CodeScreen.outline(graphics, left, top, right, bottom, 0x8090A898);
        graphics.fill(left, top, right, top + 12, 0x60506A5C);
        if (("frame:" + index).equals(editingNode)) {
            drawInput(graphics, left + 2, top + 1, frame.width() - 4);
        } else {
            graphics.text(font, font.plainSubstrByWidth(frame.title().isEmpty()
                    ? Component.translatable("screen.factorynetwork.nodes.frame.untitled").getString()
                    : frame.title(), frame.width() - 8), left + 4, top + 2, TerminalScreen.TEXT, false);
        }
        // The corner that resizes it.
        graphics.fill(right - 6, bottom - 6, right, bottom, 0x8090A898);
    }

    /** The frame whose title bar or corner is here: its index, or -1. */
    private int frameAt(double sx, double sy, boolean corner) {
        for (int i = frames.size() - 1; i >= 0; i--) {
            GraphLayout.Frame frame = frames.get(i);
            int right = frame.x() + frame.width();
            int bottom = frame.y() + frame.height();
            boolean hit = corner
                    ? sx >= right - 8 && sx < right && sy >= bottom - 8 && sy < bottom
                    : sx >= frame.x() && sx < right && sy >= frame.y() && sy < frame.y() + 12;
            if (hit) {
                return i;
            }
        }
        return -1;
    }

    /** The field one types into, with the end of the text in view. */
    private void drawInput(GuiGraphicsExtractor graphics, int left, int top, int wide) {
        graphics.fill(left, top, left + wide, top + 10, 0xFF080A09);
        String text = editingText + "_";
        while (font.width(text) > wide - 4 && text.length() > 1) {
            text = text.substring(1);
        }
        graphics.text(font, text, left + 2, top + 1, TerminalScreen.ACCENT, false);
    }

    private static void drawCurve(GuiGraphicsExtractor graphics, double[][] points, int colour) {
        if (points == null) {
            return;
        }
        for (int i = 1; i < points.length; i++) {
            line(graphics, points[i - 1][0], points[i - 1][1], points[i][0], points[i][1], colour);
        }
    }

    /** A straight piece, one unit square per step along its longer side. */
    private static void line(GuiGraphicsExtractor graphics, double x0, double y0, double x1, double y1,
                             int colour) {
        int steps = (int) Math.max(1, Math.ceil(Math.max(Math.abs(x1 - x0), Math.abs(y1 - y0))));
        for (int i = 0; i <= steps; i++) {
            int px = (int) Math.round(x0 + (x1 - x0) * i / steps);
            int py = (int) Math.round(y0 + (y1 - y0) * i / steps);
            graphics.fill(px, py, px + 1, py + 1, colour);
        }
    }

    /**
     * The whole surface in small, bottom right. Without it a big file is a
     * place one gets lost in; a click there looks at that spot.
     */
    private void drawMap(GuiGraphicsExtractor graphics) {
        if (graph.nodes().size() < 2) {
            return;
        }
        double[] bounds = bounds();
        int left = x + width - MAP_WIDTH - 6;
        int top = y + height - MAP_HEIGHT - 6;
        graphics.fill(left - 1, top - 1, left + MAP_WIDTH + 1, top + MAP_HEIGHT + 1, 0xFF39443D);
        graphics.fill(left, top, left + MAP_WIDTH, top + MAP_HEIGHT, 0xE0101412);
        double factor = mapFactor(bounds);
        for (FactoryGraph.Node node : graph.nodes()) {
            double[] at = positions.get(node.key());
            int nx = left + (int) ((at[0] - bounds[0]) * factor);
            int ny = top + (int) ((at[1] - bounds[1]) * factor);
            int nw = Math.max(2, (int) (widths.get(node.key()) * factor));
            int nh = Math.max(1, (int) (nodeHeight(node) * factor));
            graphics.fill(nx, ny, nx + nw, ny + nh, colourOf(node.kind()));
        }
        int vx = left + (int) ((toSurfaceX(x) - bounds[0]) * factor);
        int vy = top + (int) ((toSurfaceY(y) - bounds[1]) * factor);
        int vw = (int) (width / scale() * factor);
        int vh = (int) (height / scale() * factor);
        CodeScreen.outline(graphics, Math.max(left, vx), Math.max(top, vy),
                Math.min(left + MAP_WIDTH, vx + vw), Math.min(top + MAP_HEIGHT, vy + vh), 0xFFD3DBD5);
    }

    /** Left, top, right, bottom of all boxes. */
    private double[] bounds() {
        double[] bounds = {Double.MAX_VALUE, Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE};
        for (FactoryGraph.Node node : graph.nodes()) {
            double[] at = positions.get(node.key());
            bounds[0] = Math.min(bounds[0], at[0]);
            bounds[1] = Math.min(bounds[1], at[1]);
            bounds[2] = Math.max(bounds[2], at[0] + widths.get(node.key()));
            bounds[3] = Math.max(bounds[3], at[1] + nodeHeight(node));
        }
        return bounds;
    }

    private static double mapFactor(double[] bounds) {
        return Math.min(MAP_WIDTH / Math.max(1, bounds[2] - bounds[0]),
                MAP_HEIGHT / Math.max(1, bounds[3] - bounds[1]));
    }

    private boolean overMap(double mouseX, double mouseY) {
        int left = x + width - MAP_WIDTH - 6;
        int top = y + height - MAP_HEIGHT - 6;
        return graph.nodes().size() >= 2 && mouseX >= left && mouseX < left + MAP_WIDTH
                && mouseY >= top && mouseY < top + MAP_HEIGHT;
    }

    private void lookAtMapPoint(double mouseX, double mouseY) {
        double[] bounds = bounds();
        double factor = mapFactor(bounds);
        double surfaceX = bounds[0] + (mouseX - (x + width - MAP_WIDTH - 6)) / factor;
        double surfaceY = bounds[1] + (mouseY - (y + height - MAP_HEIGHT - 6)) / factor;
        panX = width / 2.0 - surfaceX * scale();
        panY = height / 2.0 - surfaceY * scale();
    }

    public void renderTooltip(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        if (!inside(mouseX, mouseY) || overMap(mouseX, mouseY) || dragging != null
                || menu != null || editingNode != null || wiringFrom != null) {
            return;
        }
        double surfaceX = toSurfaceX(mouseX);
        double surfaceY = toSurfaceY(mouseY);
        FactoryGraph.Node node = nodeAt(surfaceX, surfaceY);
        if (node == null) {
            if (wireAt(surfaceX, surfaceY) != null) {
                graphics.setTooltipForNextFrame(
                        Component.translatable("screen.factorynetwork.nodes.wire.hint"), mouseX, mouseY);
            }
            return;
        }
        dev.devpanda.factorynetwork.lang.Diagnostic problem = problemOf(node);
        if (problem != null) {
            graphics.setTooltipForNextFrame(Component.literal(Texts.show(problem.message())), mouseX, mouseY);
            return;
        }
        int row = rowAt(node, surfaceY);
        String key = row >= 0 && node.rows().get(row).edit() != null
                ? "screen.factorynetwork.nodes.row.hint"
                : node.span() != null ? "screen.factorynetwork.nodes.open_text"
                : "screen.factorynetwork.nodes.device.hint";
        graphics.setTooltipForNextFrame(Component.translatable(key), mouseX, mouseY);
    }

    // ---- Input ------------------------------------------------------------

    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (menu != null) {
            ContextMenu open = menu;
            menu = null;
            open.mouseClicked(mouseX, mouseY);
            return true;
        }
        if (!inside(mouseX, mouseY)) {
            commitEditing();
            return false;
        }
        if (editingNode != null) {
            commitEditing();
        }
        if (button == 0 && overMap(mouseX, mouseY)) {
            lookAtMapPoint(mouseX, mouseY);
            return true;
        }
        lastX = mouseX;
        lastY = mouseY;
        double surfaceX = toSurfaceX(mouseX);
        double surfaceY = toSurfaceY(mouseY);
        if (button == 1) {
            openMenu(mouseX, mouseY, surfaceX, surfaceY);
            return true;
        }
        if (button != 0) {
            panning = true;
            return true;
        }
        int corner = frameAt(surfaceX, surfaceY, true);
        int bar = corner >= 0 ? -1 : frameAt(surfaceX, surfaceY, false);
        if ((corner >= 0 || bar >= 0) && nodeAt(surfaceX, surfaceY) == null) {
            int index = corner >= 0 ? corner : bar;
            long now = System.currentTimeMillis();
            if (bar >= 0 && ("frame:" + bar).equals(lastClicked) && now - lastClick < 350) {
                lastClicked = null;
                editingNode = "frame:" + bar;
                editingRow = -2;
                editingText = new StringBuilder(frames.get(bar).title());
                return true;
            }
            lastClicked = "frame:" + index;
            lastClick = now;
            frameDragging = index;
            frameResizing = corner >= 0;
            moved = false;
            GraphLayout.Frame frame = frames.get(index);
            grabX = surfaceX - (frameResizing ? frame.width() : frame.x());
            grabY = surfaceY - (frameResizing ? frame.height() : frame.y());
            frameCarries.clear();
            if (!frameResizing) {
                for (FactoryGraph.Node node : graph.nodes()) {
                    double[] at = positions.get(node.key());
                    if (frame.contains((int) at[0], (int) at[1])) {
                        frameCarries.add(node.key());
                    }
                }
            }
            return true;
        }
        String[] output = pinAt(surfaceX, surfaceY, true);
        if (output != null) {
            wiringFrom = output[0];
            wiringPin = output[1];
            wiringX = surfaceX;
            wiringY = surfaceY;
            return true;
        }
        FactoryGraph.Node node = nodeAt(surfaceX, surfaceY);
        if (node == null) {
            selected = null;
            panning = true;
            return true;
        }
        selected = node.key();
        int row = rowAt(node, surfaceY);
        if (row >= 0 && node.rows().get(row).edit() != null) {
            startEditing(node, row, node.rows().get(row).value());
            return true;
        }
        long now = System.currentTimeMillis();
        if (node.key().equals(lastClicked) && now - lastClick < 350 && node.span() != null) {
            lastClicked = null;
            if (node.declaration() instanceof Decl.Fn || node.declaration() instanceof Decl.On) {
                host.openFlow(node.declaration());
            } else {
                host.openInText(node.span());
            }
            return true;
        }
        lastClicked = node.key();
        lastClick = now;
        dragging = node.key();
        moved = false;
        double[] at = positions.get(node.key());
        grabX = surfaceX - at[0];
        grabY = surfaceY - at[1];
        // The box taken is drawn on top: it moves to the end of the order.
        List<FactoryGraph.Node> reordered = new ArrayList<>(graph.nodes());
        reordered.remove(node);
        reordered.add(node);
        graph = new FactoryGraph(reordered, graph.wires());
        return true;
    }

    private void openMenu(double mouseX, double mouseY, double surfaceX, double surfaceY) {
        menuSurfaceX = surfaceX;
        menuSurfaceY = surfaceY;
        List<ContextMenu.Entry> entries = new ArrayList<>();
        FactoryGraph.Node node = nodeAt(surfaceX, surfaceY);
        int bar = node == null ? frameAt(surfaceX, surfaceY, false) : -1;
        if (bar >= 0) {
            entries.add(new ContextMenu.Entry("screen.factorynetwork.nodes.menu.rename", true, () -> {
                editingNode = "frame:" + bar;
                editingRow = -2;
                editingText = new StringBuilder(frames.get(bar).title());
            }));
            entries.add(new ContextMenu.Entry("screen.factorynetwork.nodes.menu.delete", true, () -> {
                frames.remove(bar);
                saveLayout(source);
            }));
            menu = new ContextMenu(font, (int) mouseX, (int) mouseY, entries);
            return;
        }
        if (node != null) {
            selected = node.key();
            if (node.declaration() instanceof Decl.Fn || node.declaration() instanceof Decl.On) {
                entries.add(new ContextMenu.Entry("screen.factorynetwork.nodes.menu.flow", true,
                        () -> host.openFlow(node.declaration())));
            }
            if (node.span() != null) {
                entries.add(new ContextMenu.Entry("screen.factorynetwork.nodes.menu.text", true,
                        () -> host.openInText(node.span())));
            }
            boolean named = node.declaration() != null && node.kind() != FactoryGraph.Kind.STOCK
                    && node.kind() != FactoryGraph.Kind.ON && node.kind() != FactoryGraph.Kind.STORE;
            if (named) {
                entries.add(new ContextMenu.Entry("screen.factorynetwork.nodes.menu.rename", true,
                        () -> startEditing(node, -1, node.name())));
            }
            for (Map.Entry<String, String> field : fieldsFor(node).entrySet()) {
                entries.add(new ContextMenu.Entry("+ " + field.getKey(), true,
                        () -> apply(GraphEdit.addLine(source, node.declaration(), field.getValue()))));
            }
            int row = rowAt(node, surfaceY);
            if (row >= 0 && node.rows().get(row).line() != null) {
                FactoryGraph.Row chosen = node.rows().get(row);
                entries.add(new ContextMenu.Entry("screen.factorynetwork.nodes.menu.remove_row", true,
                        () -> apply(GraphEdit.removeEntry(source, chosen.line()))));
            }
            if (node.declaration() != null) {
                entries.add(new ContextMenu.Entry("screen.factorynetwork.nodes.menu.delete", true,
                        () -> delete(node)));
            }
        } else {
            FactoryGraph.Wire wire = wireAt(surfaceX, surfaceY);
            if (wire != null) {
                entries.add(new ContextMenu.Entry("screen.factorynetwork.nodes.menu.unwire", true,
                        () -> disconnect(wire)));
            } else {
                for (FactoryGraph.Kind kind : new FactoryGraph.Kind[] {
                        FactoryGraph.Kind.WORKER, FactoryGraph.Kind.GROUP, FactoryGraph.Kind.STOCK,
                        FactoryGraph.Kind.RECIPE, FactoryGraph.Kind.STORE, FactoryGraph.Kind.DISPLAY,
                        FactoryGraph.Kind.FILTER, FactoryGraph.Kind.GLOBAL, FactoryGraph.Kind.CONST,
                        FactoryGraph.Kind.EVENT, FactoryGraph.Kind.FN, FactoryGraph.Kind.ON}) {
                    entries.add(new ContextMenu.Entry("screen.factorynetwork.nodes.new."
                            + kind.name().toLowerCase(Locale.ROOT), true, () -> create(kind)));
                }
                entries.add(new ContextMenu.Entry("screen.factorynetwork.nodes.new.frame", true, () -> {
                    frames.add(new GraphLayout.Frame((int) Math.round(menuSurfaceX), (int) Math.round(menuSurfaceY),
                            240, 140, ""));
                    saveLayout(source);
                }));
            }
        }
        if (!entries.isEmpty()) {
            menu = new ContextMenu(font, (int) mouseX, (int) mouseY, entries);
        }
    }

    public boolean mouseDragged(double mouseX, double mouseY, int button) {
        if (frameDragging >= 0) {
            GraphLayout.Frame frame = frames.get(frameDragging);
            double sx = toSurfaceX(mouseX) - grabX;
            double sy = toSurfaceY(mouseY) - grabY;
            if (frameResizing) {
                frames.set(frameDragging, new GraphLayout.Frame(frame.x(), frame.y(),
                        (int) Math.max(60, Math.round(sx)), (int) Math.max(30, Math.round(sy)), frame.title()));
            } else {
                int dx = (int) Math.round(sx) - frame.x();
                int dy = (int) Math.round(sy) - frame.y();
                frames.set(frameDragging, new GraphLayout.Frame(frame.x() + dx, frame.y() + dy,
                        frame.width(), frame.height(), frame.title()));
                for (String key : frameCarries) {
                    double[] at = positions.get(key);
                    if (at != null) {
                        at[0] += dx;
                        at[1] += dy;
                    }
                }
            }
            moved = true;
            return true;
        }
        if (wiringFrom != null) {
            wiringX = toSurfaceX(mouseX);
            wiringY = toSurfaceY(mouseY);
            return true;
        }
        if (dragging != null) {
            double[] at = positions.get(dragging);
            if (at != null) {
                double nx = Math.round(toSurfaceX(mouseX) - grabX);
                double ny = Math.round(toSurfaceY(mouseY) - grabY);
                moved |= nx != at[0] || ny != at[1];
                at[0] = nx;
                at[1] = ny;
            }
            return true;
        }
        if (panning) {
            panX += mouseX - lastX;
            panY += mouseY - lastY;
            lastX = mouseX;
            lastY = mouseY;
            return true;
        }
        return false;
    }

    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (frameDragging >= 0) {
            frameDragging = -1;
            if (moved) {
                // What moved with the frame keeps its new place.
                pinned.addAll(frameCarries);
                saveLayout(source);
            }
            return true;
        }
        if (wiringFrom != null) {
            String[] input = pinAt(toSurfaceX(mouseX), toSurfaceY(mouseY), false);
            FactoryGraph.Node from = graph.node(wiringFrom);
            String fromPin = wiringPin;
            wiringFrom = null;
            if (input != null && from != null && !input[0].equals(from.key())) {
                connect(from, fromPin, graph.node(input[0]), input[1]);
            }
            return true;
        }
        boolean was = dragging != null || panning;
        if (dragging != null && moved) {
            pinned.add(dragging);
            String key = dragging;
            dragging = null;
            saveLayout(source);
            selected = key;
        }
        dragging = null;
        panning = false;
        return was;
    }

    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (!inside(mouseX, mouseY) || delta == 0) {
            return false;
        }
        int next = Math.max(0, Math.min(ZOOMS.length - 1, zoom + (delta > 0 ? 1 : -1)));
        if (next == zoom) {
            return true;
        }
        // The point under the pointer stays under the pointer.
        double surfaceX = toSurfaceX(mouseX);
        double surfaceY = toSurfaceY(mouseY);
        zoom = next;
        panX = mouseX - x - surfaceX * scale();
        panY = mouseY - y - surfaceY * scale();
        return true;
    }

    // ---- Typing into a box ------------------------------------------------

    private void startEditing(FactoryGraph.Node node, int row, String text) {
        editingNode = node.key();
        editingRow = row;
        editingText = new StringBuilder(text);
    }

    public boolean isEditing() {
        return editingNode != null;
    }

    /** Text from outside — an item from JEI — into the field being typed. */
    public void typeIn(String text) {
        if (editingText != null && editingNode != null) {
            editingText.append(text);
        }
    }

    /** An item dropped from JEI into the field being typed. */
    private void dropIn(String literal) {
        if (editingText != null && editingNode != null) {
            String dropped = dev.devpanda.factorynetwork.client.ItemLiterals.dropInto(editingText.toString(), literal);
            editingText.setLength(0);
            editingText.append(dropped);
        }
    }

    /** What was typed, into the text: a value where it stood, or a new name everywhere. */
    private void commitEditing() {
        if (editingNode == null) {
            return;
        }
        if (editingNode.startsWith("frame:")) {
            int index = Integer.parseInt(editingNode.substring("frame:".length()));
            editingNode = null;
            if (index < frames.size()) {
                GraphLayout.Frame frame = frames.get(index);
                frames.set(index, new GraphLayout.Frame(frame.x(), frame.y(), frame.width(), frame.height(),
                        editingText.toString().strip()));
                saveLayout(source);
            }
            return;
        }
        FactoryGraph.Node node = graph.node(editingNode);
        String typed = editingText.toString().strip();
        int row = editingRow;
        editingNode = null;
        if (node == null || typed.isEmpty()) {
            return;
        }
        if (row < 0) {
            if (!typed.equals(node.name()) && node.declaration() != null) {
                // The box keeps its place under its new name.
                String oldKey = node.key();
                String newKey = FactoryGraph.key(node.kind(), typed);
                if (positions.containsKey(oldKey)) {
                    positions.put(newKey, positions.get(oldKey));
                    if (pinned.remove(oldKey)) {
                        pinned.add(newKey);
                    }
                }
                selected = newKey;
                host.rename(node.name(), typed);
                saveLayout(host.text());
            }
            return;
        }
        FactoryGraph.Row edited = node.rows().get(row);
        if (edited.edit() != null && !typed.equals(edited.value())) {
            apply(GraphEdit.setValue(source, edited.edit(), typed));
        }
    }

    // ---- Search -----------------------------------------------------------

    /**
     * Ctrl+F: a line at the top that finds a box by its name. In a big file
     * one knows what one wants, not where it stands.
     */
    private StringBuilder query;
    private int found;

    public boolean keyPressed(int key, boolean control) {
        if (editingNode != null) {
            switch (key) {
                case 257, 335 -> commitEditing();
                case 256 -> editingNode = null;
                case 259 -> {
                    if (!editingText.isEmpty()) {
                        editingText.setLength(editingText.length() - 1);
                    }
                }
                default -> {
                }
            }
            return true;
        }
        if (menu != null && key == 256) {
            menu = null;
            return true;
        }
        if (key == 70 && control) {
            query = new StringBuilder();
            found = 0;
            return true;
        }
        if (query == null) {
            // Delete takes the chosen box out of the program.
            if (key == 261 && selected != null) {
                FactoryGraph.Node node = graph.node(selected);
                if (node != null && node.declaration() != null) {
                    delete(node);
                }
                return true;
            }
            return false;
        }
        switch (key) {
            case 256 -> query = null;
            case 259 -> {
                if (!query.isEmpty()) {
                    query.setLength(query.length() - 1);
                    found = 0;
                    lookAtMatch();
                }
            }
            // Enter: the next box that matches.
            case 257, 335 -> {
                found++;
                lookAtMatch();
            }
            default -> {
            }
        }
        return true;
    }

    public boolean charTyped(char character) {
        if (editingNode != null) {
            if (character >= ' ') {
                editingText.append(character);
            }
            return true;
        }
        if (query == null || character < ' ') {
            return query != null;
        }
        query.append(character);
        found = 0;
        lookAtMatch();
        return true;
    }

    private List<FactoryGraph.Node> matches() {
        String wanted = query.toString().toLowerCase(Locale.ROOT);
        List<FactoryGraph.Node> hits = new ArrayList<>();
        for (FactoryGraph.Node node : graph.nodes()) {
            if (!wanted.isEmpty() && node.title().toLowerCase(Locale.ROOT).contains(wanted)) {
                hits.add(node);
            }
        }
        return hits;
    }

    private void lookAtMatch() {
        List<FactoryGraph.Node> hits = matches();
        if (hits.isEmpty()) {
            return;
        }
        FactoryGraph.Node node = hits.get(Math.floorMod(found, hits.size()));
        double[] at = positions.get(node.key());
        panX = width / 2.0 - (at[0] + widths.get(node.key()) / 2.0) * scale();
        panY = height / 2.0 - (at[1] + nodeHeight(node) / 2.0) * scale();
    }

    private void drawSearch(GuiGraphicsExtractor graphics) {
        if (query == null) {
            return;
        }
        int hits = matches().size();
        String shown = Component.translatable("screen.factorynetwork.nodes.search").getString()
                + " " + query + "_";
        String count = query.isEmpty() ? "" : hits == 0
                ? Component.translatable("screen.factorynetwork.nodes.search.none").getString()
                : (Math.floorMod(found, hits) + 1) + "/" + hits;
        int boxWidth = Math.max(160, font.width(shown) + font.width(count) + 20);
        graphics.fill(x + 6, y + 6, x + 6 + boxWidth, y + 20, 0xF0101412);
        CodeScreen.outline(graphics, x + 6, y + 6, x + 6 + boxWidth, y + 20, 0xFF39443D);
        graphics.text(font, shown, x + 10, y + 9, TerminalScreen.TEXT, false);
        graphics.text(font, count, x + 6 + boxWidth - 4 - font.width(count), y + 9,
                hits == 0 ? TerminalScreen.BAD : TerminalScreen.TEXT_DIM, false);
    }

    // ---- Words and colours ------------------------------------------------

    private static String kindLabel(FactoryGraph.Kind kind) {
        return Component.translatable("screen.factorynetwork.nodes.kind."
                + kind.name().toLowerCase(Locale.ROOT)).getString();
    }

    /**
     * A row label: the language's own word where it is one (filter, rate),
     * a translation where the graph made it up (statements).
     */
    private static String rowLabel(String label) {
        String key = "screen.factorynetwork.nodes.row." + label;
        return net.minecraft.client.resources.language.I18n.exists(key)
                ? Component.translatable(key).getString() : label;
    }

    private static String pinLabel(String pin) {
        return Component.translatable("screen.factorynetwork.nodes.pin." + pin).getString();
    }

    private static int colourOf(FactoryGraph.Kind kind) {
        return switch (kind) {
            case DEVICE, BUILTIN, PATTERN -> 0xFF2F4A5C;
            case WORKER -> 0xFF2E5A3C;
            case GROUP, STORE -> 0xFF4A3F66;
            case RECIPE, STOCK -> 0xFF6A4E22;
            case DISPLAY -> 0xFF3D5560;
            case ON, FN, EVENT -> 0xFF5E2E3A;
            default -> 0xFF3A443F;
        };
    }
}
