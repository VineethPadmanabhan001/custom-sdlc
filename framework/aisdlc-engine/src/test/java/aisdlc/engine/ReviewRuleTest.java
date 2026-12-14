package aisdlc.engine;

import static aisdlc.engine.Support.assertExit;
import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.TextFiles;
import java.io.IOException;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A review finding that cites a microskill rule (slice 2, DD-28): {@code --rule <id>:<Mn>}, the reference proven against
 * the rule, the rule's form checked (exit 2), and an unknown skill or rule only warned about. The rule is in
 * {@code reviews/p<n>.json}, the rendering and the brief's form of the findings. The waiver that closes such a finding is
 * in {@link EndToEndKnowledgeTest}.
 */
class ReviewRuleTest {

    @TempDir
    Path tmp;

    ReviewFixture fx;

    @BeforeEach
    void setUp() throws IOException {
        fx = new ReviewFixture(tmp);
        System.setProperty("AISDLC_HOME", fx.env.platformHome.toString());
        fx.step(); // the reviewer's step is open
    }

    @AfterEach
    void tearDown() {
        System.clearProperty("AISDLC_HOME");
    }

    ReviewRecorder.NewFinding rule(String against, String rule) {
        return new ReviewRecorder.NewFinding("blocking", "Every request is open", "the chain ends with permitAll", "P1-T2",
                null, ReviewFixture.APP + ":1", against, rule);
    }

    @Test
    void aRuleStandsForTheAgainstOfAReference() {
        ReviewRecorder.Recorded r = fx.recorder.record(TestEnv.FEATURE, rule(null, "security.endpoint-auth:M2"));
        assertThat(r.message()).contains("rule security.endpoint-auth:M2")
                .contains("Warning: the knowledge catalogue has no skill security.endpoint-auth");
        ReviewFindings.Finding f = fx.findings().find(r.id());
        assertThat(f.rule).isEqualTo("security.endpoint-auth:M2");
        assertThat(f.proof.against).isEqualTo("security.endpoint-auth:M2");
        String md = TextFiles.read(fx.env.featureDir().resolve("reviews/p1.md"));
        assertThat(md).contains("- Rule: security.endpoint-auth:M2");
        assertThat(fx.findings().forBrief(true, "(none)")).contains("Rule: security.endpoint-auth:M2");
    }

    @Test
    void anAgainstInTheRuleFormCitesTheRuleAndASpaceIsAccepted() {
        ReviewRecorder.Recorded r = fx.recorder.record(TestEnv.FEATURE, rule("security.endpoint-auth:M3", null));
        assertThat(fx.findings().find(r.id()).rule).isEqualTo("security.endpoint-auth:M3");
        ReviewRecorder.Recorded s = fx.recorder.record(TestEnv.FEATURE, rule("FR-01", "security.endpoint-auth M4"));
        assertThat(fx.findings().find(s.id()).rule).isEqualTo("security.endpoint-auth:M4");
        assertThat(fx.findings().find(s.id()).proof.against).isEqualTo("FR-01");
    }

    @Test
    void aRuleOfAnotherFormIsAUsageError() {
        assertExit(2, () -> fx.recorder.record(TestEnv.FEATURE, rule(null, "endpoint-auth:M2")));
        assertExit(2, () -> fx.recorder.record(TestEnv.FEATURE, rule(null, "security.endpoint-auth:rule2")));
        assertExit(2, () -> fx.recorder.record(TestEnv.FEATURE, rule("security.endpoint-auth:two", null)));
        assertThat(fx.findings().findings).isEmpty();
    }

    @Test
    void theFileFormTakesTheRule() {
        Path file = fx.env.featureDir().resolve("finding.json");
        TextFiles.write(file, "{\"severity\":\"non-blocking\",\"title\":\"No log\",\"detail\":\"a timeout is not logged\","
                + "\"task\":\"P1-T2\",\"ref\":\"" + ReviewFixture.APP + ":1\",\"rule\":\"resilience.timeouts:M7\"}");
        ReviewRecorder.Recorded r = fx.recorder.recordFrom(TestEnv.FEATURE, file);
        assertThat(fx.findings().find(r.id()).rule).isEqualTo("resilience.timeouts:M7");
    }
}
