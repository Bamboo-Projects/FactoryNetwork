package dev.devpanda.factorynetwork.lang.graph;

import dev.devpanda.factorynetwork.lang.ast.Decl;
import dev.devpanda.factorynetwork.lang.ast.Expr;
import dev.devpanda.factorynetwork.lang.ast.Stmt;
import dev.devpanda.factorynetwork.lang.parse.Parser;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FlowGraphTest {

    private static final String SOURCE = """
            fn runde(n: Int) {
                let menge = storage.count(item:coal) + 1
                if menge < 64 {
                    move 8 item:coal from kiste to ofen
                } else {
                    log("genug")
                }
                for i in 1..n {
                    sleep 1s
                }
            }
            """;

    private static Decl.Fn fn(String source) {
        Parser.ParseResult parsed = Parser.parse(source);
        assertFalse(parsed.hasErrors(), () -> parsed.diagnostics() + "\n" + source);
        return (Decl.Fn) parsed.program().declarations().getFirst();
    }

    @Test
    @DisplayName("Statements chain in order, branches open their blocks")
    void flow() {
        FlowGraph graph = FlowGraph.of(fn(SOURCE));
        List<String> kinds = graph.statements().stream().map(FlowGraph.StmtNode::kind).toList();
        assertEquals(List.of("let", "if", "move", "call", "for", "sleep"), kinds);
        FlowGraph.StmtNode branch = graph.statements().get(1);
        assertEquals(List.of("then", "else"), branch.branches());
        assertTrue(graph.flow().contains(new FlowGraph.FlowWire(-1, "next", 0)));
        assertTrue(graph.flow().contains(new FlowGraph.FlowWire(0, "next", branch.id())));
        assertTrue(graph.flow().stream().anyMatch(w -> w.from() == branch.id() && w.pin().equals("then")));
        assertTrue(graph.flow().stream().anyMatch(w -> w.from() == branch.id() && w.pin().equals("else")));
    }

    @Test
    @DisplayName("Computations are nodes, plain values stand in the pin")
    void data() {
        FlowGraph graph = FlowGraph.of(fn(SOURCE));
        FlowGraph.StmtNode let = graph.statements().getFirst();
        assertFalse(let.inputs().getFirst().inline());
        // storage.count(item:coal) + 1: a + node fed by a call node.
        FlowGraph.ExprNode plus = graph.expressions().stream()
                .filter(e -> e.kind().equals("binary") && e.title().equals("+")).findFirst().orElseThrow();
        assertTrue(plus.inputs().get(1).inline());
        assertEquals("1", plus.inputs().get(1).text());
        FlowGraph.ExprNode count = graph.expressions().stream()
                .filter(e -> e.kind().equals("call")).findFirst().orElseThrow();
        assertEquals("count", count.title());
        assertTrue(graph.data().contains(new FlowGraph.DataWire(count.id(), plus.id(), false, 0)));
        // move 8 item:coal from kiste to ofen: everything plain.
        FlowGraph.StmtNode move = graph.statements().get(2);
        assertTrue(move.inputs().stream().allMatch(FlowGraph.Input::inline));
    }

    @Test
    @DisplayName("Every statement and expression of the language has a place in the graph")
    void coverage() {
        // A new kind in the language must be decided here: a node of its own,
        // or a value in the pin. Forgetting it would show it as raw text.
        Set<String> statements = Set.of("Let", "Assign", "If", "For", "While", "Return", "Break",
                "Continue", "Move", "Emit", "Sleep", "ExprStmt", "Invalid");
        for (Class<?> kind : Stmt.class.getPermittedSubclasses()) {
            assertTrue(statements.contains(kind.getSimpleName()), kind.getSimpleName() + " fehlt im Ablauf-Graph");
        }
        Set<String> expressions = Set.of("IntLit", "FloatLit", "StringLit", "BoolLit", "DurationLit",
                "ListLit", "Selector", "Condition", "Except", "Amount", "Range", "Move", "Name", "Builtin",
                "It", "NamePattern", "Member", "Call", "Binary", "Unary", "Await", "Lambda", "Invalid");
        for (Class<?> kind : Expr.class.getPermittedSubclasses()) {
            assertTrue(expressions.contains(kind.getSimpleName()), kind.getSimpleName() + " fehlt im Ablauf-Graph");
        }
    }

    @Test
    @DisplayName("Statements go in after one, at the top of a block, and into an empty block")
    void insert() {
        Decl.Fn fn = fn(SOURCE);
        String out = GraphEdit.insertAfter(SOURCE, fn.body().statements().getFirst(), "let x = 1");
        assertTrue(out.contains("+ 1\n    let x = 1\n    if"), out);
        fn(out);

        Stmt.For loop = (Stmt.For) fn.body().statements().get(2);
        out = GraphEdit.insertFirst(SOURCE, loop.body(), "log(i)");
        assertTrue(out.contains("for i in 1..n {\n        log(i)\n        sleep 1s"), out);

        String empty = "fn f() {\n}\n";
        out = GraphEdit.insertFirst(empty, fn(empty).body(), "if true {\n}");
        assertEquals("fn f() {\n    if true {\n    }\n}\n", out);
        fn(out);

        String braces = "fn f() {}\n";
        out = GraphEdit.insertFirst(braces, fn(braces).body(), "return");
        assertEquals("fn f() {\n    return\n}\n", out);
    }

    @Test
    @DisplayName("Removing and swapping statements keep the rest")
    void removeAndSwap() {
        Decl.Fn fn = fn(SOURCE);
        String out = GraphEdit.removeStatement(SOURCE, fn.body().statements().get(1));
        assertFalse(out.contains("if menge"), out);
        assertTrue(out.contains("+ 1\n    for i"), out);
        fn(out);

        out = GraphEdit.swap(SOURCE, fn.body().statements().get(1), fn.body().statements().get(2));
        assertTrue(out.indexOf("for i in") < out.indexOf("if menge"), out);
        assertEquals(3, fn(out).body().statements().size());
    }
}
