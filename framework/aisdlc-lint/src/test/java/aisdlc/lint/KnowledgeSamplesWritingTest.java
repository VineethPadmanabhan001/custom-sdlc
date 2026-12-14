package aisdlc.lint;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.TextFiles;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * WP57 (spec sections 1 and 8.6; design 14.4.2 and 14.4.7): the five sample microskills and the microskill template ship
 * with the platform, and a model reads them. So every Markdown file under {@code platform/samples/} and
 * {@code platform/templates/microskill/} meets the writing minimum (D-067). Each sample also keeps the plain structure
 * rules that need no parser: the folder, the {@code name} and the ID agree; the six sections come in order; each
 * {@code Mn.} rule has its {@code Mn:} check; the size caps; the reference files and their types (O-112, spec 8.4).
 * The knowledge lint checks any kit; this test keeps the shipped files right on every build.
 */
class KnowledgeSamplesWritingTest {

    static final Path PLATFORM = PlatformPluginLintTest.PLATFORM;
    static final Path SAMPLES = PLATFORM.resolve("samples");
    static final Path KNOWLEDGE = SAMPLES.resolve("team-kit").resolve("knowledge");
    static final Path TEMPLATE = PLATFORM.resolve("templates").resolve("microskill").resolve("SKILL.md");
    /** The sample design the samples were chosen to fit (design 14.4.7). */
    static final Path SAMPLE_DESIGN = Path.of("..", "..", "docs", "sample-design", "order-status-api-design.md")
            .toAbsolutePath().normalize();

    static final List<String> SAMPLE_IDS = List.of("concurrency.parallel-calls", "integration.carrier-gateway",
            "resilience.timeouts", "security.endpoint-auth", "security.token-service");
    static final List<String> SECTIONS = List.of("Use when", "Questions", "Must", "How", "Check", "References");
    static final Set<String> KEYS = Set.of("aisdlc-id", "aisdlc-kind", "aisdlc-aliases", "aisdlc-artifacts",
            "aisdlc-requires", "aisdlc-when-operations", "aisdlc-when-files", "aisdlc-when-code", "aisdlc-owner",
            "aisdlc-sample");
    static final Set<String> WHEN_KEYS = Set.of("aisdlc-when-operations", "aisdlc-when-files", "aisdlc-when-code");
    static final Set<String> FILE_TYPES = Set.of("md", "txt", "json", "yaml", "yml", "csv");

    static final int MAX_FILE_LINES = 100;
    static final int MAX_USE_WHEN_LINES = 3;
    static final int MAX_QUESTIONS = 8;
    static final int MAX_RULES = 12;

    /** Spec section 3: {@code <domain>.<topic>}, each part {@code [a-z0-9]+(-[a-z0-9]+)*}. */
    static final Pattern ID = Pattern.compile("[a-z0-9]+(-[a-z0-9]+)*\\.[a-z0-9]+(-[a-z0-9]+)*");
    static final Pattern NAME = Pattern.compile("[a-z0-9]+(-[a-z0-9]+)*");
    static final Pattern ARTIFACT = Pattern.compile("[A-Za-z0-9_.-]+:[A-Za-z0-9_.-]+(:\\d+)?");
    static final Pattern RULE = Pattern.compile("M(\\d+)\\.\\s+\\S.*");
    static final Pattern CHECK = Pattern.compile("M(\\d+):\\s+\\S.*");
    static final Pattern LIST_ITEM = Pattern.compile("(-|\\*|\\d+\\.)\\s+\\S.*");
    static final Pattern REFERENCE = Pattern.compile("`([^`/\\\\\\s]+\\.[A-Za-z0-9]+)`");

    /** One {@code SKILL.md}, cut into its front matter and its {@code ##} sections. */
    record Skill(Path file, FrontMatter front, JsonNode metadata, List<String> headings, Map<String, List<String>> sections,
            int lines, String text) {

        static Skill read(Path file) {
            String text = TextFiles.normalizeNewlines(TextFiles.read(file));
            FrontMatter front = FrontMatter.parse(text);
            List<String> headings = new ArrayList<>();
            Map<String, List<String>> sections = new LinkedHashMap<>();
            String current = null;
            boolean fence = false;
            for (String line : front.body().split("\n", -1)) {
                if (line.startsWith("```")) {
                    fence = !fence;
                }
                if (!fence && line.startsWith("## ")) {
                    current = line.substring(3).strip();
                    headings.add(current);
                    sections.put(current, new ArrayList<>());
                } else if (current != null) {
                    sections.get(current).add(line);
                }
            }
            String[] all = text.split("\n", -1);
            int lines = text.endsWith("\n") ? all.length - 1 : all.length;
            return new Skill(file, front, front.values().path("metadata"), headings, sections, lines, text);
        }

        String meta(String key) {
            JsonNode n = metadata.get(key);
            return n == null || n.isNull() ? null : n.asText();
        }

        List<String> list(String key) {
            List<String> out = new ArrayList<>();
            String v = meta(key);
            if (v != null) {
                for (String part : v.split(",")) {
                    if (!part.isBlank()) {
                        out.add(part.strip());
                    }
                }
            }
            return out;
        }

        /** The section's non-blank lines, stripped. */
        List<String> lines(String section) {
            return sections.getOrDefault(section, List.of()).stream().map(String::strip).filter(s -> !s.isEmpty())
                    .toList();
        }

        String folderName() {
            return file.getParent().getFileName().toString();
        }
    }

    private static List<Path> markdown(Path folder) throws IOException {
        try (Stream<Path> s = Files.walk(folder)) {
            return s.filter(Files::isRegularFile).filter(p -> p.getFileName().toString().endsWith(".md")).sorted().toList();
        }
    }

    private static List<Skill> samples() throws IOException {
        List<Skill> out = new ArrayList<>();
        try (Stream<Path> s = Files.list(KNOWLEDGE)) {
            for (Path folder : s.filter(Files::isDirectory).sorted().toList()) {
                out.add(Skill.read(folder.resolve("SKILL.md")));
            }
        }
        return out;
    }

    private static Skill sample(String id) throws IOException {
        return samples().stream().filter(s -> id.equals(s.meta("aisdlc-id"))).findFirst().orElseThrow();
    }

    private static String extension(Path p) {
        String n = p.getFileName().toString();
        int dot = n.lastIndexOf('.');
        return dot < 0 ? "" : n.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    // ---- plain English (D-067) ----

    @Test
    void everyMarkdownFileOfTheSamplesAndTheTemplateMeetsTheWritingMinimum() throws IOException {
        List<Path> files = new ArrayList<>(markdown(SAMPLES));
        files.addAll(markdown(TEMPLATE.getParent()));
        assertThat(files).hasSizeGreaterThanOrEqualTo(SAMPLE_IDS.size() + 1);
        List<String> below = new ArrayList<>();
        for (Path f : files) {
            WritingCheck.Score s = WritingCheck.score(TextFiles.read(f));
            if (!s.meets(WritingCheck.DEFAULT_MIN_SCORE)) {
                below.add(PLATFORM.relativize(f) + ": " + KitLinter.writingMessage(s, WritingCheck.DEFAULT_MIN_SCORE));
            }
        }
        assertThat(below).as("files below the writing minimum (run aisdlc lint-writing on them)").isEmpty();
    }

    // ---- the samples ----

    @Test
    void theFiveSamplesAreThereEachInTheFolderItsIdNames() throws IOException {
        Set<String> folders = new TreeSet<>();
        try (Stream<Path> s = Files.list(KNOWLEDGE)) {
            s.forEach(p -> folders.add(p.getFileName().toString()));
        }
        assertThat(folders).containsExactlyInAnyOrderElementsOf(
                SAMPLE_IDS.stream().map(id -> id.replace('.', '-')).toList());
        assertThat(samples()).extracting(s -> s.meta("aisdlc-id")).containsExactlyInAnyOrderElementsOf(SAMPLE_IDS);
    }

    @Test
    void eachSampleHasItsNameIdAndMetadataInTheFormat() throws IOException {
        for (Skill s : samples()) {
            String where = s.folderName();
            assertThat(s.front().present()).as(where + ": front matter").isTrue();
            String name = s.front().text("name");
            assertThat(name).as(where + ": name equals the folder").isEqualTo(s.folderName());
            assertThat(name).as(where + ": name form").matches(NAME).hasSizeLessThanOrEqualTo(64);
            String description = s.front().text("description");
            assertThat(description).as(where + ": description").isNotBlank().doesNotContain("\n")
                    .hasSizeLessThanOrEqualTo(1024);

            assertThat(s.metadata().isObject()).as(where + ": metadata is a map").isTrue();
            s.metadata().properties().forEach(e -> {
                assertThat(KEYS).as(where + ": known key " + e.getKey()).contains(e.getKey());
                assertThat(e.getValue().isTextual()).as(where + ": " + e.getKey() + " is a string").isTrue();
            });
            String id = s.meta("aisdlc-id");
            assertThat(id).as(where + ": ID form").matches(ID);
            assertThat(id.replace('.', '-')).as(where + ": the ID with a hyphen for the dot is the name").isEqualTo(name);
            String kind = s.meta("aisdlc-kind");
            assertThat(kind).as(where + ": kind").isIn("integration", "practice");
            if (kind.equals("integration")) {
                assertThat(WHEN_KEYS).as(where + ": when-rules are for practice skills").noneMatch(k -> s.meta(k) != null);
            }
            assertThat(s.meta("aisdlc-sample")).as(where + ": marked a sample").isEqualTo("true");
            assertThat(s.meta("aisdlc-owner")).as(where + ": owner").isNotBlank();
            assertThat(s.list("aisdlc-aliases")).as(where + ": aliases").isNotEmpty().allSatisfy(a -> assertThat(
                    a.contains(" ") || a.contains("-")).as(where + ": alias '" + a + "' is not one word alone").isTrue());
            assertThat(s.list("aisdlc-artifacts")).as(where + ": artifacts").allSatisfy(a -> assertThat(a).matches(ARTIFACT));
            if (s.meta("aisdlc-when-operations") != null) {
                assertThat(s.meta("aisdlc-when-operations")).as(where + ": when-operations").isEqualTo("any");
            }
            assertThat(s.text()).as(where + ": leaves gaps for the team's facts").contains("[TEAM:");
        }
    }

    @Test
    void eachSampleHasTheSixSectionsInOrderWithinTheSizeCaps() throws IOException {
        for (Skill s : samples()) {
            String where = s.folderName();
            assertThat(s.headings()).as(where + ": the sections, in order").containsExactlyElementsOf(SECTIONS);
            assertThat(s.lines()).as(where + ": SKILL.md lines").isLessThanOrEqualTo(MAX_FILE_LINES);
            assertThat(s.lines("Use when")).as(where + ": Use when lines").hasSizeBetween(1, MAX_USE_WHEN_LINES);
            List<String> questions = s.lines("Questions");
            assertThat(questions).as(where + ": questions").hasSizeBetween(1, MAX_QUESTIONS)
                    .allSatisfy(q -> assertThat(q).matches(LIST_ITEM).contains("?"));
            assertThat(s.lines("How")).as(where + ": How").isNotEmpty();
        }
    }

    @Test
    void eachMustRuleIsNumberedAndHasItsCheck() throws IOException {
        for (Skill s : samples()) {
            String where = s.folderName();
            List<Integer> rules = numbers(where + " Must", s.lines("Must"), RULE);
            List<Integer> checks = numbers(where + " Check", s.lines("Check"), CHECK);
            assertThat(rules).as(where + ": rules").hasSizeBetween(1, MAX_RULES);
            for (int i = 0; i < rules.size(); i++) {
                assertThat(rules.get(i)).as(where + ": rules numbered M1, M2, ... in order").isEqualTo(i + 1);
            }
            assertThat(checks).as(where + ": one check line per rule, in the rules' order").isEqualTo(rules);
        }
    }

    private static List<Integer> numbers(String where, List<String> lines, Pattern form) {
        List<Integer> out = new ArrayList<>();
        for (String line : lines) {
            Matcher m = form.matcher(line);
            assertThat(m.matches()).as(where + ": every line is a numbered line: " + line).isTrue();
            out.add(Integer.parseInt(m.group(1)));
        }
        return out;
    }

    @Test
    void eachSampleNamesItsReferenceFilesAndHoldsOnlyAllowedTypes() throws IOException {
        for (Skill s : samples()) {
            String where = s.folderName();
            Path folder = s.file().getParent();
            Set<String> onDisk = new TreeSet<>();
            try (Stream<Path> w = Files.walk(folder)) {
                for (Path p : w.filter(Files::isRegularFile).toList()) {
                    assertThat(FILE_TYPES).as(where + ": file type of " + folder.relativize(p)).contains(extension(p));
                    onDisk.add(folder.relativize(p).toString().replace('\\', '/'));
                }
            }
            onDisk.remove("SKILL.md");
            Set<String> named = new TreeSet<>();
            List<String> refs = s.lines("References");
            if (!(refs.size() == 1 && refs.get(0).equals("None."))) {
                for (String line : refs) {
                    Matcher m = REFERENCE.matcher(line);
                    assertThat(m.find()).as(where + ": a reference line names a file: " + line).isTrue();
                    named.add(m.group(1));
                }
            }
            assertThat(named).as(where + ": the references named are the files in the folder").isEqualTo(onDisk);
        }
    }

    @Test
    void everyRequiresResolvesAmongTheSamplesWithNoCycle() throws IOException {
        Map<String, List<String>> requires = new LinkedHashMap<>();
        for (Skill s : samples()) {
            requires.put(s.meta("aisdlc-id"), s.list("aisdlc-requires"));
        }
        requires.forEach((id, list) -> assertThat(list).as(id + ": requires").allSatisfy(r -> {
            assertThat(r).matches(ID);
            assertThat(requires).containsKey(r);
            assertThat(r).isNotEqualTo(id);
        }));
        for (String id : requires.keySet()) {
            assertThat(cycle(id, requires, new HashSet<>(), new HashSet<>())).as(id + ": requires has no cycle").isFalse();
        }
    }

    private static boolean cycle(String id, Map<String, List<String>> requires, Set<String> path, Set<String> done) {
        if (done.contains(id)) {
            return false;
        }
        if (!path.add(id)) {
            return true;
        }
        for (String r : requires.getOrDefault(id, List.of())) {
            if (cycle(r, requires, path, done)) {
                return true;
            }
        }
        path.remove(id);
        done.add(id);
        return false;
    }

    /**
     * Design 14.4.7's table: each sample tests one mechanism on the sample design. The Carrier Gateway is matched by
     * name and brings the two skills it rests on; endpoint security is matched by the work (operations, files, code);
     * parallel calls are matched by no rule, only by the planner's judgement. A name matches as a whole word or phrase,
     * case ignored (T-4).
     */
    @Test
    void theSamplesTestTheMechanismsTheDesignNamesOnTheSampleDesign() throws IOException {
        assertThat(SAMPLE_DESIGN).isRegularFile();
        String design = TextFiles.read(SAMPLE_DESIGN).replaceAll("\\s+", " ");

        Skill carrier = sample("integration.carrier-gateway");
        assertThat(carrier.list("aisdlc-requires")).containsExactlyInAnyOrder("security.token-service",
                "resilience.timeouts");
        assertThat(carrier.list("aisdlc-aliases")).anyMatch(a -> named(design, a));

        for (String id : List.of("security.token-service", "resilience.timeouts", "security.endpoint-auth",
                "concurrency.parallel-calls")) {
            assertThat(sample(id).list("aisdlc-aliases")).as(id + ": reaches the sample feature by another way than its name")
                    .noneMatch(a -> named(design, a));
        }

        Skill endpoint = sample("security.endpoint-auth");
        assertThat(endpoint.meta("aisdlc-kind")).isEqualTo("practice");
        assertThat(endpoint.meta("aisdlc-when-operations")).isEqualTo("any");
        assertThat(endpoint.list("aisdlc-when-files")).contains("**/*Controller.java");
        assertThat(endpoint.list("aisdlc-when-code")).contains("@RestController", "SecurityFilterChain");

        Skill parallel = sample("concurrency.parallel-calls");
        assertThat(parallel.meta("aisdlc-kind")).isEqualTo("practice");
        assertThat(WHEN_KEYS).as("no rule sees parallel calls").noneMatch(k -> parallel.meta(k) != null);
        assertThat(parallel.list("aisdlc-artifacts")).isEmpty();
    }

    private static boolean named(String text, String alias) {
        String phrase = Pattern.quote(alias.strip()).replace(" ", "\\E\\s+\\Q");
        return Pattern.compile("(?i)(?<![\\p{Alnum}])" + phrase + "(?![\\p{Alnum}])").matcher(text).find();
    }

    // ---- the template ----

    @Test
    void theTemplateHasTheSixSectionsEveryKeyAndARuleWithItsCheck() {
        Skill t = Skill.read(TEMPLATE);
        assertThat(t.front().present()).isTrue();
        assertThat(t.front().text("name")).matches(NAME);
        assertThat(t.front().text("description")).isNotBlank();
        assertThat(t.headings()).containsExactlyElementsOf(SECTIONS);
        assertThat(t.lines()).isLessThanOrEqualTo(MAX_FILE_LINES);
        Set<String> keys = new TreeSet<>();
        t.metadata().properties().forEach(e -> keys.add(e.getKey()));
        assertThat(keys).containsExactlyInAnyOrderElementsOf(KEYS.stream().filter(k -> !k.equals("aisdlc-sample")).toList());
        assertThat(t.meta("aisdlc-id")).matches(ID);
        assertThat(t.lines("Must")).anyMatch(l -> RULE.matcher(l).matches());
        assertThat(t.lines("Check")).anyMatch(l -> CHECK.matcher(l).matches());
        assertThat(t.text()).contains("100 lines", "At most 8 questions", "at most 12 rules", "One to three lines");
    }
}
