package aisdlc.install;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.AisdlcException;
import aisdlc.core.InstallInfo;
import aisdlc.core.ProcessRunner;
import aisdlc.core.UserHome;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** WP24: the small parts: versions, command files, the CLI wrapper, zips, the PATH lookup, the feed. */
class SmallPartsTest {

    @Test
    void theHighestReleaseTagWinsAndPreReleasesAreIgnored() {
        assertThat(SemVer.highestRelease(List.of("v1.0.0", "v1.10.0", "v1.9.9", "v2.0.0-rc1", "latest", "1.2")).get().tag())
                .isEqualTo("v1.10.0");
        assertThat(SemVer.highestRelease(List.of("v2.0.0-rc1", "nightly"))).isEmpty();
        assertThat(SemVer.highestRelease(List.of("1.2.3", "v1.2.3+build5")).get().major()).isEqualTo(1);
    }

    @Test
    void versionsOrderLikeSemanticVersions() {
        SemVer a = SemVer.parse("v1.0.0-alpha.1").get();
        SemVer b = SemVer.parse("v1.0.0-alpha.beta").get();
        SemVer c = SemVer.parse("v1.0.0-rc.1").get();
        SemVer d = SemVer.parse("v1.0.0").get();
        assertThat(a).isLessThan(b);
        assertThat(b).isLessThan(c);
        assertThat(c).isLessThan(d);
        assertThat(SemVer.parse("v1.0.1").get()).isGreaterThan(d);
        assertThat(SemVer.parse("not-a-version")).isEmpty();
    }

    @Test
    void aPercentInAPathIsEscapedInTheCommandFile() {
        String text = CmdFiles.aisdlcCmd(Path.of("C:\\100%\\home"), null);

        assertThat(text).isEqualTo("@echo off\nsetlocal\nset \"AISDLC_HOME=C:\\100%%\\home\"\n"
                + "if not defined AISDLC_USER_HOME set \"AISDLC_USER_HOME=%~dp0..\"\njava -jar \"%AISDLC_HOME%\\bin\\aisdlc.jar\" %* & call exit /b %%errorlevel%%\n");
    }

    @Test
    void commandFilesGetCrlf(@TempDir Path tmp) throws IOException {
        CmdFiles.write(tmp.resolve("x.cmd"), "a\nb\n");

        assertThat(Files.readAllBytes(tmp.resolve("x.cmd"))).isEqualTo("a\r\nb\r\n".getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void theDeprecationNoticeIsFoundInTheCliOutput() {
        String out = "Installing plugin...\nWarning: Direct plugin installs (repos, URLs, local paths) are deprecated."
                + " Only plugin@marketplace installs will be supported in a future release.\nDone.";

        assertThat(CopilotCli.deprecationWarning(out)).startsWith("Warning: Direct plugin installs").contains("future release");
        assertThat(CopilotCli.deprecationWarning("Plugin installed.")).isNull();
        assertThat(CopilotCli.deprecationWarning(null)).isNull();
    }

    @Test
    void pluginNamesMatchAsWholeWords() {
        assertThat(CopilotCli.lists("  aisdlc (direct)\n  team-x (direct)", "aisdlc")).isTrue();
        assertThat(CopilotCli.lists("  aisdlc-spike", "aisdlc")).isFalse();
        assertThat(CopilotCli.lists("  my-aisdlc", "aisdlc")).isFalse();
        assertThat(CopilotCli.lists("", "aisdlc")).isFalse();
    }

    @Test
    void everyCliCallNamesNoAutoUpdate() {
        List<List<String>> seen = new ArrayList<>();
        CopilotCli cli = new CopilotCli(r -> {
            seen.add(r.command());
            return ProcessRunner.Result.success("GitHub Copilot CLI 1.0.96.");
        }, List.of("cmd.exe", "/c", "C:\\x\\copilot.cmd"));

        assertThat(cli.version()).contains("1.0.96");
        cli.pluginInstall(Path.of("C:\\p\\aisdlc"));
        cli.pluginUninstall("aisdlc");
        cli.pluginList();

        assertThat(seen).allSatisfy(c -> assertThat(c.subList(0, 4)).containsExactly("cmd.exe", "/c", "C:\\x\\copilot.cmd", "--no-auto-update"));
        assertThat(seen.get(1).subList(4, 7)).containsExactly("plugin", "install", "C:\\p\\aisdlc");
    }

    @Test
    void aScriptCliIsStartedThroughCmd() {
        assertThat(Executables.launch(Path.of("C:\\x\\copilot.cmd"))).containsExactly("cmd.exe", "/c", "C:\\x\\copilot.cmd");
        assertThat(Executables.launch(Path.of("C:\\x\\copilot.exe"))).containsExactly("C:\\x\\copilot.exe");
    }

    @Test
    void theExecutableLookupPrefersAProgramOverAScriptOnWindows(@TempDir Path tmp) throws IOException {
        Path a = Files.createDirectories(tmp.resolve("a"));
        Path b = Files.createDirectories(tmp.resolve("b"));
        Files.writeString(a.resolve("copilot.cmd"), "");
        Files.writeString(b.resolve("copilot.exe"), "");
        Files.writeString(b.resolve("copilot"), "");

        assertThat(Executables.find("copilot", a + ";" + b, true)).isEqualTo(a.resolve("copilot.cmd"));
        assertThat(Executables.find("copilot", b.toString(), true)).isEqualTo(b.resolve("copilot.exe"));
        assertThat(Executables.find("copilot", tmp.resolve("none").toString(), true)).isNull();
        assertThat(Executables.find("copilot", null, true)).isNull();
    }

    @Test
    void aZipEntryThatLeavesItsFolderIsRefused(@TempDir Path tmp) throws IOException {
        Path zip = tmp.resolve("evil.zip");
        try (ZipOutputStream z = new ZipOutputStream(Files.newOutputStream(zip))) {
            z.putNextEntry(new ZipEntry("../escaped.txt"));
            z.write(1);
            z.closeEntry();
        }

        assertThatThrownBy(() -> VersionSource.unzip(zip, tmp.resolve("out")))
                .isInstanceOf(AisdlcException.class).hasMessageContaining("outside its folder");
        assertThat(tmp.resolve("escaped.txt")).doesNotExist();
    }

    @Test
    void aFolderWithNoOrManyPlatformZipsIsRefused(@TempDir Path tmp) throws IOException {
        UserHome home = UserHome.of(tmp.resolve("uh"));
        Path dist = Files.createDirectories(tmp.resolve("dist"));
        assertThatThrownBy(() -> VersionSource.unpack(dist, home, "from")).hasMessageContaining("no aisdlc-platform");
        Files.writeString(dist.resolve("aisdlc-platform-1.0.0.zip"), "x");
        Files.writeString(dist.resolve("aisdlc-platform-2.0.0.zip"), "x");
        assertThatThrownBy(() -> VersionSource.unpack(dist, home, "from")).hasMessageContaining("more than one");
        assertThatThrownBy(() -> VersionSource.unpack(tmp.resolve("missing"), home, "from")).hasMessageContaining("folder not found");
    }

    @Test
    void aMissingJarIsReported(@TempDir Path tmp) throws IOException {
        Sandbox sb = new Sandbox(tmp);
        Path dist = sb.dist("1.0.0");
        Files.delete(dist.resolve("aisdlc-1.0.0.jar"));

        assertThatThrownBy(() -> VersionSource.unpack(dist, sb.userHome(), "from")).hasMessageContaining("aisdlc-1.0.0.jar");
    }

    @Test
    void aVersionThatIsNotAFolderNameIsRefused(@TempDir Path tmp) throws IOException {
        Path dist = Files.createDirectories(tmp.resolve("dist"));
        Files.writeString(dist.resolve("aisdlc-platform-a b.zip"), "x");

        assertThatThrownBy(() -> VersionSource.unpack(dist, UserHome.of(tmp.resolve("uh")), "from"))
                .isInstanceOf(AisdlcException.class);
    }

    @Test
    void theFeedNeedsMaven(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);

        assertThatThrownBy(() -> MavenFeed.forEnvironment(sb.env())).hasMessageContaining("Maven (mvn) was not found");
    }

    @Test
    void theProcessListerSpotsCopilotPrograms() {
        assertThat(ProcessLister.isCopilot("copilot.exe")).isTrue();
        assertThat(ProcessLister.isCopilot("Copilot")).isTrue();
        assertThat(ProcessLister.isCopilot("copilot-language-server.exe")).isFalse();
        assertThat(ProcessLister.isCopilot("")).isFalse();
    }

    @Test
    void theInstallRecordRoundTrips(@TempDir Path tmp) {
        InstallInfo r = new InstallInfo();
        r.version = "1.2.3";
        InstallInfo.Plugin p = new InstallInfo.Plugin();
        p.name = "aisdlc";
        p.mode = "installed";
        r.putPlugin(p);
        InstallInfo.Plugin q = new InstallInfo.Plugin();
        q.name = "aisdlc";
        q.mode = "directory-settings";
        r.putPlugin(q);
        r.write(tmp.resolve("install.json"));

        InstallInfo back = InstallInfo.read(tmp.resolve("install.json"));

        assertThat(back.plugins).hasSize(1);
        assertThat(back.plugin("aisdlc").mode).isEqualTo("directory-settings");
        assertThat(InstallInfo.read(tmp.resolve("none.json"))).isNull();
    }
}
