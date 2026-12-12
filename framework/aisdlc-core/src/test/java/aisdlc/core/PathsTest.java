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
}
