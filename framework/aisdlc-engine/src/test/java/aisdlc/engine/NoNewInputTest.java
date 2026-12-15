package aisdlc.engine;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.TextFiles;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Slice 2 spec 13.2 (design section 14.1, T-20): a feature with no new input runs as before. The briefs are rendered from
 * today's templates and from the slice 1c templates (kept under {@code slice1c-briefs/} in the test resources, put in the
 * repo's template override folder) with the same code and state; they are equal, apart from the {@code tech-lead}
 * answerer that slice 2 adds to the answerer lists (T-30).
 */
class NoNewInputTest {

    @TempDir
    Path tmp;

    TestEnv env;

    @BeforeEach
    void setUp() throws IOException {
        env = new TestEnv(tmp);
        env.readyForGrill();
    }

    private static String old(String name) throws IOException {
        try (InputStream in = NoNewInputTest.class.getResourceAsStream("/slice1c-briefs/" + name)) {
            return TextFiles.normalizeNewlines(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    private void useOld(String name) throws IOException {
        TextFiles.write(env.engine.paths().repoTemplatesDir().resolve("briefs").resolve(name), old(name));
    }

    private String read(String rel) {
        return TextFiles.normalizeNewlines(TextFiles.read(env.root.resolve(rel)));
    }

    private static String withTechLead(String text) {
        return text.replace("`developer`, `ba` or `api-designer`", "`developer`, `ba`, `api-designer` or `tech-lead`")
                .replace("<developer|ba|api-designer>", "<developer|ba|api-designer|tech-lead>");
    }

    @Test
    void theFunctionalGrillingBriefIsAsBefore() throws IOException {
        Briefs b = env.steps.briefs();
        String now = read(b.writeFunctional(TestEnv.FEATURE, 1, new LinkedHashMap<>()));
        useOld("grill-round.md");
        String before = read(b.writeFunctional(TestEnv.FEATURE, 1, new LinkedHashMap<>()));
        assertThat(now).isEqualTo(withTechLead(before));
        assertThat(now).doesNotContain("Other documents").doesNotContain("{{");
    }

    @Test
    void theBuildAndPlanBriefsRenderAsBeforeWithNoKnowledge() throws IOException {
        Briefs b = env.steps.briefs();
        for (String name : new String[] {"build-task", "plan"}) {
            Map<String, String> values = new LinkedHashMap<>();
            for (String key : BriefTemplatesTest.SECTION_8_12.get(name)) {
                values.put(key, "value of " + key);
            }
            values.putAll(new KnowledgeBriefs(env.engine).planner(TestEnv.FEATURE)); // no match: empty values
            assertThat(values.get("knowledge")).isEmpty();
            if (name.equals("plan")) {
                values.putAll(new Links(env.engine).planner(TestEnv.FEATURE)); // slice 2, DD-30: no link, empty value
                assertThat(values.get(Links.PLANNER_KEY)).isEmpty();
            }
            String now = read(b.write(name, TestEnv.FEATURE, values));
            useOld(name + ".md");
            String before = read(b.write(name, TestEnv.FEATURE, values));
            assertThat(now).as(name).isEqualTo(withTechLead(before)).doesNotContain("{{");
        }
    }

    @Test
    void theClarifyBriefIsAsBefore() throws IOException {
        Briefs b = env.steps.briefs();
        Map<String, String> extra = new LinkedHashMap<>(Map.of("contractTests", "on", "patchesFile", "p.yaml", "contractFile",
                "c.yaml", "patchFailures", "(none)", "reviewComments", "(none)"));
        extra.putAll(b.technicalRecord(TestEnv.FEATURE));
        String now = read(b.write1a("clarify", TestEnv.FEATURE, 1, null, extra));
        useOld("clarify.md");
        String before = read(b.write1a("clarify", TestEnv.FEATURE, 1, null, extra));
        assertThat(now).isEqualTo(before);
        assertThat(now).doesNotContain("Technical requirements").doesNotContain("{{");
    }

    /**
     * The placeholders slice 2's step 3 adds (DD-28), and step 6's linked features in the planner's brief (DD-30); each
     * renders empty for a feature with no knowledge and no link.
     */
    private static String withoutKnowledge(String template) {
        return template.replace("{{knowledge}}", "").replace("{{knowledgeSources}}", "").replace("{{linked}}", "");
    }

    @Test
    void theBuildAndPlanTemplatesOnlyGainTheTechLeadAndTheKnowledgePlaceholders() throws IOException {
        for (String name : new String[] {"build-task.md", "plan.md"}) {
            assertThat(withoutKnowledge(TextFiles.normalizeNewlines(env.engine.templates().read("briefs/" + name))))
                    .as(name).isEqualTo(withTechLead(old(name)));
        }
        assertThat(TextFiles.normalizeNewlines(env.engine.templates().read("clarifications.md")))
                .isEqualTo(old("clarifications.md").replace("- Answerer: developer | ba | api-designer",
                        "- Answerer: developer | ba | api-designer | tech-lead"));
    }
}
