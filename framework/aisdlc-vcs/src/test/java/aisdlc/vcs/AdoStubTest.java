package aisdlc.vcs;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.Config;
import aisdlc.core.ProcessRunner;
import java.nio.file.Path;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AdoStubTest {

    @TempDir
    Path tmp;

    @Test
    void aLocalPathRemoteGivesNoLink() throws Exception {
        Fixture f = Fixture.of(tmp, 0);
        AdoStub stub = AdoStub.forFeature(f.root, ProcessRunner.system(), Config.load(f.root), Fixture.FEATURE);
        assertThat(stub.createPrLink("a/b/c", "a/b/d")).isEmpty();
        assertThat(stub.byHandText("a/b/c", "a/b/d")).contains("a/b/c").contains("a/b/d");
    }

    @Test
    void linkForEachRemoteFormComesFromTheConfiguredUrlWithoutContactingIt() throws Exception {
        Fixture f = Fixture.of(tmp, 0);
        AdoStub stub = AdoStub.forFeature(f.root, ProcessRunner.system(), Config.load(f.root), Fixture.FEATURE);
        String[][] cases = {
            {"https://dev.azure.com/acme/shop/_git/orders", "https://dev.azure.com/acme/shop/_git/orders/pullrequestcreate?sourceRef=s&targetRef=t"},
            {"https://acme@dev.azure.com/acme/shop/_git/orders", "https://dev.azure.com/acme/shop/_git/orders/pullrequestcreate?sourceRef=s&targetRef=t"},
            {"git@ssh.dev.azure.com:v3/acme/shop/orders", "https://dev.azure.com/acme/shop/_git/orders/pullrequestcreate?sourceRef=s&targetRef=t"},
            {"https://acme.visualstudio.com/shop/_git/orders", "https://acme.visualstudio.com/shop/_git/orders/pullrequestcreate?sourceRef=s&targetRef=t"},
        };
        for (String[] c : cases) {
            f.git.run("remote", "set-url", "origin", c[0]);
            assertThat(stub.createPrLink("s", "t")).as(c[0]).contains(c[1]);
        }
    }

    @Test
    void aMergeIsFoundFromAMergedPrCommitOnTheTarget() throws Exception {
        Fixture f = Fixture.of(tmp, 0);
        Fixture.class.getName();
        // Another clone completes PR 101 on main; this clone has not fetched yet.
        var other = f.otherClone("other", "main");
        java.nio.file.Files.writeString(other.root().resolve("merged.txt"), "m\n");
        other.add("merged.txt");
        other.commit("Merged PR 101: Order status plan\n\nbody");
        other.run("push", "-q", "origin", "main");
        String mergeCommit = other.headCommit();

        AdoStub stub = AdoStub.forFeature(f.root, ProcessRunner.system(), Config.load(f.root), Fixture.FEATURE);
        assertThat(stub.withoutFetch().detectMerge(101, "main")).isEmpty();
        Optional<AdoAdapter.MergeInfo> info = stub.detectMerge(101, "main");
        assertThat(info).isPresent();
        assertThat(info.get().commit()).isEqualTo(mergeCommit);
        assertThat(info.get().subject()).isEqualTo("Merged PR 101: Order status plan");
        assertThat(info.get().at()).isNotBlank();
        // Other numbers and other branches do not match; PR 10 is not PR 101.
        assertThat(stub.detectMerge(10, "main")).isEmpty();
        assertThat(stub.detectMerge(101, Fixture.PLAN)).isEmpty();
        assertThat(stub.detectMerge(101, "no-such-branch")).isEmpty();
    }

    @Test
    void aMergedPrTextInTheBodyOnlyIsNotAMerge() throws Exception {
        Fixture f = Fixture.of(tmp, 0);
        f.git.checkout("main");
        f.commit("a.txt", "a\n", "Fix typo\n\nMerged PR 7: mentioned in the body");
        AdoStub stub = AdoStub.forFeature(f.root, ProcessRunner.system(), Config.load(f.root), Fixture.FEATURE).withoutFetch();
        assertThat(stub.detectMerge(7, "main")).isEmpty();
    }
}
