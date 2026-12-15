package aisdlc.runner;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.Config;
import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import aisdlc.engine.TestEnv;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** D-082: which reads need no approval in the web UI. Whatever is not clearly fine asks. */
class ReadRuleTest {

    @TempDir
    Path tmp;

    private TestEnv env;
    private ReadRule rule;

    @BeforeEach
    void setUp() throws Exception {
        env = new TestEnv(tmp);
        TextFiles.write(env.root.resolve("src/main/java/App.java"), "class App {}\n");
        rule = rule("allow", List.of(".env", "*.pem", "*secret*.y*ml", "**/secrets/**", ".git/**"));
    }

    private ReadRule rule(String reads, List<String> askFirst) {
        return ReadRule.of(Config.of(Map.of("approvals", Map.of("repoReads", reads, "askFirst", askFirst)), Map.of(), Map.of()),
                env.git);
    }

    private boolean allows(String path) {
        return rule.allows(env.root, path);
    }

    @Test
    void aReadInsideTheRepoNeedsNoApproval() {
        assertThat(allows("src/main/java/App.java")).isTrue();
        assertThat(allows(env.root.resolve("src/main/java/App.java").toString())).isTrue();
        assertThat(allows("src")).as("a folder").isTrue();
        assertThat(allows(env.root.toString())).as("the whole repo").isTrue();
        assertThat(allows("src/not-there-yet.java")).isTrue();
    }

    @Test
    void aReadOutsideTheRepoAsks() {
        assertThat(allows("../other/App.java")).isFalse();
        assertThat(allows(tmp.resolve("elsewhere.txt").toString())).isFalse();
        assertThat(allows("src/../../x")).isFalse();
        assertThat(allows(null)).isFalse();
        assertThat(allows(" ")).isFalse();
        assertThat(allows("src/\0bad")).isFalse();
    }

    @Test
    void aLinkThatLeavesTheRepoAsks() throws Exception {
        Path outside = Files.createDirectories(tmp.resolve("outside"));
        TextFiles.write(outside.resolve("App.java"), "class App {}\n");
        Path link = env.root.resolve("linked");
        try {
            Files.createSymbolicLink(link, outside);
        } catch (java.io.IOException | UnsupportedOperationException e) {
            // Windows without developer mode: a junction needs no right
            Process p = new ProcessBuilder("cmd.exe", "/c", "mklink", "/J", link.toString(), outside.toString()).start();
            org.junit.jupiter.api.Assumptions.assumeTrue(p.waitFor() == 0);
        }
        assertThat(allows("linked/App.java")).isFalse();
        assertThat(allows("linked/new.txt")).isFalse();
        Files.delete(link);
    }

    @Test
    void aFileNamedForItAsksWhateverItsCaseOrFolder() {
        for (String p : List.of(".env", "config/.ENV", "certs/server.pem", "Server.PEM", "app-Secret-prod.yaml", "a/secrets/b.txt",
                "secrets/b.txt", ".git/config")) {
            assertThat(allows(p)).as(p).isFalse();
        }
        assertThat(allows("src/main/java/SecretProvider.java")).as("code about secrets is code").isTrue();
        assertThat(allows("environment.md")).isTrue();
    }

    /** A search through a folder could print the file. What git ignores does not count: the CLI's search skips it. */
    @Test
    void aFolderThatHoldsSuchAFileAsksToo() {
        TextFiles.write(env.root.resolve("certs/server.pem"), "key\n");
        assertThat(allows(".")).isFalse();
        assertThat(allows("certs")).isFalse();
        assertThat(allows("src")).as("another folder").isTrue();
        TextFiles.write(env.root.resolve(".gitignore"), ".aisdlc/local/\n*.pem\n");
        assertThat(allows(".")).isTrue();
        assertThat(allows("certs/server.pem")).as("the file itself still asks").isFalse();
    }

    @Test
    void askMeansEveryReadAsks() {
        assertThat(rule("ask", List.of()).allows(env.root, "src/main/java/App.java")).isFalse();
        assertThat(rule("perhaps", List.of()).allows(env.root, "src/main/java/App.java")).isFalse();
        assertThat(ReadRule.ASK.allows(env.root, "src")).isFalse();
    }

    @Test
    void thePlatformsOwnSettingsAllowReadsAndNameTheUsualSecrets() {
        Path platform = Path.of("..", "platform", "platform.yaml");
        ReadRule real = ReadRule.of(Config.of(Json.readYamlMap(platform), Map.of(), Map.of()), env.git);
        assertThat(real.allows(env.root, "src/main/java/App.java")).isTrue();
        assertThat(real.allows(env.root, ".aisdlc/local/briefs/0123456789abcdef.md")).isTrue();
        for (String p : List.of(".env", ".env.local", "id_rsa", "keystore.jks", "client.p12", ".npmrc", "k8s/db-secret.yaml",
                "gcp-credentials.json", "deploy/secrets/token.txt", ".git/config")) {
            assertThat(real.allows(env.root, p)).as(p).isFalse();
        }
    }
}
