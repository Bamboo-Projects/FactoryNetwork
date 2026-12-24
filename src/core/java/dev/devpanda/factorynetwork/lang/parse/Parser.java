package dev.devpanda.factorynetwork.lang.parse;

import dev.devpanda.factorynetwork.lang.Msg;
import dev.devpanda.factorynetwork.lang.Diagnostic;
import dev.devpanda.factorynetwork.lang.Lexer;
import dev.devpanda.factorynetwork.lang.Span;
import dev.devpanda.factorynetwork.lang.Token;
import dev.devpanda.factorynetwork.lang.TokenType;
import dev.devpanda.factorynetwork.lang.ast.Block;
import dev.devpanda.factorynetwork.lang.ast.Decl;
import dev.devpanda.factorynetwork.lang.ast.Expr;
import dev.devpanda.factorynetwork.lang.ast.Program;
import dev.devpanda.factorynetwork.lang.ast.Stmt;

import java.util.ArrayList;
import java.util.List;

/**
 * Reads tokens and builds the syntax tree from them.
 *
 * <p>Written by hand, not generated. The reason is in
 * {@code docs/entscheidungen.md}: at the error site a generator knows only
 * which tokens would have been allowed there. Here one can instead say what the
 * player probably meant.
 *
 * <p>After an error it does not abort but reads on to the next statement or
 * declaration. The editor needs a tree even for code that is not yet finished —
 * otherwise it cannot complete.
 */
public final class Parser {

    private final List<Token> tokens;
    private final List<Diagnostic> diagnostics = new ArrayList<>();
    private int index;
    /**
     * Is the parser currently inside a condition? Only there is a single equals
     * sign a typo — at statement level it is an assignment, and that is the more
     * common case.
     */
    private int conditionDepth;

    private Parser(List<Token> tokens) {
        this.tokens = tokens;
    }

    public record ParseResult(Program program, List<Diagnostic> diagnostics) {
        public boolean hasErrors() {
            return diagnostics.stream().anyMatch(Diagnostic::isError);
        }
    }

    public static ParseResult parse(String source) {
        Lexer.LexResult lexed = Lexer.tokenize(source);
        Parser parser = new Parser(lexed.tokens());
        parser.diagnostics.addAll(lexed.diagnostics());
        Program program = parser.parseProgram();
        return new ParseResult(program, List.copyOf(parser.diagnostics));
    }

    // ---- Program ----------------------------------------------------------

    private Program parseProgram() {
        List<Decl> declarations = new ArrayList<>();
        skipNewlines();
        while (!at(TokenType.EOF)) {
            Decl declaration = parseDeclaration();
            if (declaration != null) {
                declarations.add(declaration);
            }
            skipNewlines();
        }
        return new Program(List.copyOf(declarations));
    }

    private Decl parseDeclaration() {
        Token start = peek();
        return switch (start.type()) {
            case WORKER -> parseWorker();
            case GROUP -> parseGroup();
            case MULTIBLOCK -> parseMultiblock();
            case EVENT -> parseEvent();
            case DISPLAY -> parseDisplay();
            case FN -> parseFn();
            case ON -> parseOn();
            case GLOBAL -> parseGlobal();
            case CONST -> parseConst();
            case FILTER -> parseFilterTemplate();
            case RECIPE -> parseRecipe();
            case STORE -> parseStore();
            case STOCK -> parseStock();
            case IMPORT -> {
                error(start.span(), Msg.of("msg.factorynetwork.parser.modules_do_not_exist_yet"),
                        Msg.of("msg.factorynetwork.parser.import_reserved_for_later_all_mf"));
                recoverToDeclaration();
                yield null;
            }
            default -> {
                error(start.span(),
                        Msg.of("msg.factorynetwork.parser.declaration_expected_here_but_found",
                                describe(start)),
                        Msg.of("msg.factorynetwork.parser.at_top_level_there_worker_group"));
                recoverToDeclaration();
                yield null;
            }
        };
    }

    // ---- Foreign storage on the network -----------------------------------

    /**
     * {@code store kiste_1 { priority 5  filter tag:c/ores }}
     *
     * <p><b>The device stands directly after the word</b> and not after an
     * {@code at} like with the recipe. The difference is no whim: a recipe has
     * its own name and runs <i>at</i> a machine; a store <i>is</i> the device,
     * and a second name next to it would be one too many.
     */
    /** {@code stock 512 item:torch}: an amount and a selection, on one line. */
    private Decl parseStock() {
        Token keyword = advance();
        Expr amount = parseExpression();
        if (!(amount instanceof Expr.Amount counted) || counted.count() == null) {
            error(amount.span(), Msg.of("msg.factorynetwork.parser.after_stock_amount_selection_missing"),
                    Msg.of("msg.factorynetwork.parser.for_example_stock_512_item_torch"));
            recoverToDeclaration();
            return new Decl.Invalid("stock", keyword.span());
        }
        return new Decl.Stock(amount, keyword.span().to(amount.span()));
    }

    private Decl parseStore() {
        Token keyword = advance();
        String device = expectName(Msg.of("msg.factorynetwork.parser.device"));
        if (device.isEmpty()) {
            recoverToDeclaration();
            return new Decl.Invalid(device, keyword.span());
        }
        if (!expect(TokenType.LBRACE, Msg.of("msg.factorynetwork.parser.after_device_curly_brace_missing"),
                Msg.of("msg.factorynetwork.parser.for_example_store_chest_1_priority"))) {
            recoverToDeclaration();
            return new Decl.Invalid(device, keyword.span());
        }
        long priority = 0;
        Expr filter = null;
        skipNewlines();
        while (!at(TokenType.RBRACE) && !at(TokenType.EOF)) {
            Token start = peek();
            if (start.is(TokenType.PRIORITY)) {
                advance();
                Token number = peek();
                if (!number.is(TokenType.INT)) {
                    error(number.span(), Msg.of("msg.factorynetwork.parser.after_priority_number_missing"),
                            Msg.of("msg.factorynetwork.parser.higher_means_here_first_cells_at"));
                    recoverToLineEnd();
                } else {
                    advance();
                    priority = Long.parseLong(number.text());
                }
            } else if (start.is(TokenType.FILTER)) {
                advance();
                filter = parseExpression();
            } else {
                error(start.span(), Msg.of("msg.factorynetwork.parser.does_not_belong_store",
                        describe(start)),
                        Msg.of("msg.factorynetwork.parser.allowed_priority_filter"));
                recoverToLineEnd();
            }
            skipNewlines();
        }
        Token end = expectBrace(keyword, "store");
        return new Decl.Store(device, priority, filter, keyword.span().to(end.span()));
    }

    // ---- Recipe at a machine ----------------------------------------------

    /**
     * {@code recipe erz_mahlen at brecher { in … out … }}
     *
     * <p><b>The {@code at} is mandatory.</b> A recipe without a machine would be
     * none: where it runs is the whole reason it is written down — what works
     * without a machine the game already knows.
     */
    private Decl parseRecipe() {
        Token keyword = advance();
        String name = expectName(Msg.of("msg.factorynetwork.parser.recipe"));
        if (!expect(TokenType.AT, Msg.of("msg.factorynetwork.parser.after_name_recipe_at_missing"),
                Msg.of("msg.factorynetwork.parser.for_example_recipe_grind_ore_at"))) {
            recoverToDeclaration();
            return new Decl.Invalid(name, keyword.span());
        }
        String device = expectName(Msg.of("msg.factorynetwork.parser.device"));
        if (!expect(TokenType.LBRACE, Msg.of("msg.factorynetwork.parser.after_device_curly_brace_missing"))) {
            recoverToDeclaration();
            return new Decl.Invalid(name, keyword.span());
        }
        List<Decl.Recipe.Part> inputs = new ArrayList<>();
        List<Decl.Recipe.Part> outputs = new ArrayList<>();
        skipNewlines();
        while (!at(TokenType.RBRACE) && !at(TokenType.EOF)) {
            Token start = peek();
            if (start.is(TokenType.IN)) {
                advance();
                addPart(inputs, start);
            } else if (start.is(TokenType.OUT)) {
                advance();
                addPart(outputs, start);
            } else {
                error(start.span(), Msg.of("msg.factorynetwork.parser.does_not_belong_recipe",
                        describe(start)),
                        Msg.of("msg.factorynetwork.parser.allowed_out_each_with_amount_selection"));
                recoverToLineEnd();
            }
            skipNewlines();
        }
        Token end = expectBrace(keyword, "recipe");
        if (outputs.isEmpty()) {
            error(keyword.span().to(end.span()),
                    Msg.of("msg.factorynetwork.parser.recipe_does_not_say_what_comes", name),
                    Msg.of("msg.factorynetwork.parser.without_out_there_no_telling_what"));
        }
        return new Decl.Recipe(name, device, List.copyOf(inputs), List.copyOf(outputs),
                keyword.span().to(end.span()));
    }

    /**
     * {@code 1 item:iron_ore} — amount and selector.
     *
     * <p>The amount is always there, even the one: a recipe is the one place
     * where a missing number gets expensive — it decides how often the machine
     * runs.
     */
    private void addPart(List<Decl.Recipe.Part> parts, Token keyword) {
        Token count = peek();
        if (!count.is(TokenType.INT)) {
            error(count.span(), Msg.of("msg.factorynetwork.parser.after_amount_missing", keyword.text()),
                    Msg.of("msg.factorynetwork.parser.for_example_1_item_iron_ore",
                            keyword.text()));
            recoverToLineEnd();
            return;
        }
        advance();
        Expr selection = parseExpression();
        parts.add(new Decl.Recipe.Part(Long.parseLong(count.text()), selection,
                keyword.span().to(selection.span())));
    }

    // ---- Worker -----------------------------------------------------------

    private Decl parseWorker() {
        Token keyword = advance();
        String name = expectName(Msg.of("msg.factorynetwork.parser.worker"));
        if (!expect(TokenType.LBRACE, Msg.of("msg.factorynetwork.parser.after_name_worker_curly_brace_missing"))) {
            recoverToDeclaration();
            return new Decl.Invalid(name, keyword.span());
        }
        List<Decl.Worker.Entry> entries = new ArrayList<>();
        skipNewlines();
        while (!at(TokenType.RBRACE) && !at(TokenType.EOF)) {
            Decl.Worker.Entry entry = parseWorkerEntry();
            if (entry != null) {
                entries.add(entry);
            }
            skipNewlines();
        }
        Token end = expectBrace(keyword, "worker");
        return new Decl.Worker(name, List.copyOf(entries), keyword.span().to(end.span()));
    }

    private Decl.Worker.Entry parseWorkerEntry() {
        Token start = peek();
        switch (start.type()) {
            case FROM -> {
                advance();
                return entry(Decl.Worker.Entry.Kind.FROM, parseTarget(), start);
            }
            case TO -> {
                advance();
                return entry(Decl.Worker.Entry.Kind.TO, parseTarget(), start);
            }
            case FILTER -> {
                advance();
                return entry(Decl.Worker.Entry.Kind.FILTER, parseExpression(), start);
            }
            case MAINTAIN -> {
                advance();
                return entry(Decl.Worker.Entry.Kind.MAINTAIN, parseExpression(), start);
            }
            case WHEN -> {
                advance();
                return entry(Decl.Worker.Entry.Kind.WHEN, parseExpression(), start);
            }
            case PRIORITY -> {
                advance();
                return entry(Decl.Worker.Entry.Kind.PRIORITY, parseExpression(), start);
            }
            case STRATEGY -> {
                advance();
                if (isStrategyWord(peek())) {
                    Token chosen = advance();
                    return entry(Decl.Worker.Entry.Kind.STRATEGY,
                            new Expr.Name(chosen.text(), chosen.span()), start);
                }
                Expr value = parseExpression();
                // At the worker the same entry stands as at the group, and it
                // has the same pitfall: an unknown name fell silently back to
                // round_robin.
                if (value instanceof Expr.Name chosen
                        && !dev.devpanda.factorynetwork.lang.Signatures.STRATEGIES
                                .contains(chosen.value())) {
                    error(value.span(), Msg.of("msg.factorynetwork.parser.not_distribution", chosen.value()),
                            closestStrategy(chosen.value()));
                }
                return entry(Decl.Worker.Entry.Kind.STRATEGY, value, start);
            }
            case RATE -> {
                advance();
                Expr count = parseExpression();
                if (!expect(TokenType.PER, Msg.of("msg.factorynetwork.parser.after_amount_per_missing"))) {
                    return null;
                }
                Expr interval = parseExpression();
                return new Decl.Worker.Entry(Decl.Worker.Entry.Kind.RATE, count, interval,
                        start.span().to(interval.span()));
            }
            case OVERFLOW -> {
                advance();
                expect(TokenType.TO, Msg.of("msg.factorynetwork.parser.after_overflow_missing"));
                return entry(Decl.Worker.Entry.Kind.OVERFLOW, parseTarget(), start);
            }
            default -> {
                error(start.span(),
                        Msg.of("msg.factorynetwork.parser.not_setting_worker_knows",
                                describe(start)),
                        Msg.of("msg.factorynetwork.parser.allowed_from_filter_maintain_rate_when"));
                recoverToLineEnd();
                return null;
            }
        }
    }

    private Decl.Worker.Entry entry(Decl.Worker.Entry.Kind kind, Expr value, Token start) {
        return new Decl.Worker.Entry(kind, value, null, start.span().to(value.span()));
    }

    /** A target is a name or one of the built-in devices. */
    private Expr parseTarget() {
        Token token = peek();
        return switch (token.type()) {
            case STORAGE, CRAFTING, WORLD, NETWORK, WORKERS, MULTIBLOCKS -> parsePrimary();
            case NAME, ESCAPED_NAME -> {
                advance();
                Expr name = new Expr.Name(token.text(), token.span());
                // <b>brecher_1.slots(2..3) is also a target.</b> A dot after
                // the name means: it is not about the whole device, but about a
                // section of it.
                if (at(TokenType.DOT)) {
                    yield parsePostfixFrom(name);
                }
                yield name;
            }
            default -> {
                error(token.span(),
                        Msg.of("msg.factorynetwork.parser.device_expected_here_but_found",
                                describe(token)),
                        Msg.of("msg.factorynetwork.parser.target_connector_group_storage_or_crafting"));
                advance();
                yield new Expr.Invalid(token.span());
            }
        };
    }

    // ---- Group, multiblock, event -----------------------------------------

    private Decl parseGroup() {
        Token keyword = advance();
        String name = expectName(Msg.of("msg.factorynetwork.parser.group"));
        if (!expect(TokenType.LBRACE, Msg.of("msg.factorynetwork.parser.after_name_group_curly_brace_missing"))) {
            recoverToDeclaration();
            return new Decl.Invalid(name, keyword.span());
        }
        List<Expr> members = new ArrayList<>();
        String strategy = null;
        skipNewlines();
        while (!at(TokenType.RBRACE) && !at(TokenType.EOF)) {
            Token start = peek();
            if (start.is(TokenType.MEMBERS)) {
                advance();
                members.addAll(parseMemberList());
            } else if (start.is(TokenType.STRATEGY)) {
                advance();
                Token value = peek();
                // "priority" is at the same time a worker entry and thus a
                // keyword — as a distribution name it was therefore not even
                // writable, although it stands in every list. After "strategy"
                // the context is unambiguous.
                if (value.is(TokenType.NAME) || isStrategyWord(value)) {
                    advance();
                    strategy = value.text();
                    // An unknown name fell silently back to round_robin. In the
                    // codebase there stood for years "strategy emptiest" —
                    // least_filled was meant, distribution went round-robin, and
                    // nobody could see it.
                    if (!dev.devpanda.factorynetwork.lang.Signatures.STRATEGIES
                            .contains(strategy)) {
                        error(value.span(),
                                Msg.of("msg.factorynetwork.parser.not_distribution", strategy),
                                closestStrategy(strategy));
                    }
                } else {
                    error(value.span(), Msg.of("msg.factorynetwork.parser.after_strategy_name_distribution_missing"),
                            Msg.of("msg.factorynetwork.parser.allowed_round_robin_first_available_least"));
                    recoverToLineEnd();
                }
            } else {
                error(start.span(),
                        Msg.of("msg.factorynetwork.parser.not_setting_group_knows",
                                describe(start)),
                        Msg.of("msg.factorynetwork.parser.allowed_members_strategy"));
                recoverToLineEnd();
            }
            skipNewlines();
        }
        Token end = expectBrace(keyword, "group");
        return new Decl.Group(name, List.copyOf(members), strategy,
                keyword.span().to(end.span()));
    }

    // ---- Filter template --------------------------------------------------

    /**
     * {@code filter ore_factory { … }} — a selector with a name.
     *
     * <p>The same word as the worker entry, and that is intentional: it means
     * the same in both places. They are told apart by location — at the top
     * level a name and a block follow, in the worker a selector.
     *
     * <p>Each line is a selector in its own right and may therefore itself
     * contain an {@code except}. If {@code except} stands at the beginning of
     * the line instead, it belongs to the template: this line takes away instead
     * of adding.
     */
    private Decl parseFilterTemplate() {
        Token keyword = advance();
        String name = expectName(Msg.of("msg.factorynetwork.parser.template"));
        if (!expect(TokenType.LBRACE, Msg.of("msg.factorynetwork.parser.after_name_template_curly_brace_missing"))) {
            recoverToDeclaration();
            return new Decl.Invalid(name, keyword.span());
        }
        List<Expr> includes = new ArrayList<>();
        List<Expr> excludes = new ArrayList<>();
        skipNewlines();
        while (!at(TokenType.RBRACE) && !at(TokenType.EOF)) {
            boolean removes = match(TokenType.EXCEPT);
            Expr selection = parseExpression();
            if (selection instanceof Expr.Invalid) {
                recoverToLineEnd();
            } else if (removes) {
                excludes.add(selection);
            } else {
                includes.add(selection);
            }
            skipNewlines();
        }
        Token end = expectBrace(keyword, "filter");
        return new Decl.FilterTemplate(name, List.copyOf(includes), List.copyOf(excludes),
                keyword.span().to(end.span()));
    }

    private List<Expr> parseMemberList() {
        List<Expr> members = new ArrayList<>();
        do {
            Token token = peek();
            if (token.is(TokenType.NAME) || token.is(TokenType.ESCAPED_NAME)) {
                advance();
                members.add(new Expr.Name(token.text(), token.span()));
            } else if (token.is(TokenType.NAME_PATTERN)) {
                advance();
                members.add(new Expr.NamePattern(token.text(), token.span()));
            } else {
                error(token.span(),
                        Msg.of("msg.factorynetwork.parser.connector_expected_here_but_found",
                                describe(token)),
                        Msg.of("msg.factorynetwork.parser.allowed_names_patterns_such_as_furnace"));
                recoverToLineEnd();
                break;
            }
        } while (match(TokenType.COMMA));
        return members;
    }

    private Decl parseMultiblock() {
        Token keyword = advance();
        String name = expectName(Msg.of("msg.factorynetwork.parser.multiblock"));
        if (!expect(TokenType.LBRACE, Msg.of("msg.factorynetwork.parser.after_name_curly_brace_missing"))) {
            recoverToDeclaration();
            return new Decl.Invalid(name, keyword.span());
        }
        List<String> devices = new ArrayList<>();
        List<Decl.Fn> functions = new ArrayList<>();
        skipNewlines();
        while (!at(TokenType.RBRACE) && !at(TokenType.EOF)) {
            Token start = peek();
            if (start.is(TokenType.DEVICES)) {
                advance();
                devices.addAll(parseDeviceBlock());
            } else if (start.is(TokenType.FN)) {
                Decl parsed = parseFn();
                if (parsed instanceof Decl.Fn fn) {
                    functions.add(fn);
                }
            } else {
                error(start.span(),
                        Msg.of("msg.factorynetwork.parser.does_not_belong_multiblock",
                                describe(start)),
                        Msg.of("msg.factorynetwork.parser.multiblock_contains_devices_functions"));
                recoverToLineEnd();
            }
            skipNewlines();
        }
        Token end = expectBrace(keyword, "multiblock");
        return new Decl.Multiblock(name, List.copyOf(devices), List.copyOf(functions),
                keyword.span().to(end.span()));
    }

    private List<String> parseDeviceBlock() {
        List<String> devices = new ArrayList<>();
        if (!expect(TokenType.LBRACE, Msg.of("msg.factorynetwork.parser.after_devices_curly_brace_missing"))) {
            return devices;
        }
        skipNewlines();
        while (!at(TokenType.RBRACE) && !at(TokenType.EOF)) {
            Token token = peek();
            if (token.is(TokenType.NAME) || token.is(TokenType.ESCAPED_NAME)) {
                advance();
                devices.add(token.text());
            } else {
                error(token.span(),
                        Msg.of("msg.factorynetwork.parser.device_name_expected_here_but_found",
                                describe(token)));
                recoverToLineEnd();
            }
            skipNewlines();
        }
        expect(TokenType.RBRACE, Msg.of("msg.factorynetwork.parser.devices_block_not_closed"));
        return devices;
    }

    private Decl parseEvent() {
        Token keyword = advance();
        String name = expectName(Msg.of("msg.factorynetwork.parser.event"));
        List<Decl.Param> parameters = parseParamList(true);
        return new Decl.Event(name, parameters, keyword.span().to(previous().span()));
    }

    private Decl parseDisplay() {
        Token keyword = advance();
        String name = expectName(Msg.of("msg.factorynetwork.parser.display"));
        if (!expect(TokenType.LBRACE, Msg.of("msg.factorynetwork.parser.after_name_curly_brace_missing"))) {
            recoverToDeclaration();
            return new Decl.Invalid(name, keyword.span());
        }
        List<Decl.Display.Entry> entries = new ArrayList<>();
        skipNewlines();
        while (!at(TokenType.RBRACE) && !at(TokenType.EOF)) {
            Decl.Display.Entry entry = parseDisplayEntry();
            if (entry != null) {
                entries.add(entry);
            }
            skipNewlines();
        }
        Token end = expectBrace(keyword, "display");
        return new Decl.Display(name, List.copyOf(entries), keyword.span().to(end.span()));
    }

    private Decl.Display.Entry parseDisplayEntry() {
        Token start = peek();
        Decl.Display.Entry.Kind kind = switch (start.type()) {
            case TITLE -> Decl.Display.Entry.Kind.TITLE;
            case ROW -> Decl.Display.Entry.Kind.ROW;
            case TEXT -> Decl.Display.Entry.Kind.TEXT;
            case PROGRESS -> Decl.Display.Entry.Kind.PROGRESS;
            case INDICATOR -> Decl.Display.Entry.Kind.INDICATOR;
            case LIST -> Decl.Display.Entry.Kind.LIST;
            case BUTTON -> Decl.Display.Entry.Kind.BUTTON;
            case SCALE -> Decl.Display.Entry.Kind.SCALE;
            // items is a word only here and not a keyword: a variable or a
            // connector called "items" is far too likely, and a keyword
            // would take that name away everywhere for the sake of one line
            // in a display.
            case NAME -> "items".equals(start.text()) ? Decl.Display.Entry.Kind.ITEMS
                    : "chart".equals(start.text()) ? Decl.Display.Entry.Kind.CHART : null;
            default -> null;
        };
        if (kind == null) {
            error(start.span(), Msg.of("msg.factorynetwork.parser.not_element_display", describe(start)),
                    Msg.of("msg.factorynetwork.parser.allowed_title_row_text_progress_indicator"));
            recoverToLineEnd();
            return null;
        }
        advance();

        // scale carries a fixed number and not an expression: the size of the
        // font is layout, not content. A scale that changes while you watch
        // would be a gimmick for which the wall reflows every time — and what
        // falls out of the frame in the process would look like an error.
        if (kind == Decl.Display.Entry.Kind.SCALE) {
            Token number = peek();
            if (!number.is(TokenType.INT)) {
                error(number.span(), Msg.of("msg.factorynetwork.parser.after_scale_number_missing"),
                        Msg.of("msg.factorynetwork.parser.for_example_scale_4_four_times"));
                recoverToLineEnd();
                return null;
            }
            advance();
            Expr value = new Expr.IntLit(Long.parseLong(number.text()), number.span());
            return new Decl.Display.Entry(kind, null, value,
                    start.span().to(number.span()));
        }

        // title and text carry only a value, everything else a label and a value.
        if (kind == Decl.Display.Entry.Kind.TITLE) {
            Token label = peek();
            if (!label.is(TokenType.STRING)) {
                error(label.span(), Msg.of("msg.factorynetwork.parser.after_title_heading_quotation_marks_missing"));
                recoverToLineEnd();
                return null;
            }
            advance();
            return new Decl.Display.Entry(kind, label.text(), null,
                    start.span().to(label.span()));
        }
        if (kind == Decl.Display.Entry.Kind.TEXT || kind == Decl.Display.Entry.Kind.ITEMS) {
            Expr value = parseExpression();
            return new Decl.Display.Entry(kind, null, value, start.span().to(value.span()));
        }
        if (kind == Decl.Display.Entry.Kind.ROW && at(TokenType.SELECTOR)) {
            return parseItemRow(start);
        }
        Token label = peek();
        if (!label.is(TokenType.STRING)) {
            // One example per building block. For button the one example for
            // all was even wrong: there stands a function name, and a
            // storage.count(…) after it later reports "The button names no
            // function" — at a completely different place.
            String example = switch (kind) {
                case BUTTON -> Msg.of("msg.factorynetwork.parser.supplies_start_supply");
                case PROGRESS -> Msg.of("msg.factorynetwork.parser.coal_storage_count_item_coal_640");
                case INDICATOR -> Msg.of("msg.factorynetwork.parser.crusher_online_crusher_online");
                case CHART -> Msg.of("msg.factorynetwork.parser.iron_storage_count_item_iron_ingot");
                default -> Msg.of("msg.factorynetwork.parser.iron_storage_count_item_iron_ingot_2");
            };
            error(label.span(),
                    Msg.of("msg.factorynetwork.parser.after_label_quotation_marks_missing",
                            start.text()),
                    Msg.of("msg.factorynetwork.parser.for_example", start.text(), example));
            recoverToLineEnd();
            return null;
        }
        advance();
        Expr value = parseExpression();
        // chart takes a point every so often: per 10s, per 1min, per 1h.
        if (kind == Decl.Display.Entry.Kind.CHART && at(TokenType.PER)) {
            advance();
            Token every = peek();
            if (!every.is(TokenType.DURATION)) {
                error(every.span(), Msg.of("msg.factorynetwork.parser.after_per_time_missing"),
                        Msg.of("msg.factorynetwork.parser.for_example_per_1min_for_one"));
                recoverToLineEnd();
                return null;
            }
            Expr interval = parseExpression();
            return new Decl.Display.Entry(kind, label.text(), null, value, interval,
                    start.span().to(interval.span()));
        }
        return new Decl.Display.Entry(kind, label.text(), value, start.span().to(value.span()));
    }

    /**
     * {@code row item:iron_ingot storage.count(item:iron_ingot)}
     *
     * <p>The item stands where the label would stand: it says what the line
     * is about, and its name is the label. A text after it overrides the name
     * — {@code row item:iron_ingot "Eisen" …} — for the case where the
     * game's name is too long for the wall.
     *
     * <p><b>Exactly one item.</b> An icon shows one thing; a pattern or a tag
     * would have to pick one of many, and whichever it picked would look like
     * the answer. A fluid has no item to draw. Both are rejected here rather
     * than drawn as something else.
     *
     * <p>The selector is read as a token and not as an expression, so that
     * {@code except} cannot attach to it — an exclusion on an icon means
     * nothing.
     */
    private Decl.Display.Entry parseItemRow(Token start) {
        Token token = advance();
        Expr parsed = parseSelector(token);
        if (!(parsed instanceof Expr.Selector selector)
                || selector.kind() != Expr.Selector.Kind.ITEM) {
            error(token.span(), Msg.of("msg.factorynetwork.parser.before_value_row_there_text_or"),
                    Msg.of("msg.factorynetwork.parser.has_no_icon_that_could_drawn",
                            quote(token.text())));
            recoverToLineEnd();
            return null;
        }
        if (selector.hasPattern()) {
            error(token.span(), Msg.of("msg.factorynetwork.parser.row_shows_icon_exactly_one_kind"),
                    Msg.of("msg.factorynetwork.parser.means_several_for_all_them_together",
                            quote(token.text()), token.text()));
            recoverToLineEnd();
            return null;
        }
        String label = null;
        // A text after the item is its label only if a value still follows.
        // Otherwise it is the value itself: row item:x "voll" is a line that
        // says "voll".
        if (at(TokenType.STRING) && !endsEntry(peekAt(1))) {
            label = advance().text();
        }
        Expr value = parseExpression();
        return new Decl.Display.Entry(Decl.Display.Entry.Kind.ROW, label, selector, value,
                start.span().to(value.span()));
    }

    /** Does this token end a display entry? */
    private static boolean endsEntry(Token token) {
        return token.is(TokenType.NL) || token.is(TokenType.RBRACE) || token.is(TokenType.EOF);
    }

    /**
     * {@code global modus = "tag"}
     *
     * <p>The only declaration without {@code parseBlock}: the line ends with
     * the value. Whether it is a literal the parser does not check, but
     * {@code GlobalCheck} does — here stands the form, there the rule.
     */
    private Decl parseGlobal() {
        Token keyword = advance();
        String name = expectName(Msg.of("msg.factorynetwork.parser.global_value"));
        boolean hasEquals = expect(TokenType.EQ,
                Msg.of("msg.factorynetwork.parser.after_equals_sign_missing", name));

        // <b>The value must stand on the same line.</b>
        //
        // After an equals sign the lexer deliberately produces no line end
        // (see {@code Lexer.breaksStatement}): an expression must follow, and it
        // may wrap. For a block that is right; here it devours the next
        // declaration. Otherwise "global kaputt =" followed by "worker erz {"
        // would become a global value named "worker", and the worker would be
        // gone — along with everything in it.
        //
        // The line is therefore checked, not the line end.
        if (!hasEquals || peek().span().line() != previous().span().line()) {
            error(peek().span(), Msg.of("msg.factorynetwork.parser.after_value_missing", name),
                    Msg.of("msg.factorynetwork.parser.global_value_gets_its_type_from"));
            recoverToDeclaration();
            return new Decl.Invalid(name, keyword.span().to(peek().span()));
        }

        Expr value = parseExpression();
        return new Decl.Global(name, value, keyword.span().to(value.span()));
    }

    /**
     * {@code const rate = 64}
     *
     * <p>The same form as {@code global} and the same rule for the value. Both
     * are read at one place; what tells them apart stands not in the parser but
     * in the check and in the runtime.
     */
    private Decl parseConst() {
        Token keyword = advance();
        String name = expectName(Msg.of("msg.factorynetwork.parser.constant"));
        boolean hasEquals = expect(TokenType.EQ,
                Msg.of("msg.factorynetwork.parser.after_equals_sign_missing", name));
        if (!hasEquals || peek().span().line() != previous().span().line()) {
            error(peek().span(), Msg.of("msg.factorynetwork.parser.after_value_missing", name),
                    Msg.of("msg.factorynetwork.parser.constant_gets_its_type_from_what"));
            recoverToDeclaration();
            return new Decl.Invalid(name, keyword.span().to(peek().span()));
        }
        Expr value = parseExpression();
        return new Decl.Const(name, value, keyword.span().to(value.span()));
    }

    private Decl parseFn() {
        Token keyword = advance();
        String name = expectName(Msg.of("msg.factorynetwork.parser.function"));
        List<Decl.Param> parameters = parseParamList(true);
        Block body = parseBlock();
        return new Decl.Fn(name, parameters, body, keyword.span().to(body.span()));
    }

    private Decl parseOn() {
        Token keyword = advance();
        String name = expectName(Msg.of("msg.factorynetwork.parser.event"));
        List<String> devices = parseDeviceFilter();
        List<Decl.Param> parameters = parseParamList(false);
        Block body = parseBlock();
        List<String> names = parameters.stream().map(Decl.Param::name).toList();
        return new Decl.On(name, devices, names, body, keyword.span().to(body.span()));
    }

    /**
     * {@code [sensor, pumpen]} after the event name: the connectors and
     * groups the block listens to. Names, not texts, so a typo is a
     * diagnostic and not a block that never fires.
     */
    private List<String> parseDeviceFilter() {
        List<String> devices = new ArrayList<>();
        if (!match(TokenType.LBRACKET)) {
            return devices;
        }
        if (match(TokenType.RBRACKET)) {
            error(previous().span(), Msg.of("msg.factorynetwork.parser.connector_missing_square_brackets"),
                    Msg.of("msg.factorynetwork.parser.for_example_on_redstone_changed_sensor"));
            return devices;
        }
        do {
            Token name = peek();
            if (!name.is(TokenType.NAME) && !name.is(TokenType.ESCAPED_NAME)) {
                error(name.span(), Msg.of("msg.factorynetwork.parser.connector_or_group_expected_here_but",
                        describe(name)));
                break;
            }
            advance();
            devices.add(name.text());
        } while (match(TokenType.COMMA));
        expect(TokenType.RBRACKET, Msg.of("msg.factorynetwork.parser.closing_square_bracket_missing_here"));
        return List.copyOf(devices);
    }

    /**
     * Parameter list. For {@code fn} and {@code event} with a type annotation,
     * for {@code on} without — there the types are known from the event
     * declaration.
     */
    private List<Decl.Param> parseParamList(boolean typed) {
        List<Decl.Param> parameters = new ArrayList<>();
        if (!expect(TokenType.LPAREN, Msg.of("msg.factorynetwork.parser.parenthesis_missing_here"))) {
            return parameters;
        }
        if (match(TokenType.RPAREN)) {
            return parameters;
        }
        do {
            Token name = peek();
            if (!name.is(TokenType.NAME) && !name.is(TokenType.ESCAPED_NAME)) {
                error(name.span(),
                        Msg.of("msg.factorynetwork.parser.name_expected_here_but_found",
                                describe(name)));
                recoverToClosingParen();
                return parameters;
            }
            advance();
            String type = null;
            if (typed) {
                if (expect(TokenType.COLON, Msg.of("msg.factorynetwork.parser.after_parameter_type_missing",
                        name.text()), Msg.of("msg.factorynetwork.parser.for_example_item", name.text()))) {
                    Token typeToken = peek();
                    if (typeToken.is(TokenType.NAME)) {
                        advance();
                        type = typeToken.text();
                    } else {
                        error(typeToken.span(), Msg.of("msg.factorynetwork.parser.type_expected_here"));
                    }
                }
            } else if (at(TokenType.COLON)) {
                Token colon = advance();
                if (at(TokenType.NAME)) {
                    advance();
                }
                error(colon.span(), Msg.of("msg.factorynetwork.parser.no_types_given_with_on"),
                        Msg.of("msg.factorynetwork.parser.they_already_declaration_event"));
            }
            parameters.add(new Decl.Param(name.text(), type, name.span()));
        } while (match(TokenType.COMMA));
        expect(TokenType.RPAREN, Msg.of("msg.factorynetwork.parser.parenthesis_not_closed"));
        return List.copyOf(parameters);
    }

    // ---- Statements -------------------------------------------------------

    private Block parseBlock() {
        Token open = peek();
        if (!expect(TokenType.LBRACE, Msg.of("msg.factorynetwork.parser.curly_brace_missing_here"))) {
            return new Block(List.of(), open.span());
        }
        List<Stmt> statements = new ArrayList<>();
        skipNewlines();
        while (!at(TokenType.RBRACE) && !at(TokenType.EOF)) {
            Stmt statement = parseStatement();
            if (statement != null) {
                statements.add(statement);
            }
            skipNewlines();
        }
        Token close = expectBrace(open, "Block");
        return new Block(List.copyOf(statements), open.span().to(close.span()));
    }

    private Stmt parseStatement() {
        Token start = peek();

        // A keyword with a dot or a parenthesis after it can only be a
        // connector that someone wrote without backticks. This has to stand
        // here and not only at the expressions, because otherwise
        // "for.insert(…)" is read as a loop and the message speaks of the
        // missing loop variable.
        if (isRealKeyword(start)
                && (peekAt(1).is(TokenType.DOT) || peekAt(1).is(TokenType.LPAREN))) {
            error(start.span(), Msg.of("msg.factorynetwork.parser.keyword", quote(start.text())),
                    Msg.of("msg.factorynetwork.parser.do_you_mean_connector_same_name",
                            start.text()));
            recoverToLineEnd();
            return new Stmt.Invalid(start.span());
        }

        switch (start.type()) {
            case LET -> {
                advance();
                String name = expectName(Msg.of("msg.factorynetwork.parser.variable"));
                expect(TokenType.EQ, Msg.of("msg.factorynetwork.parser.after_equals_sign_missing", name));
                Expr value = parseExpression();
                return new Stmt.Let(name, value, start.span().to(value.span()));
            }
            case IF -> {
                return parseIf();
            }
            case FOR -> {
                advance();
                String variable = expectName(Msg.of("msg.factorynetwork.parser.loop_variable"));
                expect(TokenType.IN, Msg.of("msg.factorynetwork.parser.after_missing", variable));
                Expr iterable = parseExpression();
                Block body = parseBlock();
                return new Stmt.For(variable, iterable, body, start.span().to(body.span()));
            }
            case WHILE -> {
                advance();
                Expr condition = parseCondition();
                Block body = parseBlock();
                return new Stmt.While(condition, body, start.span().to(body.span()));
            }
            case RETURN -> {
                advance();
                if (at(TokenType.NL) || at(TokenType.RBRACE)) {
                    return new Stmt.Return(null, start.span());
                }
                Expr value = parseExpression();
                return new Stmt.Return(value, start.span().to(value.span()));
            }
            case BREAK -> {
                advance();
                return new Stmt.Break(start.span());
            }
            case CONTINUE -> {
                advance();
                return new Stmt.Continue(start.span());
            }
            case MOVE -> {
                return parseMove();
            }
            case EMIT -> {
                advance();
                String name = expectName(Msg.of("msg.factorynetwork.parser.event"));
                List<Expr.Argument> arguments = parseArguments();
                return new Stmt.Emit(name, arguments, start.span().to(previous().span()));
            }
            case SLEEP -> {
                advance();
                Expr duration = parseExpression();
                return new Stmt.Sleep(duration, start.span().to(duration.span()));
            }
            default -> {
                Expr expr = parseExpression();
                if (at(TokenType.EQ)) {
                    advance();
                    Expr value = parseExpression();
                    return new Stmt.Assign(expr, value, expr.span().to(value.span()));
                }
                warnIfWithoutEffect(expr);
                return new Stmt.ExprStmt(expr, expr.span());
            }
        }
    }

    private Stmt parseIf() {
        Token keyword = advance();
        Expr condition = parseCondition();
        Block thenBody = parseBlock();
        Object elseBody = null;
        if (at(TokenType.ELSE)) {
            advance();
            elseBody = at(TokenType.IF) ? parseIf() : parseBlock();
        }
        Span end = elseBody instanceof Block block ? block.span()
                : elseBody instanceof Stmt.If nested ? nested.span() : thenBody.span();
        return new Stmt.If(condition, thenBody, elseBody, keyword.span().to(end));
    }

    private Stmt parseMove() {
        Expr moved = parseMoveExpr();
        if (moved instanceof Expr.Move move) {
            return new Stmt.Move(move.amount(), move.from(), move.to(), move.span());
        }
        return new Stmt.Invalid(moved.span());
    }

    /**
     * The same {@code move} as an expression.
     *
     * <p>It returns the amount moved, and therefore stands everywhere a value
     * stands: {@code let bewegt = move …}, {@code if move … > 0}. The statement
     * form above builds the same expression and throws the value away — both are
     * read at one place.
     */
    private Expr parseMoveExpr() {
        Token keyword = advance();
        Expr amount = parseAmount();
        Expr from = null;
        if (match(TokenType.FROM)) {
            from = parseTarget();
        }
        if (!expect(TokenType.TO, Msg.of("msg.factorynetwork.parser.move_missing_its_target"),
                Msg.of("msg.factorynetwork.parser.for_example_move_64_item_iron"))) {
            return new Expr.Invalid(keyword.span());
        }
        Expr to = parseTarget();
        return new Expr.Move(amount, from, to, keyword.span().to(to.span()));
    }

    /** A selector with an optionally leading amount. */
    private Expr parseAmount() {
        Token start = peek();
        Long count = null;
        if (start.is(TokenType.INT)) {
            advance();
            count = Long.parseLong(start.text());
        }
        Expr selection = parseExpression();
        if (count == null) {
            return selection;
        }
        return new Expr.Amount(count, selection, start.span().to(selection.span()));
    }

    // ---- Expressions ------------------------------------------------------

    /** An expression in condition position — there a single = is an error. */
    private Expr parseCondition() {
        conditionDepth++;
        try {
            return parseExpression();
        } finally {
            conditionDepth--;
        }
    }

    private Expr parseExpression() {
        if (at(TokenType.AWAIT)) {
            return parseAwait();
        }
        return parseRange();
    }

    /**
     * {@code 1..5}
     *
     * <p>Above everything else, so that {@code 1..n * 2} does the expected: first
     * compute, then form the range.
     */
    private Expr parseRange() {
        Expr from = parseOr();
        if (!match(TokenType.DOT_DOT)) {
            return from;
        }
        Expr to = parseOr();
        return new Expr.Range(from, to, from.span().to(to.span()));
    }

    private Expr parseAwait() {
        Token keyword = advance();
        String eventName = expectName(Msg.of("msg.factorynetwork.parser.event"));
        List<String> devices = parseDeviceFilter();
        if (!devices.isEmpty() && !dev.devpanda.factorynetwork.lang.EventCheck.DEVICE_EVENTS.contains(eventName)) {
            error(keyword.span(), Msg.of("msg.factorynetwork.event_check.only_device_events_can_limited_connectors"),
                    Msg.of("msg.factorynetwork.parser.square_brackets_go_with_redstone_changed"));
        }
        Expr where = null;
        if (match(TokenType.WHERE)) {
            where = parseOr();
        }
        Expr timeout = null;
        Block elseBody = null;
        if (at(TokenType.TIMEOUT)) {
            Token timeoutToken = advance();
            timeout = parseOr();
            if (at(TokenType.ELSE)) {
                advance();
                elseBody = parseBlock();
            } else {
                error(timeoutToken.span().to(timeout.span()),
                        Msg.of("msg.factorynetwork.parser.after_timeout_else_branch_missing"),
                        Msg.of("msg.factorynetwork.parser.without_there_would_value_after_timeout",
                                timeout(timeout)));
            }
        }
        return new Expr.Await(eventName, devices, where, timeout, elseBody,
                keyword.span().to(previous().span()));
    }

    private static String timeout(Expr expr) {
        return expr instanceof Expr.DurationLit duration ? duration.written() : "30s";
    }

    private Expr parseOr() {
        Expr left = parseAnd();
        while (at(TokenType.OR_OR)) {
            advance();
            Expr right = parseAnd();
            left = new Expr.Binary(Expr.Binary.Op.OR, left, right, left.span().to(right.span()));
        }
        return left;
    }

    private Expr parseAnd() {
        Expr left = parseComparison();
        while (at(TokenType.AND_AND)) {
            advance();
            Expr right = parseComparison();
            left = new Expr.Binary(Expr.Binary.Op.AND, left, right, left.span().to(right.span()));
        }
        return left;
    }

    private Expr parseComparison() {
        Expr left = parseAdditive();
        Expr.Binary.Op op = switch (peek().type()) {
            case EQ_EQ -> Expr.Binary.Op.EQ;
            case BANG_EQ -> Expr.Binary.Op.NEQ;
            case LT -> Expr.Binary.Op.LT;
            case LT_EQ -> Expr.Binary.Op.LTE;
            case GT -> Expr.Binary.Op.GT;
            case GT_EQ -> Expr.Binary.Op.GTE;
            case EQ -> {
                if (conditionDepth == 0) {
                    // At statement level this is an assignment; the caller reads
                    // it. Nothing may be reported here.
                    yield null;
                }
                // In a condition, by contrast, it is the common slip.
                error(peek().span(), Msg.of("msg.factorynetwork.parser.comparing_takes_two_equals_signs"),
                        Msg.of("msg.factorynetwork.parser.single_one_assigns_probably_meant"));
                yield Expr.Binary.Op.EQ;
            }
            default -> null;
        };
        if (op == null) {
            return left;
        }
        advance();
        Expr right = parseAdditive();
        return new Expr.Binary(op, left, right, left.span().to(right.span()));
    }

    private Expr parseAdditive() {
        Expr left = parseMultiplicative();
        while (at(TokenType.PLUS) || at(TokenType.MINUS)) {
            Expr.Binary.Op op = advance().is(TokenType.PLUS)
                    ? Expr.Binary.Op.ADD : Expr.Binary.Op.SUB;
            Expr right = parseMultiplicative();
            left = new Expr.Binary(op, left, right, left.span().to(right.span()));
        }
        return left;
    }

    private Expr parseMultiplicative() {
        Expr left = parseUnary();
        while (at(TokenType.STAR) || at(TokenType.SLASH) || at(TokenType.PERCENT)) {
            Token token = advance();
            Expr.Binary.Op op = switch (token.type()) {
                case STAR -> Expr.Binary.Op.MUL;
                case SLASH -> Expr.Binary.Op.DIV;
                default -> Expr.Binary.Op.MOD;
            };
            Expr right = parseUnary();
            left = new Expr.Binary(op, left, right, left.span().to(right.span()));
        }
        return left;
    }

    private Expr parseUnary() {
        Token token = peek();
        if (token.is(TokenType.BANG) || token.is(TokenType.MINUS)) {
            advance();
            Expr operand = parseUnary();
            Expr.Unary.Op op = token.is(TokenType.BANG)
                    ? Expr.Unary.Op.NOT : Expr.Unary.Op.NEGATE;
            return new Expr.Unary(op, operand, token.span().to(operand.span()));
        }
        return parsePostfix();
    }

    private Expr parsePostfix() {
        return parsePostfixFrom(parsePrimary());
    }

    /** The same postfix run, but with an already-read start. */
    private Expr parsePostfixFrom(Expr start) {
        Expr expr = start;
        while (true) {
            if (at(TokenType.DOT)) {
                advance();
                Token name = peek();
                // After the dot the keyword list does not apply: what stands
                // there is assigned by the system, not the player.
                if (name.is(TokenType.EOF) || name.is(TokenType.NL)) {
                    error(name.span(), Msg.of("msg.factorynetwork.parser.after_dot_name_missing"));
                    return expr;
                }
                advance();
                Span span = expr.span().to(name.span());
                if (at(TokenType.LPAREN)) {
                    List<Expr.Argument> arguments = parseArguments();
                    expr = new Expr.Call(new Expr.Member(expr, name.text(), span),
                            arguments, span.to(previous().span()));
                } else {
                    expr = new Expr.Member(expr, name.text(), span);
                }
            } else if (at(TokenType.EXCEPT)) {
                advance();
                Expr exclusion = parseUnary();
                if (exclusion instanceof Expr.Condition) {
                    error(exclusion.span(), Msg.of("msg.factorynetwork.parser.condition_such_as_enchanted_or_named"),
                            Msg.of("msg.factorynetwork.parser.put_condition_on_selection_before_or"));
                }
                expr = new Expr.Except(expr, List.of(exclusion), expr.span().to(exclusion.span()));
            } else if (isSelection(expr) && atCondition()) {
                expr = parseCondition(expr);
            } else {
                return expr;
            }
        }
    }

    /**
     * {@code ["eisen", "gold"]} — a written-out list.
     *
     * <p>A trailing comma is allowed. Whoever writes a list over several lines
     * appends something at the bottom, and then the comma is already there —
     * reporting it for that would be a strictness without benefit.
     */
    private Expr parseListLiteral() {
        Token open = advance();
        List<Expr> entries = new ArrayList<>();
        skipNewlines();
        while (!at(TokenType.RBRACKET) && !at(TokenType.EOF)) {
            entries.add(parseExpression());
            skipNewlines();
            if (!at(TokenType.COMMA)) {
                break;
            }
            advance();
            skipNewlines();
        }
        if (!at(TokenType.RBRACKET)) {
            error(peek().span(), Msg.of("msg.factorynetwork.parser.list_missing_its_closing_square_bracket"),
                    Msg.of("msg.factorynetwork.parser.for_example_iron_gold"));
            return new Expr.ListLit(List.copyOf(entries), open.span());
        }
        Token close = advance();
        return new Expr.ListLit(List.copyOf(entries), open.span().to(close.span()));
    }

    private Expr parsePrimary() {
        Token token = peek();
        switch (token.type()) {
            case MOVE -> {
                return parseMoveExpr();
            }
            case INT -> {
                advance();
                // A number before a selector is the amount: 64 item:iron_ingot.
                //
                // <b>And before a name too</b>, because a filter template is a
                // selector with a name: 64 erze. The parser cannot know whether
                // a name means a template — but it knows that a number
                // immediately before a name means nothing else at all. Without
                // this line `move 64 erze` and `brecher.send(64 erze)` did not
                // work: the same form in two places with two answers.
                if (at(TokenType.SELECTOR) || at(TokenType.NAME)) {
                    Expr selection = parsePostfix();
                    return new Expr.Amount(Long.parseLong(token.text()), selection,
                            token.span().to(selection.span()));
                }
                return new Expr.IntLit(Long.parseLong(token.text()), token.span());
            }
            case FLOAT -> {
                advance();
                return new Expr.FloatLit(Double.parseDouble(token.text()), token.span());
            }
            case STRING -> {
                advance();
                return new Expr.StringLit(token.text(), token.span());
            }
            case DURATION -> {
                advance();
                return parseDuration(token);
            }
            case TRUE, FALSE -> {
                advance();
                return new Expr.BoolLit(token.is(TokenType.TRUE), token.span());
            }
            case IT -> {
                advance();
                return new Expr.It(token.span());
            }
            case LBRACKET -> {
                return parseListLiteral();
            }
            case SELECTOR -> {
                advance();
                return parseSelector(token);
            }
            // "power" stands alone, because power has no sort. A real keyword
            // and not a name: whoever names their connector that way writes it
            // in backticks — the same rule as with "for".
            case POWER -> {
                advance();
                return new Expr.Selector(
                        Expr.Selector.Kind.POWER, "power", "", "", token.span());
            }
            // "all" is the selector that picks out nothing: whatever lies in
            // it. A worker without a filter could always do that, a function
            // had no way to write it.
            case ALL -> {
                advance();
                return new Expr.Selector(
                        Expr.Selector.Kind.ALL, "all", "", "", token.span());
            }
            case NAME_PATTERN -> {
                advance();
                return new Expr.NamePattern(token.text(), token.span());
            }
            case NAME, ESCAPED_NAME -> {
                advance();
                Expr unknown = unknownPrefix(token);
                if (unknown != null) {
                    return unknown;
                }
                if (at(TokenType.LPAREN)) {
                    Expr callee = new Expr.Name(token.text(), token.span());
                    List<Expr.Argument> arguments = parseArguments();
                    return new Expr.Call(callee, arguments, token.span().to(previous().span()));
                }
                return new Expr.Name(token.text(), token.span());
            }
            case STORAGE -> { advance(); return builtin(Expr.Builtin.Kind.STORAGE, token); }
            case CRAFTING -> { advance(); return builtin(Expr.Builtin.Kind.CRAFTING, token); }
            case WORLD -> { advance(); return builtin(Expr.Builtin.Kind.WORLD, token); }
            case NETWORK -> { advance(); return builtin(Expr.Builtin.Kind.NETWORK, token); }
            case WORKERS -> { advance(); return builtin(Expr.Builtin.Kind.WORKERS, token); }
            case MULTIBLOCKS -> { advance(); return builtin(Expr.Builtin.Kind.MULTIBLOCKS, token); }
            case LPAREN -> {
                advance();
                Expr inner = parseExpression();
                expect(TokenType.RPAREN, Msg.of("msg.factorynetwork.parser.parenthesis_not_closed"));
                return inner;
            }
            default -> {
                // A keyword at this position is usually a connector that someone
                // wrote without backticks.
                if (TokenType.isKeyword(token.text())) {
                    error(token.span(),
                            Msg.of("msg.factorynetwork.parser.keyword", quote(token.text())),
                            Msg.of("msg.factorynetwork.parser.do_you_mean_connector_same_name",
                                    token.text()));
                } else {
                    error(token.span(),
                            Msg.of("msg.factorynetwork.parser.value_expected_here_but_found",
                                    describe(token)));
                }
                advance();
                return new Expr.Invalid(token.span());
            }
        }
    }

    /**
     * A word before a colon that is not a resource kind.
     *
     * <p><b>The error that does not say what is going on.</b>
     * {@code chemiacl:hydrogen} fell apart into six messages — "move is missing
     * its target", "a value is expected here, found :", "from is a keyword" —,
     * and none named the typo. The same trap as with the identifier copied from
     * JEI that was fixed on Aug 25; only there the repair applied to the one
     * form and not to this one.
     *
     * <p>The lexer only glues a selector together when it knows its prefix —
     * and since the resource kinds are open, it knows the registered ones. If a
     * word is left over that continues with a colon, a selector was meant.
     *
     * <p><b>Only where a value is expected.</b> {@code fn f(x:Int)} stands in a
     * parameter list and never arrives here, {@code sort(strategy: x)} has
     * already consumed the pair earlier. Both are checked.
     *
     * @return a replacement for the expression, or {@code null} when nothing of
     *         the sort stands here
     */
    private Expr unknownPrefix(Token name) {
        if (!at(TokenType.COLON) || peek().span().start() != name.span().end()) {
            return null;
        }
        Token colon = peek();
        advance();
        // The rest of the selector belongs to the message and not to the next:
        // what immediately follows would have stood after the colon.
        Span span = name.span().to(colon.span());
        while (!at(TokenType.EOF) && !at(TokenType.NL)
                && peek().span().start() == previous().span().end()) {
            span = span.to(peek().span());
            advance();
        }
        String suggestion = dev.devpanda.factorynetwork.lang.SelectorWords
                .suggest(name.text());
        error(span, Msg.of("msg.factorynetwork.parser.not_resource_kind", quote(name.text())),
                suggestion != null
                        ? Msg.of("msg.factorynetwork.parser.do_you_mean", suggestion)
                        : Msg.of("msg.factorynetwork.parser.available_here_mod_can_add_another",
                                dev.devpanda.factorynetwork.lang.SelectorWords
                                .known()));
        if (suggestion != null) {
            // Only the word before, not the whole underlined selector: what
            // stands after the colon was correct after all.
            replaceLast(name.span(), suggestion);
        }
        return new Expr.Invalid(span);
    }

    private Expr builtin(Expr.Builtin.Kind kind, Token token) {
        return new Expr.Builtin(kind, token.span());
    }

    /** Converts a duration to ticks and reports what does not come out even. */
    private Expr parseDuration(Token token) {
        String text = token.text();
        int split = 0;
        while (split < text.length()
                && (Character.isDigit(text.charAt(split)) || text.charAt(split) == '.')) {
            split++;
        }
        double value = Double.parseDouble(text.substring(0, split));
        String unit = text.substring(split);
        double ticks = switch (unit) {
            case "t" -> value;
            case "s" -> value * 20;
            case "min" -> value * 20 * 60;
            case "h" -> value * 20 * 60 * 60;
            default -> value;
        };
        if (Math.abs(ticks - Math.round(ticks)) > 1e-9) {
            error(token.span(),
                    Msg.of("msg.factorynetwork.parser.not_whole_number_ticks", quote(text)),
                    Msg.of("msg.factorynetwork.parser.tick_twentieth_second_closest_t",
                            Math.round(ticks)));
        }
        return new Expr.DurationLit(Math.round(ticks), text, token.span());
    }

    /** Whether a data-component condition may follow this expression. */
    private static boolean isSelection(Expr expr) {
        return switch (expr) {
            case Expr.Selector selector -> selector.kind() == Expr.Selector.Kind.ITEM
                    || selector.kind() == Expr.Selector.Kind.TAG
                    || selector.kind() == Expr.Selector.Kind.ALL;
            case Expr.Condition condition -> true;
            default -> false;
        };
    }

    private boolean atCondition() {
        Token token = peek();
        if (token.is(TokenType.CONDITION)) {
            return true;
        }
        return token.is(TokenType.NAME) && switch (token.text()) {
            case "enchanted", "damaged", "named" -> true;
            default -> false;
        };
    }

    /**
     * {@code enchanted}, {@code enchanted:mending}, {@code damaged},
     * {@code damaged > 50%}, {@code potion:healing}, {@code named},
     * {@code named "Erzkiste"}, {@code component:mekanism/upgrade}.
     */
    private Expr parseCondition(Expr base) {
        Token token = advance();
        String text = token.text();
        int colon = text.indexOf(':');
        String word = colon < 0 ? text : text.substring(0, colon);
        String id = colon < 0 ? null : text.substring(colon + 1);
        Span span = base.span().to(token.span());
        return switch (word) {
            case "enchanted" -> new Expr.Condition(base, Expr.Condition.Kind.ENCHANTED, id, null, null,
                    true, span);
            case "potion" -> new Expr.Condition(base, Expr.Condition.Kind.POTION, id, null, null, true, span);
            case "component" -> new Expr.Condition(base, Expr.Condition.Kind.COMPONENT, id, null, null,
                    true, span);
            case "named" -> {
                if (at(TokenType.STRING)) {
                    Token name = advance();
                    yield new Expr.Condition(base, Expr.Condition.Kind.NAMED, null, name.text(), null, true,
                            span.to(name.span()));
                }
                yield new Expr.Condition(base, Expr.Condition.Kind.NAMED, null, null, null, true, span);
            }
            default -> {
                // damaged, optionally with a bound: damaged > 50%
                if (at(TokenType.GT) || at(TokenType.LT)) {
                    boolean above = advance().is(TokenType.GT);
                    Token number = peek();
                    if (!number.is(TokenType.INT) && !number.is(TokenType.FLOAT)) {
                        error(number.span(), Msg.of("msg.factorynetwork.parser.after_damaged_number_missing",
                                above ? ">" : "<"),
                                Msg.of("msg.factorynetwork.parser.for_example_damaged_50_more_than"));
                        yield new Expr.Condition(base, Expr.Condition.Kind.DAMAGED, null, null, null, true, span);
                    }
                    advance();
                    Span end = number.span();
                    if (at(TokenType.PERCENT)) {
                        end = advance().span();
                    } else {
                        error(number.span(), Msg.of("msg.factorynetwork.parser.limit_damaged_share_percent"),
                                Msg.of("msg.factorynetwork.parser.add_percent_sign_damaged",
                                        number.text()));
                    }
                    yield new Expr.Condition(base, Expr.Condition.Kind.DAMAGED, null, null,
                            Double.parseDouble(number.text()), above, span.to(end));
                }
                yield new Expr.Condition(base, Expr.Condition.Kind.DAMAGED, null, null, null, true, span);
            }
        };
    }

    private Expr parseSelector(Token token) {
        String text = token.text();
        int colon = text.indexOf(':');
        // The lexer only glues together what the registry knows — nothing
        // unknown can therefore arrive here. Previously there was a default
        // branch here that turned every foreign word into a tag.
        String prefix = text.substring(0, colon);
        Expr.Selector.Kind kind = dev.devpanda.factorynetwork.lang.SelectorWords
                .kindOf(prefix);
        String rest = text.substring(colon + 1);

        // <b>From JEI you copy "mekanism:steel_ingot".</b> Since Aug 25 the
        // colon separates namespace and path just like the slash. Previously
        // there was a message here with the correct spelling — it was right and
        // still came back with every copied ID.
        //
        // The rest of the path keeps its slashes: tag:c:ingots/iron means the
        // namespace c and the path ingots/iron.
        int mark = rest.indexOf(':');
        if (mark >= 0) {
            return new Expr.Selector(kind, prefix, rest.substring(0, mark),
                    rest.substring(mark + 1), token.span());
        }

        int slash = rest.indexOf('/');
        String namespace = null;
        String path = rest;
        // For a tag the first section is always the namespace (tag:c/ores).
        if (slash >= 0 && (kind == Expr.Selector.Kind.TAG
                || kind == Expr.Selector.Kind.FLUIDTAG || !rest.startsWith("*"))) {
            namespace = rest.substring(0, slash);
            path = rest.substring(slash + 1);
        }
        return new Expr.Selector(kind, prefix, namespace, path, token.span());
    }

    private List<Expr.Argument> parseArguments() {
        List<Expr.Argument> arguments = new ArrayList<>();
        if (!expect(TokenType.LPAREN, Msg.of("msg.factorynetwork.parser.parenthesis_missing_here"))) {
            return arguments;
        }
        if (match(TokenType.RPAREN)) {
            return arguments;
        }
        do {
            Token start = peek();
            String name = null;
            // A named argument: strategy: least_filled
            if (start.is(TokenType.NAME) && peekAt(1).is(TokenType.COLON)) {
                advance();
                advance();
                name = start.text();
            } else if (start.is(TokenType.STRATEGY) && peekAt(1).is(TokenType.COLON)) {
                advance();
                advance();
                name = "strategy";
            }
            Expr value = parseLambdaOrExpression();
            arguments.add(new Expr.Argument(name, value, start.span().to(value.span())));
        } while (match(TokenType.COMMA));
        expect(TokenType.RPAREN, Msg.of("msg.factorynetwork.parser.parenthesis_not_closed"));
        return List.copyOf(arguments);
    }

    /** Recognizes the arrow form {@code m => …}, which is only used nested. */
    private Expr parseLambdaOrExpression() {
        Token start = peek();
        if (start.is(TokenType.NAME) && peekAt(1).is(TokenType.EQ) && peekAt(2).is(TokenType.GT)) {
            advance();
            advance();
            advance();
            Expr body = parseExpression();
            return new Expr.Lambda(start.text(), body, start.span().to(body.span()));
        }
        return parseExpression();
    }

    // ---- Error recovery ---------------------------------------------------

    /**
     * Reads on to the next declaration. The editor needs a tree even for
     * unfinished code, otherwise it cannot complete.
     */
    private void recoverToDeclaration() {
        while (!at(TokenType.EOF)) {
            switch (peek().type()) {
                case WORKER, GROUP, FILTER, MULTIBLOCK, EVENT, DISPLAY, FN, ON, GLOBAL,
                     CONST -> {
                    return;
                }
                default -> advance();
            }
        }
    }

    private void recoverToLineEnd() {
        while (!at(TokenType.EOF) && !at(TokenType.NL) && !at(TokenType.RBRACE)) {
            advance();
        }
    }

    private void recoverToClosingParen() {
        int depth = 1;
        while (!at(TokenType.EOF) && depth > 0) {
            if (at(TokenType.LPAREN)) {
                depth++;
            } else if (at(TokenType.RPAREN)) {
                depth--;
            }
            advance();
        }
    }

    // ---- Helpers ----------------------------------------------------------

    /**
     * The name behind a declaration word.
     *
     * <p><b>{@code what} is in the genitive</b>, and that is no pedantry:
     * previously this read „Der Name der " + what + "", with {@code what} the
     * bare word. For the three feminine ones it worked out — „der Name der
     * Gruppe" —, for all others it came out as „der Name der Gerät", „der Name
     * der Worker", „der Name der Display". On first play it stood exactly like
     * that in the window.
     *
     * <p>The hint afterwards speaks of the <b>name</b> and not of the thing:
     * „Soll er wirklich so heißen" works out for every gender, without a second
     * piece of information having to be dragged along here.
     */
    private String expectName(String what) {
        Token token = peek();
        if (token.is(TokenType.NAME) || token.is(TokenType.ESCAPED_NAME)) {
            advance();
            return token.text();
        }
        if (TokenType.isKeyword(token.text())) {
            error(token.span(),
                    Msg.of("msg.factorynetwork.parser.name_missing_keyword", what,
                            quote(token.text())),
                    Msg.of("msg.factorynetwork.parser.should_really_called_that_then_write",
                            token.text()));
        } else {
            error(token.span(),
                    Msg.of("msg.factorynetwork.parser.name_expected_here_but_found_2", what,
                            describe(token)));
        }
        return "?";
    }

    private Token expectBrace(Token opened, String what) {
        Token token = peek();
        if (token.is(TokenType.RBRACE)) {
            return advance();
        }
        error(token.span(),
                Msg.of("msg.factorynetwork.parser.curly_brace_not_closed", what),
                Msg.of("msg.factorynetwork.parser.was_opened_on_line",
                        opened.span().line()));
        return token;
    }

    private boolean expect(TokenType type, String message) {
        return expect(type, message, null);
    }

    private boolean expect(TokenType type, String message, String hint) {
        if (at(type)) {
            advance();
            return true;
        }
        error(peek().span(), message, hint);
        return false;
    }

    /**
     * Is there really a keyword here? A name in backticks carries the same
     * text but is expressly meant as a name.
     */
    private static boolean isRealKeyword(Token token) {
        return TokenType.keyword(token.text()) == token.type();
    }

    private boolean match(TokenType type) {
        if (at(type)) {
            advance();
            return true;
        }
        return false;
    }

    private boolean at(TokenType type) {
        return peek().is(type);
    }

    private Token peek() {
        return peekAt(0);
    }

    private Token peekAt(int offset) {
        int target = index + offset;
        return target < tokens.size() ? tokens.get(target) : tokens.get(tokens.size() - 1);
    }

    private Token previous() {
        return index > 0 ? tokens.get(index - 1) : tokens.get(0);
    }

    private Token advance() {
        Token token = peek();
        if (index < tokens.size() - 1) {
            index++;
        }
        return token;
    }

    private void skipNewlines() {
        while (at(TokenType.NL)) {
            advance();
        }
    }

    /** Describes a token the way a player would read it. */
    private static String describe(Token token) {
        return switch (token.type()) {
            case EOF -> Msg.of("msg.factorynetwork.parser.end_file");
            case NL -> Msg.of("msg.factorynetwork.parser.end_line");
            case INT, FLOAT -> Msg.of("msg.factorynetwork.parser.number", token.text());
            case STRING -> Msg.of("msg.factorynetwork.parser.text", quote(token.text()));
            case DURATION -> Msg.of("msg.factorynetwork.parser.time", token.text());
            case SELECTOR -> Msg.of("msg.factorynetwork.parser.selection", token.text());
            case POWER -> "power";
            case ALL -> "all";
            case NAME, ESCAPED_NAME -> quote(token.text());
            case LBRACE -> Msg.of("msg.factorynetwork.parser.curly_brace");
            case RBRACE -> Msg.of("msg.factorynetwork.parser.closing_curly_brace");
            case LPAREN -> Msg.of("msg.factorynetwork.parser.parenthesis");
            case RPAREN -> Msg.of("msg.factorynetwork.parser.closing_parenthesis");
            default -> quote(token.text());
        };
    }

    private static String quote(String text) {
        return "„" + text + "“";
    }

    /**
     * Warns about a statement that can do nothing.
     *
     * <p>The occasion is {@code log "hallo"}: it looks like a call but is a name
     * and a string next to each other — two statements, both of which have no
     * effect. The parser accepted them without complaint, and the program ran
     * without writing anything. <b>An error you do not find, because nothing
     * happens.</b>
     *
     * <p>A warning and not an error: the program is adopted, the line stands in
     * the Code tab. To make an error of what passes today would break programs
     * that are fine apart from this line — and the line does nothing anyway.
     *
     * <p>Only the unambiguous cases: a name, a value, a selector. A call and an
     * access to a field can have an effect.
     */
    private void warnIfWithoutEffect(Expr expr) {
        String was = switch (expr) {
            case Expr.Name ignored -> Msg.of("msg.factorynetwork.parser.name_on_its_own");
            case Expr.StringLit ignored -> Msg.of("msg.factorynetwork.parser.string_on_its_own");
            case Expr.IntLit ignored -> Msg.of("msg.factorynetwork.parser.number_on_its_own");
            case Expr.FloatLit ignored -> Msg.of("msg.factorynetwork.parser.number_on_its_own");
            case Expr.BoolLit ignored -> Msg.of("msg.factorynetwork.parser.truth_value_on_its_own");
            case Expr.Selector ignored -> Msg.of("msg.factorynetwork.parser.selection_on_its_own");
            default -> null;
        };
        if (was == null) {
            return;
        }
        diagnostics.add(new Diagnostic(Diagnostic.Severity.WARNING, expr.span(),
                Msg.of("msg.factorynetwork.parser.has_no_effect", was),
                Msg.of("msg.factorynetwork.parser.parentheses_missing_call_written_log_hello")));
    }

    private void error(Span span, String message) {
        error(span, message, null);
    }

    private void error(Span span, String message, String hint) {
        diagnostics.add(new Diagnostic(Diagnostic.Severity.ERROR, span, message, hint));
    }

    /**
     * Attaches an applicable suggestion to the most recently reported message.
     *
     * <p>Afterwards and not as another parameter of {@code error}: the
     * suggestion is the exception, and three versions of {@code error} would be
     * more effort than the one place that produces it today is worth.
     */
    private void replaceLast(Span where, String text) {
        if (diagnostics.isEmpty()) {
            return;
        }
        int last = diagnostics.size() - 1;
        diagnostics.set(last, diagnostics.get(last).withFix(where, text));
    }

    /** Does this token name a distribution, even if it is a keyword? */
    private static boolean isStrategyWord(Token token) {
        return dev.devpanda.factorynetwork.lang.Signatures.STRATEGIES.contains(token.text());
    }

    /**
     * The hint under a wrong distribution name.
     *
     * <p>For a typo the correct name, otherwise the whole list — there are five,
     * and whoever is looking for the fitting one then has it in front of them.
     */
    private static String closestStrategy(String wanted) {
        String best = null;
        int bestDistance = Integer.MAX_VALUE;
        for (String candidate : dev.devpanda.factorynetwork.lang.Signatures.STRATEGIES) {
            int distance = dev.devpanda.factorynetwork.util.NameDistance
                    .between(wanted, candidate);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = candidate;
            }
        }
        if (best != null && dev.devpanda.factorynetwork.util.NameDistance
                .isCloseEnough(wanted, bestDistance)) {
            return Msg.of("msg.factorynetwork.event_check.did_you_mean", best);
        }
        return Msg.of("msg.factorynetwork.parser.allowed",
                String.join(", ",
                dev.devpanda.factorynetwork.lang.Signatures.STRATEGIES));
    }
}
