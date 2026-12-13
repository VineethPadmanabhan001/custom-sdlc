package aisdlc.ui.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.TextFiles;
import aisdlc.engine.TestEnv;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The comparison {@link FrontEndParityTest} relies on (WP40): it replaces only what differs by front end, and anything else
 * that differs fails, naming the file and its first differing line.
 */
class ParityTest {

    @TempDir
    Path tmp;

    @Test
    void normalisingReplacesOnlyWhatDiffersByFrontEnd() {
        String cli = """
                {"frontEnd": "cli", "id": "S-0c7e2eb21aa6", "tokenHash": "ab12", "sdkSessionId": null}
                frontEnd: cli
                answer: "developer, in chat"
                AI-Model-Configured: claude-sonnet-5.5
                | P1-T2 | task | 1 | aisdlc:builder | claude-sonnet-5.5 | green |
                """;
        String ui = """
                {"frontEnd": "ui", "id": "S-26d2140df043", "tokenHash": "cd34", "sdkSessionId": "sess-1"}
                frontEnd: ui
                answer: "developer, in the UI"
                AI-Model-Reported: claude-sonnet-5.5
                | P1-T2 | task | 1 | aisdlc:builder | claude-sonnet-5.5 (reported; configured claude-sonnet-5.5) | green |
                """;
        assertThat(Parity.normalise(ui)).isEqualTo(Parity.normalise(cli));
        // another reported model, another answer, another stage: still different
        assertThat(Parity.normalise("x (reported; configured y)")).isEqualTo("x (reported; configured y)");
        assertThat(Parity.normalise("answer: \"developer, by mail\"")).isEqualTo("answer: \"developer, by mail\"");
        assertThat(Parity.normalise("{\"stage\": 4}")).isNotEqualTo(Parity.normalise("{\"stage\": 5}"));
    }

    @Test
    void anyOtherDifferenceFailsWithTheFileAndItsFirstDifferingLine() throws Exception {
        TestEnv a = new TestEnv(Files.createDirectories(tmp.resolve("a")));
        TestEnv b = new TestEnv(Files.createDirectories(tmp.resolve("b")));
        for (TestEnv env : List.of(a, b)) {
            boolean cli = env == a;
            TextFiles.write(env.root.resolve("docs/same.md"), "# Same\n\nanswer: developer, in " + (cli ? "chat" : "the UI")
                    + "\n");
            TextFiles.write(env.root.resolve("docs/plan.md"), "# Plan\n\n- [x] P1-T1\n- [" + (cli ? "x" : " ") + "] P1-T2\n");
            env.git.run("add", "-A");
            env.git.commit(cli ? "docs" : "docs, by hand");
        }

        Parity same = new Parity(a, b);
        same.compareFiles(List.of("docs/same.md"));
        same.assertSame();

        Parity parity = new Parity(a, b);
        parity.compareFiles(List.of("docs/same.md", "docs/plan.md"));
        parity.compareBranches(List.of("main"));
        assertThatThrownBy(parity::assertSame).hasMessageContaining("docs/plan.md: line 4 differs")
                .hasMessageContaining("cli: - [x] P1-T2").hasMessageContaining("ui:  - [ ] P1-T2")
                .hasMessageContaining("branch main, commit 2 (docs), message: line 1 differs")
                .hasMessageContaining("branch main, commit 2 (docs), docs/plan.md: line 4 differs")
                .hasMessageNotContaining("same.md");
    }

    @Test
    void theUisCommitIdsAreReadAsThePairedCliCommitsAndAnotherCommitStillDiffers() throws Exception {
        TestEnv a = new TestEnv(Files.createDirectories(tmp.resolve("a")));
        TestEnv b = new TestEnv(Files.createDirectories(tmp.resolve("b")));
        for (TestEnv env : List.of(a, b)) {
            String first = env.git.run("rev-parse", "HEAD").out().trim();
            TextFiles.write(env.root.resolve("report.md"), "Base: " + first + "\nCommit: " + first.substring(0, 10) + "\n");
            TextFiles.write(env.root.resolve("wrong.md"), "Commit: " + (env == a ? first.substring(0, 10) : "0123456789") + "\n");
        }
        Parity parity = new Parity(a, b);
        parity.compareBranches(List.of("main"));
        parity.compareFiles(List.of("report.md", "wrong.md"));
        assertThatThrownBy(parity::assertSame).hasMessageContaining("wrong.md: line 1 differs")
                .hasMessageNotContaining("report.md");
    }
}
