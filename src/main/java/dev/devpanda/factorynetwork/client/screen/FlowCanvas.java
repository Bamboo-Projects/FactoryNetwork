package dev.devpanda.factorynetwork.client.screen;

import dev.devpanda.factorynetwork.lang.Msg;
import dev.devpanda.factorynetwork.util.Texts;
import dev.devpanda.factorynetwork.lang.Span;
import dev.devpanda.factorynetwork.lang.ast.Block;
import dev.devpanda.factorynetwork.lang.ast.Decl;
import dev.devpanda.factorynetwork.lang.ast.Stmt;
import dev.devpanda.factorynetwork.lang.graph.FlowGraph;
import dev.devpanda.factorynetwork.lang.graph.GraphEdit;
import dev.devpanda.factorynetwork.lang.parse.Parser;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The flow level of the node view: what runs inside one {@code on} or
 * {@code fn}.
 *
 * <p><b>Top to bottom, like the text.</b> Statements stand in a column in the
 * order they run; a branch or a loop opens its blocks below it, indented,
 * with a flow wire into each. What a statement computes stands to its right:
 * a node per operator, call or member, wired into the row that uses it, and
 * plain values right in the row.
 *
 * <p><b>Everything can be typed.</b> A value, an expression, a whole simple
 * statement: a click opens a field, Enter writes it into the text where it
 * stood. New statements come from the menu, in the place the menu was opened
 * for. The structure cannot be broken, because there is no wire one could
 * draw that the text has no form for.
 */
public class FlowCanvas {

    /** What the flow view needs from the window around it. */
    public interface Host {

        String text();

        void apply(String text);

        void openInText(Span span);

        /** Back to the factory level. */
        void back();

        /** The name of the open file, for breakpoints. */
        String file();
    }

    private static final float[] ZOOMS = {0.5F, 1.0F, 1.5F};
    private static final int HEADER = 12;
    private static final int ROW = 10;
    private static final int GAP_Y = 10;
    private static final int INDENT = 40;
    private static final int EXPR_GAP = 22;
    private static final int TOP_BAR = 16;

    /** What a new statement of each kind starts as. */
    private static final Map<String, String> TEMPLATES = new LinkedHashMap<>();

    static {
        TEMPLATES.put("let", "let " + Msg.of("msg.factorynetwork.sample.value") + " = 0");
        TEMPLATES.put("assign", Msg.of("msg.factorynetwork.sample.value") + " = 0");
        TEMPLATES.put("if", "if true {\n}");
        TEMPLATES.put("for", "for x in 1..3 {\n}");
        TEMPLATES.put("while", "while false {\n}");
        TEMPLATES.put("move", "move 1 item:stone from " + Msg.of("msg.factorynetwork.sample.from")
                + " to " + Msg.of("msg.factorynetwork.sample.to"));
        TEMPLATES.put("call", "log(\"" + Msg.of("msg.factorynetwork.sample.hello") + "\")");
        TEMPLATES.put("emit", "emit " + Msg.of("msg.factorynetwork.sample.event") + "()");
        TEMPLATES.put("sleep", "sleep 1s");
        TEMPLATES.put("return", "return");
        TEMPLATES.put("break", "break");
        TEMPLATES.put("continue", "continue");
    }

    private final Font font;
    private final int x;
    private final int y;
    private final int width;
    private final int height;
    private final Host host;

    /** Which declaration is shown: its kind, its name, and which of that name. */
    private boolean isFn;
    private String name;
    private int index;

    private String source = "";
    private Decl declaration;
    private FlowGraph graph;

    private final Map<Integer, double[]> positions = new HashMap<>();
    private final Map<Integer, int[]> sizes = new HashMap<>();
    /** Empty blocks get a small "+" box to put the first statement into. */
    private final List<Object[]> placeholders = new ArrayList<>();
    /** Which expression feeds an input: key is owner id, statement flag and index. */
    private final Map<String, Integer> feeds = new HashMap<>();

    private double panX = 20;
    private double panY = 20 + TOP_BAR;
    private int zoom = 1;
    private boolean panning;
    private double lastX;
    private double lastY;

    /** What is being typed, and where it goes in the text. */
    private Span editing;
    private int editingNode = -1;
    private int editingInput = -1;
    private StringBuilder editingText;

    private ContextMenu menu;

    /** The compiler's messages for this file, to mark the nodes they are about. */
    private List<dev.devpanda.factorynetwork.lang.Diagnostic> problems = List.of();

    public FlowCanvas(Font font, int x, int y, int width, int height, Host host) {
        this.font = font;
        this.x = x;
        this.y = y;
        this.width = width;
        this.height = height;
        this.host = host;
    }

    // ---- What is shown ----------------------------------------------------

    /** Shows the flow of this declaration. */
    public void open(Decl shown, String text) {
        isFn = shown instanceof Decl.Fn;
        name = shown.name();
        index = 0;
        Parser.ParseResult parsed = Parser.parse(text);
        for (Decl candidate : parsed.program().declarations()) {
            if (candidate == shown || candidate.span().start() == shown.span().start()) {
                break;
            }
            if (matches(candidate)) {
                index++;
            }
        }
        panX = 20;
        panY = 20 + TOP_BAR;
        editing = null;
        menu = null;
        show(text);
    }

    private boolean matches(Decl candidate) {
        return isFn ? candidate instanceof Decl.Fn && candidate.name().equals(name)
                : candidate instanceof Decl.On && candidate.name().equals(name);
    }

    /** Rebuilds from the text; if the declaration is gone, back to the factory. */
    public void show(String text) {
        source = text;
        Decl found = null;
        int seen = 0;
        for (Decl candidate : Parser.parse(text).program().declarations()) {
            if (matches(candidate)) {
                if (seen == index) {
                    found = candidate;
                    break;
                }
                seen++;
            }
        }
        if (found == null) {
            host.back();
            return;
        }
        declaration = found;
        graph = FlowGraph.of(found);
        layout();
    }

    private String title() {
        if (declaration instanceof Decl.Fn fn) {
            List<String> parameters = new ArrayList<>();
            for (Decl.Param parameter : fn.parameters()) {
                parameters.add(parameter.type() == null ? parameter.name() : parameter.name() + ": " + parameter.type());
            }
            return "fn " + fn.name() + "(" + String.join(", ", parameters) + ")";
        }
        Decl.On on = (Decl.On) declaration;
        return "on " + on.name() + (on.devices().isEmpty() ? "" : "[" + String.join(", ", on.devices()) + "]")
                + "(" + String.join(", ", on.parameters()) + ")";
    }

    private Block body() {
        return declaration instanceof Decl.Fn fn ? fn.body() : ((Decl.On) declaration).body();
    }

    public void setProblems(List<dev.devpanda.factorynetwork.lang.Diagnostic> problems) {
        this.problems = problems;
    }

    /** The first message inside this span, errors first, or null. */
    private dev.devpanda.factorynetwork.lang.Diagnostic problemIn(Span span) {
        dev.devpanda.factorynetwork.lang.Diagnostic found = null;
        for (dev.devpanda.factorynetwork.lang.Diagnostic problem : problems) {
            int at = problem.span().start();
            if (at >= span.start() && at < span.end() && (found == null || problem.isError() && !found.isError())) {
                found = problem;
            }
        }
        return found;
    }

    /** A breakpoint goes by line, as in the text editor. */
    private boolean hasBreakpoint(FlowGraph.StmtNode node) {
        return dev.devpanda.factorynetwork.client.ClientBreakpoints.has(host.file(), node.span().line());
    }

    // ---- Layout -----------------------------------------------------------

    private void layout() {
        positions.clear();
        sizes.clear();
        placeholders.clear();
        feeds.clear();
        for (FlowGraph.DataWire wire : graph.data()) {
            feeds.put(wire.to() + (wire.toStatement() ? "s" : "e") + wire.index(), wire.from());
        }
        Map<Block, List<FlowGraph.StmtNode>> byBlock = new IdentityHashMap<>();
        for (FlowGraph.StmtNode node : graph.statements()) {
            byBlock.computeIfAbsent(node.in(), ignored -> new ArrayList<>()).add(node);
        }
        layoutBlock(body(), byBlock, 0, 0);
    }

    private int layoutBlock(Block block, Map<Block, List<FlowGraph.StmtNode>> byBlock, int left, int top) {
        List<FlowGraph.StmtNode> nodes = byBlock.getOrDefault(block, List.of());
        if (nodes.isEmpty()) {
            placeholders.add(new Object[] {block, left, top});
            return top + 14 + GAP_Y;
        }
        int at = top;
        for (FlowGraph.StmtNode node : nodes) {
            int[] size = statementSize(node);
            positions.put(node.id(), new double[] {left, at});
            sizes.put(node.id(), size);
            int treeBottom = at;
            int cursor = at;
            for (int i = 0; i < node.inputs().size(); i++) {
                Integer child = feeds.get(node.id() + "s" + i);
                if (child != null) {
                    cursor = layoutExpression(child, left + size[0] + EXPR_GAP,
                            Math.max(cursor, at + HEADER + i * ROW));
                    treeBottom = Math.max(treeBottom, cursor);
                }
            }
            at = Math.max(at + size[1], treeBottom) + GAP_Y;
            for (Block inner : node.blocks()) {
                at = layoutBlock(inner, byBlock, left + INDENT, at);
            }
        }
        return at;
    }

    private int layoutExpression(int id, int left, int top) {
        FlowGraph.ExprNode node = expression(id);
        int[] size = expressionSize(node);
        positions.put(id, new double[] {left, top});
        sizes.put(id, size);
        int cursor = top;
        int bottom = top + size[1];
        for (int i = 0; i < node.inputs().size(); i++) {
            Integer child = feeds.get(id + "e" + i);
            if (child != null) {
                cursor = layoutExpression(child, left + size[0] + EXPR_GAP,
                        Math.max(cursor, top + HEADER + i * ROW));
                bottom = Math.max(bottom, cursor);
            }
        }
        return bottom + 4;
    }

    private int[] statementSize(FlowGraph.StmtNode node) {
        int wide = font.width(statementTitle(node)) + 16;
        for (FlowGraph.Input input : node.inputs()) {
            wide = Math.max(wide, font.width(inputLabel(input.label())) + font.width(inputValue(input)) + 18);
        }
        for (String branch : node.branches()) {
            wide = Math.max(wide, font.width(branchLabel(branch)) + 16);
        }
        wide = Math.max(110, Math.min(260, wide));
        int rows = node.inputs().size() + node.branches().size();
        return new int[] {wide, HEADER + Math.max(0, rows) * ROW + 3};
    }

    private int[] expressionSize(FlowGraph.ExprNode node) {
        int wide = font.width(expressionTitle(node)) + 14;
        for (FlowGraph.Input input : node.inputs()) {
            wide = Math.max(wide, font.width(inputLabel(input.label())) + font.width(inputValue(input)) + 18);
        }
        wide = Math.max(60, Math.min(220, wide));
        return new int[] {wide, HEADER + Math.max(0, node.inputs().size()) * ROW + 3};
    }

    private FlowGraph.ExprNode expression(int id) {
        for (FlowGraph.ExprNode node : graph.expressions()) {
            if (node.id() == id) {
                return node;
            }
        }
        throw new IllegalStateException("kein Ausdruck " + id);
    }

    private FlowGraph.StmtNode statement(int id) {
        for (FlowGraph.StmtNode node : graph.statements()) {
            if (node.id() == id) {
                return node;
            }
        }
        return null;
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

    /** The node under a surface point: statement or expression id, or -1. */
    private int nodeAt(double sx, double sy) {
        for (Map.Entry<Integer, double[]> entry : positions.entrySet()) {
            double[] at = entry.getValue();
            int[] size = sizes.get(entry.getKey());
            if (sx >= at[0] && sx < at[0] + size[0] && sy >= at[1] && sy < at[1] + size[1]) {
                return entry.getKey();
            }
        }
        return -1;
    }

    private Object[] placeholderAt(double sx, double sy) {
        for (Object[] placeholder : placeholders) {
            int px = (int) placeholder[1];
            int py = (int) placeholder[2];
            if (sx >= px && sx < px + 16 && sy >= py && sy < py + 14) {
                return placeholder;
            }
        }
        return null;
    }

    // ---- Drawing ----------------------------------------------------------

    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        graphics.fill(x, y, x + width, y + height, 0xFF111614);
        graphics.enableScissor(x, y, x + width, y + height);
        graphics.pose().pushMatrix();
        graphics.pose().translate((float) (x + panX), (float) (y + panY));
        graphics.pose().scale(scale(), scale());

        drawFlowWires(graphics);
        for (FlowGraph.DataWire wire : graph.data()) {
            double[] from = positions.get(wire.from());
            double[] to = positions.get(wire.to());
            int[] toSize = sizes.get(wire.to());
            if (from == null || to == null) {
                continue;
            }
            double ty = to[1] + HEADER + wire.index() * ROW + 4;
            curve(graphics, from[0], from[1] + 6, to[0] + toSize[0], ty, true, 0xFF6FA8C8);
        }
        for (FlowGraph.StmtNode node : graph.statements()) {
            drawStatement(graphics, node);
        }
        for (FlowGraph.ExprNode node : graph.expressions()) {
            drawExpression(graphics, node);
        }
        for (Object[] placeholder : placeholders) {
            int px = (int) placeholder[1];
            int py = (int) placeholder[2];
            graphics.fill(px, py, px + 16, py + 14, 0xFF232B27);
            CodeScreen.outline(graphics, px, py, px + 16, py + 14, 0xFF39443D);
            graphics.text(font, "+", px + 5, py + 3, TerminalScreen.ACCENT, false);
        }
        graphics.pose().popMatrix();

        drawTopBar(graphics, mouseX, mouseY);
        graphics.disableScissor();
        if (menu != null) {
            menu.extractRenderState(graphics, mouseX, mouseY);
        }
    }

    /** The line at the top: back to the factory, and what is shown. */
    private void drawTopBar(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        graphics.fill(x, y, x + width, y + TOP_BAR, 0xF0101412);
        Component back = Component.translatable("screen.factorynetwork.flow.back");
        boolean hovered = overBack(mouseX, mouseY);
        graphics.fill(x + 4, y + 3, x + 10 + font.width(back), y + 13,
                hovered ? TerminalScreen.BUTTON_HOVER : TerminalScreen.BUTTON);
        graphics.text(font, back, x + 7, y + 4, TerminalScreen.TEXT, false);
        graphics.text(font, title(), x + 18 + font.width(back), y + 4, TerminalScreen.ACCENT, false);
    }

    private boolean overBack(double mouseX, double mouseY) {
        Component back = Component.translatable("screen.factorynetwork.flow.back");
        return mouseX >= x + 4 && mouseX < x + 10 + font.width(back) && mouseY >= y + 3 && mouseY < y + 13;
    }

    private void drawFlowWires(GuiGraphicsExtractor graphics) {
        for (FlowGraph.FlowWire wire : graph.flow()) {
            double[] to = positions.get(wire.to());
            if (to == null) {
                continue;
            }
            if (wire.from() < 0) {
                continue;
            }
            double[] from = positions.get(wire.from());
            int[] size = sizes.get(wire.from());
            FlowGraph.StmtNode source = statement(wire.from());
            double fx;
            double fy;
            if ("next".equals(wire.pin())) {
                fx = from[0] + 6;
                fy = from[1] + size[1];
            } else {
                int branch = source.branches().indexOf(wire.pin());
                fx = from[0];
                fy = from[1] + HEADER + (source.inputs().size() + branch) * ROW + 4;
            }
            curve(graphics, fx, fy, to[0] + 6, to[1], false, 0xFFE0E6E2);
        }
        // From the branch outputs of empty blocks to their placeholder.
        for (FlowGraph.StmtNode node : graph.statements()) {
            for (int b = 0; b < node.blocks().size(); b++) {
                for (Object[] placeholder : placeholders) {
                    if (placeholder[0] == node.blocks().get(b)) {
                        double[] from = positions.get(node.id());
                        double fy = from[1] + HEADER + (node.inputs().size() + b) * ROW + 4;
                        curve(graphics, from[0], fy, (int) placeholder[1] + 8, (int) placeholder[2], false,
                                0xFF5D6862);
                    }
                }
            }
        }
    }

    /** A wire: sideways for data, downwards for flow. */
    private static void curve(GuiGraphicsExtractor graphics, double x0, double y0, double x1, double y1,
                              boolean sideways, int colour) {
        double lastX = x0;
        double lastY = y0;
        for (int i = 1; i <= 24; i++) {
            double t = i / 24.0;
            double u = 1 - t;
            double px;
            double py;
            if (sideways) {
                double reach = Math.max(16, Math.abs(x1 - x0) / 2);
                px = u * u * u * x0 + 3 * u * u * t * (x0 - reach) + 3 * u * t * t * (x1 + reach) + t * t * t * x1;
                py = u * u * u * y0 + 3 * u * u * t * y0 + 3 * u * t * t * y1 + t * t * t * y1;
            } else {
                double reach = Math.max(10, Math.abs(y1 - y0) / 2);
                px = u * u * u * x0 + 3 * u * u * t * x0 + 3 * u * t * t * x1 + t * t * t * x1;
                py = u * u * u * y0 + 3 * u * u * t * (y0 + reach) + 3 * u * t * t * (y1 - reach) + t * t * t * y1;
            }
            line(graphics, lastX, lastY, px, py, colour);
            lastX = px;
            lastY = py;
        }
    }

    private static void line(GuiGraphicsExtractor graphics, double x0, double y0, double x1, double y1,
                             int colour) {
        int steps = (int) Math.max(1, Math.ceil(Math.max(Math.abs(x1 - x0), Math.abs(y1 - y0))));
        for (int i = 0; i <= steps; i++) {
            int px = (int) Math.round(x0 + (x1 - x0) * i / steps);
            int py = (int) Math.round(y0 + (y1 - y0) * i / steps);
            graphics.fill(px, py, px + 1, py + 1, colour);
        }
    }

    private void drawStatement(GuiGraphicsExtractor graphics, FlowGraph.StmtNode node) {
        double[] at = positions.get(node.id());
        int[] size = sizes.get(node.id());
        if (at == null) {
            return;
        }
        int left = (int) at[0];
        int top = (int) at[1];
        int right = left + size[0];
        int bottom = top + size[1];
        int colour = switch (node.kind()) {
            case "if", "for", "while" -> 0xFF5A4A22;
            case "return", "break", "continue" -> 0xFF5E2E3A;
            case "invalid" -> 0xFF7A2020;
            default -> 0xFF2E5A3C;
        };
        // A message about this statement colours its frame, and only its own:
        // one inside a block belongs to the statement in the block.
        dev.devpanda.factorynetwork.lang.Diagnostic problem = node.blocks().isEmpty()
                ? problemIn(node.span()) : null;
        int frame = problem == null ? 0xFF080A09 : problem.isError() ? TerminalScreen.BAD : TerminalScreen.WARN;
        graphics.fill(left - 1, top - 1, right + 1, bottom + 1, frame);
        graphics.fill(left, top, right, bottom, 0xFF1E2522);
        graphics.fill(left, top, right, top + HEADER, colour);
        if (hasBreakpoint(node)) {
            graphics.fill(right - 9, top + 3, right - 3, top + 9, 0xFFE05C5C);
        }
        // Flow in at the top, flow on at the bottom.
        graphics.fill(left + 4, top - 2, left + 9, top + 1, 0xFFE0E6E2);
        if (!"return".equals(node.kind()) && !"break".equals(node.kind()) && !"continue".equals(node.kind())) {
            graphics.fill(left + 4, bottom - 1, left + 9, bottom + 2, 0xFFE0E6E2);
        }
        if (editingNode == node.id() && editingInput < 0) {
            drawInput(graphics, left + 2, top + 1, size[0] - 4);
        } else {
            graphics.text(font, font.plainSubstrByWidth(statementTitle(node), size[0] - 8), left + 4, top + 2,
                    TerminalScreen.TEXT, false);
        }
        int row = top + HEADER;
        for (int i = 0; i < node.inputs().size(); i++) {
            drawInputRow(graphics, node.id(), true, i, node.inputs().get(i), left, right, row);
            row += ROW;
        }
        for (String branch : node.branches()) {
            graphics.fill(left - 2, row + 2, left + 2, row + 6, 0xFFE0E6E2);
            graphics.text(font, branchLabel(branch), left + 5, row + 1, TerminalScreen.ACCENT, false);
            row += ROW;
        }
    }

    private void drawExpression(GuiGraphicsExtractor graphics, FlowGraph.ExprNode node) {
        double[] at = positions.get(node.id());
        int[] size = sizes.get(node.id());
        if (at == null) {
            return;
        }
        int left = (int) at[0];
        int top = (int) at[1];
        int right = left + size[0];
        int bottom = top + size[1];
        graphics.fill(left - 1, top - 1, right + 1, bottom + 1, 0xFF080A09);
        graphics.fill(left, top, right, bottom, 0xFF1E2522);
        graphics.fill(left, top, right, top + HEADER, 0xFF2F4A5C);
        // The value goes out on the left, into the row that uses it.
        graphics.fill(left - 2, top + 4, left + 2, top + 8, 0xFF6FA8C8);
        if (editingNode == node.id() && editingInput < 0) {
            drawInput(graphics, left + 2, top + 1, size[0] - 4);
        } else {
            graphics.text(font, font.plainSubstrByWidth(expressionTitle(node), size[0] - 8), left + 4, top + 2,
                    TerminalScreen.TEXT, false);
        }
        int row = top + HEADER;
        for (int i = 0; i < node.inputs().size(); i++) {
            drawInputRow(graphics, node.id(), false, i, node.inputs().get(i), left, right, row);
            row += ROW;
        }
    }

    private void drawInputRow(GuiGraphicsExtractor graphics, int owner, boolean isStatement, int index,
                              FlowGraph.Input input, int left, int right, int row) {
        String label = inputLabel(input.label());
        graphics.text(font, label, left + 4, row + 1, TerminalScreen.TEXT_FAINT, false);
        int valueX = left + 8 + font.width(label);
        if (editingNode == owner && editingInput == index) {
            drawInput(graphics, valueX - 2, row, right - valueX);
            return;
        }
        if (input.inline()) {
            valueX += NodeCanvas.drawIcon(graphics, input.text(), valueX, row + 1);
            graphics.text(font, font.plainSubstrByWidth(input.text(), right - valueX - 4), valueX, row + 1,
                    TerminalScreen.TEXT, false);
        } else {
            // Fed by a wire: the pin on the right edge, where it comes in.
            graphics.fill(right - 2, row + 2, right + 2, row + 6, 0xFF6FA8C8);
        }
    }

    private void drawInput(GuiGraphicsExtractor graphics, int left, int top, int wide) {
        graphics.fill(left, top, left + wide, top + 10, 0xFF080A09);
        String text = editingText + "_";
        while (font.width(text) > wide - 4 && text.length() > 1) {
            text = text.substring(1);
        }
        graphics.text(font, text, left + 2, top + 1, TerminalScreen.ACCENT, false);
    }

    public void renderTooltip(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        if (!inside(mouseX, mouseY) || menu != null || editing != null || mouseY < y + TOP_BAR) {
            return;
        }
        double sx = toSurfaceX(mouseX);
        double sy = toSurfaceY(mouseY);
        if (placeholderAt(sx, sy) != null) {
            graphics.setTooltipForNextFrame(Component.translatable("screen.factorynetwork.flow.add.hint"),
                    mouseX, mouseY);
            return;
        }
        int id = nodeAt(sx, sy);
        if (id < 0) {
            return;
        }
        FlowGraph.StmtNode node = statement(id);
        Span span = node != null ? node.span() : expression(id).span();
        dev.devpanda.factorynetwork.lang.Diagnostic problem = node == null || node.blocks().isEmpty()
                ? problemIn(span) : null;
        List<Component> lines = new ArrayList<>();
        if (problem != null) {
            lines.add(Component.literal(Texts.show(problem.message())));
        }
        // What an expression is right now, asked of the network the way the
        // text editor asks when one hovers it.
        if (node == null) {
            String value = dev.devpanda.factorynetwork.client.LiveValues.hovering(
                    source.substring(span.start(), span.end()));
            if (value != null) {
                lines.add(Component.translatable("screen.factorynetwork.flow.live", value));
            }
        }
        lines.add(Component.translatable(node != null
                ? "screen.factorynetwork.flow.statement.hint" : "screen.factorynetwork.flow.expression.hint"));
        graphics.setTooltipForNextFrame(font, lines, java.util.Optional.empty(), mouseX, mouseY);
    }

    // ---- Words ------------------------------------------------------------

    private String statementTitle(FlowGraph.StmtNode node) {
        String kind = Component.translatable("screen.factorynetwork.flow.kind." + node.kind()).getString();
        return node.title().isEmpty() ? kind : kind + " " + node.title();
    }

    private static String expressionTitle(FlowGraph.ExprNode node) {
        return node.title();
    }

    private static String inputLabel(String label) {
        if (label.isEmpty()) {
            return "";
        }
        String key = "screen.factorynetwork.flow.in." + label;
        return net.minecraft.client.resources.language.I18n.exists(key)
                ? Component.translatable(key).getString() : label;
    }

    private static String inputValue(FlowGraph.Input input) {
        return input.inline() ? input.text() : "";
    }

    private static String branchLabel(String branch) {
        return Component.translatable("screen.factorynetwork.flow.branch." + branch).getString();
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
            commit();
            return false;
        }
        commit();
        if (button == 0 && overBack(mouseX, mouseY)) {
            host.back();
            return true;
        }
        lastX = mouseX;
        lastY = mouseY;
        double sx = toSurfaceX(mouseX);
        double sy = toSurfaceY(mouseY);
        Object[] placeholder = placeholderAt(sx, sy);
        if (placeholder != null) {
            Block block = (Block) placeholder[0];
            insertMenu(mouseX, mouseY, text -> GraphEdit.insertFirst(source, block, text));
            return true;
        }
        int id = nodeAt(sx, sy);
        if (id < 0) {
            if (button == 1 && body().statements().isEmpty()) {
                insertMenu(mouseX, mouseY, text -> GraphEdit.insertFirst(source, body(), text));
                return true;
            }
            panning = true;
            return true;
        }
        FlowGraph.StmtNode node = statement(id);
        if (button == 1) {
            double rowTop = positions.get(id)[1];
            int row = (int) Math.floor((sy - rowTop - HEADER) / ROW);
            List<FlowGraph.Input> rowInputs = node != null ? node.inputs() : expression(id).inputs();
            if (sy >= rowTop + HEADER && row >= 0 && row < rowInputs.size()
                    && rowInputs.get(row).span() != null) {
                mathMenu(mouseX, mouseY, rowInputs.get(row));
            } else if (node != null) {
                statementMenu(mouseX, mouseY, node);
            }
            return true;
        }
        if (button != 0) {
            panning = true;
            return true;
        }
        double top = positions.get(id)[1];
        int row = (int) Math.floor((sy - top - HEADER) / ROW);
        List<FlowGraph.Input> inputs = node != null ? node.inputs() : expression(id).inputs();
        if (sy < top + HEADER) {
            // The header: the whole thing, as text. For a statement only if
            // it has no block, or typing would throw the block away.
            if (node != null && node.blocks().isEmpty() && !"invalid".equals(node.kind())) {
                startEditing(id, -1, node.span(), source.substring(node.span().start(), node.span().end()));
            } else if (node == null) {
                FlowGraph.ExprNode expression = expression(id);
                startEditing(id, -1, expression.span(),
                        source.substring(expression.span().start(), expression.span().end()));
            }
            return true;
        }
        if (row >= 0 && row < inputs.size() && inputs.get(row).inline() && inputs.get(row).span() != null) {
            FlowGraph.Input input = inputs.get(row);
            startEditing(id, row, input.span(), input.text());
        } else if (row >= 0 && row < inputs.size() && inputs.get(row).span() != null) {
            // A wired input: the whole expression behind the wire, as text.
            FlowGraph.Input input = inputs.get(row);
            startEditing(id, row, input.span(), source.substring(input.span().start(), input.span().end()));
        }
        return true;
    }

    private void statementMenu(double mouseX, double mouseY, FlowGraph.StmtNode node) {
        List<ContextMenu.Entry> entries = new ArrayList<>();
        entries.add(new ContextMenu.Entry("screen.factorynetwork.flow.menu.after", true,
                () -> insertMenu(mouseX, mouseY, text -> GraphEdit.insertAfter(source, node.statement(), text))));
        entries.add(new ContextMenu.Entry("screen.factorynetwork.flow.menu.before", true,
                () -> insertMenu(mouseX, mouseY, text -> before(node, text))));
        List<Stmt> siblings = node.in().statements();
        int at = siblings.indexOf(node.statement());
        boolean realBlock = !isSyntheticElse(node);
        entries.add(new ContextMenu.Entry("screen.factorynetwork.flow.menu.up", realBlock && at > 0,
                () -> host.apply(GraphEdit.swap(source, siblings.get(at - 1), node.statement()))));
        entries.add(new ContextMenu.Entry("screen.factorynetwork.flow.menu.down",
                realBlock && at >= 0 && at < siblings.size() - 1,
                () -> host.apply(GraphEdit.swap(source, node.statement(), siblings.get(at + 1)))));
        entries.add(new ContextMenu.Entry("screen.factorynetwork.flow.menu.breakpoint", true,
                () -> dev.devpanda.factorynetwork.client.ClientBreakpoints.toggle(host.file(), node.span().line())));
        entries.add(new ContextMenu.Entry("screen.factorynetwork.nodes.menu.text", true,
                () -> host.openInText(node.span())));
        entries.add(new ContextMenu.Entry("screen.factorynetwork.nodes.menu.delete", realBlock,
                () -> host.apply(GraphEdit.removeStatement(source, node.statement()))));
        menu = new ContextMenu(font, (int) mouseX, (int) mouseY, entries);
    }

    /**
     * Computing with the mouse: the value of an input becomes one side of an
     * operator, the argument of a count, the opposite of itself. The printer
     * sets the parentheses, so the meaning is what the menu said.
     */
    private void mathMenu(double mouseX, double mouseY, FlowGraph.Input input) {
        Span span = input.span();
        dev.devpanda.factorynetwork.lang.ast.Expr value = GraphEdit.expression(
                source.substring(span.start(), span.end()));
        if (value == null) {
            return;
        }
        List<ContextMenu.Entry> entries = new ArrayList<>();
        dev.devpanda.factorynetwork.lang.ast.Expr.Binary.Op[] ops = {
                dev.devpanda.factorynetwork.lang.ast.Expr.Binary.Op.ADD,
                dev.devpanda.factorynetwork.lang.ast.Expr.Binary.Op.SUB,
                dev.devpanda.factorynetwork.lang.ast.Expr.Binary.Op.MUL,
                dev.devpanda.factorynetwork.lang.ast.Expr.Binary.Op.DIV,
                dev.devpanda.factorynetwork.lang.ast.Expr.Binary.Op.LT,
                dev.devpanda.factorynetwork.lang.ast.Expr.Binary.Op.GT,
                dev.devpanda.factorynetwork.lang.ast.Expr.Binary.Op.EQ,
                dev.devpanda.factorynetwork.lang.ast.Expr.Binary.Op.AND,
                dev.devpanda.factorynetwork.lang.ast.Expr.Binary.Op.OR};
        for (dev.devpanda.factorynetwork.lang.ast.Expr.Binary.Op op : ops) {
            boolean logical = op == dev.devpanda.factorynetwork.lang.ast.Expr.Binary.Op.AND
                    || op == dev.devpanda.factorynetwork.lang.ast.Expr.Binary.Op.OR;
            dev.devpanda.factorynetwork.lang.ast.Expr other = logical
                    ? new dev.devpanda.factorynetwork.lang.ast.Expr.BoolLit(true, null)
                    : new dev.devpanda.factorynetwork.lang.ast.Expr.IntLit(1, null);
            entries.add(new ContextMenu.Entry("… " + op.written() + " " + (logical ? "true" : "1"), true,
                    () -> replaceWith(span, new dev.devpanda.factorynetwork.lang.ast.Expr.Binary(op, value, other, null))));
        }
        entries.add(new ContextMenu.Entry("!( … )", true, () -> replaceWith(span,
                new dev.devpanda.factorynetwork.lang.ast.Expr.Unary(
                        dev.devpanda.factorynetwork.lang.ast.Expr.Unary.Op.NOT, value, null))));
        entries.add(new ContextMenu.Entry("storage.count( … )", true, () -> replaceWith(span,
                new dev.devpanda.factorynetwork.lang.ast.Expr.Call(
                        new dev.devpanda.factorynetwork.lang.ast.Expr.Member(
                                new dev.devpanda.factorynetwork.lang.ast.Expr.Builtin(
                                        dev.devpanda.factorynetwork.lang.ast.Expr.Builtin.Kind.STORAGE, null),
                                "count", null),
                        List.of(new dev.devpanda.factorynetwork.lang.ast.Expr.Argument(null, value, null)), null))));
        entries.add(new ContextMenu.Entry("log( … )", true, () -> replaceWith(span,
                new dev.devpanda.factorynetwork.lang.ast.Expr.Call(
                        new dev.devpanda.factorynetwork.lang.ast.Expr.Name("log", null),
                        List.of(new dev.devpanda.factorynetwork.lang.ast.Expr.Argument(null, value, null)), null))));
        menu = new ContextMenu(font, (int) mouseX, (int) mouseY, entries);
    }

    private void replaceWith(Span span, dev.devpanda.factorynetwork.lang.ast.Expr expression) {
        host.apply(GraphEdit.setValue(source, span,
                dev.devpanda.factorynetwork.lang.print.ManifoldPrinter.print(expression)));
    }

    /** An {@code else if} hangs in a block the text does not have; it cannot move inside it. */
    private boolean isSyntheticElse(FlowGraph.StmtNode node) {
        return node.in().span() == node.statement().span();
    }

    private String before(FlowGraph.StmtNode node, String text) {
        List<Stmt> siblings = node.in().statements();
        int at = siblings.indexOf(node.statement());
        return at > 0 ? GraphEdit.insertAfter(source, siblings.get(at - 1), text)
                : GraphEdit.insertFirst(source, node.in(), text);
    }

    /** The kinds of statement, each one inserting its template where {@code place} says. */
    private void insertMenu(double mouseX, double mouseY, java.util.function.UnaryOperator<String> place) {
        List<ContextMenu.Entry> entries = new ArrayList<>();
        for (Map.Entry<String, String> template : TEMPLATES.entrySet()) {
            entries.add(new ContextMenu.Entry("screen.factorynetwork.flow.kind." + template.getKey(), true,
                    () -> host.apply(place.apply(Texts.show(template.getValue())))));
        }
        menu = new ContextMenu(font, (int) mouseX, (int) mouseY, entries);
    }

    public boolean mouseDragged(double mouseX, double mouseY, int button) {
        if (!panning) {
            return false;
        }
        panX += mouseX - lastX;
        panY += mouseY - lastY;
        lastX = mouseX;
        lastY = mouseY;
        return true;
    }

    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        boolean was = panning;
        panning = false;
        return was;
    }

    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (!inside(mouseX, mouseY) || delta == 0) {
            return false;
        }
        int next = Math.max(0, Math.min(ZOOMS.length - 1, zoom + (delta > 0 ? 1 : -1)));
        double sx = toSurfaceX(mouseX);
        double sy = toSurfaceY(mouseY);
        zoom = next;
        panX = mouseX - x - sx * scale();
        panY = mouseY - y - sy * scale();
        return true;
    }

    // ---- Typing -----------------------------------------------------------

    private void startEditing(int node, int input, Span span, String text) {
        editing = span;
        editingNode = node;
        editingInput = input;
        editingText = new StringBuilder(text);
    }

    public boolean isEditing() {
        return editing != null;
    }

    /**
     * Where an item dragged from JEI can land: on every written value that
     * names one, and while a field is being typed, anywhere, into it.
     */
    public void itemDrops(List<CodeScreen.Drop> out) {
        if (editing != null) {
            out.add(new CodeScreen.Drop(x, y, x + width, y + height, this::dropIn));
            return;
        }
        if (graph == null) {
            return;
        }
        for (FlowGraph.StmtNode node : graph.statements()) {
            addDrops(out, node.id(), node.inputs());
        }
        for (FlowGraph.ExprNode node : graph.expressions()) {
            addDrops(out, node.id(), node.inputs());
        }
    }

    private void addDrops(List<CodeScreen.Drop> out, int owner, List<FlowGraph.Input> inputs) {
        double[] at = positions.get(owner);
        int[] size = sizes.get(owner);
        if (at == null || size == null) {
            return;
        }
        for (int i = 0; i < inputs.size(); i++) {
            FlowGraph.Input input = inputs.get(i);
            if (!input.inline() || input.value() == null || input.value().span() == null
                    || !dev.devpanda.factorynetwork.client.ItemLiterals.contains(input.text())) {
                continue;
            }
            Span span = input.value().span();
            if (span.end() > source.length()) {
                continue;
            }
            double top = at[1] + HEADER + i * ROW;
            int left = (int) Math.floor(x + panX + at[0] * scale());
            int right = (int) Math.ceil(x + panX + (at[0] + size[0]) * scale());
            int upper = (int) Math.floor(y + panY + top * scale());
            int lower = (int) Math.ceil(y + panY + (top + ROW) * scale());
            // The bar at the top covers what lies under it.
            int ceiling = y + TOP_BAR;
            if (right <= x || left >= x + width || lower <= ceiling || upper >= y + height) {
                continue;
            }
            out.add(new CodeScreen.Drop(Math.max(x, left), Math.max(ceiling, upper),
                    Math.min(x + width, right), Math.min(y + height, lower), literal -> {
                        String written = source.substring(span.start(), span.end());
                        host.apply(GraphEdit.setValue(source, span,
                                dev.devpanda.factorynetwork.client.ItemLiterals.replaceFirst(written, literal)));
                    }));
        }
    }

    /** Text from outside — an item from JEI — into the field being typed. */
    public void typeIn(String text) {
        if (editing != null) {
            editingText.append(text);
        }
    }

    /** An item dropped from JEI into the field being typed. */
    private void dropIn(String literal) {
        if (editing != null) {
            String dropped = dev.devpanda.factorynetwork.client.ItemLiterals.dropInto(editingText.toString(), literal);
            editingText.setLength(0);
            editingText.append(dropped);
        }
    }

    private void commit() {
        if (editing == null) {
            return;
        }
        Span span = editing;
        String typed = editingText.toString().strip();
        editing = null;
        editingNode = -1;
        editingInput = -1;
        if (!typed.isEmpty() && !typed.equals(source.substring(span.start(), span.end()))) {
            host.apply(GraphEdit.setValue(source, span, typed));
        }
    }

    public boolean keyPressed(int key) {
        if (editing != null) {
            switch (key) {
                case 257, 335 -> commit();
                case 256 -> {
                    editing = null;
                    editingNode = -1;
                    editingInput = -1;
                }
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
        return false;
    }

    public boolean charTyped(char character) {
        if (editing == null) {
            return false;
        }
        if (character >= ' ') {
            editingText.append(character);
        }
        return true;
    }
}
