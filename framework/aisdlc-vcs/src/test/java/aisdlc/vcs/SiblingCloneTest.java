package aisdlc.vcs;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.Git;
import aisdlc.core.ProcessRunner;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The clone next to this repo (DD-33, DD-34): found, refused, or not built; never from another host. */
class SiblingCloneTest {

    @TempDir
    Path tmp;

    private Path repo(String name, String origin) throws Exception {
        Path dir = tmp.resolve(name);
        Files.createDirectories(dir);
        Git.init(dir);
        if (origin != null) {
            new Git(dir).run("remote", "add", "origin", origin);
        }
        return dir;
    }

    @Test
    void aCloneOfTheRepoNextToThisOneIsFoundInAnyAddressForm() throws Exception {
        Path app = repo("servicing", "https://dev.azure.com/acme/Shop/_git/servicing");
        Path lib = repo("api-servicing", "git@ssh.dev.azure.com:v3/acme/Shop/api-servicing");

        SiblingClone.Result r = SiblingClone.ensure(app, ProcessRunner.system(), "origin", "api-servicing",
                SiblingClone.besideRepo(app, "api-servicing"));

        assertThat(r.kind()).isEqualTo(SiblingClone.Kind.FOUND);
        assertThat(r.ok()).isTrue();
        assertThat(r.folder()).isEqualTo(lib.toAbsolutePath().normalize());
    }

    @Test
    void aCloneGoesBesideTheRepoOrIntoTheDevelopersFolderForClones() throws Exception {
        Path app = repo("servicing", "https://dev.azure.com/acme/Shop/_git/servicing");

        // D-090: no folder chosen, as before; a chosen one holds every clone under the repo's name
        assertThat(SiblingClone.folderFor(app, "api-servicing", null)).isEqualTo(SiblingClone.besideRepo(app, "api-servicing"));
        Path clones = tmp.resolve("elsewhere").resolve("clones");
        assertThat(SiblingClone.folderFor(app, "api-servicing", clones))
                .isEqualTo(clones.toAbsolutePath().normalize().resolve("api-servicing"));
    }

    @Test
    void aFolderThatIsNotThatClonesIsRefused() throws Exception {
        Path app = repo("servicing", "https://dev.azure.com/acme/Shop/_git/servicing");
        repo("api-servicing", "https://dev.azure.com/acme/Shop/_git/something-else");
        Files.createDirectories(tmp.resolve("plain"));

        assertThat(SiblingClone.ensure(app, ProcessRunner.system(), "origin", "api-servicing",
                tmp.resolve("api-servicing")).kind()).isEqualTo(SiblingClone.Kind.OTHER_FOLDER);
        SiblingClone.Result plain = SiblingClone.ensure(app, ProcessRunner.system(), "origin", "plain", tmp.resolve("plain"));
        assertThat(plain.kind()).isEqualTo(SiblingClone.Kind.OTHER_FOLDER);
        assertThat(plain.problem()).contains("not a git clone");
    }

    @Test
    void withoutAnAzureDevOpsRemoteNothingIsCloned() throws Exception {
        Path app = repo("servicing", "C:\\remotes\\servicing.git");
        Path none = repo("other", null);

        SiblingClone.Result r = SiblingClone.ensure(app, ProcessRunner.system(), "origin", "api-servicing",
                tmp.resolve("api-servicing"));
        assertThat(r.kind()).isEqualTo(SiblingClone.Kind.NOT_ADO);
        assertThat(Files.exists(tmp.resolve("api-servicing"))).isFalse();
        assertThat(SiblingClone.ensure(none, ProcessRunner.system(), "origin", "api-servicing",
                tmp.resolve("api-servicing")).kind()).isEqualTo(SiblingClone.Kind.NO_REMOTE);
    }

    @Test
    void theRepoNameIsReadFromTheEndOfTheAddress() {
        assertThat(SiblingClone.namesRepo("https://dev.azure.com/acme/Shop/_git/API-Servicing/", "api-servicing")).isTrue();
        assertThat(SiblingClone.namesRepo("git@ssh.dev.azure.com:v3/acme/Shop/api-servicing", "api-servicing")).isTrue();
        assertThat(SiblingClone.namesRepo("C:\\remotes\\api-servicing.git", "api-servicing")).isTrue();
        assertThat(SiblingClone.namesRepo("https://dev.azure.com/acme/Shop/_git/api-servicing-old", "api-servicing")).isFalse();
    }
}
