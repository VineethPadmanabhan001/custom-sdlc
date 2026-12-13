package aisdlc.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** {@code install.json} read from the user home (1c spec section 15), in 1b's file form (1b spec 6.10). */
class InstallInfoTest {

    @TempDir
    Path tmp;

    @Test
    void readsTheUserHomesFileWithItsTypedViews() throws Exception {
        UserHome home = UserHome.of(tmp.resolve("uh"));
        Files.createDirectories(home.root());
        Path jar = home.stableJar();
        Path platform = home.root().resolve("0.1.0");
        Path aisdlc = home.pluginDir("aisdlc");
        Path team = home.pluginDir("team-x");
        Path cli = tmp.resolve("bin").resolve("copilot.exe");
        Files.writeString(home.installJson(), "{ \"schema\": 1, \"version\": \"0.1.0\", \"platformHome\": " + q(platform)
                + ", \"jar\": " + q(jar) + ", \"installedAt\": \"2026-12-13T10:00:00Z\", \"source\": \"image\","
                + " \"team\": { \"name\": \"x\", \"plugin\": \"team-x\" },"
                + " \"plugins\": [ { \"name\": \"aisdlc\", \"folder\": " + q(aisdlc) + ", \"mode\": \"installed\" },"
                + " { \"name\": \"team-x\", \"folder\": " + q(team) + ", \"mode\": \"directory-settings\" },"
                + " { \"name\": \"no-folder\" } ],"
                + " \"copilot\": { \"path\": " + q(cli) + ", \"version\": \"1.0.96\" }, \"later\": \"ignored\" }");

        InstallInfo info = InstallInfo.read(home);

        assertThat(info).isNotNull();
        assertThat(info.version).isEqualTo("0.1.0");
        assertThat(info.stableJarPath()).isEqualTo(jar);
        assertThat(info.platformHomePath()).isEqualTo(platform);
        assertThat(info.pluginFolders()).containsExactly(aisdlc, team);
        assertThat(info.cliPath()).isEqualTo(cli);
        assertThat(info.plugin("team-x").mode).isEqualTo(InstallInfo.MODE_DIRECTORY_SETTINGS);
    }

    @Test
    void aMissingOrUnreadableFileGivesNull() throws Exception {
        UserHome home = UserHome.of(tmp.resolve("empty"));
        assertThat(InstallInfo.read(home)).isNull();
        Files.createDirectories(home.root());
        Files.writeString(home.installJson(), "{ not json");
        assertThat(InstallInfo.read(home)).isNull();
    }

    @Test
    void absentValuesGiveNullOrEmptyViews() throws Exception {
        UserHome home = UserHome.of(tmp.resolve("bare"));
        Files.createDirectories(home.root());
        Files.writeString(home.installJson(), "{ \"schema\": 1, \"jar\": \"  \" }");
        InstallInfo info = InstallInfo.read(home);
        assertThat(info.stableJarPath()).isNull();
        assertThat(info.platformHomePath()).isNull();
        assertThat(info.pluginFolders()).isEmpty();
        assertThat(info.cliPath()).isNull();
    }

    @Test
    void theTypedViewsAreNotWrittenToTheFile() throws Exception {
        InstallInfo info = new InstallInfo();
        info.version = "0.1.0";
        info.jar = tmp.resolve("aisdlc.jar").toString();
        Path file = tmp.resolve("install.json");
        info.write(file);
        String text = Files.readString(file);
        assertThat(text).doesNotContain("stableJarPath", "platformHomePath", "pluginFolders", "cliPath");
        assertThat(Json.readTree(file).fieldNames()).toIterable()
                .containsExactly("schema", "version", "platformHome", "jar", "installedAt", "source", "team", "plugins",
                        "copilot");
    }

    private static String q(Path p) {
        return Json.compact(p.toString());
    }
}
