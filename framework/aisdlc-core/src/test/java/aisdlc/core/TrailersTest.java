package aisdlc.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class TrailersTest {

    @Test
    void aTaskCommitBlockIsExact() {
        assertThat(Trailers.yes("aisdlc:builder", "claude-sonnet-5.5", "P1-T3", "0.1.0").block()).isEqualTo(String.join("\n",
                "AI-Assisted: yes",
                "AI-Tool: GitHub Copilot",
                "AI-Agent: aisdlc:builder",
                "AI-Model-Configured: claude-sonnet-5.5",
                "AI-Task: P1-T3",
                "AI-Framework: aisdlc 0.1.0"));
    }

    @Test
    void theBlockComesAfterABlankLine() {
        String msg = Trailers.yes("aisdlc:builder", "claude-sonnet-5.5", "P1-T3", "0.1.0").appendTo("P1-T3: Status of a known order\n");
        assertThat(msg).isEqualTo("P1-T3: Status of a known order\n\n"
                + "AI-Assisted: yes\nAI-Tool: GitHub Copilot\nAI-Agent: aisdlc:builder\n"
                + "AI-Model-Configured: claude-sonnet-5.5\nAI-Task: P1-T3\nAI-Framework: aisdlc 0.1.0");
    }

    @Test
    void aHandFinishedTaskAfterAgentAttemptsIsPartial() {
        assertThat(Trailers.partial("aisdlc:builder-opus", "claude-opus-5.5", "P1-T3", "0.1.0").block()).startsWith(
                "AI-Assisted: partial\nAI-Tool: GitHub Copilot\nAI-Agent: aisdlc:builder-opus\nAI-Model-Configured: claude-opus-5.5\n");
    }

    @Test
    void aDocumentsCommitHasOneAgentLinePerAgentAndNoModel() {
        assertThat(Trailers.docs(List.of("aisdlc:griller", "aisdlc:planner"), "0.1.0").block()).isEqualTo(String.join("\n",
                "AI-Assisted: yes",
                "AI-Tool: GitHub Copilot",
                "AI-Agent: aisdlc:griller",
                "AI-Agent: aisdlc:planner",
                "AI-Task: docs",
                "AI-Framework: aisdlc 0.1.0"));
    }

    @Test
    void aReviseRunAndFixTasksUseTheirOwnTaskValue() {
        assertThat(Trailers.yes("aisdlc:planner", null, "REV-002", "0.1.0").block()).isEqualTo(String.join("\n",
                "AI-Assisted: yes", "AI-Tool: GitHub Copilot", "AI-Agent: aisdlc:planner", "AI-Task: REV-002",
                "AI-Framework: aisdlc 0.1.0"));
        assertThat(Trailers.yes("aisdlc:builder", "m", "P1-review-2", "0.1.0").block()).contains("AI-Task: P1-review-2");
        assertThat(Trailers.yes("aisdlc:builder", "m", "P1-fix-1", "0.1.0").block()).contains("AI-Task: P1-fix-1");
        assertThat(Trailers.yes("aisdlc:builder", "m", "P1-T3-violations", "0.1.0").block()).contains("AI-Task: P1-T3-violations");
    }

    @Test
    void theUiReportsTheModelItself() {
        String block = Trailers.yes("aisdlc:builder", "claude-sonnet-5.5", "P1-T3", "0.1.0").withReportedModel().block();
        assertThat(block).contains("AI-Model-Reported: claude-sonnet-5.5").doesNotContain("AI-Model-Configured");
        // the position in the block does not change
        assertThat(block.split("\n")[3]).isEqualTo("AI-Model-Reported: claude-sonnet-5.5");
    }

    @Test
    void theVersionLosesItsSnapshotSuffix() {
        assertThat(Trailers.versionText("0.1.0-SNAPSHOT")).isEqualTo("0.1.0");
        assertThat(Trailers.versionText("1.2.3")).isEqualTo("1.2.3");
        assertThat(Trailers.versionText(null)).isEqualTo("unknown");
        assertThat(Trailers.yes("a", "m", "t", "0.1.0-SNAPSHOT").block()).endsWith("AI-Framework: aisdlc 0.1.0");
    }

    @Test
    void theAgentsThatSettledAConflictJoinTheTrailerBlockOnce() {
        // DD-33, review W1 and X2
        String task = Trailers.yes("aisdlc:builder", "sonnet", "P2-T2", "0.1.0").appendTo("P2-T2: uses Code1");
        String once = Trailers.withConflictAgents(task, List.of("aisdlc:resolver (sonnet)"));
        assertThat(Trailers.parse(once).get(Trailers.CONFLICT_AGENT)).containsExactly("aisdlc:resolver (sonnet)");
        assertThat(Trailers.parse(once).get(Trailers.TASK)).as("the task's block is kept").containsExactly("P2-T2");
        assertThat(Trailers.withConflictAgents(once, List.of("aisdlc:resolver (sonnet)"))).isEqualTo(once);
        String plain = Trailers.withConflictAgents("a commit by hand\n", List.of("aisdlc:resolver"));
        assertThat(plain).isEqualTo("a commit by hand\n\nAI-Conflict-Agent: aisdlc:resolver\n");
        assertThat(Trailers.isAiAssisted(plain)).isFalse();
    }

    @Test
    void parsingReadsTheLastParagraph() {
        String msg = Trailers.docs(List.of("aisdlc:griller", "aisdlc:planner"), "0.1.0").appendTo("order-status: documents");
        var t = Trailers.parse(msg + "\n");
        assertThat(t.get("AI-Assisted")).containsExactly("yes");
        assertThat(t.get("AI-Agent")).containsExactly("aisdlc:griller", "aisdlc:planner");
        assertThat(t.get("AI-Task")).containsExactly("docs");
        assertThat(Trailers.isAiAssisted(msg)).isTrue();
        assertThat(Trailers.isAiAssisted("fix a thing\n\nSigned-off-by: someone")).isFalse();
        assertThat(Trailers.isAiAssisted("one line only")).isFalse();
        assertThat(Trailers.isAiAssisted("P1-T3: title\n\nSome prose here.\nAI-Assisted: yes")).isFalse();
        assertThat(Trailers.parse(msg.replace("\n", "\r\n")).get("AI-Task")).containsExactly("docs");
        assertThat(Trailers.parse(null)).isEmpty();
    }
}
