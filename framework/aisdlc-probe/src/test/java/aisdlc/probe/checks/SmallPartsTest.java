package aisdlc.probe.checks;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.TextFiles;
import aisdlc.probe.Fx;
import aisdlc.probe.MavenSettings;
import aisdlc.probe.Jsonl;
import aisdlc.probe.Mode;
import aisdlc.probe.Outcome;
import aisdlc.probe.Status;
import java.net.URI;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The manual, ui and info probes; the event reader; the Maven settings reader. */
class SmallPartsTest {

    // ---- manual, ui and info probes ----

    @Test
    void theManualProbesPrintStepsAndDoNothingElse(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        for (ManualProbe p : List.of(ManualProbe.hooksScoped(), ManualProbe.permissionPrompts(), ManualProbe.adoHandSteps())) {
            Outcome o = p.run(fx.ctx());

            assertThat(p.mode()).isEqualTo(Mode.MANUAL);
            assertThat(o.status()).as("check " + p.id()).isEqualTo(Status.MANUAL);
            assertThat(o.steps()).as("check " + p.id()).hasSizeGreaterThanOrEqualTo(4).allSatisfy(s -> assertThat(s).isNotBlank());
            assertThat(o.settings()).isEmpty();
            assertThat(p.mayWrite()).isEmpty();
        }
        assertThat(fx.runner.calls).isEmpty();
    }

    @Test
    void theUiAndInfoProbesSayWhatTheyAreAbout(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);

        Outcome ui = ManualProbe.uiLater().run(fx.ctx());
        Outcome info = ManualProbe.evalOnly().run(fx.ctx());

        assertThat(ui.status()).isEqualTo(Status.INFO);
        assertThat(ui.evidence()).contains("slice 1c");
        assertThat(info.status()).isEqualTo(Status.INFO);
        assertThat(info.evidence()).contains("CLI evals");
        assertThat(fx.runner.calls).isEmpty();
    }

    @Test
    void theStepsHoldNoUrlsAndNoHostNames() {
        for (ManualProbe p : List.of(ManualProbe.hooksScoped(), ManualProbe.permissionPrompts(), ManualProbe.adoHandSteps(), ManualProbe.uiLater(),
                ManualProbe.evalOnly())) {
            ProbeText.of(p).forEach(s -> assertThat(s).doesNotContain("http").doesNotContainPattern("[a-z0-9-]+\\.(com|org|net|io|test|internal)\\b"));
        }
    }

    /** The text a manual probe shows. */
    private static final class ProbeText {
        static List<String> of(ManualProbe p) {
            Outcome o = p.run(null);
            java.util.ArrayList<String> all = new java.util.ArrayList<>(o.steps());
            all.add(o.evidence());
            return all;
        }
    }

    // ---- the event reader ----

    @Test
    void theEventReaderFindsSubagentsRepliesAndModels() {
        String text = new Jsonl().user("go").model("m-main").sub("c1", "aisdlc-probe:marker-echo", "m-sub").subDone("c1", "the reply")
                .said("done").text() + "not json\n{\"type\": \"cut line ";

        EventLog log = EventLog.parse(text);

        assertThat(log.readable()).isTrue();
        assertThat(log.events()).hasSize(5);
        assertThat(log.subagent("marker-echo")).hasValueSatisfying(s -> {
            assertThat(s.callId()).isEqualTo("c1");
            assertThat(s.model()).isEqualTo("m-sub");
        });
        assertThat(log.subagent("marker")).isEmpty();
        assertThat(log.reply("c1")).contains("the reply");
        assertThat(log.reply("zz")).isEmpty();
        assertThat(log.models()).containsExactly("m-main", "m-sub");
    }

    @Test
    void aReplyCanAlsoBeTheSubagentsOwnMessages() {
        String text = "{\"type\":\"assistant.message\",\"data\":{\"content\":\"line one\",\"parentToolCallId\":\"c9\"}}\n"
                + "{\"type\":\"assistant.message\",\"data\":{\"content\":\"line two\",\"parentToolCallId\":\"c9\"}}\n"
                + "{\"type\":\"assistant.message\",\"data\":{\"content\":\"main\"}}\n";

        assertThat(EventLog.parse(text).reply("c9")).contains("line one\nline two");
    }

    @Test
    void outputWithNoEventsIsNotReadable() {
        assertThat(EventLog.parse("plain text\nmore").readable()).isFalse();
        assertThat(EventLog.parse(null).readable()).isFalse();
        assertThat(EventLog.parse("{\"no\":\"type\"}").readable()).isFalse();
    }

    // ---- the Maven settings reader ----

    @Test
    void theCatchAllMirrorsUrlIsRead(@TempDir Path tmp) {
        Path f = tmp.resolve("settings.xml");
        TextFiles.write(f, "<settings><mirrors>"
                + "<mirror><id>a</id><mirrorOf>central</mirrorOf><url>https://other.example.test/</url></mirror>"
                + "<mirror><id>b</id><mirrorOf>*</mirrorOf><url> https://nexus.example.test/repository/maven-public/ </url></mirror>"
                + "</mirrors></settings>");

        assertThat(MavenSettings.mirrorUrl(f)).isEqualTo(URI.create("https://nexus.example.test/repository/maven-public/"));
    }

    @Test
    void aSettingsFileWithoutACatchAllMirrorOrWithAStrangeUrlGivesNone(@TempDir Path tmp) {
        Path none = tmp.resolve("a.xml");
        TextFiles.write(none, "<settings><mirrors><mirror><mirrorOf>central</mirrorOf><url>https://x.test/</url></mirror></mirrors></settings>");
        Path file = tmp.resolve("b.xml");
        TextFiles.write(file, "<settings><mirrors><mirror><mirrorOf>*</mirrorOf><url>file:///c:/repo</url></mirror></mirrors></settings>");
        Path broken = tmp.resolve("c.xml");
        TextFiles.write(broken, "<settings><mirrors>");
        Path doctype = tmp.resolve("d.xml");
        TextFiles.write(doctype, "<!DOCTYPE x [<!ENTITY e SYSTEM \"file:///etc/passwd\">]><settings>&e;</settings>");

        assertThat(MavenSettings.mirrorUrl(none)).isNull();
        assertThat(MavenSettings.mirrorUrl(file)).isNull();
        assertThat(MavenSettings.mirrorUrl(broken)).isNull();
        assertThat(MavenSettings.mirrorUrl(doctype)).isNull();
        assertThat(MavenSettings.mirrorUrl(tmp.resolve("missing.xml"))).isNull();
    }

    @Test
    void theUserSettingsAreReadBeforeMavensOwn(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        fx.writeMirror("https://user-mirror.example.test/");
        Path mavenHome = tmp.resolve("maven");
        TextFiles.write(mavenHome.resolve("conf/settings.xml"), "<settings><mirrors><mirror><mirrorOf>*</mirrorOf>"
                + "<url>https://home-mirror.example.test/</url></mirror></mirrors></settings>");
        fx.envMap.put("MAVEN_HOME", mavenHome.toString());

        assertThat(MavenSettings.mirrorUrl(fx.env())).isEqualTo(URI.create("https://user-mirror.example.test/"));
        assertThat(MavenSettings.files(fx.env())).hasSize(2);
    }

    // ---- the CLI run ----

    @Test
    void aPromptWithShellCharactersIsRefusedBeforeAnyProcessStarts(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        var ctx = fx.ctx();

        for (char c : CopilotRun.SHELL_CHARACTERS.toCharArray()) {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> CopilotRun.run(ctx, ctx.env().copilot(), tmp, "a" + c + "b", List.of(),
                    "x", java.time.Duration.ofSeconds(1), java.util.Map.of())).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(fx.runner.calls).isEmpty();
    }

    @Test
    void theClaudeIdsAreReadFromAnErrorMessage() {
        CopilotRun.Result r = new CopilotRun.Result(true, false, 1, false,
                "Available models: claude-sonnet-5.5, claude-haiku-4.5, gpt-6-luna, claude-sonnet-5.5.", EventLog.parse(""), 0, "exit 1");

        assertThat(r.claudeIds()).containsExactly("claude-sonnet-5.5", "claude-haiku-4.5");
    }

}
