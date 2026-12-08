package dev.devpanda.factorynetwork.lang.print;

import dev.devpanda.factorynetwork.lang.Span;
import dev.devpanda.factorynetwork.lang.ast.Decl;
import dev.devpanda.factorynetwork.lang.ast.Program;
import dev.devpanda.factorynetwork.lang.parse.Parser;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.lang.reflect.RecordComponent;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * The way back from the tree to the text, which the node editor stands on.
 *
 * <p>The one promise: what the printer writes parses to the same tree. It is
 * checked against every program the repository has — the docs, the guide,
 * and the programs inside the tests — because hand-picked cases only find
 * the mistakes one already thought of.
 */
class ManifoldPrinterTest {

    // ---- Round trip over everything there is -----------------------------

    @Test
    @DisplayName("Every program in docs, guide and tests prints back to the same tree")
    void everyKnownProgramRoundTrips() throws IOException {
        List<String> failures = new ArrayList<>();
        int checked = 0;
        for (String program : corpus()) {
            Parser.ParseResult parsed = Parser.parse(program);
            if (parsed.hasErrors() || parsed.program().declarations().isEmpty()) {
                continue;
            }
            String printed = ManifoldPrinter.print(parsed.program());
            Parser.ParseResult again = Parser.parse(printed);
            if (again.hasErrors()) {
                failures.add("Gedruckt, aber nicht mehr lesbar: " + again.diagnostics()
                        + "\n--- vorher\n" + program + "\n--- nachher\n" + printed);
            } else if (!sameTree(parsed.program(), again.program())) {
                failures.add("Anderer Baum.\n--- vorher\n" + program + "\n--- nachher\n" + printed);
            } else if (!printed.equals(ManifoldPrinter.print(again.program()))) {
                failures.add("Zweiter Druck weicht ab.\n--- nachher\n" + printed);
            }
            checked++;
        }
        if (!failures.isEmpty()) {
            fail(failures.size() + " von " + checked + " Programmen:\n\n"
                    + String.join("\n\n========\n\n", failures.subList(0, Math.min(5, failures.size()))));
        }
        // A corpus that silently shrank to nothing would pass every time.
        int found = checked;
        assertTrue(found > 150, () -> "Nur " + found + " Programme gefunden");
    }

    // ---- Parentheses where the order needs them ---------------------------

    @ParameterizedTest
    @ValueSource(strings = {
            "(a + b) * c",
            "a - (b - c)",
            "a - b - c",
            "(a || b) && c",
            "!(a && b)",
            "-(-a)",
            "(1..3).size()",
            "(a < b) == c",
            "(64 item:iron_ingot).count",
            "(tag:c/ores except item:ancient_debris) except item:coal_ore",
            "tag:c/ores except (item:coal_ore except item:x)",
            "storage.count(item:iron_ingot) / 640.0",
            "(await Fertig) + 1",
            "f(m => storage.count(m.input) > 0)",
            "[1, \"zwei\", item:stone]",
            "item:enchanted_book enchanted:mending",
            "tag:c/tools damaged > 50%",
            "item:chest named \"Erzkiste\"",
            "item:mekanism/steel_ingot",
            "`for`.insert(64 item:stone)",
    })
    @DisplayName("Expressions print back to the same tree")
    void expressionsKeepTheirMeaning(String expression) {
        String source = "fn probe() {\n    let x = " + expression + "\n}\n";
        Parser.ParseResult parsed = Parser.parse(source);
        assertFalse(parsed.hasErrors(), () -> "Schon die Vorlage hat Fehler: " + parsed.diagnostics());
        String printed = ManifoldPrinter.print(parsed.program());
        Parser.ParseResult again = Parser.parse(printed);
        assertFalse(again.hasErrors(), () -> printed + "\n" + again.diagnostics());
        assertTrue(sameTree(parsed.program(), again.program()), () -> "Anders gelesen:\n" + printed);
    }

    // ---- Replacing one declaration ----------------------------------------

    private static final String WITH_COMMENTS = """
            // Kopf der Datei
            worker nachschub {
                // die Kiste am Eingang
                from kiste
                to ofen // der linke Ofen
                filter item:coal
                // ganz am Ende
            }

            fn runde() {
                let n = 3 // drei Runden
                // jetzt los
                for i in 1..n {
                    // innen
                    log(i)
                }
            }
            // Fuß der Datei
            """;

    @Test
    @DisplayName("Replacing a declaration keeps the text around it and its comments")
    void replaceKeepsSurroundingsAndComments() {
        Program program = Parser.parse(WITH_COMMENTS).program();
        for (Decl declaration : program.declarations()) {
            String replaced = ManifoldPrinter.replace(WITH_COMMENTS, declaration, declaration);
            Span span = declaration.span();
            assertTrue(replaced.startsWith(WITH_COMMENTS.substring(0, span.start())));
            assertTrue(replaced.endsWith(WITH_COMMENTS.substring(span.end())));
            for (Comments.Comment comment : Comments.of(WITH_COMMENTS)) {
                assertTrue(replaced.contains(comment.text()),
                        () -> comment.text() + " fehlt nach dem Ersetzen von " + declaration.name()
                                + ":\n" + replaced);
            }
            Parser.ParseResult again = Parser.parse(replaced);
            assertFalse(again.hasErrors(), again.diagnostics()::toString);
            assertTrue(sameTree(program, again.program()));
        }
    }

    @Test
    @DisplayName("A comment behind an entry stays behind it")
    void trailingCommentStaysOnItsLine() {
        Program program = Parser.parse(WITH_COMMENTS).program();
        String replaced = ManifoldPrinter.replace(WITH_COMMENTS,
                program.declarations().getFirst(), program.declarations().getFirst());
        assertTrue(replaced.contains("to ofen // der linke Ofen"), replaced);
        assertTrue(replaced.contains("    // die Kiste am Eingang\n    from kiste"), replaced);
    }

    @Test
    @DisplayName("Changing a declaration changes only that declaration")
    void changedDeclarationReplacesOnlyItself() {
        Program program = Parser.parse(WITH_COMMENTS).program();
        Decl.Worker worker = (Decl.Worker) program.declarations().getFirst();
        List<Decl.Worker.Entry> entries = new ArrayList<>(worker.entries());
        entries.add(new Decl.Worker.Entry(Decl.Worker.Entry.Kind.MAINTAIN,
                new dev.devpanda.factorynetwork.lang.ast.Expr.IntLit(16, new Span(-1, -1, 0, 0)),
                null, new Span(-1, -1, 0, 0)));
        Decl.Worker changed = new Decl.Worker(worker.name(), entries, worker.span());
        String replaced = ManifoldPrinter.replace(WITH_COMMENTS, worker, changed);
        assertTrue(replaced.contains("    maintain 16\n"), replaced);
        assertTrue(replaced.contains("fn runde() {\n    let n = 3 // drei Runden"), replaced);
        assertFalse(Parser.parse(replaced).hasErrors());
    }

    // ---- Names ------------------------------------------------------------

    @Test
    @DisplayName("Keywords and odd names get backticks")
    void namesThatNeedBackticks() {
        assertEquals("kiste", ManifoldPrinter.name("kiste"));
        assertEquals("`for`", ManifoldPrinter.name("for"));
        assertEquals("`Kiste 2`", ManifoldPrinter.name("Kiste 2"));
        assertEquals("öfen", ManifoldPrinter.name("öfen"));
    }

    // ---- Helpers ----------------------------------------------------------

    /**
     * Every program the repository knows: fenced blocks in the docs and the
     * guide, and text blocks in the Java tests and game tests.
     */
    private static List<String> corpus() throws IOException {
        List<String> programs = new ArrayList<>();
        List<Path> markdown = new ArrayList<>();
        markdown.add(Path.of("README.md"));
        markdown.addAll(files(Path.of("docs"), ".md"));
        markdown.addAll(files(Path.of("src", "main", "resources", "assets", "factorynetwork", "guide"), ".md"));
        for (Path file : markdown) {
            programs.addAll(fencedBlocks(Files.readString(file, StandardCharsets.UTF_8)));
        }
        List<Path> java = new ArrayList<>();
        java.addAll(files(Path.of("src", "test", "java"), ".java"));
        java.addAll(files(Path.of("src", "gametest", "java"), ".java"));
        Pattern textBlock = Pattern.compile("\"\"\"\\R(.*?)\"\"\"", Pattern.DOTALL);
        for (Path file : java) {
            Matcher matcher = textBlock.matcher(Files.readString(file, StandardCharsets.UTF_8));
            while (matcher.find()) {
                programs.add(matcher.group(1).stripIndent());
            }
        }
        return programs;
    }

    private static List<Path> files(Path root, String ending) throws IOException {
        if (!Files.isDirectory(root)) {
            return List.of();
        }
        try (Stream<Path> walk = Files.walk(root)) {
            return walk.filter(path -> path.toString().endsWith(ending)).sorted().toList();
        }
    }

    private static List<String> fencedBlocks(String content) {
        List<String> blocks = new ArrayList<>();
        StringBuilder current = null;
        for (String line : content.split("\r?\n")) {
            if (line.startsWith("```")) {
                if (current == null) {
                    current = new StringBuilder();
                } else {
                    blocks.add(current.toString());
                    current = null;
                }
                continue;
            }
            if (current != null) {
                current.append(line).append('\n');
            }
        }
        return blocks;
    }

    /** Two trees are the same when everything but the spans is the same. */
    static boolean sameTree(Object left, Object right) {
        if (left == right) {
            return true;
        }
        if (left == null || right == null) {
            return false;
        }
        if (left instanceof Span && right instanceof Span) {
            return true;
        }
        if (left instanceof List<?> leftList && right instanceof List<?> rightList) {
            if (leftList.size() != rightList.size()) {
                return false;
            }
            for (int i = 0; i < leftList.size(); i++) {
                if (!sameTree(leftList.get(i), rightList.get(i))) {
                    return false;
                }
            }
            return true;
        }
        if (left.getClass() != right.getClass()) {
            return false;
        }
        if (left instanceof Record) {
            try {
                for (RecordComponent component : left.getClass().getRecordComponents()) {
                    if (!sameTree(component.getAccessor().invoke(left),
                            component.getAccessor().invoke(right))) {
                        return false;
                    }
                }
            } catch (ReflectiveOperationException error) {
                throw new IllegalStateException(error);
            }
            return true;
        }
        return left.equals(right);
    }
}
