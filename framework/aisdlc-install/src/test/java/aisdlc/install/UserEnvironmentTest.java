package aisdlc.install;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.AisdlcException;
import aisdlc.core.ProcessRunner;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** WP24: the user environment, its three forms, and the Path edit. The real registry is never touched. */
class UserEnvironmentTest {

    @Test
    void theSandboxFormWritesAJsonFileAndNothingElse(@TempDir Path tmp) throws Exception {
        FileUserEnvironment env = new FileUserEnvironment(tmp.resolve("user-env.json"));
        assertThat(env.get("Path")).isNull();

        env.set("Path", "C:\\a;C:\\b");
        env.set("COPILOT_AUTO_UPDATE", "false");

        assertThat(env.get("path")).isEqualTo("C:\\a;C:\\b");
        assertThat(env.get("COPILOT_AUTO_UPDATE")).isEqualTo("false");
        assertThat(Files.readString(tmp.resolve("user-env.json"))).contains("\"COPILOT_AUTO_UPDATE\": \"false\"");
        env.set("PATH", "C:\\c");
        assertThat(env.get("Path")).isEqualTo("C:\\c");
        env.set("Path", null);
        assertThat(env.get("Path")).isNull();
        assertThat(new FileUserEnvironment(tmp.resolve("user-env.json")).get("COPILOT_AUTO_UPDATE")).isEqualTo("false");
    }

    @Test
    void addingToThePathKeepsEverythingElse() {
        MemoryUserEnvironment env = new MemoryUserEnvironment(Map.of("Path", "C:\\Tools;%USERPROFILE%\\bin;"));

        assertThat(UserPath.add(env, Path.of("C:\\aisdlc\\bin"))).isTrue();
        assertThat(env.get("Path")).isEqualTo("C:\\Tools;%USERPROFILE%\\bin;C:\\aisdlc\\bin");
        assertThat(UserPath.add(env, Path.of("C:\\AISDLC\\bin"))).as("same entry, other case").isFalse();
        assertThat(env.writes()).hasSize(1);
    }

    @Test
    void addingToAnEmptyPathSetsIt() {
        MemoryUserEnvironment env = new MemoryUserEnvironment();

        assertThat(UserPath.add(env, Path.of("C:\\x\\bin"))).isTrue();
        assertThat(env.get("Path")).isEqualTo("C:\\x\\bin");
    }

    @Test
    void pathEntriesAreComparedWithoutQuotesSlashesOrASeparatorAtTheEnd() {
        assertThat(UserPath.contains("\"C:\\x\\bin\";D:\\y", "C:\\x\\bin")).isTrue();
        assertThat(UserPath.contains("C:/x/bin/", "C:\\x\\bin")).isTrue();
        assertThat(UserPath.contains("C:\\x\\bin2", "C:\\x\\bin")).isFalse();
        assertThat(UserPath.contains(null, "C:\\x")).isFalse();
    }

    /** Records the PowerShell commands the real form would run. */
    private static final class Recorder implements ProcessRunner {
        final List<Request> requests = new ArrayList<>();
        Result next = Result.success("");

        @Override
        public Result run(Request r) {
            requests.add(r);
            return next;
        }
    }

    @Test
    void theWindowsFormRunsInlinePowershellAndPassesNamesAndValuesInTheEnvironment() {
        Recorder rec = new Recorder();
        WindowsUserEnvironment env = new WindowsUserEnvironment(rec);

        env.set("COPILOT_AUTO_UPDATE", "false");

        ProcessRunner.Request r = rec.requests.get(0);
        assertThat(r.command().subList(0, 4)).containsExactly("powershell.exe", "-NoProfile", "-NonInteractive", "-Command");
        assertThat(r.command().get(4)).isEqualTo(WindowsUserEnvironment.writeScript())
                .contains("[Environment]::SetEnvironmentVariable($n, $v, 'User')");
        assertThat(r.env()).containsEntry("AISDLC_ENV_NAME", "COPILOT_AUTO_UPDATE").containsEntry("AISDLC_ENV_VALUE", "false");
        assertThat(r.command().get(4)).doesNotContain("COPILOT_AUTO_UPDATE").doesNotContain("false\"");
    }

    @Test
    void thePathWithPercentReferencesIsWrittenAsAnExpandableString() {
        assertThat(WindowsUserEnvironment.writeScript()).contains("ExpandString").contains("Contains('%')");
        assertThat(WindowsUserEnvironment.readScript()).contains("DoNotExpandEnvironmentNames");
    }

    @Test
    void theWindowsFormReadsTheStoredValueAndSeesAnUnsetVariable() {
        Recorder rec = new Recorder();
        WindowsUserEnvironment env = new WindowsUserEnvironment(rec);

        rec.next = ProcessRunner.Result.success("C:\\a;%USERPROFILE%\\b");
        assertThat(env.get("Path")).isEqualTo("C:\\a;%USERPROFILE%\\b");
        assertThat(rec.requests.get(0).env()).containsEntry("AISDLC_ENV_NAME", "Path");

        rec.next = ProcessRunner.Result.of(WindowsUserEnvironment.NOT_SET, "");
        assertThat(env.get("COPILOT_AUTO_UPDATE")).isNull();

        rec.next = ProcessRunner.Result.of(1, "", "boom");
        assertThatThrownBy(() -> env.get("Path")).isInstanceOf(AisdlcException.class).hasMessageContaining("boom");
    }

    @Test
    void aFailedWriteIsReported() {
        Recorder rec = new Recorder();
        rec.next = ProcessRunner.Result.of(1, "", "access denied");

        assertThatThrownBy(() -> new WindowsUserEnvironment(rec).set("Path", "x"))
                .isInstanceOf(AisdlcException.class).hasMessageContaining("access denied");
        rec.next = ProcessRunner.Result.notStarted("no powershell");
        assertThatThrownBy(() -> new WindowsUserEnvironment(rec).set("Path", "x")).hasMessageContaining("no powershell");
    }
}
