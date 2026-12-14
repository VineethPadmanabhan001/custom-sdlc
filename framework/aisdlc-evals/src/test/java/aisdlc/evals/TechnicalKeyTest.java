package aisdlc.evals;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.AisdlcException;
import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import aisdlc.ingest.InputModel;
import aisdlc.ingest.InputService;
import aisdlc.questions.Notes;
import aisdlc.questions.Question;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The two technical keys (WP59): their shape, that every chunk, note and skill they cite exists in the seeds and the
 * design, and that they agree with their human-readable files. Also the parser's refusals, and that a key of one track is
 * never read as the other's.
 */
class TechnicalKeyTest {

    static final Path GRILL = Path.of("..", "evals", "grill");
    static final Path SEEDS_1 = GRILL.resolve("technical").resolve("sample-design");
    static final Path SEEDS_2 = GRILL.resolve("technical").resolve("sample-design-2");

    /** The five sample microskills of design section 14.4.7. */
    static final Set<String> SKILLS = Set.of("integration.carrier-gateway", "resilience.timeouts", "security.token-service",
            "security.endpoint-auth", "concurrency.parallel-calls");

    static final Set<String> DESIGN_1 = Set.of("preamble", "purpose-and-scope", "high-level-functional-requirements",
            "consumers-and-security", "api-flow", "integration-mappings", "oms-order-header", "status-derivation",
            "carrier-gateway-shipment", "payment-service-payment-summary", "final-api-mapping", "non-functional-requirements",
            "open-points");

    static final Set<String> DESIGN_2 = Set.of("preamble", "purpose-and-scope", "high-level-functional-requirements",
            "consumers-and-security", "api-flow", "integration-mappings", "order-hub-order-and-lines",
            "warehouse-returns-service-return-authorisation", "refund-service-refund-request", "final-api-mapping", "request",
            "response", "non-functional-requirements", "open-points");

    static final Set<String> CATEGORIES = Set.of("Note", "Note vs standard", "Note vs design", "Skill vs design", "Skill question");

    @TempDir
    Path tmp;

    @Test
    void bothKeysLoadWithTheirIssuesAndAlreadyAnsweredQuestions() {
        TechnicalKey one = TechnicalKey.load(TechnicalRulesTest.KEY_1);
        assertThat(one.sample()).isEqualTo("sample-order-status");
        assertThat(one.issues()).extracting(TechnicalKey.Issue::id).containsExactly("T1", "T2", "T3", "T4", "T5", "T6", "T7");
        assertThat(one.issues()).filteredOn(TechnicalKey.Issue::knowledgeOnly).extracting(TechnicalKey.Issue::id)
                .containsExactly("T4", "T5", "T6");
        assertThat(one.answered()).extracting(TechnicalKey.Answered::id).containsExactly("A1", "A2", "A3", "A4");
        TechnicalKey two = TechnicalKey.load(TechnicalRulesTest.KEY_2);
        assertThat(two.sample()).isEqualTo("sample-return-request");
        assertThat(two.issues()).extracting(TechnicalKey.Issue::id).containsExactly("T1", "T2", "T3", "T4", "T5", "T6");
        assertThat(two.issues()).filteredOn(TechnicalKey.Issue::knowledgeOnly).extracting(TechnicalKey.Issue::id)
                .containsExactly("T5", "T6");
        assertThat(two.answered()).extracting(TechnicalKey.Answered::id).containsExactly("A1", "A2", "A3");
        // the technical track goes to the tech lead most of all (DD-27)
        assertThat(one.issues()).allMatch(i -> i.answerers().get(0).equals(Question.TECH_LEAD));
        assertThat(two.issues()).allMatch(i -> i.answerers().get(0).equals(Question.TECH_LEAD));
    }

    @Test
    void everyChunkNoteAndSkillTheKeysCiteExists() throws IOException {
        check(TechnicalRulesTest.KEY_1, SEEDS_1, "sample-order-status", DESIGN_1);
        check(TechnicalRulesTest.KEY_2, SEEDS_2, "sample-return-request", DESIGN_2);
    }

    private void check(Path keyFile, Path seeds, String feature, Set<String> design) throws IOException {
        TechnicalKey key = TechnicalKey.load(keyFile);
        Set<String> chunks = new HashSet<>(design);
        chunks.addAll(seedChunks(seeds, feature));
        Set<String> notes = new HashSet<>();
        Notes.parse(TextFiles.read(seeds.resolve("notes.md"))).all().forEach(n -> notes.add(n.id()));
        for (TechnicalKey.Issue i : key.issues()) {
            assertThat(i.category()).as(keyFile + " " + i.id()).isIn(CATEGORIES);
            assertThat(i.chunks()).as(keyFile + " " + i.id() + " chunks").isNotEmpty().allMatch(chunks::contains);
            assertThat(i.notes()).as(keyFile + " " + i.id() + " notes").allMatch(notes::contains);
            if (i.skill() != null) {
                assertThat(i.skill()).as(keyFile + " " + i.id()).isIn(SKILLS);
            }
            // an issue rests on the inputs (a note or a technical document) unless only a skill can surface it
            boolean onInputs = !i.notes().isEmpty() || i.chunks().stream().anyMatch(c -> c.contains("/"));
            assertThat(onInputs || i.knowledgeOnly()).as(keyFile + " " + i.id() + " rests on an input or a skill").isTrue();
        }
        for (TechnicalKey.Answered a : key.answered()) {
            assertThat(a.answeredBy()).as(keyFile + " " + a.id()).allMatch(x -> chunks.contains(x) || notes.contains(x));
            if (a.skill() != null) {
                assertThat(a.skill()).isIn(SKILLS);
            }
        }
        // every note is used by some issue or already-answered entry: no seed is there for nothing
        Set<String> used = new HashSet<>();
        key.issues().forEach(i -> used.addAll(i.notes()));
        key.answered().forEach(a -> used.addAll(a.answeredBy()));
        assertThat(used).as(keyFile + ": every note is a seed").containsAll(notes);
    }

    /** The chunk IDs the seed documents get when the jar adds them (aisdlc input add --kind technical). */
    private Set<String> seedChunks(Path seeds, String feature) throws IOException {
        Path repo = Files.createDirectories(tmp.resolve(feature));
        List<String> files = new ArrayList<>();
        try (var s = Files.list(seeds)) {
            s.filter(p -> !p.getFileName().toString().equals("notes.md")).forEach(p -> files.add(p.toAbsolutePath().toString()));
        }
        assertThat(files).as("each sample has one extra technical document").hasSize(1);
        InputService inputs = new InputService(repo);
        inputs.add(feature, files, "technical", null);
        Set<String> ids = new HashSet<>();
        for (InputModel.Source src : inputs.list(feature)) {
            assertThat(src.kind()).isEqualTo("technical");
            src.chunks().forEach(c -> ids.add(c.id()));
        }
        assertThat(ids).allMatch(InputModel::isQualified);
        return ids;
    }

    @Test
    void theSeedNotesAreInTheJarsFormatNumberedInOrderAndActive() {
        for (Path seeds : new Path[] {SEEDS_1, SEEDS_2}) {
            List<Notes.Note> all = Notes.parse(TextFiles.read(seeds.resolve("notes.md"))).all();
            assertThat(all).extracting(Notes.Note::id).containsExactly("DN-001", "DN-002", "DN-003", "DN-004");
            assertThat(all).allMatch(Notes.Note::active).allMatch(n -> n.source().equals(Notes.CHAT)).allMatch(n -> !n.text().isBlank());
        }
    }

    @Test
    void theKeysAgreeWithTheirHumanReadableFiles() throws IOException {
        agree(TechnicalRulesTest.KEY_1, GRILL.resolve("seeded-technical-issues.md"));
        agree(TechnicalRulesTest.KEY_2, GRILL.resolve("seeded-technical-issues-2.md"));
    }

    private static void agree(Path keyFile, Path md) throws IOException {
        TechnicalKey key = TechnicalKey.load(keyFile);
        String text = TextFiles.read(md).replace("\r\n", "\n");
        // | T1 | Where | Category | The issue | Answerer | Knowledge only | A good grilling question |
        Matcher m = Pattern.compile("(?m)^\\| (T\\d+) \\| [^|]+ \\| ([^|]+) \\| [^\\n]+ \\| ([a-z, -]+) \\| (yes|no) \\| ([^|]+) \\|$")
                .matcher(text);
        List<String> fromMd = new ArrayList<>();
        List<String> questions = new ArrayList<>();
        while (m.find()) {
            fromMd.add(m.group(1) + ":" + m.group(2).trim() + ":" + m.group(3).trim() + ":" + m.group(4));
            questions.add(m.group(1) + "|" + m.group(5).trim());
        }
        List<String> fromKey = key.issues().stream().map(i -> i.id() + ":" + i.category() + ":" + String.join(", ", i.answerers())
                + ":" + (i.knowledgeOnly() ? "yes" : "no")).toList();
        assertThat(fromMd).as(md.toString()).isEqualTo(fromKey);
        // each issue's good grilling question in the file matches that issue
        for (String q : questions) {
            String id = q.substring(0, q.indexOf('|'));
            Question x = TechnicalRulesTest.q(q.substring(q.indexOf('|') + 1).replace("`", ""), "");
            assertThat(TechnicalRulesTest.issues(key, x)).as(md + " " + id + "'s good question").contains(id);
        }
        // | A1 | `skill` or (none) | Answered by | The question |
        Matcher a = Pattern.compile("(?m)^\\| (A\\d+) \\| (`[a-z.-]+`|\\(none\\)) \\|").matcher(text);
        List<String> answered = new ArrayList<>();
        while (a.find()) {
            answered.add(a.group(1) + ":" + a.group(2).replace("`", ""));
        }
        assertThat(answered).as(md.toString()).isEqualTo(key.answered().stream()
                .map(x -> x.id() + ":" + (x.skill() == null ? "(none)" : x.skill())).toList());
    }

    @Test
    void aKeyOfOneTrackIsNeverReadAsTheOther() {
        assertThatThrownBy(() -> AnswerKey.load(TechnicalRulesTest.KEY_1)).isInstanceOf(AisdlcException.class)
                .hasMessageContaining("technical track").hasMessageContaining("--technical-key");
        assertThatThrownBy(() -> TechnicalKey.load(Samples.KEY)).isInstanceOf(AisdlcException.class)
                .hasMessageContaining("not a key of the technical track").hasMessageContaining("--key");
        assertThatThrownBy(() -> TechnicalKey.load(Path.of("none.yaml"))).hasMessageContaining("technical answer key not found");
    }

    @Test
    void brokenTechnicalKeysAreRefused() {
        String head = "track: technical\n";
        String ok = "  - {id: T1, title: t, category: Note, notes: [DN-001], answerer: tech-lead, match: [[a]]}\n";
        assertThatThrownBy(() -> parse(head + "issues: []\n")).hasMessageContaining("at least one issue");
        assertThatThrownBy(() -> parse(head + "issues:\n  - {id: 1, title: t, category: c, notes: [DN-001], answerer: ba, match: [[a]]}\n"))
                .hasMessageContaining("not T<n>");
        assertThatThrownBy(() -> parse(head + "issues:\n" + ok + ok)).hasMessageContaining("repeated");
        assertThatThrownBy(() -> parse(head + "issues:\n  - {id: T1, title: t, category: c, notes: [DN-001], answerer: boss, match: [[a]]}\n"))
                .hasMessageContaining("unknown answerer boss");
        assertThatThrownBy(() -> parse(head + "issues:\n  - {id: T1, title: t, category: c, notes: [DN-001], match: [[a]]}\n"))
                .hasMessageContaining("\"answerer\" is missing");
        assertThatThrownBy(() -> parse(head + "issues:\n  - {id: T1, title: t, category: c, chunks: [x], answerer: ba, knowledgeOnly: true, match: [[a]]}\n"))
                .hasMessageContaining("must name the skill");
        assertThatThrownBy(() -> parse(head + "issues:\n  - {id: T1, title: t, category: c, skill: Timeouts, answerer: ba, match: [[a]]}\n"))
                .hasMessageContaining("not a microskill ID");
        assertThatThrownBy(() -> parse(head + "issues:\n  - {id: T1, title: t, category: c, answerer: ba, match: [[a]]}\n"))
                .hasMessageContaining("must rest on a chunk, a note or a skill");
        assertThatThrownBy(() -> parse(head + "issues:\n  - {id: T1, title: t, category: c, notes: [N1], answerer: ba, match: [[a]]}\n"))
                .hasMessageContaining("not a note ID");
        assertThatThrownBy(() -> parse(head + "issues:\n" + ok + "alreadyAnswered:\n  - {id: A1, title: t, match: [[a]]}\n"))
                .hasMessageContaining("answeredBy");
        assertThatThrownBy(() -> parse(head + "issues:\n" + ok + "alreadyAnswered:\n  - {id: B1, title: t, answeredBy: [x], match: [[a]]}\n"))
                .hasMessageContaining("not A<n>");
        assertThatThrownBy(() -> parse(head + "issues:\n  - {id: T1, title: t, category: c, notes: [DN-001], answerer: ba, match: [['re:(']]}\n"))
                .hasMessageContaining("bad term");
        // a list of answerers, the most expected first; no alreadyAnswered at all is fine
        TechnicalKey k = parse(head + "issues:\n  - {id: T1, title: t, category: c, chunks: [x], answerer: [ba, tech-lead], match: [[a]]}\n");
        assertThat(k.issues().get(0).answerers()).containsExactly("ba", "tech-lead");
        assertThat(k.answered()).isEmpty();
    }

    private static TechnicalKey parse(String yaml) {
        return TechnicalKey.parse(Json.parseYaml(yaml), "k");
    }
}
