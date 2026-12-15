package aisdlc.lint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import aisdlc.core.TextFiles;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Every Java project has a {@code README.md} that says what it is for and how to look after it, and what it says is still
 * true: the projects it names are the ones in its {@code pom.xml}, and each class and file it names exists. So a renamed
 * class fails the build here, with the README to correct.
 */
class ModuleReadmesTest {

    private static final Path FRAMEWORK = Path.of("..");
    private static final List<String> HEADINGS = List.of("## What it does", "## Where it sits", "## Start reading here",
            "## Look after it", "## Extend it", "## Do not break");
    /** Names in code style that look like a class of ours and are none. */
    private static final Set<String> OUTSIDE = Set.of("MockMvc", "JavaScript", "PowerShell", "TurboFilter", "FullLanguage");

    private static final Pattern DEPENDENCY = Pattern.compile("(?s)<dependency>(.*?)</dependency>");
    private static final Pattern CODE = Pattern.compile("`([^`]+)`");
    private static final Pattern CLASS = Pattern.compile("([A-Z][a-z0-9]+(?:[A-Z][A-Za-z0-9]*)+)(?:\\.[a-zA-Z]+.*)?");
    private static final Pattern FILE = Pattern.compile("(?:docs|platform|evals|src|aisdlc-[a-z-]+)/[\\w./-]+\\.[a-z0-9]+");

    private static List<String> modules;
    private static Set<String> classes;
    private static final Map<String, Set<String>> USES = new LinkedHashMap<>();

    @BeforeAll
    static void read() throws IOException {
        modules = new ArrayList<>();
        Matcher m = Pattern.compile("<module>([^<]+)</module>").matcher(TextFiles.read(FRAMEWORK.resolve("pom.xml")));
        while (m.find()) {
            modules.add(m.group(1));
        }
        classes = new TreeSet<>();
        for (String module : modules) {
            classes.addAll(names(module, "src"));
            USES.put(module, uses(module));
        }
    }

    private static Set<String> names(String module, String folder) throws IOException {
        Path dir = FRAMEWORK.resolve(module).resolve(folder);
        if (!Files.isDirectory(dir)) {
            return Set.of();
        }
        try (Stream<Path> s = Files.walk(dir)) {
            return s.map(p -> p.getFileName().toString()).filter(n -> n.endsWith(".java")).map(n -> n.substring(0, n.length() - 5))
                    .collect(Collectors.toCollection(TreeSet::new));
        }
    }

    private static Set<String> uses(String module) {
        Set<String> out = new TreeSet<>();
        Matcher d = DEPENDENCY.matcher(TextFiles.read(FRAMEWORK.resolve(module).resolve("pom.xml"))
                .replaceAll("(?s)<!--.*?-->", "").replaceAll("(?s)<build>.*?</build>", ""));
        while (d.find()) {
            Matcher a = Pattern.compile("<artifactId>(aisdlc-[a-z-]+)</artifactId>").matcher(d.group(1));
            if (a.find() && !d.group(1).contains("<scope>test</scope>")) {
                out.add(a.group(1));
            }
        }
        return out;
    }

    private static String readme(String module) {
        Path f = FRAMEWORK.resolve(module).resolve("README.md");
        assertThat(f).as("every Java project has a README.md").isRegularFile();
        return TextFiles.read(f).replace("\r\n", "\n");
    }

    /** The projects a line of "Where it sits" names. */
    private static Set<String> line(String text, String label) {
        Matcher m = Pattern.compile("(?m)^- \\*\\*" + label + ":\\*\\*(.*)$").matcher(text);
        assertThat(m.find()).as(label).isTrue();
        return codes(m.group(1)).stream().filter(x -> x.startsWith("aisdlc-")).collect(Collectors.toCollection(TreeSet::new));
    }

    private static List<String> codes(String text) {
        List<String> out = new ArrayList<>();
        Matcher m = CODE.matcher(text);
        while (m.find()) {
            out.add(m.group(1));
        }
        return out;
    }

    @Test
    void eachReadmeHasTheSameParts() {
        for (String module : modules) {
            String text = readme(module);
            assertThat(text).as(module).startsWith("# " + module + "\n\n");
            assertThat(Pattern.compile("(?m)^## .*$").matcher(text).results().map(r -> r.group()).toList()).as(module)
                    .isEqualTo(HEADINGS);
            assertThat(text).as(module).contains("mvn -B -pl " + module + " -am").containsPattern("(?m)^### ");
        }
    }

    @Test
    void theProjectsItNamesAreThoseOfItsPom() {
        for (String module : modules) {
            String text = readme(module);
            assertThat(line(text, "Uses")).as(module + ", Uses").isEqualTo(USES.get(module));
            assertThat(line(text, "Used by")).as(module + ", Used by").isEqualTo(modules.stream()
                    .filter(x -> USES.get(x).contains(module)).collect(Collectors.toCollection(TreeSet::new)));
        }
    }

    @Test
    void theClassesToStartWithAreInThatProject() throws IOException {
        for (String module : modules) {
            String text = readme(module);
            String table = text.substring(text.indexOf("## Start reading here"), text.indexOf("## Look after it"));
            List<String> named = Pattern.compile("(?m)^\\| `([^`]+)` \\|").matcher(table).results().map(r -> r.group(1)).toList();
            assertThat(named).as(module).hasSizeBetween(1, 10);
            if (named.stream().anyMatch(n -> CLASS.matcher(n).matches())) {
                assertThat(names(module, "src/main")).as(module).containsAll(named.stream().filter(n -> CLASS.matcher(n).matches())
                        .toList());
            }
        }
    }

    @Test
    void everyClassAndFileItNamesExists() {
        List<String> gone = new ArrayList<>();
        for (String module : modules) {
            for (String code : codes(readme(module).replaceAll("(?s)```.*?```", ""))) {
                Matcher c = CLASS.matcher(code);
                if (c.matches() && !classes.contains(c.group(1)) && !OUTSIDE.contains(c.group(1))) {
                    gone.add(module + ": class " + code);
                }
                if (FILE.matcher(code).matches() && !code.contains("target/") && Stream.of(FRAMEWORK.resolve(code), FRAMEWORK.resolve(module).resolve(code),
                        FRAMEWORK.resolve("..").resolve(code)).noneMatch(Files::exists)) {
                    gone.add(module + ": file " + code);
                }
            }
        }
        assertThat(gone).as("named in a README.md, but not there (any more)").isEmpty();
    }

    /** The Java guide is made from these files: each goal, each step list and each rule must stand in it as it is now. */
    @Test
    void theJavaGuideIsAsNewAsTheReadmes() {
        Path file = FRAMEWORK.resolve("../presentation/aisdlc-java-guide.html");
        assumeTrue(Files.isDirectory(file.getParent()), "a copy of the folder framework alone has no guides");
        String guide = plain(TextFiles.read(file).replaceAll("<[^>]*>", "")
                .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&amp;", "&"));
        List<String> missing = new ArrayList<>();
        for (String module : modules) {
            for (String line : readme(module).split("\n")) {
                String text = plain(line.replaceFirst("^(?:#+ |\\s*- |\\d+\\. )", "").replaceAll("\\[([^\\]]+)\\]\\([^)]+\\)", "$1"));
                if (!line.startsWith("|") && !line.startsWith("```") && !guide.contains(text)) {
                    missing.add(module + ": " + line);
                }
            }
        }
        assertThat(missing).as("not in presentation/aisdlc-java-guide.html; run from the root of the repo: java presentation/JavaGuide.java")
                .isEmpty();
    }

    /** Without Markdown's signs and without spaces, so only the words count. */
    private static String plain(String text) {
        return text.replaceAll("[`*\\s]", "");
    }
}
