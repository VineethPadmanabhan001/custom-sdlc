package aisdlc.install;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.InstallInfo;
import aisdlc.core.Json;
import aisdlc.install.DoctorCheck.Status;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** WP24: each doctor check, with fakes. */
class DoctorTest {

    private static DoctorReport run(Sandbox sb) {
        return new Doctor(sb.env()).run();
    }

    private static Status status(DoctorReport r, String id) {
        DoctorCheck c = r.check(id);
        assertThat(c).as("check " + id).isNotNull();
        return c.status();
    }

    @Test
    void aHealthyInstallPassesEveryCheck(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        sb.healthy();

        DoctorReport r = run(sb);

        assertThat(r.failed()).as(r.text()).isFalse();
        assertThat(r.exitCode()).isEqualTo(0);
        for (String id : List.of("java", "copilot", "copilot-protocol", "versions", "path-env", "platform-home", "stable-jar",
                "team-kit", "plugins", "auto-update", "maven-mirror", "config", "guards")) {
            assertThat(status(r, id)).as(id + "\n" + r.text()).isEqualTo(Status.OK);
        }
        assertThat(r.check("plugin-deprecation")).isNull();
        assertThat(r.text()).contains("OK    java").contains("doctor: OK - 0 failure(s), 0 warning(s)");
    }

    @Test
    void javaForTheJarMustBe17OrLater(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        sb.healthy();
        sb.javaFeature = 11;

        DoctorReport r = run(sb);

        assertThat(status(r, "java")).isEqualTo(Status.FAIL);
        assertThat(r.exitCode()).isEqualTo(1);
    }

    @Test
    void theServiceJdkIsCheckedThroughTheWrapperInARepo(@TempDir Path tmp) throws IOException {
        Sandbox sb = new Sandbox(tmp);
        sb.healthy();
        Files.createDirectories(sb.work.resolve(".git"));
        FakeRunner.touch(sb.work.resolve("mvnw.cmd"), "");

        assertThat(status(run(sb), "service-jdk")).isEqualTo(Status.OK);
        assertThat(sb.runner.otherCalls.get(0)).contains("-v");

        sb.runner.wrapperOutput = "Apache Maven 3.9.9\nJava version: 21.0.4, vendor: Test\n";
        DoctorCheck wrong = run(sb).check("service-jdk");
        assertThat(wrong.status()).isEqualTo(Status.FAIL);
        assertThat(wrong.detail()).contains("Java 21").contains("not 25");

        sb.runner.wrapperExit = 1;
        assertThat(status(run(sb), "service-jdk")).isEqualTo(Status.FAIL);
    }

    @Test
    void buildJavaHomeReachesTheWrapper(@TempDir Path tmp) throws IOException {
        Sandbox sb = new Sandbox(tmp);
        Path home = sb.healthy();
        Files.createDirectories(sb.work.resolve(".git"));
        FakeRunner.touch(sb.work.resolve("mvnw.cmd"), "");
        FakeRunner.touch(home.resolve("platform.yaml"),
                Files.readString(home.resolve("platform.yaml")).replace("javaHome: \"\"", "javaHome: \"C:/jdk25\""));

        run(sb);

        assertThat(sb.runner.wrapperEnv).containsEntry("JAVA_HOME", "C:/jdk25");
    }

    @Test
    void outsideARepoTheServiceJdkIsInfoNotFailure(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        sb.healthy();

        DoctorCheck c = run(sb).check("service-jdk");

        assertThat(c.status()).isEqualTo(Status.INFO);
        assertThat(c.detail()).contains("not in a repo");
    }

    @Test
    void aMissingCopilotCliFails(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        sb.healthy();
        InstallEnvironment env = new InstallEnvironment(sb.userHome(), sb.profile, sb.runner, sb.userEnv, sb.clock, sb.envMap::get,
                null, l -> ProtocolPing.Result.ok(3), List::of, 17, sb.work, new java.io.PrintWriter(sb.output));

        DoctorReport r = new Doctor(env).run();

        assertThat(status(r, "copilot")).isEqualTo(Status.FAIL);
        assertThat(status(r, "plugins")).isEqualTo(Status.WARN);
    }

    @Test
    void aCliThatGivesNoVersionFails(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        sb.healthy();
        sb.runner.versionOutput = "nonsense";

        assertThat(status(run(sb), "copilot")).isEqualTo(Status.FAIL);
    }

    @Test
    void aCliVersionThatWasNotTestedWarns(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        sb.healthy();
        sb.runner.versionOutput = "GitHub Copilot CLI 1.0.97.";

        DoctorCheck c = run(sb).check("versions");

        assertThat(c.status()).isEqualTo(Status.WARN);
        assertThat(c.detail()).contains("1.0.97").contains("1.0.96");
    }

    @Test
    void anInstalledVersionThatDiffersFromThePlatformReleaseWarns(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        sb.healthy();
        InstallInfo r = InstallInfo.read(sb.userHome().installJson());
        r.version = "0.0.9";
        r.write(sb.userHome().installJson());

        DoctorCheck c = run(sb).check("versions");

        assertThat(c.status()).isEqualTo(Status.WARN);
        assertThat(c.detail()).contains("0.0.9").contains(Sandbox.RELEASE);
    }

    @Test
    void aSnapshotInstallMatchesItsRelease(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        sb.healthy();
        InstallInfo r = InstallInfo.read(sb.userHome().installJson());
        r.version = Sandbox.RELEASE + "-SNAPSHOT";
        r.write(sb.userHome().installJson());

        assertThat(status(run(sb), "versions")).isEqualTo(Status.OK);
    }

    @Test
    void theProtocolIsComparedWithTheSdkRanges(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        sb.healthy();

        sb.ping = l -> ProtocolPing.Result.ok(3);
        DoctorCheck legacy = run(sb).check("copilot-protocol");
        assertThat(legacy.status()).isEqualTo(Status.OK);
        assertThat(legacy.detail()).contains("protocol 3").contains("legacy");

        sb.ping = l -> ProtocolPing.Result.ok(4);
        assertThat(run(sb).check("copilot-protocol").detail()).contains("current SDK");

        sb.ping = l -> ProtocolPing.Result.ok(7);
        DoctorCheck outside = run(sb).check("copilot-protocol");
        assertThat(outside.status()).isEqualTo(Status.WARN);
        assertThat(outside.detail()).contains("outside the SDK ranges");

        sb.ping = l -> ProtocolPing.Result.failed("the CLI closed the stream");
        assertThat(run(sb).check("copilot-protocol").status()).isEqualTo(Status.WARN);
    }

    @Test
    void thePingStartsTheCliThatTheVersionCheckUsed(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        sb.healthy();
        List<List<String>> launched = new java.util.ArrayList<>();
        sb.ping = l -> {
            launched.add(l);
            return ProtocolPing.Result.ok(3);
        };

        run(sb);

        assertThat(launched).containsExactly(List.of("copilot"));
    }

    @Test
    void thePathChecksFailWhenSetupIsMissing(@TempDir Path tmp) throws IOException {
        Sandbox sb = new Sandbox(tmp);
        sb.healthy();
        sb.userEnv.set("Path", "C:\\Windows");
        Files.delete(sb.userHomeDir.resolve("bin").resolve("aisdlc.jar"));
        Files.delete(sb.profile.resolve(".aisdlc").resolve("teams").resolve("x").resolve("team.yaml"));
        sb.envMap.remove("AISDLC_HOME");

        DoctorReport r = run(sb);

        assertThat(status(r, "path-env")).isEqualTo(Status.FAIL);
        assertThat(status(r, "stable-jar")).isEqualTo(Status.FAIL);
        assertThat(status(r, "team-kit")).isEqualTo(Status.FAIL);
        assertThat(status(r, "platform-home")).isEqualTo(Status.FAIL);
        assertThat(r.exitCode()).isEqualTo(1);
    }

    @Test
    void thePathMatchesWithoutCaseOrATrailingSeparator(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        sb.healthy();
        sb.userEnv.set("Path", "C:\\Windows;" + sb.userHomeDir.resolve("bin").toString().toUpperCase() + "\\");

        assertThat(status(run(sb), "path-env")).isEqualTo(Status.OK);
    }

    @Test
    void withoutATeamKitThatCheckIsInfo(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        sb.healthy();
        sb.envMap.remove("AISDLC_TEAM_DIR");
        InstallInfo r = InstallInfo.read(sb.userHome().installJson());
        r.team = null;
        r.write(sb.userHome().installJson());

        assertThat(status(run(sb), "team-kit")).isEqualTo(Status.INFO);
    }

    @Test
    void aPluginThatIsNotListedFails(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        sb.healthy();
        sb.runner.installed.remove("team-x");

        DoctorCheck c = run(sb).check("plugins");

        assertThat(c.status()).isEqualTo(Status.FAIL);
        assertThat(c.detail()).contains("team-x");
    }

    @Test
    void aPluginNamedLikeOursButLongerDoesNotCount(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        sb.healthy();
        sb.runner.installed.remove("aisdlc");
        sb.runner.installed.add("aisdlc-spike");

        assertThat(status(run(sb), "plugins")).isEqualTo(Status.FAIL);
    }

    @Test
    void aPluginLoadedByDirectorySettingsWarns(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        sb.healthy();
        InstallInfo r = InstallInfo.read(sb.userHome().installJson());
        r.plugin("aisdlc").mode = InstallInfo.MODE_DIRECTORY_SETTINGS;
        r.write(sb.userHome().installJson());
        sb.runner.installed.remove("aisdlc");

        DoctorCheck c = run(sb).check("plugins");

        assertThat(c.status()).isEqualTo(Status.WARN);
        assertThat(c.detail()).contains("directory-settings");
    }

    @Test
    void theDeprecationWarningIsReportedWhenTheCliPrintsItInPluginList(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        sb.healthy();
        sb.runner.listExtra = "Warning: Direct plugin installs (repos, URLs, local paths) are deprecated."
                + " Only plugin@marketplace installs will be supported in a future release.\n";

        DoctorCheck c = run(sb).check("plugin-deprecation");

        assertThat(c.status()).isEqualTo(Status.WARN);
        assertThat(c.detail()).contains("Direct plugin installs").contains("deprecated");
        assertThat(c.title()).contains("Q-042");
    }

    @Test
    void theDeprecationWarningRecordedBySetupIsReportedToo(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        sb.healthy();
        InstallInfo r = InstallInfo.read(sb.userHome().installJson());
        r.plugin("aisdlc").deprecated = "Direct plugin installs (repos, URLs, local paths) are deprecated.";
        r.write(sb.userHome().installJson());

        assertThat(run(sb).check("plugin-deprecation").status()).isEqualTo(Status.WARN);
    }

    @Test
    void aFailingPluginListFails(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        sb.healthy();
        InstallEnvironment env = sb.env();
        InstallEnvironment broken = new InstallEnvironment(env.userHome(), env.userProfile(),
                req -> req.command().contains("list") ? aisdlc.core.ProcessRunner.Result.of(1, "boom") : sb.runner.run(req),
                env.userEnv(), env.clock(), env.env(), env.copilotLaunch(), env.ping(), env.processes(), 17, env.workDir(), env.out());

        assertThat(new Doctor(broken).run().check("plugins").status()).isEqualTo(Status.FAIL);
    }

    @Test
    void autoUpdateMustBeOffInTheUserEnvironment(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        sb.healthy();
        sb.userEnv.set("COPILOT_AUTO_UPDATE", "true");
        assertThat(status(run(sb), "auto-update")).isEqualTo(Status.FAIL);

        sb.userEnv.set("COPILOT_AUTO_UPDATE", null);
        assertThat(run(sb).check("auto-update").detail()).contains("not set");

        sb.userEnv.set("COPILOT_AUTO_UPDATE", "FALSE");
        assertThat(status(run(sb), "auto-update")).isEqualTo(Status.OK);
    }

    @Test
    void theMavenMirrorNeedsMirrorOfStar(@TempDir Path tmp) throws IOException {
        Sandbox sb = new Sandbox(tmp);
        sb.healthy();
        Path settings = sb.profile.resolve(".m2").resolve("settings.xml");

        Files.writeString(settings, "<settings><mirrors><mirror><id>m</id><mirrorOf>central</mirrorOf></mirror></mirrors></settings>");
        DoctorCheck onlyCentral = run(sb).check("maven-mirror");
        assertThat(onlyCentral.status()).isEqualTo(Status.WARN);
        assertThat(onlyCentral.detail()).contains("no mirror with mirrorOf *");

        Files.delete(settings);
        assertThat(run(sb).check("maven-mirror").detail()).contains("no settings.xml found");

        // the Maven home's own settings count too, when it is found
        Path mavenHome = tmp.resolve("maven");
        FakeRunner.touch(mavenHome.resolve("conf").resolve("settings.xml"),
                "<settings><mirrors><mirror><mirrorOf> * </mirrorOf></mirror></mirrors></settings>");
        sb.envMap.put("MAVEN_HOME", mavenHome.toString());
        DoctorCheck viaHome = run(sb).check("maven-mirror");
        assertThat(viaHome.status()).isEqualTo(Status.OK);
        assertThat(viaHome.detail()).contains("conf");
    }

    @Test
    void theMavenHomeThatTheWrapperReportsIsUsed(@TempDir Path tmp) throws IOException {
        Sandbox sb = new Sandbox(tmp);
        sb.healthy();
        Files.delete(sb.profile.resolve(".m2").resolve("settings.xml"));
        Files.createDirectories(sb.work.resolve(".git"));
        FakeRunner.touch(sb.work.resolve("mvnw.cmd"), "");
        Path mavenHome = tmp.resolve("mh");
        FakeRunner.touch(mavenHome.resolve("conf").resolve("settings.xml"),
                "<settings><mirrors><mirror><mirrorOf>*</mirrorOf></mirror></mirrors></settings>");
        sb.runner.wrapperOutput = "Maven home: " + mavenHome + "\nJava version: 25.0.1, vendor: X\n";

        assertThat(run(sb).check("maven-mirror").status()).isEqualTo(Status.OK);
    }

    @Test
    void configurationWarningsAreReported(@TempDir Path tmp) throws IOException {
        Sandbox sb = new Sandbox(tmp);
        sb.healthy();
        // contract.tests is platform-only (DD-22): in team.yaml it is dropped with a warning
        FakeRunner.touch(sb.profile.resolve(".aisdlc").resolve("teams").resolve("x").resolve("team.yaml"),
                "contract:\n  tests: \"off\"\n");

        DoctorCheck c = run(sb).check("config");

        assertThat(c.status()).isEqualTo(Status.WARN);
        assertThat(c.detail()).contains("contract.tests");
    }

    @Test
    void theJavaGuardFormNeedsJavaOnThePath(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        sb.healthy();
        assertThat(status(run(sb), "guards")).isEqualTo(Status.OK);

        sb.envMap.put("PATH", tmp.resolve("empty").toString());
        DoctorCheck c = run(sb).check("guards");
        assertThat(c.status()).isEqualTo(Status.FAIL);
        assertThat(c.detail()).contains("java is not on the PATH");
    }

    @Test
    void thePowershellGuardFormNeedsTheScript(@TempDir Path tmp) throws IOException {
        Sandbox sb = new Sandbox(tmp);
        Path home = sb.healthy();
        // the probe layer switches the form (O-10)
        FakeRunner.touch(sb.userHomeDir.resolve("platform.local.yaml"), "guards:\n  form: powershell\n");
        sb.envMap.put("PATH", "");

        DoctorCheck c = run(sb).check("guards");
        assertThat(c.title()).contains("powershell");
        assertThat(c.status()).isEqualTo(Status.OK);

        Files.delete(home.resolve("guards").resolve("guard.ps1"));
        assertThat(run(sb).check("guards").status()).isEqualTo(Status.FAIL);
    }

    @Test
    void theJsonFormHasEveryCheck(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        sb.healthy();
        sb.userEnv.set("COPILOT_AUTO_UPDATE", null);

        JsonNode j = Json.parse(Json.pretty(run(sb).toJson()));

        assertThat(j.get("ok").asBoolean()).isFalse();
        assertThat(j.get("checks").size()).isGreaterThan(10);
        assertThat(j.get("checks").get(0).get("id").asText()).isEqualTo("java");
        boolean found = false;
        for (JsonNode c : j.get("checks")) {
            if (c.get("id").asText().equals("auto-update")) {
                found = true;
                assertThat(c.get("status").asText()).isEqualTo("FAIL");
            }
        }
        assertThat(found).isTrue();
    }

    @Test
    void doctorChangesNothing(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        sb.healthy();
        int writes = sb.userEnv.writes().size();

        run(sb);

        assertThat(sb.userEnv.writes()).hasSize(writes);
        assertThat(sb.runner.pluginCalls()).isEmpty();
    }
}
