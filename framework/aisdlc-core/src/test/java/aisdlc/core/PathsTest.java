package aisdlc.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PathsTest {

    @TempDir
    Path tmp;

    @Test
    void layoutMatchesTheSpecTable() {
        Paths p = new Paths(tmp);
        assertThat(p.rel(p.repoConfig())).isEqualTo(".aisdlc/config.yaml");
        assertThat(p.rel(p.stateFile("order-status"))).isEqualTo(".aisdlc/local/order-status.json");
        assertThat(p.rel(p.hashFile("order-status"))).isEqualTo(".aisdlc/local/order-status.hash");
        assertThat(p.rel(p.lockFile())).isEqualTo(".aisdlc/local/state.lock");
        assertThat(p.rel(p.guardState())).isEqualTo(".aisdlc/local/guard.json");
        assertThat(p.rel(p.briefsDir())).isEqualTo(".aisdlc/local/briefs");
        assertThat(p.rel(p.briefFile("0123456789abcdef"))).isEqualTo(".aisdlc/local/briefs/0123456789abcdef.md");
        assertThat(p.rel(p.repoTemplatesDir())).isEqualTo(".aisdlc/templates");
        assertThat(p.rel(p.featureDir("order-status"))).isEqualTo("docs/aisdlc/order-status");
        assertThat(p.rel(p.designDir("order-status"))).isEqualTo("docs/aisdlc/order-status/design");
        assertThat(p.rel(p.designMarkdown("order-status"))).isEqualTo("docs/aisdlc/order-status/design/design.md");
        assertThat(p.rel(p.designManifest("order-status"))).isEqualTo("docs/aisdlc/order-status/design/manifest.json");
        assertThat(p.rel(p.chunksDir("order-status"))).isEqualTo("docs/aisdlc/order-status/design/chunks");
        assertThat(p.rel(p.chunkFile("order-status", "api-flow"))).isEqualTo("docs/aisdlc/order-status/design/chunks/api-flow.md");
        assertThat(p.rel(p.imagesDir("order-status"))).isEqualTo("docs/aisdlc/order-status/design/images");
        assertThat(p.rel(p.questionsJson("order-status"))).isEqualTo("docs/aisdlc/order-status/questions.json");
        assertThat(p.rel(p.questionsMd("order-status"))).isEqualTo("docs/aisdlc/order-status/questions.md");
        assertThat(p.rel(p.findingsJson("order-status"))).isEqualTo("docs/aisdlc/order-status/findings.json");
        assertThat(p.rel(p.findingsMd("order-status"))).isEqualTo("docs/aisdlc/order-status/findings.md");
        assertThat(p.rel(p.clarificationsMd("order-status"))).isEqualTo("docs/aisdlc/order-status/clarifications.md");
        assertThat(p.rel(p.contractDir())).isEqualTo("docs/aisdlc/contract");
        assertThat(p.rel(p.pinFile())).isEqualTo("docs/aisdlc/contract/pin.json");
        assertThat(p.rel(p.contractFile("orders-api"))).isEqualTo("docs/aisdlc/contract/orders-api.yaml");
        assertThat(p.rel(p.copilotLocalSettings())).isEqualTo(".github/copilot/settings.local.json");
        assertThat(p.root()).isEqualTo(tmp.toAbsolutePath().normalize());
    }

    @Test
    void planBranchAndExcludes() {
        assertThat(Paths.planBranch("aisdlc", "order-status")).isEqualTo("aisdlc/order-status/plan");
        assertThat(Paths.EXCLUDES).containsExactly(".aisdlc/local/", ".github/copilot/settings.local.json");
    }

    @Test
    void featureNamesAreValidatedAndBriefIdsChecked() {
        Paths p = new Paths(tmp);
        assertThatThrownBy(() -> p.stateFile("../x")).isInstanceOf(AisdlcException.class);
        assertThatThrownBy(() -> p.featureDir("A")).isInstanceOf(AisdlcException.class);
        assertThatThrownBy(() -> p.briefFile("../../x")).isInstanceOf(AisdlcException.class);
        assertThatThrownBy(() -> p.briefFile("abc")).isInstanceOf(AisdlcException.class);
        assertThatThrownBy(() -> Paths.planBranch("aisdlc", "X")).isInstanceOf(AisdlcException.class);
    }

    @Test
    void relHandlesRelativeInput() {
        Paths p = new Paths(tmp);
        assertThat(p.rel(Path.of("docs", "aisdlc", "x"))).isEqualTo("docs/aisdlc/x");
    }

    @Test
    void slice1bPathsMatchSection3() {
        Paths p = new Paths(tmp);
        String f = "order-status";
        assertThat(p.rel(p.planMd(f))).isEqualTo("docs/aisdlc/order-status/plan.md");
        assertThat(p.rel(p.planReviewComments(f))).isEqualTo("docs/aisdlc/order-status/reviews/plan.md");
        assertThat(p.rel(p.reviewFindingsJson(f, 1))).isEqualTo("docs/aisdlc/order-status/reviews/p1.json");
        assertThat(p.rel(p.reviewFindingsMd(f, 2))).isEqualTo("docs/aisdlc/order-status/reviews/p2.md");
        assertThat(p.rel(p.prComments(f, "p1"))).isEqualTo("docs/aisdlc/order-status/reviews/p1-pr.md");
        assertThat(p.rel(p.auditReport(f, "plan"))).isEqualTo("docs/aisdlc/order-status/reports/plan.md");
        assertThat(p.rel(p.quickDescription(f))).isEqualTo("docs/aisdlc/order-status/description.md");
        assertThat(p.rel(p.deviationPatches(f))).isEqualTo("docs/aisdlc/order-status/deviation-patches.yaml");
        assertThat(p.rel(p.deviationsFile())).isEqualTo("docs/aisdlc/contract/deviations.yaml");
        assertThat(p.rel(p.effectiveContract("orders-api"))).isEqualTo("docs/aisdlc/contract/orders-api.effective.yaml");
        assertThat(p.rel(p.choiceFile(f, "S-0a1b2c"))).isEqualTo("docs/aisdlc/order-status/choice-S-0a1b2c.txt");
        assertThat(p.rel(p.precheckFile(f, "PC-0001"))).isEqualTo(".aisdlc/local/prechecks/order-status/PC-0001.json");
        assertThat(p.rel(p.testRunFile(f, "T-0001"))).isEqualTo(".aisdlc/local/tests/order-status/T-0001.json");
        assertThat(p.rel(p.buildLog(f, "PC-0003"))).isEqualTo(".aisdlc/local/logs/order-status/PC-0003.log");
        assertThat(p.rel(p.currentBuild())).isEqualTo(".aisdlc/local/logs/current.json");
        assertThat(p.rel(p.buildLock())).isEqualTo(".aisdlc/local/build.lock");
        assertThat(p.rel(p.prFile(f, "p1"))).isEqualTo(".aisdlc/local/pr-order-status-p1.md");
        assertThat(p.rel(p.rejectedPlan(f, "REV-002"))).isEqualTo(".aisdlc/local/rejected/order-status-REV-002-plan.md");
        assertThat(p.rel(p.docsLog())).isEqualTo(".aisdlc/local/docs-log.jsonl");
        assertThat(p.rel(p.treeIndex())).isEqualTo(".aisdlc/local/tree-index");
        assertThat(p.rel(p.stateBackup(f, 1))).isEqualTo(".aisdlc/local/order-status.json.schema1.bak");
        assertThat(p.rel(p.prechecksDir(f))).isEqualTo(".aisdlc/local/prechecks/order-status");
        assertThat(p.rel(p.testsDir(f))).isEqualTo(".aisdlc/local/tests/order-status");
        assertThat(p.rel(p.logsDir(f))).isEqualTo(".aisdlc/local/logs/order-status");
        assertThat(p.rel(p.reportsDir(f))).isEqualTo("docs/aisdlc/order-status/reports");
        assertThat(p.rel(p.reviewsDir(f))).isEqualTo("docs/aisdlc/order-status/reviews");
    }

    @Test
    void slice1cPathsMatchSection3() {
        Paths p = new Paths(tmp);
        String f = "order-status";
        assertThat(p.rel(p.usageDir())).isEqualTo(".aisdlc/local/usage");
        assertThat(p.rel(p.usageFile(f))).isEqualTo(".aisdlc/local/usage/order-status.jsonl");
        assertThat(p.rel(p.clarificationsReviewComments(f))).isEqualTo("docs/aisdlc/order-status/reviews/clarifications.md");
        assertThatThrownBy(() -> p.usageFile("../x")).isInstanceOf(AisdlcException.class);
        assertThat(p.rel(p.approvalsFile(f))).isEqualTo(".aisdlc/local/approvals/order-status.jsonl");
        assertThatThrownBy(() -> p.approvalsFile("../x")).isInstanceOf(AisdlcException.class);
        assertThatThrownBy(() -> p.clarificationsReviewComments("A")).isInstanceOf(AisdlcException.class);
    }

    @Test
    void branchAndRefNames() {
        assertThat(Paths.phaseBranch("aisdlc", "order-status", 2)).isEqualTo("aisdlc/order-status/p2");
        assertThat(Paths.shortName("aisdlc/order-status/plan")).isEqualTo("plan");
        assertThat(Paths.shortName("aisdlc/order-status/p12")).isEqualTo("p12");
        assertThat(Paths.shortName("main")).isEqualTo("main");
        assertThat(Paths.attemptRef("order-status", "P1-T2", 3)).isEqualTo("refs/aisdlc/attempts/order-status/P1-T2/3");
        assertThat(Paths.attemptRef("order-status", "P1-T2-violations", 1)).isEqualTo("refs/aisdlc/attempts/order-status/P1-T2-violations/1");
        assertThat(Paths.attemptRef("order-status", "P1-review", 1)).isEqualTo("refs/aisdlc/attempts/order-status/P1-review/1");
    }

    @Test
    void slice1bNamesAreCheckedSoNothingEscapesTheFolder() {
        Paths p = new Paths(tmp);
        assertThatThrownBy(() -> p.precheckFile("order-status", "../x")).isInstanceOf(AisdlcException.class);
        assertThatThrownBy(() -> p.buildLog("order-status", "a/b")).isInstanceOf(AisdlcException.class);
        assertThatThrownBy(() -> p.auditReport("order-status", "..")).isInstanceOf(AisdlcException.class);
        assertThatThrownBy(() -> p.effectiveContract("a/b")).isInstanceOf(AisdlcException.class);
        assertThatThrownBy(() -> p.reviewFindingsJson("order-status", 0)).isInstanceOf(AisdlcException.class);
        assertThatThrownBy(() -> Paths.attemptRef("order-status", "P1/T2", 1)).isInstanceOf(AisdlcException.class);
        assertThatThrownBy(() -> Paths.attemptRef("order-status", "P1-T2", 0)).isInstanceOf(AisdlcException.class);
        assertThatThrownBy(() -> Paths.shortName(" ")).isInstanceOf(AisdlcException.class);
    }
}
