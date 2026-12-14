package aisdlc.guard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.AisdlcException;
import aisdlc.core.Git;
import aisdlc.core.Json;
import aisdlc.core.Locations;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GuardInstallerTest {

    @TempDir
    Path tmp;

    Path repo;
    Path home;
    Path jar;
    Path settings;
    GuardInstaller installer;

    @BeforeEach
    void setUp() throws Exception {
        repo = tmp.resolve("repo");
        Git.init(repo);
        home = tmp.resolve("platform home");
        Files.createDirectories(home.resolve("guards"));
        Files.writeString(home.resolve("guards/guard.ps1"), "# test\n");
        jar = tmp.resolve("bin/aisdlc.jar");
        Files.createDirectories(jar.getParent());
        Files.writeString(jar, "not really a jar");
        settings = repo.resolve(".github/copilot/settings.local.json");
        installer = new GuardInstaller(Locations.of(home, null), jar);
    }

    private JsonNode read() {
        return Json.readTree(settings);
    }

    private String excludeText() throws Exception {
        return Files.readString(repo.resolve(".git/info/exclude"));
    }

    @Test
    void javaFormRunsTheJarThroughExec() {
        installer.install(repo, GuardForm.JAVA);
        JsonNode e = read().at("/hooks/preToolUse/0");
        assertThat(e.get("type").asText()).isEqualTo("command");
        assertThat(e.get("aisdlc").asBoolean()).isTrue();
        assertThat(e.get("exec").asText()).isEqualTo("java");
        assertThat(e.get("args")).extracting(JsonNode::asText)
                .containsExactly("-jar", jar.toAbsolutePath().toString(), "guard", "--event", "preToolUse");
        assertThat(e.has("powershell")).isFalse();
        assertThat(e.get("timeoutSec").asInt()).isEqualTo(GuardInstaller.TIMEOUT_SEC);
    }

    @Test
    void powershellFormRunsTheScriptAndQuotesAPathWithSpaces() {
        installer.install(repo, GuardForm.POWERSHELL);
        JsonNode e = read().at("/hooks/preToolUse/0");
        String script = home.resolve("guards/guard.ps1").toAbsolutePath().toString();
        assertThat(e.get("powershell").asText()).isEqualTo("& '" + script + "'");
        assertThat(e.get("aisdlc").asBoolean()).isTrue();
    }

    @Test
    void powershellFormLeavesAPlainPathUnquoted() throws Exception {
        Path plain = tmp.resolve("plain");
        Files.createDirectories(plain.resolve("guards"));
        Files.writeString(plain.resolve("guards/guard.ps1"), "#");
        new GuardInstaller(Locations.of(plain, null), null).install(repo, GuardForm.POWERSHELL);
        assertThat(read().at("/hooks/preToolUse/0/powershell").asText())
                .isEqualTo(plain.resolve("guards/guard.ps1").toAbsolutePath().toString());
    }

    @Test
    void fromTheStableJarThePowershellFormNamesTheStableCopyBesideIt() throws Exception {
        // O-11 for the script: the hook names <user home>\bin\aisdlc-guard.ps1, which follows the active version
        Path userHome = tmp.resolve("user home");
        Path stableJar = userHome.resolve("bin/aisdlc.jar");
        Files.createDirectories(stableJar.getParent());
        Files.writeString(stableJar, "not really a jar");
        Files.writeString(home.resolve("guards/guard.ps1"), "# version 1\n");
        GuardInstaller fromStable = new GuardInstaller(Locations.of(home, null, userHome), stableJar);
        fromStable.install(repo, GuardForm.POWERSHELL);
        Path copy = userHome.resolve("bin").resolve(GuardInstaller.STABLE_SCRIPT);
        assertThat(read().at("/hooks/preToolUse/0/powershell").asText())
                .isEqualTo("& '" + copy.toAbsolutePath() + "'");
        assertThat(Files.readString(copy)).isEqualTo("# version 1\n");

        // a newer version's guard replaces the copy; the hook's path stays the same
        Files.writeString(home.resolve("guards/guard.ps1"), "# version 2\n");
        fromStable.install(repo, GuardForm.POWERSHELL);
        assertThat(read().at("/hooks/preToolUse/0/powershell").asText()).isEqualTo("& '" + copy.toAbsolutePath() + "'");
        assertThat(Files.readString(copy)).isEqualTo("# version 2\n");
    }

    @Test
    void aJarElsewhereKeepsNamingThePlatformScriptAndWritesNothingToTheUserHome() throws Exception {
        Path userHome = tmp.resolve("user home");
        Files.createDirectories(userHome.resolve("bin"));
        Files.writeString(userHome.resolve("bin/aisdlc.jar"), "the installed jar");
        new GuardInstaller(Locations.of(home, null, userHome), jar).install(repo, GuardForm.POWERSHELL);
        String script = home.resolve("guards/guard.ps1").toAbsolutePath().toString();
        assertThat(read().at("/hooks/preToolUse/0/powershell").asText()).isEqualTo("& '" + script + "'");
        assertThat(userHome.resolve("bin").resolve(GuardInstaller.STABLE_SCRIPT)).doesNotExist();
    }

    @Test
    void noPermissionRulesAreWritten() {
        installer.install(repo, GuardForm.JAVA);
        assertThat(read().has("permissions")).isFalse();
        assertThat(GuardInstaller.ALLOW_RULES).contains("write", "shell(aisdlc questions add:*)")
                .noneMatch(r -> r.contains("abandon") || r.contains("advance") || r.contains("import"));
    }

    @Test
    void addsTheExcludesToGitInfoExcludeOnly() throws Exception {
        installer.install(repo, GuardForm.JAVA);
        assertThat(excludeText()).contains(".aisdlc/local/").contains(".github/copilot/settings.local.json");
        assertThat(repo.resolve(".gitignore")).doesNotExist();
        installer.install(repo, GuardForm.JAVA);
        assertThat(excludeText().split("\n")).filteredOn(l -> l.equals(".aisdlc/local/")).hasSize(1);
    }

    @Test
    void mergesWithoutTouchingOtherEntries() throws Exception {
        Files.createDirectories(settings.getParent());
        Files.writeString(settings, """
                {
                  "model": "x",
                  "hooks": {
                    "preToolUse": [ { "type": "command", "bash": "./mine.sh" } ],
                    "sessionStart": [ { "type": "command", "bash": "./start.sh" } ]
                  },
                  "permissions": { "allow": [ "shell(git status)" ] }
                }
                """);
        installer.install(repo, GuardForm.JAVA);
        JsonNode s = read();
        assertThat(s.get("model").asText()).isEqualTo("x");
        assertThat(s.at("/hooks/preToolUse")).hasSize(2);
        assertThat(s.at("/hooks/preToolUse/0/bash").asText()).isEqualTo("./mine.sh");
        assertThat(s.at("/hooks/preToolUse/1/aisdlc").asBoolean()).isTrue();
        assertThat(s.at("/hooks/sessionStart/0/bash").asText()).isEqualTo("./start.sh");
        assertThat(s.at("/permissions/allow")).hasSize(1);
    }

    @Test
    void installingAgainReplacesOurEntryAndCanSwitchForms() {
        installer.install(repo, GuardForm.JAVA);
        installer.install(repo, GuardForm.POWERSHELL);
        JsonNode pre = read().at("/hooks/preToolUse");
        assertThat(pre).hasSize(1);
        assertThat(pre.get(0).has("powershell")).isTrue();
        assertThat(pre.get(0).has("exec")).isFalse();
    }

    @Test
    void removeTakesOutOnlyOurEntry() throws Exception {
        Files.createDirectories(settings.getParent());
        Files.writeString(settings, "{ \"hooks\": { \"preToolUse\": [ { \"type\": \"command\", \"bash\": \"./mine.sh\" } ] } }");
        installer.install(repo, GuardForm.JAVA);
        installer.remove(repo);
        JsonNode s = read();
        assertThat(s.at("/hooks/preToolUse")).hasSize(1);
        assertThat(s.at("/hooks/preToolUse/0/bash").asText()).isEqualTo("./mine.sh");
    }

    @Test
    void removeDeletesTheFileWhenNothingElseIsInIt() throws Exception {
        installer.install(repo, GuardForm.JAVA);
        assertThat(settings).exists();
        installer.remove(repo);
        assertThat(settings).doesNotExist();
        assertThat(excludeText()).contains(".aisdlc/local/");
        installer.remove(repo);
    }

    @Test
    void aBrokenSettingsFileIsRefusedAndLeftAlone() throws Exception {
        Files.createDirectories(settings.getParent());
        Files.writeString(settings, "{ not json");
        assertThatThrownBy(() -> installer.install(repo, GuardForm.JAVA))
                .isInstanceOfSatisfying(AisdlcException.class, e -> assertThat(e.exitCode()).isEqualTo(3));
        assertThat(Files.readString(settings)).isEqualTo("{ not json");
        Files.writeString(settings, "{ \"hooks\": { \"preToolUse\": 5 } }");
        assertThatThrownBy(() -> installer.install(repo, GuardForm.JAVA)).isInstanceOf(AisdlcException.class);
    }

    @Test
    void theJavaFormNeedsARealJarAndThePowershellFormNeedsTheScript() throws Exception {
        assertThatThrownBy(() -> new GuardInstaller(Locations.of(home, null), null).install(repo, GuardForm.JAVA))
                .isInstanceOfSatisfying(AisdlcException.class, e -> assertThat(e.exitCode()).isEqualTo(2));
        assertThatThrownBy(() -> new GuardInstaller(Locations.of(tmp.resolve("none"), null), jar)
                .install(repo, GuardForm.POWERSHELL)).isInstanceOf(AisdlcException.class);
        assertThatThrownBy(() -> new GuardInstaller(Locations.of(null, null), jar).install(repo, GuardForm.POWERSHELL))
                .isInstanceOf(AisdlcException.class);
        assertThat(settings).doesNotExist();
    }

    @Test
    void aFolderThatIsNotARepoIsRefused() throws Exception {
        Path plain = Files.createDirectories(tmp.resolve("plain-folder"));
        assertThatThrownBy(() -> installer.install(plain, GuardForm.JAVA)).isInstanceOf(AisdlcException.class);
    }

    @Test
    void formWordsParse() {
        assertThat(GuardForm.parse(" Java ")).isEqualTo(GuardForm.JAVA);
        assertThat(GuardForm.parse("powershell")).isEqualTo(GuardForm.POWERSHELL);
        assertThat(GuardForm.POWERSHELL.word()).isEqualTo("powershell");
        assertThatThrownBy(() -> GuardForm.parse("bash")).isInstanceOf(AisdlcException.class);
    }

    @Test
    void runningJarIsNullWhenRunningFromClasses() {
        assertThat(GuardInstaller.runningJar()).isNull();
    }

    // ---- the watch hooks (D-060) ----

    @Test
    void installAddsTheTwoSubagentHooksAsExecsOfTheJar() {
        installer.install(repo, GuardForm.JAVA);
        for (String ev : java.util.List.of("subagentStart", "subagentStop")) {
            JsonNode e = read().at("/hooks/" + ev + "/0");
            assertThat(e.get("aisdlc").asBoolean()).isTrue();
            assertThat(e.get("type").asText()).isEqualTo("command");
            assertThat(e.get("exec").asText()).isEqualTo("java");
            assertThat(e.get("args")).extracting(JsonNode::asText)
                    .containsExactly("-jar", jar.toAbsolutePath().toString(), "guard", "--event", ev);
            assertThat(read().at("/hooks/" + ev)).hasSize(1);
        }
    }

    @Test
    void thePowershellFormAlsoGetsTheSubagentHooksAsJarExecs() {
        installer.install(repo, GuardForm.POWERSHELL);
        assertThat(read().at("/hooks/preToolUse/0").has("powershell")).isTrue();
        assertThat(read().at("/hooks/subagentStart/0/exec").asText()).isEqualTo("java");
        assertThat(read().at("/hooks/subagentStop/0/args/4").asText()).isEqualTo("subagentStop");
    }

    @Test
    void withoutAKnownJarTheSubagentHooksAreLeftOut() throws Exception {
        new GuardInstaller(Locations.of(home, null), null).install(repo, GuardForm.POWERSHELL);
        assertThat(read().path("hooks").has("subagentStart")).isFalse();
        assertThat(read().path("hooks").has("subagentStop")).isFalse();
        new GuardInstaller(Locations.of(home, null), tmp.resolve("missing.jar")).install(repo, GuardForm.POWERSHELL);
        assertThat(read().path("hooks").has("subagentStart")).isFalse();
    }

    @Test
    void installingTwiceKeepsOneSubagentEntryAndRemoveKeepsOtherEntries() throws Exception {
        Files.createDirectories(settings.getParent());
        Files.writeString(settings, "{ \"hooks\": { \"subagentStart\": [ { \"type\": \"command\", \"bash\": \"./mine.sh\" } ] } }");
        installer.install(repo, GuardForm.JAVA);
        installer.install(repo, GuardForm.JAVA);
        assertThat(read().at("/hooks/subagentStart")).hasSize(2);
        assertThat(read().at("/hooks/subagentStop")).hasSize(1);
        installer.remove(repo);
        JsonNode s = read();
        assertThat(s.at("/hooks/subagentStart")).hasSize(1);
        assertThat(s.at("/hooks/subagentStart/0/bash").asText()).isEqualTo("./mine.sh");
        assertThat(s.path("hooks").has("subagentStop")).isFalse();
        assertThat(s.path("hooks").has("preToolUse")).isFalse();
    }
}
