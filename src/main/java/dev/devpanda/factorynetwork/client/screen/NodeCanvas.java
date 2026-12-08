package dev.devpanda.factorynetwork.client.screen;

import dev.devpanda.factorynetwork.lang.Span;
import dev.devpanda.factorynetwork.lang.graph.FactoryGraph;
import dev.devpanda.factorynetwork.lang.graph.GraphLayout;
import dev.devpanda.factorynetwork.lang.parse.Parser;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/**
 * The node view of a file: a surface to pan and zoom, with a box per
 * declaration and per device, and the wires between them.
 *
 * <p><b>A view, not a second program.</b> What it shows is built from the
 * text each time the text changes ({@link #show}); it keeps nothing of its
 * own but where the boxes stand and where one is looking.
 *
 * <p><b>Fixed zoom steps.</b> Minecraft's font is drawn from pixels, and at
 * an odd factor it smears. Three steps — half, whole, one and a half — stay
 * readable.
 */
public class NodeCanvas {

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
    /** Double-click on a box: to the declaration in the text. */
    private final Consumer<Span> openInText;

    private FactoryGraph graph = new FactoryGraph(java.util.List.of(), java.util.List.of());
    /** Where each box stands, in surface units; kept across rebuilds. */
    private final Map<String, double[]> positions = new HashMap<>();
    private final Map<String, Integer> widths = new HashMap<>();

    private double panX = 20;
    private double panY = 20;
    private int zoom = 1;

    private String dragging;
    private double grabX;
    private double grabY;
    private boolean panning;
    private double lastX;
    private double lastY;
    private long lastClick;
    private String lastClicked;

    public NodeCanvas(Font font, int x, int y, int width, int height, Consumer<Span> openInText) {
        this.font = font;
        this.x = x;
        this.y = y;
        this.width = width;
        this.height = height;
        this.openInText = openInText;
    }

    /**
     * Builds the graph from this text. Boxes already on the surface stay
     * where they are; new ones go where the text remembers them, or into
     * their column.
     */
    public void show(String source) {
        Parser.ParseResult parsed = Parser.parse(source);
        graph = FactoryGraph.of(parsed.program());
        Map<String, GraphLayout.Point> remembered = GraphLayout.read(source);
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

    /** The largest zoom step at which everything is in view, and centred. */
    private void fit() {
        double[] bounds = bounds();
        double wide = bounds[2] - bounds[0] + 40;
        double tall = bounds[3] - bounds[1] + 40;
        zoom = 0;
        for (int step = ZOOMS.length - 1; step >= 0; step--) {
            if (wide * ZOOMS[step] <= width && tall * ZOOMS[step] <= height) {
                zoom = step;
                break;
            }
        }
        panX = (width - (bounds[2] - bounds[0]) * scale()) / 2 - bounds[0] * scale();
        panY = Math.min(20, (height - (bounds[3] - bounds[1]) * scale()) / 2) - bounds[1] * scale();
    }

    /** Whether the view was fitted to the graph yet; only the first time. */
    private boolean fitted;

    /** Another file: its own positions, and the view fitted anew. */
    public void reset() {
        positions.clear();
        fitted = false;
    }

    public FactoryGraph graph() {
        return graph;
    }

    private int measure(FactoryGraph.Node node) {
        int wanted = font.width(node.title()) + font.width(kindLabel(node.kind())) + 20;
        for (FactoryGraph.Row row : node.rows()) {
            wanted = Math.max(wanted, font.width(rowLabel(row.label())) + font.width(row.value()) + 16);
        }
        int pins = 0;
        for (int i = 0; i < GraphLayout.pinLines(node); i++) {
            String in = i < node.inputs().size() ? pinLabel(node.inputs().get(i)) : "";
            String out = i < node.outputs().size() ? pinLabel(node.outputs().get(i)) : "";
            pins = Math.max(pins, font.width(in) + font.width(out) + 24);
        }
        return Math.max(MIN_WIDTH, Math.min(MAX_WIDTH, Math.max(wanted, pins)));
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

    // ---- Drawing ----------------------------------------------------------

    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        graphics.fill(x, y, x + width, y + height, 0xFF111614);
        graphics.enableScissor(x, y, x + width, y + height);
        drawGrid(graphics);

        graphics.pose().pushMatrix();
        graphics.pose().translate((float) (x + panX), (float) (y + panY));
        graphics.pose().scale(scale(), scale());
        for (FactoryGraph.Wire wire : graph.wires()) {
            drawWire(graphics, wire);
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
        graphics.disableScissor();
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
        graphics.fill(left - 1, top - 1, left + nodeWidth + 1, bottom + 1,
                hit ? TerminalScreen.ACCENT : 0xFF080A09);
        graphics.fill(left, top, left + nodeWidth, bottom, 0xFF1E2522);
        graphics.fill(left, top, left + nodeWidth, top + HEADER, colour);

        String kind = kindLabel(node.kind());
        graphics.text(font, font.plainSubstrByWidth(node.title(),
                        nodeWidth - font.width(kind) - 12), left + 4, top + 3,
                TerminalScreen.TEXT, false);
        graphics.text(font, kind, left + nodeWidth - font.width(kind) - 4, top + 3,
                TerminalScreen.TEXT_DIM, false);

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
        for (FactoryGraph.Row row : node.rows()) {
            String rowLabel = rowLabel(row.label());
            int labelWidth = font.width(rowLabel);
            graphics.text(font, rowLabel, left + 4, line, TerminalScreen.TEXT_FAINT, false);
            graphics.text(font, font.plainSubstrByWidth(row.value(), nodeWidth - labelWidth - 12),
                    left + 8 + labelWidth, line, TerminalScreen.TEXT, false);
            line += ROW;
        }
    }

    /** Where a pin sits on the surface: the middle of its square. */
    private double[] pin(String key, String pin, boolean output) {
        FactoryGraph.Node node = graph.node(key);
        double[] at = positions.get(key);
        if (node == null || at == null) {
            return null;
        }
        java.util.List<String> pins = output ? node.outputs() : node.inputs();
        int index = Math.max(0, pins.indexOf(pin));
        double px = output ? at[0] + widths.get(key) : at[0];
        double py = at[1] + HEADER + 1 + index * ROW + 2 + PIN / 2.0;
        return new double[] {px, py};
    }

    /**
     * A wire as a curve from the output to the input.
     *
     * <p>The GUI has no line to draw, so the curve is laid out of small
     * squares, about one per unit of length.
     */
    private void drawWire(GuiGraphicsExtractor graphics, FactoryGraph.Wire wire) {
        double[] from = pin(wire.from(), wire.fromPin(), true);
        double[] to = pin(wire.to(), wire.toPin(), false);
        if (from == null || to == null) {
            return;
        }
        double reach = Math.max(30, Math.abs(to[0] - from[0]) / 2);
        double c1x = from[0] + reach;
        double c2x = to[0] - reach;
        // First a coarse polyline, then each piece filled pixel by pixel:
        // sampling the curve evenly in t leaves gaps where it runs fast.
        int pieces = 32;
        double lastX = from[0];
        double lastY = from[1];
        for (int i = 1; i <= pieces; i++) {
            double t = i / (double) pieces;
            double u = 1 - t;
            double px = u * u * u * from[0] + 3 * u * u * t * c1x + 3 * u * t * t * c2x + t * t * t * to[0];
            double py = u * u * u * from[1] + 3 * u * u * t * from[1] + 3 * u * t * t * to[1] + t * t * t * to[1];
            line(graphics, lastX, lastY, px, py, 0xFF8FA89A);
            lastX = px;
            lastY = py;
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
        // The part that is in view, as a frame.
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
        if (!inside(mouseX, mouseY) || overMap(mouseX, mouseY) || dragging != null) {
            return;
        }
        FactoryGraph.Node node = nodeAt(toSurfaceX(mouseX), toSurfaceY(mouseY));
        if (node != null && node.span() != null) {
            graphics.setTooltipForNextFrame(
                    Component.translatable("screen.factorynetwork.nodes.open_text"), mouseX, mouseY);
        }
    }

    // ---- Input ------------------------------------------------------------

    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (!inside(mouseX, mouseY)) {
            return false;
        }
        if (button == 0 && overMap(mouseX, mouseY)) {
            lookAtMapPoint(mouseX, mouseY);
            return true;
        }
        lastX = mouseX;
        lastY = mouseY;
        double surfaceX = toSurfaceX(mouseX);
        double surfaceY = toSurfaceY(mouseY);
        FactoryGraph.Node node = button == 0 ? nodeAt(surfaceX, surfaceY) : null;
        if (node == null) {
            panning = true;
            return true;
        }
        long now = System.currentTimeMillis();
        if (node.key().equals(lastClicked) && now - lastClick < 350 && node.span() != null) {
            lastClicked = null;
            openInText.accept(node.span());
            return true;
        }
        lastClicked = node.key();
        lastClick = now;
        dragging = node.key();
        double[] at = positions.get(node.key());
        grabX = surfaceX - at[0];
        grabY = surfaceY - at[1];
        // The box taken is drawn on top: it moves to the end of the order.
        java.util.List<FactoryGraph.Node> reordered = new java.util.ArrayList<>(graph.nodes());
        reordered.remove(node);
        reordered.add(node);
        graph = new FactoryGraph(reordered, graph.wires());
        return true;
    }

    public boolean mouseDragged(double mouseX, double mouseY, int button) {
        if (dragging != null) {
            double[] at = positions.get(dragging);
            if (at != null) {
                at[0] = Math.round(toSurfaceX(mouseX) - grabX);
                at[1] = Math.round(toSurfaceY(mouseY) - grabY);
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
        boolean was = dragging != null || panning;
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

    // ---- Search -----------------------------------------------------------

    /**
     * Ctrl+F: a line at the top that finds a box by its name. In a big file
     * one knows what one wants, not where it stands.
     */
    private StringBuilder query;
    private int found;

    public boolean isSearching() {
        return query != null;
    }

    public boolean keyPressed(int key, boolean control) {
        if (key == 70 && control) {
            query = new StringBuilder();
            found = 0;
            return true;
        }
        if (query == null) {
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
        if (query == null || character < ' ') {
            return query != null;
        }
        query.append(character);
        found = 0;
        lookAtMatch();
        return true;
    }

    private java.util.List<FactoryGraph.Node> matches() {
        String wanted = query.toString().toLowerCase(Locale.ROOT);
        java.util.List<FactoryGraph.Node> hits = new java.util.ArrayList<>();
        for (FactoryGraph.Node node : graph.nodes()) {
            if (!wanted.isEmpty() && node.title().toLowerCase(Locale.ROOT).contains(wanted)) {
                hits.add(node);
            }
        }
        return hits;
    }

    private void lookAtMatch() {
        java.util.List<FactoryGraph.Node> hits = matches();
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
