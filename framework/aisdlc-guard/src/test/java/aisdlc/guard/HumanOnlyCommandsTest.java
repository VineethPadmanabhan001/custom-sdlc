package aisdlc.guard;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.Clock;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@link GuardRules#HUMAN_ONLY_COMMANDS}, the list the UI's {@code HumanActions} test maps to buttons (slice 1c, 6.7):
 * every entry is human-only, and every human-only form of the guard has an entry.
 */
class HumanOnlyCommandsTest {

    @TempDir
    Path repo;

    private static List<String> args(String line) {
        return new ArrayList<>(Arrays.asList(line.split(" ")));
    }

    @Test
    void everyListedCommandIsHumanOnlyAndAskedEvenWithoutARun() {
        Clock clock = Clock.fixed(Instant.parse("2026-12-13T10:00:00Z"));
        GuardState.write(repo, null, null);
        for (String line : GuardRules.HUMAN_ONLY_COMMANDS) {
            assertThat(GuardRules.humanOnly(args(line))).as(line).isTrue();
            GuardDecision d = GuardRules.decide(HookInput.of("powershell", "aisdlc " + line, List.of(), ""),
                    RepoContext.of(repo, clock));
            assertThat(d.kind()).as(line).isEqualTo(GuardDecision.Kind.ASK);
        }
        assertThat(GuardRules.HUMAN_ONLY_COMMANDS).doesNotHaveDuplicates();
    }

    @Test
    void everyHumanOnlyFormOfTheGuardIsListed() {
        // the forms humanOnly() tests, each as its first two words (or the flag that makes it human-only)
        List<String> forms = List.of("state advance", "state skip", "state accept-edit", "questions import", "mode",
                "step --abandon", "precheck --force", "task done --by-hand", "plan revise", "pr record", "pr merged",
                "--override",
                // slice 2 (DD-5)
                "knowledge waive", "needs done",
                // DD-33
                "conflict undo",
                // D-089
                "restack", "sync", "cleanup");
        for (String form : forms) {
            assertThat(GuardRules.HUMAN_ONLY_COMMANDS).as(form).anyMatch(line -> covers(line, form));
        }
        assertThat(GuardRules.HUMAN_ONLY_COMMANDS).hasSize(21);
        // and nothing an agent may run is on the list
        for (String agentCommand : List.of("questions add", "questions answer GQ-001", "questions set-status GQ-001 answered",
                "status", "step", "task done P1-T1", "precheck", "plan", "pr status", "pr open --kind plan",
                // slice 2: the reads, the retro's suggestions, and the developer's commands that are not human-only
                "knowledge find logging", "knowledge show java.logging", "deps show", "deps find OrderClient",
                "input list", "note list", "retro suggest --from x.json", "input add spec.md", "input remove spec",
                "input done", "note add --from n.md", "note withdraw DN-001 --reason x", "deps map", "knowledge list",
                "knowledge matches", "needs",
                // DD-33: the resolver's question, the status, and the developer's clone; D-089: the cleanup's dry run
                "conflict ask --question q", "conflict status", "clone orders-api", "cleanup --dry-run")) {
            assertThat(GuardRules.humanOnly(args(agentCommand))).as(agentCommand).isFalse();
        }
    }

    private static boolean covers(String line, String form) {
        List<String> words = args(line);
        for (String w : form.split(" ")) {
            if (!words.contains(w)) {
                return false;
            }
        }
        return true;
    }
}
