package dev.devpanda.factorynetwork.lang;

import java.util.List;
import java.util.Locale;

/**
 * What has to stand behind a keyword.
 *
 * <p><b>The place where the grammar stops being a document.</b> In
 * {@code grammatik.md} it says {@code row STRING expr} — in the editor it stood
 * nowhere. Whoever had typed {@code row} was offered the list of keywords
 * again and had to lay the docs next to it to know that a text comes now and an
 * expression after it.
 *
 * <p>Here the same table stands once, as data. Two things read it: the
 * completion, to offer the fitting thing at each position, and the hint line,
 * which shows the whole shape and marks where you currently are.
 *
 * <p><b>Deliberately in the language package and not in the editor.</b> It
 * belongs to the language, not to a window — the in-game editor is only the
 * first that needs it. A language server for VS Code reads the same table.
 */
public final class Signatures {

    /** What kind of value stands at a position. */
    public enum Kind {
        /** A text in quotation marks. */
        STRING,
        /** An expression — stock levels, computations, comparisons. */
        EXPR,
        /** A whole number. */
        INT,
        /** A duration, e.g. {@code 5s} or {@code 2min}. */
        DURATION,
        /** A connector, {@code storage} or {@code crafting}. */
        TARGET,
        /** A selector expression over items or tags. */
        SELECTION,
        /** The name of a distribution. */
        STRATEGY,
        /** The name of a function in the project. */
        FUNCTION,
        /** A list of connectors or patterns. */
        MEMBERS,
        /** A name that only comes into being here — there is no suggestion for it. */
        NEW_NAME,
        /** The name of an event from the project. */
        EVENT,
        /** A fixed word that has to stand exactly so. */
        LITERAL
    }

    /**
     * A position in a shape.
     *
     * @param kind  what has to stand there
     * @param label how it is called in the hint line
     */
    public record Slot(Kind kind, String label, boolean optional) {

        public Slot(Kind kind, String label) {
            this(kind, label, false);
        }

        static Slot of(Kind kind) {
            return new Slot(kind, kind.name().toLowerCase(Locale.ROOT));
        }

        static Slot named(Kind kind, String label) {
            return new Slot(kind, label);
        }

        static Slot literal(String word) {
            return new Slot(Kind.LITERAL, word);
        }

        /**
         * A fixed word that may also be missing.
         *
         * <p>It always introduces exactly one value — {@code from ziel},
         * {@code to ziel}. If the word is missing, the value is missing too, and
         * when counting, both positions are skipped. That is the rule with which
         * {@code move menge [from ziel] to ziel} gets by without a second
         * compiler.
         */
        static Slot maybe(String word) {
            return new Slot(Kind.LITERAL, word, true);
        }
    }

    /**
     * A keyword with everything that belongs behind it.
     *
     * @param keyword the word itself
     * @param slots   the positions behind it, in order
     * @param help    a sentence about it, for the explanation when shown
     */
    public record Signature(String keyword, List<Slot> slots, String help) {

        /** The whole shape as text: {@code row string expr}. */
        public String shape() {
            StringBuilder out = new StringBuilder(keyword);
            for (int i = 0; i < slots.size(); i++) {
                Slot slot = slots.get(i);
                if (slot.optional()) {
                    // The fixed word and its value stand together in square
                    // brackets — that is how the grammar writes it too.
                    out.append(" [").append(slot.label());
                    if (i + 1 < slots.size()) {
                        out.append(' ').append(slots.get(i + 1).label());
                        i++;
                    }
                    out.append(']');
                    continue;
                }
                out.append(' ').append(slot.label());
            }
            return out.toString();
        }

        /** What stands at this position, or {@code null} past the end. */
        public Slot slotAt(int index) {
            return index >= 0 && index < slots.size() ? slots.get(index) : null;
        }
    }

    private static Signature of(String keyword, String help, Slot... slots) {
        return new Signature(keyword, List.of(slots), help);
    }

    /** The entries in a display. */
    public static final List<Signature> DISPLAY = List.of(
            of("title", Msg.of("msg.factorynetwork.signatures.heading_wall"), Slot.of(Kind.STRING)),
            // The label may also be an item: row item:iron_ingot … draws its
            // icon and takes its name. One shape and not two, because it is
            // one building block — the completion offers row once.
            of("row", Msg.of("msg.factorynetwork.signatures.line_with_label_value_item_can"),
                    Slot.named(Kind.STRING, "string|item"), Slot.of(Kind.EXPR)),
            of("text", Msg.of("msg.factorynetwork.signatures.line_without_label"), Slot.of(Kind.EXPR)),
            of("progress", Msg.of("msg.factorynetwork.signatures.bar_from_zero_one"),
                    Slot.of(Kind.STRING), Slot.of(Kind.EXPR)),
            of("indicator", Msg.of("msg.factorynetwork.signatures.lamp_on_when_expression_true"),
                    Slot.of(Kind.STRING), Slot.of(Kind.EXPR)),
            of("list", Msg.of("msg.factorynetwork.signatures.list_from_expression"),
                    Slot.of(Kind.STRING), Slot.of(Kind.EXPR)),
            of("items", Msg.of("msg.factorynetwork.signatures.grid_icons_with_amounts_as_terminal"),
                    Slot.of(Kind.EXPR)),
            of("chart", Msg.of("msg.factorynetwork.signatures.history_value_as_row_bars_with"),
                    Slot.of(Kind.STRING), Slot.of(Kind.EXPR), Slot.maybe("per"),
                    Slot.of(Kind.DURATION)),
            of("button", Msg.of("msg.factorynetwork.signatures.button_that_calls_function"),
                    Slot.of(Kind.STRING), Slot.of(Kind.FUNCTION)),
            of("scale", Msg.of("msg.factorynetwork.signatures.how_large_text_1_normal"),
                    Slot.of(Kind.INT)));

    /**
     * The entries in a recipe at a machine.
     *
     * <p>Two, and both may appear multiple times: {@code in} for each
     * ingredient, {@code out} for each result. The amount is always there, even
     * the one.
     */
    public static final List<Signature> RECIPE = List.of(
            of("in", Msg.of("msg.factorynetwork.signatures.ingredient_with_its_amount"),
                    Slot.of(Kind.INT), Slot.of(Kind.SELECTION)),
            of("out", Msg.of("msg.factorynetwork.signatures.what_comes_out_with_its_amount"),
                    Slot.of(Kind.INT), Slot.of(Kind.SELECTION)));

    /**
     * The entries in a {@code store}.
     *
     * <p>Two, and both may be missing: a store without entries takes everything
     * and stands level with the cells. The most common case needs no more — a
     * chest that should belong to the network.
     */
    public static final List<Signature> STORE = List.of(
            of("priority", Msg.of("msg.factorynetwork.signatures.where_things_stored_first_cells_at"),
                    Slot.of(Kind.INT)),
            of("filter", Msg.of("msg.factorynetwork.signatures.what_may_go_everything_if_left"),
                    Slot.of(Kind.SELECTION)));

    /** The entries in a worker. */
    public static final List<Signature> WORKER = List.of(
            of("from", Msg.of("msg.factorynetwork.signatures.where_items_come_from"), Slot.of(Kind.TARGET)),
            of("to", Msg.of("msg.factorynetwork.signatures.where_they_go"), Slot.of(Kind.TARGET)),
            of("filter", Msg.of("msg.factorynetwork.signatures.what_moved_everything_if_left_out"),
                    Slot.of(Kind.SELECTION)),
            of("maintain", Msg.of("msg.factorynetwork.signatures.this_many_should_stay_at_target"),
                    Slot.of(Kind.INT)),
            of("rate", Msg.of("msg.factorynetwork.signatures.at_most_this_many_this_time"),
                    Slot.of(Kind.INT), Slot.literal("per"), Slot.of(Kind.DURATION)),
            of("when", Msg.of("msg.factorynetwork.signatures.only_while_expression_true"), Slot.of(Kind.EXPR)),
            of("priority", Msg.of("msg.factorynetwork.signatures.who_comes_first_when_supply_short"),
                    Slot.of(Kind.INT)),
            of("strategy", Msg.of("msg.factorynetwork.signatures.how_things_spread_over_several_targets"),
                    Slot.of(Kind.STRATEGY)),
            of("overflow", Msg.of("msg.factorynetwork.signatures.where_when_target_full"),
                    Slot.literal("to"), Slot.of(Kind.TARGET)));

    /** The entries in a group. */
    public static final List<Signature> GROUP = List.of(
            of("members", Msg.of("msg.factorynetwork.signatures.connectors_group_separated_by_commas"),
                    Slot.of(Kind.MEMBERS)),
            of("strategy", Msg.of("msg.factorynetwork.signatures.how_things_spread_over_them"), Slot.of(Kind.STRATEGY)));

    /**
     * The lines in a filter template.
     *
     * <p>Only one shape, and it is the exception: an ordinary line is a selector
     * and needs no word in front. The editor therefore suggests the selectors
     * themselves at this position, and {@code except} on top.
     */
    public static final List<Signature> FILTER = List.of(
            of("except", Msg.of("msg.factorynetwork.signatures.takes_out_again_what_lines_above"),
                    Slot.of(Kind.SELECTION)));

    /**
     * The statements in a function or an event block.
     *
     * <p>Conditions stand without round brackets and a block is mandatory — so
     * the shape of {@code if} ends at the expression. The editor sets the curly
     * brace itself at the line break.
     */
    public static final List<Signature> STATEMENT = List.of(
            of("let", Msg.of("msg.factorynetwork.signatures.new_value_with_name"),
                    Slot.named(Kind.NEW_NAME, "name"), Slot.literal("="),
                    Slot.of(Kind.EXPR)),
            of("if", Msg.of("msg.factorynetwork.signatures.only_if_expression_true"), Slot.of(Kind.EXPR)),
            of("while", Msg.of("msg.factorynetwork.signatures.as_long_as_expression_true"), Slot.of(Kind.EXPR)),
            of("for", Msg.of("msg.factorynetwork.signatures.once_per_element"),
                    Slot.named(Kind.NEW_NAME, "name"), Slot.literal("in"),
                    Slot.of(Kind.EXPR)),
            of("move", Msg.of("msg.factorynetwork.signatures.moves_items_from_one_device_another"),
                    Slot.named(Kind.SELECTION, Msg.of("msg.factorynetwork.signatures.amount")), Slot.maybe("from"),
                    Slot.named(Kind.TARGET, Msg.of("msg.factorynetwork.signatures.source")), Slot.literal("to"),
                    Slot.named(Kind.TARGET, Msg.of("msg.factorynetwork.signatures.target"))),
            of("emit", Msg.of("msg.factorynetwork.signatures.emits_event"), Slot.of(Kind.EVENT)),
            of("sleep", Msg.of("msg.factorynetwork.signatures.waits_for_while"), Slot.of(Kind.DURATION)),
            of("return", Msg.of("msg.factorynetwork.signatures.returns_value_ends_function"),
                    Slot.of(Kind.EXPR)),
            of("await", Msg.of("msg.factorynetwork.signatures.waits_for_event"), Slot.of(Kind.EVENT)));

    /**
     * The functions that exist without a receiver.
     *
     * <p>They were listed nowhere, and so no editor suggested them —
     * {@code log()} has existed since the first day, and one had to find it in
     * the docs.
     */
    public static final List<Member> FREE_FUNCTIONS = List.of(
            new Member("log", "log(text)", Msg.of("msg.factorynetwork.signatures.writes_log_as_info")),
            new Member("info", "info(text)", Msg.of("msg.factorynetwork.signatures.what_went_well")),
            new Member("warn", "warn(text)",
                    Msg.of("msg.factorynetwork.signatures.something_wrong_but_factory_keeps_running")),
            new Member("error", "error(text)", Msg.of("msg.factorynetwork.signatures.something_has_stopped")),
            new Member("debug", "debug(text)",
                    Msg.of("msg.factorynetwork.signatures.intermediate_results_while_troubleshooting_shown_terminal")),
            new Member("min", Msg.of("msg.factorynetwork.signatures.min_number_number_number"), Msg.of("msg.factorynetwork.signatures.smaller_one_also_with_more_than")),
            new Member("max", Msg.of("msg.factorynetwork.signatures.max_number_number_number"), Msg.of("msg.factorynetwork.signatures.larger_one_also_with_more_than")),
            new Member("abs", Msg.of("msg.factorynetwork.signatures.abs_number_number"), Msg.of("msg.factorynetwork.signatures.without_sign")),
            new Member("round", Msg.of("msg.factorynetwork.signatures.round_number_int"), Msg.of("msg.factorynetwork.signatures.nearest_whole_number")),
            new Member("floor", Msg.of("msg.factorynetwork.signatures.floor_number_int"), Msg.of("msg.factorynetwork.signatures.rounded_down")),
            new Member("ceil", Msg.of("msg.factorynetwork.signatures.ceil_number_int"), Msg.of("msg.factorynetwork.signatures.rounded_up")),
            new Member("random", Msg.of("msg.factorynetwork.signatures.random_from_int"),
                    Msg.of("msg.factorynetwork.signatures.number_between_both_ends_included")),
            new Member("craft", Msg.of("msg.factorynetwork.signatures.craft_selection_int"),
                    Msg.of("msg.factorynetwork.signatures.orders_crafting_job_returns_its_id")),
            new Member("give", Msg.of("msg.factorynetwork.signatures.give_player_selection_give_player_selection"),
                    Msg.of("msg.factorynetwork.signatures.gives_player_something_from_storage_into")),
            new Member("notify", Msg.of("msg.factorynetwork.signatures.notify_player_text_bool"),
                    Msg.of("msg.factorynetwork.signatures.shows_player_short_message_above_hotbar")));

    /** The distributions that {@code strategy} knows. */
    public static final List<String> STRATEGIES = List.of(
            "round_robin", "first_available", "least_filled", "random", "priority");

    /**
     * What has a shape at the top level.
     *
     * <p>So far there was nothing here: all declarations open a block, and the
     * question "what comes after the word" only arose inside it. {@code global}
     * is the first that finishes on one line — and thus the first for which a
     * shape line at the top level makes any sense.
     */
    public static final List<Signature> TOP_LEVEL = List.of(
            of("global", Msg.of("msg.factorynetwork.signatures.value_that_all_files_see"),
                    Slot.named(Kind.NEW_NAME, "name"), Slot.literal("="),
                    Slot.of(Kind.EXPR)),
            of("const", Msg.of("msg.factorynetwork.signatures.value_that_never_changes"),
                    Slot.named(Kind.NEW_NAME, "name"), Slot.literal("="),
                    Slot.of(Kind.EXPR)));

    /**
     * The words a declaration begins with.
     *
     * <p><b>Here and only here.</b> It stood in three places — in the in-game
     * editor, in the export for VS Code, and in the parser anyway. This came to
     * light when adding {@code store}: the in-game editor offered it, VS Code
     * did not, and both test runs were green, because each checked its own list.
     */
    public static final List<String> DECLARATIONS = List.of(
            "worker", "group", "filter", "multiblock", "event", "display", "recipe",
            "store", "stock", "fn", "on", "global", "const");

    /**
     * The declarations in which entries with a shape stand.
     *
     * <p>Not all: {@code fn}, {@code on} and {@code multiblock} contain
     * statements, {@code event} and {@code global} finish on one line. For the
     * others there is a list of allowed words, and both editors need it.
     */
    public static final List<String> BLOCKS_WITH_ENTRIES = List.of(
            "display", "worker", "group", "filter", "recipe", "store", "fn");

    /** A thing that stands on a device. */
    public record Member(String name, String shape, String help) {
    }

    /**
     * What stands on a device — {@code crusher_1.online}.
     *
     * <p><b>Only what the interpreter really knows.</b> The list below is
     * complete; {@code output()} and {@code busy} were struck on Aug 25, because
     * the one said the same as {@code move} and the other nothing verifiable.
     * What stands here has to run — a suggestion that leads into a runtime error
     * is worse than none at all.
     *
     * <p>The same for every device: device-specific things after the dot exist
     * only once the members from §6 are built. Then it is one entry here and
     * nothing more. What a <b>group</b> can do stands separately in
     * {@link #GROUP_MEMBERS} — those are other things.
     */
    public static final List<Member> MEMBERS = List.of(
            new Member("online", "bool",
                    Msg.of("msg.factorynetwork.signatures.whether_device_currently_network")),
            new Member("name", "string",
                    Msg.of("msg.factorynetwork.signatures.name_connector_was_given_name_window")),
            new Member("redstone", "redstone() int, redstone(int)",
                    Msg.of("msg.factorynetwork.signatures.redstone_strength_0_15_set_with")),
            new Member("count", "count(selection) int",
                    Msg.of("msg.factorynetwork.signatures.how_much_kind_this_device_everything")),
            new Member("insert", "insert(selection) int",
                    Msg.of("msg.factorynetwork.signatures.puts_something_from_storage_returns_how")),
            new Member("items", "items() list",
                    Msg.of("msg.factorynetwork.signatures.what_currently_device_empty_slots_left")),
            new Member("slots", Msg.of("msg.factorynetwork.signatures.slots_number_list"),
                    Msg.of("msg.factorynetwork.signatures.certain_slots_number_or_range_such")),
            new Member("energy", "energy() int",
                    Msg.of("msg.factorynetwork.signatures.how_much_power_machine_fe_zero")),
            new Member("measure", "measure(name) decimal",
                    Msg.of("msg.factorynetwork.signatures.value_another_mod_measures_at_place")),
            new Member("click", "click() bool",
                    Msg.of("msg.factorynetwork.signatures.touches_machine_like_right_click_returns")),
            new Member("mine", "mine(), mine(selection) bool",
                    Msg.of("msg.factorynetwork.signatures.breaks_block_front_connector_what_drops")),
            new Member("place", "place(selection) bool",
                    Msg.of("msg.factorynetwork.signatures.places_block_from_storage_front_connector")),
            new Member("use", "use(), use(selection) bool",
                    Msg.of("msg.factorynetwork.signatures.right_click_front_connector_with_item")),
            new Member("attack", "attack(), attack(selection) int",
                    Msg.of("msg.factorynetwork.signatures.hits_every_animal_every_monster_front")));

    /**
     * What stands on the network itself: {@code network.power}.
     *
     * <p><b>Without parentheses</b>, unlike {@code geraet.energy()}. The
     * difference is not taste: the state of a foreign machine is a look into the
     * world, one's own supply sits in the controller.
     */
    public static final List<Member> NETWORK_MEMBERS = List.of(
            new Member("power", "int", Msg.of("msg.factorynetwork.signatures.how_much_power_network_fe")),
            new Member("capacity", "int",
                    Msg.of("msg.factorynetwork.signatures.how_much_fits_fe_reference_for")));

    /**
     * What stands on a list.
     *
     * <p>All five that {@code sprache.md} §12 names. {@code where} and
     * {@code sort} evaluate their expression per entry, with {@code it} as that
     * entry.
     */
    public static final List<Member> LIST_MEMBERS = List.of(
            new Member("count", "count() int", Msg.of("msg.factorynetwork.signatures.how_many_entries")),
            new Member("first", "first() any", Msg.of("msg.factorynetwork.signatures.first_entry_or_nothing")),
            new Member("sum", "sum() int", Msg.of("msg.factorynetwork.signatures.all_numbers_added_up")),
            new Member("where", "where(expr) list",
                    Msg.of("msg.factorynetwork.signatures.keeps_what_expression_true_for_entry")),
            new Member("sort", "sort(expr) list",
                    Msg.of("msg.factorynetwork.signatures.sorts_by_expression_entry")),
            new Member("plus", "plus(any) list", Msg.of("msg.factorynetwork.signatures.same_list_with_one_more")),
            new Member("without", "without(any) list",
                    Msg.of("msg.factorynetwork.signatures.same_list_without_any_occurrence")),
            new Member("rest", "rest() list", Msg.of("msg.factorynetwork.signatures.everything_except_first_entry")));

    /**
     * What stands on a device group.
     *
     * <p>Two calls and nothing else. What a single device can do you ask at a
     * member — a group is not a device with more compartments, but a
     * distribution.
     */
    public static final List<Member> GROUP_MEMBERS = List.of(
            new Member("members", "members() list",
                    Msg.of("msg.factorynetwork.signatures.devices_group_order_they_supplied")),
            new Member("send", "send(selection) int",
                    Msg.of("msg.factorynetwork.signatures.sends_from_storage_group_its_strategy")));

    /**
     * What stands on a single entry — {@code it.amount}.
     *
     * <p>The amount and three ways to name the sort. The editor knows no types
     * and therefore cannot know whether an entry means items, fluids, or
     * chemicals; it offers all and says in the shape what each applies to.
     */
    public static final List<Member> ENTRY_MEMBERS = List.of(
            new Member("amount", "amount int", Msg.of("msg.factorynetwork.signatures.amount_this_entry")),
            new Member("item", "item item",
                    Msg.of("msg.factorynetwork.signatures.kind_this_entry_only_if_means")),
            new Member("fluid", "fluid fluid",
                    Msg.of("msg.factorynetwork.signatures.kind_this_entry_list_fluids")),
            new Member("chemical", "chemical chemical",
                    Msg.of("msg.factorynetwork.signatures.same_for_chemicals_needs_mekanism")));

    /**
     * The shapes that apply in this kind of block.
     *
     * @param declaration the declaration word, e.g. {@code display}
     */
    public static List<Signature> forBlock(String declaration) {
        if (declaration == null) {
            // No block means the top level, and since global something with a
            // shape stands there.
            return TOP_LEVEL;
        }
        return switch (declaration) {
            case "display" -> DISPLAY;
            case "recipe" -> RECIPE;
            case "store" -> STORE;
            case "worker" -> WORKER;
            case "group" -> GROUP;
            case "filter" -> FILTER;
            // fn, on and multiblock contain statements, not entries.
            case "fn", "on", "multiblock" -> STATEMENT;
            default -> List.of();
        };
    }

    /** The shape for a keyword in this kind of block, or {@code null}. */
    public static Signature find(String declaration, String keyword) {
        for (Signature signature : forBlock(declaration)) {
            if (signature.keyword().equals(keyword)) {
                return signature;
            }
        }
        return null;
    }

    /**
     * Where the cursor stands within an entry.
     *
     * @param signature the shape that was begun on this line
     * @param slotIndex the position that is currently up; past the last one
     *                  stands the number of positions, then the entry is full
     */
    public record Where(Signature signature, int slotIndex) {

        /** What has to stand here, or {@code null} when the entry is full. */
        public Slot slot() {
            return signature.slotAt(slotIndex);
        }

        public boolean isComplete() {
            return slot() == null;
        }
    }

    /**
     * Reads from the started line which entry is meant and which position of it
     * is up.
     *
     * <p>Counting is over the words behind it, where a text in quotation marks
     * is <b>one</b> — otherwise {@code row "Freier
     * Platz"} would slip one word further, and the hint line would point at the
     * wrong position.
     *
     * <p>If the line ends with a space, the next position is begun; otherwise
     * the last one is still being typed. That is the difference between
     * "{@code row "a" }" — now the expression comes — and
     * "{@code row "a}" — the text is not yet finished.
     *
     * @param declaration    the declaration word of the surrounding block
     * @param lineUpToCursor the line up to the cursor
     * @return where you are, or {@code null} outside any known entry
     */
    public static Where at(String declaration, String lineUpToCursor) {
        String text = lineUpToCursor.stripLeading();
        if (text.isEmpty()) {
            return null;
        }
        int wordEnd = text.indexOf(' ');
        if (wordEnd < 0) {
            // The keyword itself is still being typed.
            return null;
        }
        Signature signature = find(declaration, text.substring(0, wordEnd));
        if (signature == null) {
            return null;
        }
        String rest = text.substring(wordEnd);
        List<String> words = splitWords(rest);
        boolean typing = !rest.isEmpty() && rest.charAt(rest.length() - 1) != ' ';
        if (typing && !words.isEmpty()) {
            // The last word is still being typed and does not count yet.
            words = words.subList(0, words.size() - 1);
        }
        return new Where(signature, slotAfter(signature, words));
    }

    /**
     * Which position is up after these words.
     *
     * <p>Word by word through the shape. If a position comes up that <b>can
     * be</b> a fixed word, and the word does not match it, it falls away
     * together with its value: {@code move 64 to kiste} has no {@code from}, and
     * without this rule the {@code to} would land on the position of the source.
     */
    private static int slotAfter(Signature signature, List<String> words) {
        int slot = 0;
        for (String word : words) {
            while (slot < signature.slots().size()) {
                Slot candidate = signature.slots().get(slot);
                if (candidate.optional() && !candidate.label().equals(word)) {
                    slot += 2;
                    continue;
                }
                break;
            }
            slot++;
        }
        return slot;
    }

    /** The words behind the keyword; a text in quotation marks is one. */
    private static List<String> splitWords(String rest) {
        List<String> words = new java.util.ArrayList<>();
        int i = 0;
        while (i < rest.length()) {
            while (i < rest.length() && rest.charAt(i) == ' ') {
                i++;
            }
            if (i >= rest.length()) {
                break;
            }
            int start = i;
            if (rest.charAt(i) == '"') {
                i++;
                while (i < rest.length() && rest.charAt(i) != '"') {
                    i++;
                }
                i = Math.min(i + 1, rest.length());
            } else {
                while (i < rest.length() && rest.charAt(i) != ' ') {
                    i++;
                }
            }
            words.add(rest.substring(start, i));
        }
        return words;
    }

    private Signatures() {
    }
}
