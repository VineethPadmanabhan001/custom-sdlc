package aisdlc.watch;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.ActivityFiles;
import aisdlc.core.ToolSummaries;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SessionFinderTest {

    @TempDir
    Path tmp;

    Path home;
    Path repo;

    @BeforeEach
    void setUp() throws Exception {
        home = tmp.resolve("copilot");
        repo = Files.createDirectories(tmp.resolve("work/repo"));
    }

    /** A synthetic session folder: workspace.yaml, events.jsonl with the given time, and a lock when live. */
    static Path session(Path home, String id, Path cwd, boolean live, int minutes) throws Exception {
        Path dir = Files.createDirectories(home.resolve("session-state").resolve(id));
        Files.writeString(dir.resolve("workspace.yaml"), "id: " + id + "\ncwd: " + cwd + "\nsummary: test\n");
        Path events = dir.resolve("events.jsonl");
        Files.writeString(events, new Events().start(0, id).text());
        Files.setLastModifiedTime(events, FileTime.from(Instant.parse("2026-12-13T10:00:00Z").plusSeconds(60L * minutes)));
        if (live) {
            Files.writeString(dir.resolve("inuse.1234.lock"), "");
        }
        return dir;
    }

    private SessionFinder finder() {
        return new SessionFinder(home, repo);
    }

    @Test
    void findsTheRepoSessionByItsFolderAndIgnoresOthers() throws Exception {
        session(home, "other", tmp.resolve("work/other"), true, 9);
        session(home, "sibling", tmp.resolve("work/repo-two"), true, 9);
        session(home, "mine", repo.resolve("src/module"), false, 1);
        assertThat(finder().find(false, s -> false)).get().extracting(SessionFinder.Session::id).isEqualTo("mine");
        assertThat(finder().find(true, s -> false)).isEmpty();
        assertThat(finder().scan()).extracting(SessionFinder.Session::id).containsExactly("mine");
    }

    @Test
    void aLiveSessionWinsThenTheNewestLog() throws Exception {
        session(home, "old-dead", repo, false, 1);
        session(home, "new-dead", repo, false, 9);
        session(home, "old-live", repo, true, 2);
        session(home, "new-live", repo, true, 5);
        assertThat(finder().scan()).extracting(SessionFinder.Session::id)
                .containsExactly("new-live", "old-live", "new-dead", "old-dead");
        assertThat(finder().find(true, s -> false).orElseThrow().id()).isEqualTo("new-live");
        assertThat(finder().find(true, s -> s.id().equals("new-live")).orElseThrow().id()).isEqualTo("old-live");
        assertThat(finder().find(false, s -> s.live()).orElseThrow().id()).isEqualTo("new-dead");
    }

    @Test
    void theHookFeedPointsToTheLiveSessionFirst() throws Exception {
        session(home, "scanned", repo, true, 9);
        Path pointed = session(home, "pointed", tmp.resolve("elsewhere"), true, 1);
        Path agents = new ActivityFiles(repo).agents();
        ActivityFiles.append(agents, ActivityFiles.agentLine("t1", "subagentStart", "x", "a",
                tmp.resolve("gone/events.jsonl").toString(), null));
        ActivityFiles.append(agents, ActivityFiles.agentLine("t2", "subagentStart", "x", "a",
                pointed.resolve("events.jsonl").toString(), null));
        ActivityFiles.append(agents, ActivityFiles.agentLine("t3", "subagentStop", "x", "a",
                tmp.resolve("missing/events.jsonl").toString(), null));
        assertThat(finder().find(true, s -> false).orElseThrow().id()).isEqualTo("pointed");
        Files.delete(pointed.resolve("inuse.1234.lock"));
        assertThat(finder().find(true, s -> false).orElseThrow().id()).isEqualTo("scanned");
    }

    @Test
    void byIdNamesAFolderAndRefusesPaths() throws Exception {
        session(home, "abc-123", tmp.resolve("anywhere"), false, 1);
        assertThat(finder().byId("abc-123")).isPresent();
        assertThat(finder().byId("nope")).isEmpty();
        assertThat(finder().byId("../abc-123")).isEmpty();
        assertThat(finder().byId("..")).isEmpty();
        assertThat(finder().byId("a/b")).isEmpty();
    }

    @Test
    void liveMeansALockFile() throws Exception {
        Path dir = session(home, "s", repo, false, 1);
        assertThat(SessionFinder.live(dir)).isFalse();
        Files.writeString(dir.resolve("inuse.99.lock"), "");
        assertThat(SessionFinder.live(dir)).isTrue();
        assertThat(SessionFinder.live(tmp.resolve("missing"))).isFalse();
    }

    @Test
    void theFolderMatchIsNormalisedAndCaseInsensitiveOnWindows() {
        assertThat(SessionFinder.inside(repo.toString(), repo)).isTrue();
        assertThat(SessionFinder.inside(repo.resolve("a/../b").toString(), repo)).isTrue();
        assertThat(SessionFinder.inside(repo + "-two", repo)).isFalse();
        assertThat(SessionFinder.inside(repo.getParent().toString(), repo)).isFalse();
        assertThat(SessionFinder.inside("", repo)).isFalse();
        if (ToolSummaries.windows()) {
            assertThat(SessionFinder.inside(repo.toString().toUpperCase(), repo)).isTrue();
        }
    }

    @Test
    void workspaceFilesAreReadTolerantly() throws Exception {
        Path f = tmp.resolve("workspace.yaml");
        Files.writeString(f, "id: x\ncwd: \"C:\\\\work\\\\repo\"\n");
        assertThat(SessionFinder.readWorkspace(f)).containsEntry("id", "x").containsEntry("cwd", "C:\\work\\repo");
        Files.writeString(f, "id: y\ncwd: C:\\work\\repo\nbad: [unclosed\n");
        Map<String, String> loose = SessionFinder.readWorkspace(f);
        assertThat(loose).containsEntry("id", "y").containsEntry("cwd", "C:\\work\\repo");
        assertThat(SessionFinder.readWorkspace(tmp.resolve("missing.yaml"))).isEmpty();
    }

    @Test
    void theCopilotFolderComesFromTheOptionConfigEnvironmentOrHome() {
        Path opt = tmp.resolve("opt");
        assertThat(SessionFinder.copilotHome(opt, "cfg", n -> "env")).isEqualTo(opt.toAbsolutePath().normalize());
        assertThat(SessionFinder.copilotHome(null, tmp.resolve("cfg").toString(), n -> "env"))
                .isEqualTo(tmp.resolve("cfg").toAbsolutePath().normalize());
        assertThat(SessionFinder.copilotHome(null, " ", n -> n.equals("COPILOT_HOME") ? tmp.resolve("env").toString() : null))
                .isEqualTo(tmp.resolve("env").toAbsolutePath().normalize());
        assertThat(SessionFinder.copilotHome(null, null, n -> null))
                .isEqualTo(Path.of(System.getProperty("user.home"), ".copilot").toAbsolutePath().normalize());
    }
}
