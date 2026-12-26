package aisdlc.engine;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.TextFiles;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The brief templates against section 8.12 (WP22's proof, checked by WP21): every placeholder a template uses is on the
 * section's list for that template (or 1a's common ones), every template in {@code platform/templates/briefs/} is on the
 * list, and a template rendered with its listed placeholders has no {@code {{} left. The end-to-end test
 * ({@link EndToEndSlice1bTest}) checks the briefs the engine really writes.
 */
class BriefTemplatesTest {

    static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{([A-Za-z0-9_]+)}}");

    /** 1a's placeholders of every brief. */
    static final Set<String> COMMON = Set.of("instructions", "feature", "featureDir");

    /** Slice 1a's own (grill-round and clarify): {@code Briefs.write1a}. */
    static final Set<String> ONE_A = Set.of("round", "designChunks", "findings", "answeredQuestions", "failures");

    /** Slice 2, step 3 (DD-28): what a brief carries of the knowledge base, and the sources' commits it ends with. */
    static final Set<String> KNOWLEDGE = Set.of("knowledge", "knowledgeSources");

    /** Section 8.12, template by template (plus 1a's grill-round). */
    static final Map<String, Set<String>> SECTION_8_12 = sections();

    private static Map<String, Set<String>> sections() {
        Map<String, Set<String>> m = new TreeMap<>();
        // A13: a round after a re-ingest names the changed chunks
        // slice 2 (DD-26) adds the extra sources' chunks to the functional run
        m.put("grill-round", union(ONE_A, Set.of("changedChunks", "inputChunks")));
        // slice 1c (O-78; WP28) adds reviewComments to clarify; slice 2 (DD-27) the technical record and inputs
        // slice 2 (DD-28) adds the list for ## Knowledge applied and the sources' commits
        m.put("clarify", union(ONE_A, Set.of("contractTests", "contractFile", "patchesFile", "patchFailures", "reviewComments",
                "technicalRecord", "technicalInputs", "knowledgeRecord", "knowledgeInputs", "knowledgeSources")));
        // slice 2 (DD-27, O-113): the technical run and quick mode's technical run; DD-28 the sources' commits
        m.put("grill-technical", Set.of("round", "notes", "technicalChunks", "designChunks", "functionalQuestions",
                "answeredQuestions", "knowledgeQuestions", "depsMap", "knowledgeSources"));
        m.put("quick-technical", Set.of("description", "notes", "technicalChunks", "knowledgeQuestions", "depsMap",
                "clarificationsFile", "failures", "knowledgeSources"));
        m.put("quick-clarify", Set.of("description", "contractFile", "patchesFile", "contractTests", "failures"));
        m.put("late-answer", Set.of("questions", "affectedTasks", "clarifications", "patchesFile", "reason"));
        // slice 2 (DD-28): the planner, the builder, the reviewer and a review fix carry knowledge
        // slice 2 (DD-30): the planner's brief carries the linked features, empty for a feature with none
        m.put("plan", union(KNOWLEDGE, Set.of("mode", "description", "clarifications", "requirements", "deviations",
                "assumptions", "operations", "contractTests", "contractSetupNeeded", "phaseMaxTasks", "reviewComments",
                "failures", "planFile", "linked")));
        // D-095: the plan review, a reviewer run on the plan before its pull request
        m.put("plan-review", Set.of("planFile", "clarifications", "requirements", "deviations", "assumptions", "operations",
                "phaseMaxTasks", "contractTests"));
        m.put("plan-revise", Set.of("revision", "reason", "reasonDetail", "currentPhase", "allowedPhases", "lockedTasks",
                "failures", "planFile"));
        m.put("build-task", union(KNOWLEDGE, Set.of("task", "taskBlock", "files", "requirements", "reliesOn", "operations",
                "tests", "attempt", "maxAttempts", "previousAttempt", "contractTests", "violations", "redUntil", "branch")));
        m.put("review", union(KNOWLEDGE, Set.of("phase", "round", "maxRounds", "diffBase", "diffHead", "diffStat",
                "phaseTasks", "clarifications", "earlierFindings")));
        m.put("review-fix", union(KNOWLEDGE, Set.of("phase", "round", "findings", "attempt", "maxAttempts",
                "previousAttempt")));
        m.put("phase-fix", Set.of("phase", "branch", "comments", "attempt", "maxAttempts", "previousAttempt"));
        // DD-33: the resolver at a paused rebase, and a fix after a red precheck once the rebase is complete
        m.put("conflict-resolve", Set.of("phase", "branch", "onto", "files", "commit", "baseCommits", "questions", "run"));
        m.put("merge-fix", Set.of("phase", "branch", "onto", "failure", "attempt", "maxAttempts", "previousAttempt", "questions"));
        // slice 2, step 5 (DD-32): the retro's evidence, the skills it concerns, and the suggestions file
        m.put("retro", Set.of("signals", "context", "skills", "earlierSuggestions", "suggestionsFile", "knowledgeSources"));
        return m;
    }

    private static Set<String> union(Set<String> a, Set<String> b) {
        Set<String> out = new LinkedHashSet<>(a);
        out.addAll(b);
        return out;
    }

    @TempDir
    Path tmp;

    static Path briefsDir() {
        return Path.of(System.getProperty("basedir", ".")).resolve("../platform/templates/briefs").toAbsolutePath().normalize();
    }

    static Map<String, Set<String>> templates() throws IOException {
        Map<String, Set<String>> out = new TreeMap<>();
        try (Stream<Path> s = Files.list(briefsDir())) {
            for (Path p : s.filter(f -> f.getFileName().toString().endsWith(".md")).toList()) {
                String name = p.getFileName().toString().replaceFirst("\\.md$", "");
                Set<String> used = new TreeSet<>();
                Matcher m = PLACEHOLDER.matcher(TextFiles.read(p));
                while (m.find()) {
                    used.add(m.group(1));
                }
                out.put(name, used);
            }
        }
        return out;
    }

    @Test
    void everyTemplateIsOnTheListAndUsesOnlyItsPlaceholders() throws IOException {
        Map<String, Set<String>> found = templates();
        assertThat(found.keySet()).as("the templates of platform/templates/briefs").containsExactlyInAnyOrderElementsOf(
                SECTION_8_12.keySet());
        for (Map.Entry<String, Set<String>> e : found.entrySet()) {
            Set<String> allowed = union(COMMON, SECTION_8_12.get(e.getKey()));
            assertThat(e.getValue()).as("placeholders of briefs/" + e.getKey() + ".md").isSubsetOf(allowed);
            assertThat(e.getValue()).as("briefs/" + e.getKey() + ".md inlines the instructions").contains("instructions");
        }
    }

    @Test
    void everyTemplateRenderedWithItsPlaceholdersHasNoneLeft() throws IOException {
        TestEnv env = new TestEnv(tmp);
        env.start();
        Briefs briefs = new Briefs(env.engine);
        for (Map.Entry<String, Set<String>> e : SECTION_8_12.entrySet()) {
            Map<String, String> values = new LinkedHashMap<>();
            for (String key : e.getValue()) {
                values.put(key, "value of " + key);
            }
            String rel = briefs.write(e.getKey(), TestEnv.FEATURE, values);
            String text = TextFiles.read(env.root.resolve(rel));
            assertThat(text).as("briefs/" + e.getKey() + ".md rendered").doesNotContain("{{").contains("order-status");
            for (String key : templates().get(e.getKey())) {
                if (!COMMON.contains(key)) {
                    assertThat(text).as(e.getKey() + " shows " + key).contains("value of " + key);
                }
            }
        }
        assertThat(List.copyOf(SECTION_8_12.keySet())).contains("phase-fix", "review-fix", "build-task");
    }
}
