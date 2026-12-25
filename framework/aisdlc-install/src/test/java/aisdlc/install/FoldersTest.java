package aisdlc.install;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.AisdlcException;
import aisdlc.core.InstallInfo;
import aisdlc.core.UserHome;
import aisdlc.install.DoctorCheck.Status;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The folders a developer may move off a full drive (D-090): {@code setup --user-home}, {@code --clone-dir}, doctor's lines. */
class FoldersTest {

    private static final long GB = 1L << 30;

    private static SetupService.Options options(Sandbox sb, Sandbox.Kit kit, String version, boolean keepUserHome, String cloneDir) {
        return new SetupService.Options("x", kit.url(), sb.dist(version), false, keepUserHome, cloneDir);
    }

    private static InstallEnvironment env(Sandbox sb, DiskSpace space) {
        return new InstallEnvironment(sb.userHome(), sb.profile, sb.runner, sb.userEnv, sb.clock, sb.envMap::get,
                List.of("copilot"), l -> ProtocolPing.Result.ok(3), List::of, 21, sb.work, new PrintWriter(sb.output, true), space);
    }

    // ---- setup --user-home ----

    @Test
    void aNamedUserHomeIsStoredAndAnEarlierInstallComesAlong(@TempDir Path tmp) throws IOException {
        Sandbox sb = new Sandbox(tmp);
        Sandbox.Kit kit = sb.kit("v1.0.0");
        // an install in the standard folder, %LOCALAPPDATA%\aisdlc, with its bin on the user Path
        Path local = tmp.resolve("local");
        UserHome earlier = UserHome.of(local.resolve("aisdlc"));
        FakeRunner.touch(earlier.installJson(), "{}\n");
        FakeRunner.touch(earlier.reposJson(), "{ \"repos\": [ { \"path\": \"D:\\\\svc\" } ] }\n");
        FakeRunner.touch(earlier.platformLocalYaml(), "guards:\n  form: java\n");
        sb.envMap.put("LOCALAPPDATA", local.toString());
        sb.userEnv.set("Path", "C:\\Windows;" + earlier.binDir() + ";C:\\tools");

        new SetupService(sb.env()).run(options(sb, kit, "9.9.9", true, null));

        // the variable, and the Path: the new bin in, the earlier one out, the rest as it was
        assertThat(sb.userEnv.get("AISDLC_USER_HOME")).isEqualTo(sb.userHomeDir.toString());
        assertThat(sb.userEnv.get("Path")).isEqualTo("C:\\Windows;C:\\tools;" + sb.userHomeDir.resolve("bin"));
        // what the earlier install knew: the repos and the probe's findings
        assertThat(Files.readString(sb.userHome().reposJson())).contains("D:\\\\svc");
        assertThat(Files.readString(sb.userHome().platformLocalYaml())).contains("form: java");
        // the earlier folder is left alone, and the developer is told why
        assertThat(earlier.installJson()).isRegularFile();
        assertThat(sb.said()).contains("AISDLC_USER_HOME=" + sb.userHomeDir + " set in the user environment")
                .contains("taken off the user Path").contains("is not used any more").contains("Keep it while a feature");
        // the command files name their own folder when the variable is not set
        assertThat(Files.readString(sb.userHomeDir.resolve("bin").resolve("aisdlc.cmd"))).contains(CmdFiles.USER_HOME_LINE);
        assertThat(Files.readString(sb.userHomeDir.resolve("bin").resolve("aisdlc-ui.cmd"))).contains(CmdFiles.USER_HOME_LINE);
    }

    @Test
    void theInstalledVersionOfTheEarlierFolderComesAlongWhenNoNewOneIsGiven(@TempDir Path tmp) throws IOException {
        // found in review: without --from, the version stayed in the earlier folder and the command files pointed at it
        Sandbox sb = new Sandbox(tmp);
        Sandbox.Kit kit = sb.kit("v1.0.0");
        UserHome earlier = UserHome.of(tmp.resolve("old"));
        Path image = earlier.root().resolve("7.7.7");
        Sandbox.copy(Sandbox.PLATFORM, image);
        FakeRunner.touch(image.resolve("bin").resolve("aisdlc.jar"), "tool-jar-7.7.7");
        FakeRunner.touch(earlier.installJson(), "{}\n");
        sb.userEnv.set("AISDLC_USER_HOME", earlier.root().toString());
        sb.envMap.put("AISDLC_HOME", image.toString());

        new SetupService(sb.env()).run(new SetupService.Options("x", kit.url(), null, false, true, null));

        Path moved = sb.userHomeDir.resolve("7.7.7");
        assertThat(moved.resolve("platform.yaml")).isRegularFile();
        assertThat(Files.readString(moved.resolve("bin").resolve("aisdlc.jar"))).isEqualTo("tool-jar-7.7.7");
        assertThat(Files.readString(sb.userHomeDir.resolve("bin").resolve("aisdlc.cmd"))).contains("AISDLC_HOME=" + moved + "\"")
                .doesNotContain(earlier.root().toString());
        assertThat(InstallInfo.read(sb.userHome()).platformHomePath()).isEqualTo(moved);
        assertThat(sb.said()).contains("version 7.7.7 copied from the earlier folder");
        // the earlier folder still has its own
        assertThat(image.resolve("platform.yaml")).isRegularFile();
    }

    @Test
    void aSecondSetupInTheSameNamedFolderChangesNothingMore(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        Sandbox.Kit kit = sb.kit("v1.0.0");
        new SetupService(sb.env()).run(options(sb, kit, "9.9.9", true, null));
        List<String> first = sb.userEnv.writes();

        new SetupService(sb.env()).run(options(sb, kit, "9.9.9", true, null));

        assertThat(sb.userEnv.writes()).isEqualTo(first);
        assertThat(sb.said()).contains("AISDLC_USER_HOME=" + sb.userHomeDir + " is set already");
    }

    @Test
    void whatTheNewFolderHasAlreadyIsNotOverwritten(@TempDir Path tmp) throws IOException {
        Sandbox sb = new Sandbox(tmp);
        Sandbox.Kit kit = sb.kit("v1.0.0");
        UserHome earlier = UserHome.of(tmp.resolve("old"));
        FakeRunner.touch(earlier.installJson(), "{}\n");
        FakeRunner.touch(earlier.reposJson(), "{ \"repos\": [ { \"path\": \"D:\\\\old\" } ] }\n");
        sb.userEnv.set("AISDLC_USER_HOME", earlier.root().toString());
        FakeRunner.touch(sb.userHome().reposJson(), "{ \"repos\": [ { \"path\": \"D:\\\\new\" } ] }\n");

        new SetupService(sb.env()).run(options(sb, kit, "9.9.9", true, null));

        assertThat(Files.readString(sb.userHome().reposJson())).contains("D:\\\\new").doesNotContain("D:\\\\old");
        assertThat(sb.userEnv.get("AISDLC_USER_HOME")).isEqualTo(sb.userHomeDir.toString());
    }

    // ---- setup --clone-dir ----

    @Test
    void theFolderForClonesIsWrittenKeptAndTakenAway(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        Sandbox.Kit kit = sb.kit("v1.0.0");
        Path clones = tmp.resolve("clones");

        new SetupService(sb.env()).run(options(sb, kit, "9.9.9", false, clones.toString()));
        assertThat(InstallInfo.read(sb.userHome()).cloneDirPath()).isEqualTo(clones);
        assertThat(sb.said()).contains("clones of other repos go to " + clones);

        // a setup that does not name it keeps it
        new SetupService(sb.env()).run(options(sb, kit, "9.9.9", false, null));
        assertThat(InstallInfo.read(sb.userHome()).cloneDirPath()).isEqualTo(clones);

        // the word takes it away
        new SetupService(sb.env()).run(options(sb, kit, "9.9.9", false, "beside"));
        assertThat(InstallInfo.read(sb.userHome()).cloneDir).isNull();
        assertThat(sb.said()).contains("clones of other repos go beside each repo");
        // no variable is written for it
        assertThat(sb.userEnv.writes()).containsExactly("Path", "COPILOT_AUTO_UPDATE");
    }

    @Test
    void aFolderForClonesThatIsNotAFullPathStopsSetupBeforeAnythingChanges(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        Sandbox.Kit kit = sb.kit("v1.0.0");

        assertThatThrownBy(() -> new SetupService(sb.env()).run(options(sb, kit, "9.9.9", false, "clones")))
                .isInstanceOf(AisdlcException.class).hasMessageContaining("--clone-dir takes a full path");
        assertThat(sb.userEnv.writes()).isEmpty();
        assertThat(sb.userHome().installJson()).doesNotExist();
    }

    @Test
    void anUpdateKeepsTheFolderForClones(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        Sandbox.Kit kit = sb.kit("v1.0.0");
        Path clones = tmp.resolve("clones");
        new SetupService(sb.env()).run(options(sb, kit, "1.0.0", false, clones.toString()));

        new UpdateService(sb.env()).run(new UpdateService.Options(null, sb.dist("2.0.0")));

        InstallInfo after = InstallInfo.read(sb.userHome());
        assertThat(after.version).isEqualTo("2.0.0");
        assertThat(after.cloneDirPath()).isEqualTo(clones);
    }

    // ---- the user Path ----

    @Test
    void anEntryIsTakenOffThePathWhateverItsCaseOrItsLastSeparator() {
        MemoryUserEnvironment env = new MemoryUserEnvironment(Map.of("Path", "C:\\a;c:\\OLD\\bin\\;\"C:\\old\\bin\";C:\\b"));

        assertThat(UserPath.remove(env, Path.of("C:\\old\\bin"))).isTrue();
        assertThat(env.get("Path")).isEqualTo("C:\\a;C:\\b");
        assertThat(UserPath.remove(env, Path.of("C:\\old\\bin"))).isFalse();
        assertThat(env.writes()).containsExactly("Path");
    }

    // ---- doctor's folder lines ----

    @Test
    void doctorShowsEachFolderWithTheRoomLeft(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        sb.healthy();
        sb.envMap.put("TEMP", tmp.resolve("temp").toString());

        List<DoctorCheck> checks = new FolderChecks(env(sb, folder -> 50 * GB), InstallInfo.read(sb.userHome())).run();

        assertThat(checks).extracting(DoctorCheck::id).containsExactly("folder-home", "folder-clones", "folder-maven", "folder-temp");
        assertThat(checks.get(0).status()).isEqualTo(Status.OK);
        assertThat(checks.get(0).detail()).startsWith(sb.userHomeDir.toString()).contains("50.0 GB free on");
        // no folder for clones was chosen: a line that says where they go and how to choose
        assertThat(checks.get(1).status()).isEqualTo(Status.INFO);
        assertThat(checks.get(1).detail()).contains("beside each repo").contains("--clone-dir");
        assertThat(checks.get(2).detail()).startsWith(sb.profile.resolve(".m2").resolve("repository").toString());
        assertThat(checks.get(3).detail()).startsWith(tmp.resolve("temp").toString());
    }

    @Test
    void aDriveWithLittleRoomWarnsAndSaysHowToMoveTheFolder(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        sb.healthy();
        InstallInfo record = InstallInfo.read(sb.userHome());
        record.cloneDir = tmp.resolve("clones").toString();

        List<DoctorCheck> checks = new FolderChecks(env(sb, folder -> 300L << 20), record).run();

        assertThat(checks).allSatisfy(c -> assertThat(c.status()).isEqualTo(Status.WARN));
        assertThat(checks.get(0).detail()).contains("0.3 GB free").contains("aisdlc setup --team x --user-home");
        assertThat(checks.get(1).detail()).startsWith(tmp.resolve("clones").toString()).contains("--clone-dir");
        assertThat(checks.get(2).detail()).contains("<localRepository>");
        assertThat(checks.get(3).detail()).contains("TEMP and TMP");
        // a warning, never a failure: doctor still passes
        assertThat(new DoctorReport(checks).exitCode()).isEqualTo(0);
    }

    @Test
    void withoutALookAtTheDrivesDoctorShowsTheFoldersAndWarnsAboutNone(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        sb.healthy();

        DoctorReport r = new Doctor(sb.env()).run();

        assertThat(r.check("folder-home").status()).isEqualTo(Status.INFO);
        assertThat(r.check("folder-home").detail()).isEqualTo(sb.userHomeDir.toString());
        assertThat(r.check("folder-temp")).isNotNull();
    }

    @Test
    void mavensLocalRepositoryIsReadFromTheSettings(@TempDir Path tmp) {
        Path profile = tmp.resolve("profile");
        Path settings = profile.resolve(".m2").resolve("settings.xml");
        Path named = tmp.resolve("m2repo");

        assertThat(FolderChecks.mavenRepository(settings, profile)).isEqualTo(profile.resolve(".m2").resolve("repository"));

        FakeRunner.touch(settings, "<settings><localRepository>" + named + "</localRepository></settings>");
        assertThat(FolderChecks.mavenRepository(settings, profile)).isEqualTo(named);

        FakeRunner.touch(settings, "<settings><localRepository>${user.home}/repo</localRepository></settings>");
        assertThat(FolderChecks.mavenRepository(settings, profile)).isEqualTo(profile.resolve("repo"));

        FakeRunner.touch(settings, "<settings><localRepository>");
        assertThat(FolderChecks.mavenRepository(settings, profile)).isEqualTo(profile.resolve(".m2").resolve("repository"));
    }

    @Test
    void theRealDrivesAnswerForAFolderThatDoesNotExistYet(@TempDir Path tmp) {
        assertThat(DiskSpace.system().usable(tmp.resolve("not").resolve("made").resolve("yet"))).isGreaterThan(0);
        assertThat(DiskSpace.UNKNOWN.usable(tmp)).isEqualTo(-1);
    }
}
