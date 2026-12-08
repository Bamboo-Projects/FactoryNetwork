package dev.devpanda.factorynetwork.lang.graph;

import dev.devpanda.factorynetwork.lang.print.Comments;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Where the nodes stand.
 *
 * <p><b>Kept as comments at the end of the file:</b>
 * {@code // @layout worker:nachschub 120 40}. A position is no program logic,
 * but it has to travel with the program, or every disk and every share would
 * sort the graph anew. As a comment it travels everywhere the text goes, and
 * nothing else has to learn a new format: the lexer skips it.
 *
 * <p>A node without a remembered position is placed in a column by its kind:
 * devices on the left, then what gathers them, then what moves between them,
 * then the rest.
 */
public final class GraphLayout {

    /** The line that remembers one position. */
    public static final String MARK = "// @layout ";

    private static final Pattern LINE = Pattern.compile("// @layout (\\S+) (-?\\d+) (-?\\d+)");

    /** Sizes for placing nodes the user has not placed; the client draws its own. */
    public static final int NODE_WIDTH = 140;
    public static final int HEADER = 14;
    public static final int ROW = 10;
    private static final int COLUMN = 190;
    private static final int GAP = 14;

    public record Point(int x, int y) {
    }

    private GraphLayout() {
    }

    /** The positions the text remembers. */
    public static Map<String, Point> read(String source) {
        Map<String, Point> positions = new HashMap<>();
        for (Comments.Comment comment : Comments.of(source)) {
            Matcher matcher = LINE.matcher(comment.text());
            if (matcher.matches()) {
                positions.put(matcher.group(1),
                        new Point(Integer.parseInt(matcher.group(2)), Integer.parseInt(matcher.group(3))));
            }
        }
        return positions;
    }

    /** A position for every node: the remembered one, or one in its column. */
    public static Map<String, Point> arrange(FactoryGraph graph, Map<String, Point> remembered) {
        Map<String, Point> positions = new LinkedHashMap<>();
        // A device that only receives stands right of the workers that feed
        // it, so that wires run left to right instead of doubling back.
        java.util.Set<String> sources = new java.util.HashSet<>();
        for (FactoryGraph.Wire wire : graph.wires()) {
            sources.add(wire.from());
        }
        int[] nextY = new int[COLUMNS];
        // Columns start below whatever was placed by hand in them, so that a
        // new node does not land on top of an old one.
        for (FactoryGraph.Node node : graph.nodes()) {
            Point point = remembered.get(node.key());
            if (point != null) {
                int column = Math.max(0, Math.min(COLUMNS - 1, Math.round(point.x() / (float) COLUMN)));
                nextY[column] = Math.max(nextY[column], point.y() + height(node) + GAP);
            }
        }
        for (FactoryGraph.Node node : graph.nodes()) {
            Point point = remembered.get(node.key());
            if (point == null) {
                int column = column(node, sources.contains(node.key()));
                point = new Point(column * COLUMN, nextY[column]);
                nextY[column] += height(node) + GAP;
            }
            positions.put(node.key(), point);
        }
        return positions;
    }

    /** How tall a node is: its header, a line per pin pair, a line per field. */
    public static int height(FactoryGraph.Node node) {
        return HEADER + Math.max(1, pinLines(node) + node.rows().size()) * ROW + 4;
    }

    /** Pins stand in pairs, inputs left and outputs right, one pair per line. */
    public static int pinLines(FactoryGraph.Node node) {
        return Math.max(node.inputs().size(), node.outputs().size());
    }

    private static final int COLUMNS = 5;

    private static int column(FactoryGraph.Node node, boolean feeds) {
        return switch (node.kind()) {
            case DEVICE, BUILTIN, PATTERN -> feeds ? 0 : 3;
            case GROUP, STORE -> 1;
            case WORKER, RECIPE -> 2;
            default -> 4;
        };
    }

    /** The block of comment lines that remembers these positions. */
    public static String write(Map<String, Point> positions) {
        StringBuilder text = new StringBuilder();
        for (Map.Entry<String, Point> entry : positions.entrySet()) {
            text.append(MARK).append(entry.getKey()).append(' ')
                    .append(entry.getValue().x()).append(' ').append(entry.getValue().y()).append('\n');
        }
        return text.toString();
    }

    /** All layout lines of a source, for replacing them. */
    public static List<Comments.Comment> lines(String source) {
        return Comments.of(source).stream()
                .filter(comment -> LINE.matcher(comment.text()).matches())
                .toList();
    }
}
