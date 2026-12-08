package dev.devpanda.factorynetwork.lang.graph;

import dev.devpanda.factorynetwork.lang.parse.Parser;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FactoryGraphTest {

    private static final String FACTORY = """
            group oefen {
                members ofen_1, ofen_2, schmelze_*
                strategy least_filled
            }

            worker nachschub {
                from kiste
                to oefen
                filter item:coal
                rate 8 per 20t
            }

            worker abraeumen {
                from oefen
                to storage
                overflow to muell
            }

            stock 64 item:torch

            on redstone_changed[sensor](staerke) {
                log(staerke)
            }
            // @layout worker:nachschub 400 20
            """;

    private static FactoryGraph graph() {
        return FactoryGraph.of(Parser.parse(FACTORY).program());
    }

    @Test
    @DisplayName("Every declaration and every device is a node")
    void nodes() {
        FactoryGraph graph = graph();
        for (String key : new String[] {"group:oefen", "worker:nachschub", "worker:abraeumen",
                "device:kiste", "device:ofen_1", "pattern:schmelze_*", "builtin:storage",
                "device:muell", "device:sensor", "on:redstone_changed"}) {
            assertNotNull(graph.node(key), key);
        }
        // A group is not also a device.
        assertEquals(null, graph.node("device:oefen"));
    }

    @Test
    @DisplayName("Wires follow from, to, members and listeners")
    void wires() {
        FactoryGraph graph = graph();
        assertTrue(graph.wires().contains(new FactoryGraph.Wire("device:kiste", "out", "worker:nachschub", "from")));
        assertTrue(graph.wires().contains(new FactoryGraph.Wire("worker:nachschub", "to", "group:oefen", "in")));
        assertTrue(graph.wires().contains(new FactoryGraph.Wire("device:ofen_1", "out", "group:oefen", "members")));
        assertTrue(graph.wires().contains(new FactoryGraph.Wire("worker:abraeumen", "overflow", "device:muell", "in")));
        assertTrue(graph.wires().contains(new FactoryGraph.Wire("device:sensor", "out", "on:redstone_changed", "listen")));
    }

    @Test
    @DisplayName("A worker shows its fields as rows")
    void rows() {
        FactoryGraph.Node worker = graph().node("worker:nachschub");
        assertTrue(worker.rows().stream().anyMatch(r -> r.label().equals("filter") && r.value().equals("item:coal")));
        assertTrue(worker.rows().stream().anyMatch(r -> r.label().equals("rate") && r.value().equals("8 per 20t")));
    }

    @Test
    @DisplayName("Remembered positions are kept, the rest goes into columns")
    void layout() {
        FactoryGraph graph = graph();
        Map<String, GraphLayout.Point> positions = GraphLayout.arrange(graph, GraphLayout.read(FACTORY));
        assertEquals(new GraphLayout.Point(400, 20), positions.get("worker:nachschub"));
        assertEquals(0, positions.get("device:kiste").x());
        assertEquals(graph.nodes().size(), positions.size());
        // The worker placed by hand in its column pushes the next one below it.
        assertTrue(positions.get("worker:abraeumen").y() > 20);
    }

    @Test
    @DisplayName("Written positions read back the same")
    void layoutRoundTrip() {
        Map<String, GraphLayout.Point> positions = Map.of("worker:a", new GraphLayout.Point(-5, 70));
        assertEquals(positions, GraphLayout.read(GraphLayout.write(positions)));
    }
}
