package aisdlc.ui;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.Ids;
import aisdlc.core.Json;
import aisdlc.core.UserHome;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** O-74 and section 3: repos.json plus the launch repo; IDs, never paths, in URLs. */
class RepoRegistryTest {

    @TempDir
    Path dir;

    private Path repo(String name, boolean started) throws Exception {
        Path p = Files.createDirectories(dir.resolve(name));
        if (started) {
            Files.createDirectories(p.resolve(".aisdlc"));
        }
        return p;
    }

    private void list(UserHome home, Path... repos) {
        List<Map<String, Object>> entries = java.util.Arrays.stream(repos)
                .map(r -> Map.<String, Object>of("path", r.toString(), "addedAt", "2026-12-13T10:00:00Z")).toList();
        Json.write(home.reposJson(), Map.of("repos", entries));
    }

    @Test
    void anIdIsTwelveHexOfTheNormalisedPathsSha256() {
        Path p = dir.resolve("a").resolve("..").resolve("svc");
        String expected = dir.resolve("svc").toAbsolutePath().toString().replace('\\', '/');
        if (File.separatorChar == '\\') {
            expected = expected.toLowerCase(Locale.ROOT);
        }
        assertThat(RepoRegistry.idOf(p)).isEqualTo(Ids.sha256(expected).substring(0, 12)).matches("[0-9a-f]{12}");
        assertThat(RepoRegistry.idOf(dir.resolve("svc"))).isEqualTo(RepoRegistry.idOf(p));
    }

    @Test
    void onWindowsTheIdIgnoresCase() {
        if (File.separatorChar != '\\') {
            return;
        }
        Path p = dir.resolve("Service");
        Path q = Path.of(p.toString().toUpperCase(Locale.ROOT));
        assertThat(RepoRegistry.idOf(p)).isEqualTo(RepoRegistry.idOf(q));
    }

    @Test
    void theLaunchRepoFirstThenTheStartedListedReposOnce() throws Exception {
        UserHome home = UserHome.of(dir.resolve("home"));
        Path launch = repo("launch", false);
        Path one = repo("one", true);
        Path gone = dir.resolve("gone");
        Path notStarted = repo("plain", false);
        list(home, one, gone, notStarted, launch, one);
        RepoRegistry r = new RepoRegistry(home, launch);
        List<RepoRegistry.Repo> repos = r.repos();
        assertThat(repos).extracting(RepoRegistry.Repo::root).containsExactly(launch, one);
        assertThat(repos.get(0).launch()).isTrue();
        assertThat(repos.get(1).launch()).isFalse();
        assertThat(repos.get(1).id()).isEqualTo(RepoRegistry.idOf(one));
        assertThat(r.find(RepoRegistry.idOf(one))).map(RepoRegistry.Repo::root).contains(one);
    }

    @Test
    void noReposJsonOrABrokenOneGivesTheLaunchRepoOnly() throws Exception {
        UserHome home = UserHome.of(dir.resolve("home"));
        Path launch = repo("launch", true);
        assertThat(new RepoRegistry(home, launch).repos()).hasSize(1);
        aisdlc.core.TextFiles.write(home.reposJson(), "{ broken");
        assertThat(new RepoRegistry(home, launch).repos()).hasSize(1);
        assertThat(new RepoRegistry(home, null).repos()).isEmpty();
    }

    @Test
    void anUnknownOrMalformedIdIsNotFound() throws Exception {
        RepoRegistry r = new RepoRegistry(UserHome.of(dir.resolve("home")), repo("launch", true));
        assertThat(r.find("000000000000")).isEmpty();
        assertThat(r.find("../../etc")).isEmpty();
        assertThat(r.find(null)).isEmpty();
        assertThatThrownBy(() -> r.require("000000000000")).isInstanceOf(NotFoundException.class)
                .hasMessageContaining("no repo with ID");
    }
}
