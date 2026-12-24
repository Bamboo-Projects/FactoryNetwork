package dev.devpanda.factorynetwork.lang.graph;

import dev.devpanda.factorynetwork.lang.Msg;
import dev.devpanda.factorynetwork.lang.Span;
import dev.devpanda.factorynetwork.lang.ast.Block;
import dev.devpanda.factorynetwork.lang.ast.Decl;
import dev.devpanda.factorynetwork.lang.ast.Expr;
import dev.devpanda.factorynetwork.lang.ast.Stmt;
import dev.devpanda.factorynetwork.lang.print.ManifoldPrinter;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The flow level of the node editor: what happens inside an {@code on} or a
 * {@code fn}, the way Blueprints show it.
 *
 * <p><b>Two kinds of wire.</b> Flow wires run from statement to statement in
 * the order they stand; a branch or a loop has an output per block it opens.
 * Data wires run from an expression to the place that uses it. A value
 * that is no computation — a number, a name, {@code item:stone} — is not a
 * node of its own: it stands in the pin, the way Blueprints show defaults,
 * or a simple {@code if amount < 64} would be five boxes.
 *
 * <p><b>Structured, because the text is.</b> Manifold has no {@code goto}:
 * every block ends where its braces close and the flow goes on below. The
 * graph is built from that structure and can only be changed within it.
 *
 * <p>Every node keeps the span of what it shows, so an edit goes back into
 * exactly that place ({@link GraphEdit}).
 */
public record FlowGraph(List<StmtNode> statements, List<ExprNode> expressions,
                        List<FlowWire> flow, List<DataWire> data) {

    /**
     * An input of a node: what it is called, and what it is fed with.
     *
     * @param value the expression; a node of its own unless {@link #inline}
     * @param inline whether the value is shown in the pin rather than wired
     */
    public record Input(String label, Expr value, boolean inline) {

        public String text() {
            return value == null ? "" : ManifoldPrinter.print(value);
        }

        public Span span() {
            return value == null ? null : value.span();
        }
    }

    /**
     * A statement.
     *
     * @param branches the outputs into the blocks it opens, in order: then
     *                 and else, a loop's body; empty for a plain statement
     * @param blocks   those blocks, at the same index as their output
     */
    public record StmtNode(int id, String kind, String title, List<Input> inputs,
                           List<String> branches, List<Block> blocks, Stmt statement, Block in) {

        public Span span() {
            return statement.span();
        }
    }

    /** A computation: an operator, a call, a member, an {@code await}. */
    public record ExprNode(int id, String kind, String title, List<Input> inputs, Expr expression) {

        public Span span() {
            return expression.span();
        }
    }

    /**
     * A flow wire. {@code from} is -1 for the entry of the block the graph
     * shows; {@code pin} names which output of {@code from} it leaves by:
     * {@code next}, or the name of a branch.
     */
    public record FlowWire(int from, String pin, int to) {
    }

    /** From an expression node to input {@code index} of node {@code to}. */
    public record DataWire(int from, int to, boolean toStatement, int index) {
    }

    /** The flow of a function or an event block. */
    public static FlowGraph of(Decl declaration) {
        Block body = switch (declaration) {
            case Decl.Fn fn -> fn.body();
            case Decl.On on -> on.body();
            default -> throw new IllegalArgumentException(Msg.of("msg.factorynetwork.flow_graph.has_no_flow", declaration.name()));
        };
        Builder builder = new Builder();
        builder.block(body, -1, "next");
        return new FlowGraph(List.copyOf(builder.statements), List.copyOf(builder.expressions),
                List.copyOf(builder.flow), List.copyOf(builder.data));
    }

    // ---- Building ---------------------------------------------------------

    private static final class Builder {

        private final List<StmtNode> statements = new ArrayList<>();
        private final List<ExprNode> expressions = new ArrayList<>();
        private final List<FlowWire> flow = new ArrayList<>();
        private final List<DataWire> data = new ArrayList<>();
        private int next;

        /** The statements of a block, chained; the first one hangs on {@code from}/{@code pin}. */
        void block(Block block, int from, String pin) {
            int previous = from;
            String out = pin;
            for (Stmt statement : block.statements()) {
                int id = statement(statement, block);
                flow.add(new FlowWire(previous, out, id));
                previous = id;
                out = "next";
            }
        }

        private int statement(Stmt statement, Block in) {
            int id = next++;
            List<Input> inputs = new ArrayList<>();
            List<String> branches = new ArrayList<>();
            List<Block> blocks = new ArrayList<>();
            String kind;
            String title;
            switch (statement) {
                case Stmt.Let let -> {
                    kind = "let";
                    title = let.name();
                    inputs.add(input("value", let.value()));
                }
                case Stmt.Assign assign -> {
                    kind = "assign";
                    title = ManifoldPrinter.print(assign.target());
                    inputs.add(input("value", assign.value()));
                }
                case Stmt.If branch -> {
                    kind = "if";
                    title = "";
                    inputs.add(input("condition", branch.condition()));
                    branches.add("then");
                    blocks.add(branch.thenBody());
                    if (branch.elseBlock() != null) {
                        branches.add("else");
                        blocks.add(branch.elseBlock());
                    } else if (branch.elseIf() != null) {
                        // else if: a block with that one if in it, which is what it means.
                        branches.add("else");
                        blocks.add(new Block(List.of(branch.elseIf()), branch.elseIf().span()));
                    }
                }
                case Stmt.For loop -> {
                    kind = "for";
                    title = loop.variable();
                    inputs.add(input("in", loop.iterable()));
                    branches.add("each");
                    blocks.add(loop.body());
                }
                case Stmt.While loop -> {
                    kind = "while";
                    title = "";
                    inputs.add(input("condition", loop.condition()));
                    branches.add("each");
                    blocks.add(loop.body());
                }
                case Stmt.Return ret -> {
                    kind = "return";
                    title = "";
                    if (ret.value() != null) {
                        inputs.add(input("value", ret.value()));
                    }
                }
                case Stmt.Break ignored -> {
                    kind = "break";
                    title = "";
                }
                case Stmt.Continue ignored -> {
                    kind = "continue";
                    title = "";
                }
                case Stmt.Move move -> {
                    kind = "move";
                    title = "";
                    inputs.add(input("what", move.amount()));
                    if (move.from() != null) {
                        inputs.add(input("from", move.from()));
                    }
                    inputs.add(input("to", move.to()));
                }
                case Stmt.Emit emit -> {
                    kind = "emit";
                    title = emit.eventName();
                    for (Expr.Argument argument : emit.arguments()) {
                        inputs.add(input(argument.isNamed() ? argument.name() : "", argument.value()));
                    }
                }
                case Stmt.Sleep sleep -> {
                    kind = "sleep";
                    title = "";
                    inputs.add(input("for", sleep.duration()));
                }
                case Stmt.ExprStmt expression -> {
                    // A call standing alone: its own box, with its arguments
                    // as inputs, not a statement box with one wire into a call.
                    if (expression.expr() instanceof Expr.Call call) {
                        kind = "call";
                        title = callee(call);
                        if (call.callee() instanceof Expr.Member member) {
                            inputs.add(input("of", member.target()));
                        }
                        for (Expr.Argument argument : call.arguments()) {
                            inputs.add(input(argument.isNamed() ? argument.name() : "", argument.value()));
                        }
                    } else {
                        kind = "do";
                        title = "";
                        inputs.add(input("value", expression.expr()));
                    }
                }
                case Stmt.Invalid ignored -> {
                    kind = "invalid";
                    title = "";
                }
            }
            StmtNode node = new StmtNode(id, kind, title, List.copyOf(inputs), List.copyOf(branches),
                    List.copyOf(blocks), statement, in);
            statements.add(node);
            wireInputs(id, true, inputs);
            for (int i = 0; i < blocks.size(); i++) {
                block(blocks.get(i), id, branches.get(i));
            }
            return id;
        }

        /** An input: inline if it is a plain value, else a node of its own wired to it. */
        private Input input(String label, Expr value) {
            return new Input(label, value, isPlain(value));
        }

        private void wireInputs(int owner, boolean ownerIsStatement, List<Input> inputs) {
            for (int i = 0; i < inputs.size(); i++) {
                Input input = inputs.get(i);
                if (!input.inline() && input.value() != null) {
                    int from = expression(input.value());
                    data.add(new DataWire(from, owner, ownerIsStatement, i));
                }
            }
        }

        private int expression(Expr expr) {
            int id = next++;
            List<Input> inputs = new ArrayList<>();
            String kind;
            String title;
            switch (expr) {
                case Expr.Binary binary -> {
                    kind = "binary";
                    title = binary.op().written();
                    inputs.add(input("", binary.left()));
                    inputs.add(input("", binary.right()));
                }
                case Expr.Unary unary -> {
                    kind = "unary";
                    title = unary.op() == Expr.Unary.Op.NOT ? "!" : "-";
                    inputs.add(input("", unary.operand()));
                }
                case Expr.Call call -> {
                    kind = "call";
                    title = callee(call);
                    if (call.callee() instanceof Expr.Member member) {
                        inputs.add(input("of", member.target()));
                    }
                    for (Expr.Argument argument : call.arguments()) {
                        inputs.add(input(argument.isNamed() ? argument.name() : "", argument.value()));
                    }
                }
                case Expr.Member member -> {
                    kind = "member";
                    title = "." + member.name();
                    inputs.add(input("of", member.target()));
                }
                case Expr.Range range -> {
                    kind = "range";
                    title = "..";
                    inputs.add(input("from", range.from()));
                    inputs.add(input("to", range.to()));
                }
                case Expr.Amount amount -> {
                    kind = "amount";
                    title = amount.count() == null ? "" : Long.toString(amount.count());
                    inputs.add(input("of", amount.selection()));
                }
                case Expr.Except except -> {
                    kind = "except";
                    title = "except";
                    inputs.add(input("", except.base()));
                    for (Expr exclusion : except.exclusions()) {
                        inputs.add(input("except", exclusion));
                    }
                }
                case Expr.Condition condition -> {
                    kind = "condition";
                    title = ManifoldPrinter.print(condition).substring(
                            ManifoldPrinter.print(condition.base()).length()).strip();
                    inputs.add(input("", condition.base()));
                }
                case Expr.ListLit list -> {
                    kind = "list";
                    title = "[ ]";
                    for (Expr entry : list.entries()) {
                        inputs.add(input("", entry));
                    }
                }
                case Expr.Move move -> {
                    kind = "move";
                    title = "move";
                    inputs.add(input("what", move.amount()));
                    if (move.from() != null) {
                        inputs.add(input("from", move.from()));
                    }
                    inputs.add(input("to", move.to()));
                }
                case Expr.Await await -> {
                    kind = "await";
                    title = await.eventName() + (await.devices().isEmpty() ? ""
                            : "[" + String.join(", ", await.devices()) + "]");
                    if (await.where() != null) {
                        inputs.add(input("where", await.where()));
                    }
                    if (await.timeout() != null) {
                        inputs.add(input("timeout", await.timeout()));
                    }
                }
                case Expr.Lambda lambda -> {
                    kind = "lambda";
                    title = lambda.parameter() + " =>";
                    inputs.add(input("", lambda.body()));
                }
                // Plain values never get here; they are inline.
                default -> {
                    kind = "value";
                    title = ManifoldPrinter.print(expr);
                }
            }
            expressions.add(new ExprNode(id, kind, title, List.copyOf(inputs), expr));
            wireInputs(id, false, inputs);
            return id;
        }

        private static String callee(Expr.Call call) {
            return switch (call.callee()) {
                case Expr.Name name -> name.value();
                case Expr.Member member -> member.name();
                default -> ManifoldPrinter.print(call.callee());
            };
        }
    }

    /**
     * A value that is no computation: it is shown in the pin. Everything that
     * has an operator, a call or a member is a node.
     */
    public static boolean isPlain(Expr expr) {
        return switch (expr) {
            case Expr.IntLit ignored -> true;
            case Expr.FloatLit ignored -> true;
            case Expr.StringLit ignored -> true;
            case Expr.BoolLit ignored -> true;
            case Expr.DurationLit ignored -> true;
            case Expr.Selector ignored -> true;
            case Expr.Name ignored -> true;
            case Expr.Builtin ignored -> true;
            case Expr.It ignored -> true;
            case Expr.NamePattern ignored -> true;
            // An amount of a plain selection reads as one value: 64 item:stone.
            case Expr.Amount amount -> isPlain(amount.selection());
            case Expr.Unary unary -> unary.op() == Expr.Unary.Op.NEGATE
                    && (unary.operand() instanceof Expr.IntLit || unary.operand() instanceof Expr.FloatLit);
            default -> false;
        };
    }

    /** A label for a kind, as the language says it; the client translates. */
    public static String kindWord(String kind) {
        return kind.toLowerCase(Locale.ROOT);
    }
}
