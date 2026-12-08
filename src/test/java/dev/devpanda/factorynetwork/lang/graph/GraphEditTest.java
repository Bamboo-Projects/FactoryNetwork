package dev.devpanda.factorynetwork.lang.graph;

import dev.devpanda.factorynetwork.lang.ast.Decl;
import dev.devpanda.factorynetwork.lang.ast.Expr;
import dev.devpanda.factorynetwork.lang.ast.Program;
import dev.devpanda.factorynetwork.lang.parse.Parser;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Every edit the node editor makes, checked on the text it produces: it
 * must read again, and it must say what the edit meant.
 */
class GraphEditTest {

    private static final String SOURCE = """
            // Kopf
            group oefen {
                members ofen_1 // der erste
                strategy round_robin
            }

            worker nachschub {
                from kiste
                filter item:coal // nur Kohle
            }

            store kiste_2 {
                priority 5
            }

            recipe mahlen at brecher {
                in 1 item:iron_ore
                out 2 item:iron_dust
            }

            display leitstand {
                title "Test"
                row "Kohle" storage.count(item:coal)
            }

            on redstone_changed(staerke) {
                log(staerke)
            }

            // @layout worker:nachschub 10 20
            """;

    private static Program program(String source) {
        Parser.ParseResult parsed = Parser.parse(source);
        assertFalse(parsed.hasErrors(), () -> parsed.diagnostics() + "\n" + source);
        return parsed.program();
    }

    private static <T extends Decl> T find(String source, Class<T> type, String name) {
        for (Decl declaration : program(source).declarations()) {
            if (type.isInstance(declaration) && declaration.name().equals(name)) {
                return type.cast(declaration);
            }
        }
        throw new AssertionError(name + " fehlt");
    }

    @Test
    @DisplayName("A wire to a worker's missing to adds the line")
    void setTargetAddsLine() {
        String out = GraphEdit.setTarget(SOURCE, find(SOURCE, Decl.Worker.class, "nachschub"),
                Decl.Worker.Entry.Kind.TO, "oefen");
        Decl.Worker worker = find(out, Decl.Worker.class, "nachschub");
        assertEquals("oefen", ((Expr.Name) worker.entry(Decl.Worker.Entry.Kind.TO).value()).value());
        assertTrue(out.contains("filter item:coal // nur Kohle\n    to oefen\n}"), out);
    }

    @Test
    @DisplayName("A wire to an existing from replaces only the word")
    void setTargetReplacesWord() {
        String out = GraphEdit.setTarget(SOURCE, find(SOURCE, Decl.Worker.class, "nachschub"),
                Decl.Worker.Entry.Kind.FROM, "storage");
        assertTrue(out.contains("    from storage\n"), out);
        program(out);
    }

    @Test
    @DisplayName("Removing a wire removes its line and nothing else")
    void removeTarget() {
        String out = GraphEdit.removeTarget(SOURCE, find(SOURCE, Decl.Worker.class, "nachschub"),
                Decl.Worker.Entry.Kind.FROM);
        assertTrue(out.contains("worker nachschub {\n    filter item:coal // nur Kohle\n}"), out);
    }

    @Test
    @DisplayName("A field goes into a one-line declaration too")
    void addLineIntoOneLiner() {
        String source = "worker w { from a }\n";
        String out = GraphEdit.addLine(source, find(source, Decl.Worker.class, "w"), "to b");
        Decl.Worker worker = find(out, Decl.Worker.class, "w");
        assertNotNull(worker.entry(Decl.Worker.Entry.Kind.TO), out);
    }

    @Test
    @DisplayName("A new group member keeps the comments of the group")
    void addMember() {
        String out = GraphEdit.addMember(SOURCE, find(SOURCE, Decl.Group.class, "oefen"),
                new Expr.Name("ofen_2", null));
        assertTrue(out.contains("members ofen_1, ofen_2 // der erste"), out);
        assertEquals(2, find(out, Decl.Group.class, "oefen").members().size());
        String back = GraphEdit.removeMember(out, find(out, Decl.Group.class, "oefen"), "ofen_2");
        assertEquals(1, find(back, Decl.Group.class, "oefen").members().size());
    }

    @Test
    @DisplayName("Listeners change the header, never the body")
    void setListeners() {
        String out = GraphEdit.setListeners(SOURCE, find(SOURCE, Decl.On.class, "redstone_changed"),
                List.of("sensor"));
        assertTrue(out.contains("on redstone_changed[sensor](staerke) {\n    log(staerke)\n}"), out);
        program(out);
    }

    @Test
    @DisplayName("Recipe machine and store device are the word in the header")
    void headers() {
        String out = GraphEdit.setRecipeDevice(SOURCE, find(SOURCE, Decl.Recipe.class, "mahlen"), "muehle");
        assertEquals("muehle", find(out, Decl.Recipe.class, "mahlen").device());
        out = GraphEdit.setStoreDevice(out, find(out, Decl.Store.class, "kiste_2"), "kiste_3");
        assertEquals(5, find(out, Decl.Store.class, "kiste_3").priority());
    }

    @Test
    @DisplayName("Rows can be typed over where they stand")
    void rowValues() {
        FactoryGraph graph = FactoryGraph.of(program(SOURCE), SOURCE, List.of());
        FactoryGraph.Row filter = graph.node("worker:nachschub").rows().getFirst();
        String out = GraphEdit.setValue(SOURCE, filter.edit(), "tag:c/ores");
        assertTrue(out.contains("filter tag:c/ores // nur Kohle"), out);

        FactoryGraph.Row priority = graph.node("store:kiste_2").rows().getFirst();
        out = GraphEdit.setValue(SOURCE, priority.edit(), "9");
        assertEquals(9, find(out, Decl.Store.class, "kiste_2").priority());

        FactoryGraph.Row strategy = graph.node("group:oefen").rows().getFirst();
        out = GraphEdit.setValue(SOURCE, strategy.edit(), "least_filled");
        assertEquals("least_filled", find(out, Decl.Group.class, "oefen").strategy());

        FactoryGraph.Row row = graph.node("display:leitstand").rows().get(1);
        out = GraphEdit.setValue(SOURCE, row.edit(), "\"Eisen\" storage.count(item:iron_ingot)");
        assertEquals("Eisen", find(out, Decl.Display.class, "leitstand").entries().get(1).label());

        FactoryGraph.Row input = graph.node("recipe:mahlen").rows().getFirst();
        out = GraphEdit.setValue(SOURCE, input.edit(), "3 item:gold_ore");
        assertEquals(3, find(out, Decl.Recipe.class, "mahlen").inputs().getFirst().amount());

        out = GraphEdit.removeEntry(SOURCE, filter.line());
        assertFalse(out.contains("filter"), out);
        program(out);
    }

    @Test
    @DisplayName("New declarations go above the layout block, removed ones leave no gap")
    void declarations() {
        String out = GraphEdit.addDeclaration(SOURCE, "worker neu {\n}");
        assertTrue(out.indexOf("worker neu") < out.indexOf("// @layout"), out);
        out = GraphEdit.removeDeclaration(out, find(out, Decl.Worker.class, "neu"));
        program(out);
        assertFalse(out.contains("\n\n\n"), out);
        assertFalse(out.contains("neu"), out);
    }

    @Test
    @DisplayName("Renaming finds every use, and only uses")
    void rename() {
        String source = "group g {\n    members a\n}\n\nworker w {\n    from g\n    to ga\n}\n";
        String out = GraphEdit.rename(source, "g", "gruppe");
        assertTrue(out.contains("group gruppe {"), out);
        assertTrue(out.contains("from gruppe"), out);
        assertTrue(out.contains("to ga"), out);
    }

    @Test
    @DisplayName("The layout block is rewritten, not added to")
    void layout() {
        String out = GraphEdit.writeLayout(SOURCE, Map.of("worker:nachschub", new GraphLayout.Point(1, 2)));
        assertEquals(1, out.split("// @layout").length - 1, out);
        assertEquals(new GraphLayout.Point(1, 2), GraphLayout.read(out).get("worker:nachschub"));
        assertTrue(out.startsWith("// Kopf"), out);
        program(out);
    }

    @Test
    @DisplayName("Frames are kept in the layout block and read back the same")
    void frames() {
        List<GraphLayout.Frame> frames = List.of(new GraphLayout.Frame(-10, 20, 300, 120, "Erz-Strecke"));
        String out = GraphEdit.writeLayout(SOURCE, GraphLayout.read(SOURCE), frames);
        assertEquals(frames, GraphLayout.frames(out));
        assertEquals(GraphLayout.read(SOURCE), GraphLayout.read(out));
        // Writing positions alone keeps the frames.
        String again = GraphEdit.writeLayout(out, GraphLayout.read(out));
        assertEquals(frames, GraphLayout.frames(again));
        program(again);
    }

    @Test
    @DisplayName("Network devices nobody names yet still get a box")
    void networkDevices() {
        FactoryGraph graph = FactoryGraph.of(program(SOURCE), SOURCE, List.of("truhe_neu"));
        assertNotNull(graph.node("device:truhe_neu"));
    }
}
