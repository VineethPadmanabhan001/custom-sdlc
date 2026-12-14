package aisdlc.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GitTest {

    @TempDir
    Path tmp;

    Path repo;
    Git git;

    @BeforeEach
    void setUp() throws Exception {
        repo = tmp.resolve("repo");
        git = Git.init(repo);
        Files.writeString(repo.resolve("README.md"), "hello\n");
        git.add("README.md");
        git.commit("first");
    }

    private void file(String rel, String text) throws Exception {
        Path p = repo.resolve(rel);
        Files.createDirectories(p.getParent());
        Files.writeString(p, text);
    }

    @Test
    void branchesAndHead() {
        assertThat(git.currentBranch()).isEqualTo("main");
        assertThat(git.headCommit()).matches("[0-9a-f]{40}");
        assertThat(git.branchExists("main")).isTrue();
        assertThat(git.branchExists("aisdlc/x/plan")).isFalse();
        String before = git.headCommit();
        git.createAndCheckout("aisdlc/x/plan", "main");
        assertThat(git.currentBranch()).isEqualTo("aisdlc/x/plan");
        assertThat(git.branchExists("aisdlc/x/plan")).isTrue();
        assertThat(git.headCommit()).isEqualTo(before);
        git.checkout("main");
        assertThat(git.currentBranch()).isEqualTo("main");
    }

    @Test
    void aCommitMessageKeepsQuotesDollarsAndLinesExactly() throws Exception {
        String message = "P1-T2: Return \"not found\" for an unknown order; keep $HOME & 50% 'as is'\n\n"
                + "AI-Assisted: yes\nAI-Task: P1-T2";
        file("src/A.java", "class A {}\n");
        git.add("src/A.java");
        String sha = git.commit(message);
        assertThat(git.headCommit()).isEqualTo(sha);
        assertThat(git.exec("log", "-1", "--format=%B", "HEAD").out().strip()).isEqualTo(message);
        assertThat(git.exec("status", "--porcelain").out()).as("nothing left staged").isBlank();
    }

    @Test
    void createFromNullUsesCurrentCommit() {
        git.createAndCheckout("topic", null);
        assertThat(git.currentBranch()).isEqualTo("topic");
    }

    @Test
    void createExistingBranchFailsWithInternalError() {
        assertThatThrownBy(() -> git.createAndCheckout("main", "main"))
                .isInstanceOfSatisfying(AisdlcException.class, e -> assertThat(e.exitCode()).isEqualTo(4));
    }

    @Test
    void emptyRepoHasNoHeadButHasABranchName() {
        Git fresh = Git.init(tmp.resolve("fresh"));
        assertThat(fresh.headCommit()).isNull();
        assertThat(fresh.currentBranch()).isEqualTo("main");
        assertThat(fresh.statusPorcelain()).isEmpty();
    }

    @Test
    void statusAndIsCleanExcept() throws Exception {
        assertThat(git.statusPorcelain()).isEmpty();
        assertThat(git.isCleanExcept(List.of())).isTrue();
        file("docs/aisdlc/order-status/design/design.md", "x");
        file("docs/aisdlc/order-status/questions.json", "{}");
        assertThat(git.statusPorcelain()).contains("?? docs/aisdlc/order-status/questions.json");
        assertThat(git.isCleanExcept(List.of("docs/aisdlc/order-status/"))).isTrue();
        assertThat(git.isCleanExcept(List.of("docs/aisdlc/order-status"))).isTrue();
        assertThat(git.isCleanExcept(List.of("docs/aisdlc/other/"))).isFalse();
        assertThat(git.isCleanExcept(List.of("docs/aisdlc/order"))).isFalse();
        file("src/Foo.java", "class Foo {}");
        assertThat(git.isCleanExcept(List.of("docs/aisdlc/order-status/"))).isFalse();
        assertThat(git.changesOutside(List.of("docs/aisdlc/order-status/"))).containsExactly("?? src/Foo.java");
        assertThat(git.isCleanExcept(List.of("docs/aisdlc/order-status/", "src/"))).isTrue();
    }

    @Test
    void modifiedStagedAndRenamedFilesCount() throws Exception {
        Files.writeString(repo.resolve("README.md"), "changed\n");
        assertThat(git.statusPorcelain()).containsExactly(" M README.md");
        assertThat(git.isCleanExcept(List.of("docs/"))).isFalse();
        git.checkout("main");
        git.exec("checkout", "--", "README.md");
        git.run("mv", "README.md", "docs.md");
        assertThat(git.statusEntries()).singleElement().satisfies(e -> {
            assertThat(e.path()).isEqualTo("docs.md");
            assertThat(e.origPath()).isEqualTo("README.md");
        });
        assertThat(git.isCleanExcept(List.of("docs.md"))).isFalse(); // the old path is outside
        assertThat(git.isCleanExcept(List.of("docs.md", "README.md"))).isTrue();
    }

    @Test
    void filesWithSpacesAndAccentsKeepTheirNames() throws Exception {
        file("docs/a b/caf\u00e9.md", "x");
        assertThat(git.statusPorcelain()).containsExactly("?? docs/a b/caf\u00e9.md");
    }

    @Test
    void addExcludeHidesFilesAndIsIdempotent() throws Exception {
        file(".aisdlc/local/x.json", "{}");
        assertThat(git.statusPorcelain()).isNotEmpty();
        git.addExclude(".aisdlc/local/");
        git.addExclude(".aisdlc/local/");
        git.addExclude(".github/copilot/settings.local.json");
        assertThat(git.statusPorcelain()).isEmpty();
        String text = Files.readString(repo.resolve(".git/info/exclude"));
        assertThat(text).doesNotContain("\r");
        assertThat(text.lines().filter(".aisdlc/local/"::equals).count()).isEqualTo(1);
        assertThat(text.lines().filter(".github/copilot/settings.local.json"::equals).count()).isEqualTo(1);
        assertThat(Files.readString(repo.resolve(".gitignore").getParent().resolve(".git/info/exclude"))).endsWith("\n");
        assertThat(repo.resolve(".gitignore")).doesNotExist();
    }

    @Test
    void addExcludeAddsMissingNewlineToExistingFile() throws Exception {
        Path ex = repo.resolve(".git/info/exclude");
        Files.createDirectories(ex.getParent());
        Files.writeString(ex, "existing");
        git.addExclude("new-line");
        assertThat(Files.readString(ex)).isEqualTo("existing\nnew-line\n");
    }

    @Test
    void findRepoRootWalksUp() throws Exception {
        Path deep = repo.resolve("a/b/c");
        Files.createDirectories(deep);
        assertThat(Git.findRepoRoot(deep)).isEqualTo(repo.toAbsolutePath().normalize());
        assertThat(Git.findRepoRoot(tmp.resolve("repo/a")).getFileName().toString()).isEqualTo("repo");
    }

    @Test
    void execReturnsNonZeroWithoutThrowing() {
        assertThat(git.exec("rev-parse", "--verify", "no-such-ref").exitCode()).isNotZero();
    }
}
