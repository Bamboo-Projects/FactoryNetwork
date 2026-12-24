package dev.devpanda.factorynetwork.lang;

import dev.devpanda.factorynetwork.lang.ast.Decl;
import dev.devpanda.factorynetwork.lang.ast.Expr;
import dev.devpanda.factorynetwork.lang.ast.Program;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Checks whether a filter template can select anything.
 *
 * <p><b>Errors and not warnings</b>, unlike with {@link EventCheck} and
 * {@link NetworkCheck}. Their rationale — a program that only becomes complete
 * with the next file should already be adoptable today — does not carry here: a
 * mixed or empty template is not made right by any further file. It is wrong on
 * the spot, and what it selected nobody could say.
 */
public final class FilterCheck {

    private FilterCheck() {
    }

    /**
     * The names that already carry something else in the project — name to kind.
     *
     * <p>Only what stands in the same places as a template: workers, groups,
     * multiblocks, functions, and global values all stand in expressions. A
     * display or an event does not — those may be called the same as a template
     * without it becoming unclear anywhere what is meant.
     */
    public static Map<String, String> declaredNames(Program program) {
        Map<String, String> found = new LinkedHashMap<>();
        for (Decl declaration : program.declarations()) {
            String kind = switch (declaration) {
                case Decl.Worker ignored -> Msg.of("msg.factorynetwork.filter_check.worker");
                case Decl.Group ignored -> Msg.of("msg.factorynetwork.filter_check.group");
                case Decl.Multiblock ignored -> Msg.of("msg.factorynetwork.filter_check.multiblock");
                case Decl.Fn ignored -> Msg.of("msg.factorynetwork.filter_check.function");
                case Decl.Global ignored -> Msg.of("msg.factorynetwork.filter_check.global_value");
                case Decl.Const ignored -> Msg.of("msg.factorynetwork.filter_check.constant");
                case null, default -> null;
            };
            if (kind != null) {
                found.put(declaration.name(), kind);
            }
        }
        return found;
    }

    /**
     * @param program the compiled program of a file
     * @param taken   what already carries a name in the whole project, from
     *                {@link #declaredNames}
     */
    public static List<Diagnostic> run(Program program, Map<String, String> taken) {
        List<Diagnostic> problems = new ArrayList<>();
        for (Decl declaration : program.declarations()) {
            if (declaration instanceof Decl.FilterTemplate template) {
                check(template, taken, problems);
            }
        }
        return problems;
    }

    private static void check(Decl.FilterTemplate template, Map<String, String> taken,
                              List<Diagnostic> problems) {
        String other = taken.get(template.name());
        if (other != null) {
            problems.add(new Diagnostic(Diagnostic.Severity.ERROR, template.span(),
                    Msg.of("msg.factorynetwork.filter_check.already_stands_for",
                            template.name(), other),
                    Msg.of("msg.factorynetwork.filter_check.both_appear_expressions_place_like_move",
                            template.name())));
        }

        FilterKind kind = FilterKind.of(template);
        if (kind == FilterKind.EMPTY) {
            problems.add(new Diagnostic(Diagnostic.Severity.ERROR, template.span(),
                    Msg.of("msg.factorynetwork.filter_check.template_selects_nothing",
                            template.name()),
                    template.excludes().isEmpty()
                            ? Msg.of("msg.factorynetwork.filter_check.block_needs_at_least_one_selection")
                            : Msg.of("msg.factorynetwork.filter_check.only_contains_exceptions_there_nothing_for")));
        } else if (kind == FilterKind.MIXED) {
            problems.add(new Diagnostic(Diagnostic.Severity.ERROR, template.span(),
                    Msg.of("msg.factorynetwork.filter_check.template_either_for_items_or_for"),
                    Msg.of("msg.factorynetwork.filter_check.move_sends_water_stones_along_different")));
        }

        for (Expr entry : FilterKind.entries(template)) {
            List<Expr.Selector> selectors = FilterKind.selectorsOf(entry);
            if (selectors.isEmpty()) {
                problems.add(noSelection(entry));
                continue;
            }
            for (Expr.Selector selector : selectors) {
                switch (selector.kind()) {
                    // With its mod present a chemical is a selector like any
                    // other. Without, it stays an error, and the message points
                    // at the mod list instead of at this mod.
                    case CHEMICAL -> {
                        var missing = SelectorWords.unavailable("chemical");
                        if (missing != null) {
                            problems.add(new Diagnostic(Diagnostic.Severity.ERROR,
                                    selector.span(), missing.message(), missing.hint()));
                        }
                    }
                    case POWER -> problems.add(new Diagnostic(Diagnostic.Severity.ERROR,
                            selector.span(),
                            Msg.of("msg.factorynetwork.filter_check.power_not_selection_that_can_collected"),
                            Msg.of("msg.factorynetwork.filter_check.worker_with_filter_power_moves_energy")));
                    case ITEM, FLUID, TAG -> { }
                }
            }
        }
    }

    /**
     * A line that is not a selector.
     *
     * <p>Almost always a name — the attempt to put one template inside another.
     * The message says that too, instead of "a selector is missing here":
     * whoever tries it has an intent, and that deserves an answer.
     */
    private static Diagnostic noSelection(Expr entry) {
        if (entry instanceof Expr.Name name) {
            return new Diagnostic(Diagnostic.Severity.ERROR, name.span(),
                    Msg.of("msg.factorynetwork.filter_check.template_must_not_contain_another_template"),
                    Msg.of("msg.factorynetwork.filter_check.write_lines_here_once_more_nested",
                            name.value()));
        }
        return new Diagnostic(Diagnostic.Severity.ERROR, entry.span(),
                Msg.of("msg.factorynetwork.filter_check.template_holds_one_selection_per_line"),
                Msg.of("msg.factorynetwork.filter_check.for_example_item_iron_ore_tag"));
    }
}
