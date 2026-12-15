package aisdlc.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TreeStateTest {

    static final String FEATURE = "order-status";

    @TempDir
    Path repo;

    Git git;
    TreeState tree;
    String start;

    @BeforeEach
    void setUp() throws IOException {
        git = Git.init(repo);
        git.addExclude(Paths.LOCAL_REL + "/");
        git.addExclude("target/");
        put("src/Main.java", "class Main {}\n");
        put("src/Util.java", "class Util {}\n");
        put("docs/aisdlc/order-status/questions.json", "{}\n");
        put("docs/aisdlc/contract/orders-api.yaml", "openapi: 3.0.3\n");
        git.add("src", "docs");
        start = git.commit("initial");
        tree = new TreeState(repo);
    }

    private void put(String rel, String text) throws IOException {
        Path p = repo.resolve(rel);
        Files.createDirectories(p.getParent());
        Files.writeString(p, text);
    }

    private String read(String rel) throws IOException {
        return Files.readString(repo.resolve(rel));
    }

    @Test
    void anUntouchedTreeHashesLikeHead() {
        assertThat(tree.hash(FEATURE)).isEqualTo(tree.treeOf("HEAD"));
        assertThat(tree.unchangedSince(start, FEATURE)).isTrue();
    }

    @Test
    void theHashIgnoresTheFeatureFolderAndIgnoredFiles() throws IOException {
        String before = tree.hash(FEATURE);
        put("docs/aisdlc/order-status/questions.json", "{\"changed\": true}\n");
        put("docs/aisdlc/order-status/plan.md", "# Plan\n");
        put("target/classes/Main.class", "bytes");
        put(".aisdlc/local/order-status.json", "{}");
        assertThat(tree.hash(FEATURE)).isEqualTo(before);
        assertThat(tree.unchangedSince(start, FEATURE)).isTrue();
    }

    @Test
    void theHashSeesUntrackedModifiedDeletedAndContractFiles() throws IOException {
        String clean = tree.hash(FEATURE);

        put("src/New.java", "class New {}\n");
        String withNew = tree.hash(FEATURE);
        assertThat(withNew).isNotEqualTo(clean);
        assertThat(tree.unchangedSince(start, FEATURE)).isFalse();

        put("src/Main.java", "class Main { int x; }\n");
        String withEdit = tree.hash(FEATURE);
        assertThat(withEdit).isNotEqualTo(withNew);

        Files.delete(repo.resolve("src/Util.java"));
        String withDelete = tree.hash(FEATURE);
        assertThat(withDelete).isNotEqualTo(withEdit);

        put("docs/aisdlc/contract/orders-api.effective.yaml", "openapi: 3.0.3\n");
        assertThat(tree.hash(FEATURE)).isNotEqualTo(withDelete);

        // the same content gives the same hash again
        assertThat(tree.hash(FEATURE)).isEqualTo(tree.hash(FEATURE));
    }

    @Test
    void theHashTouchesNeitherTheRealIndexNorTheTree() throws IOException {
        put("src/New.java", "class New {}\n");
        tree.hash(FEATURE);
        // the new file is still untracked and nothing is staged
        assertThat(git.statusPorcelain()).containsExactly("?? src/New.java");
        assertThat(repo.resolve(".aisdlc/local/tree-index")).doesNotExist();
    }

    @Test
    void aSnapshotHoldsAnUntrackedFileUnderARefWithTheStartAsParent() throws IOException {
        put("src/New.java", "class New {}\n");
        put("src/Main.java", "class Main { int x; }\n");
        put("target/out.bin", "ignored");
        put("docs/aisdlc/order-status/questions.json", "{\"during\": true}\n");

        TreeState.Saved saved = tree.snapshot("P1-T2", 1, start, FEATURE);

        assertThat(saved.ref()).isEqualTo("refs/aisdlc/attempts/" + FEATURE + "/P1-T2/1");
        assertThat(tree.refExists(saved.ref())).isTrue();
        assertThat(tree.resolve(saved.ref())).isEqualTo(saved.commit());
        assertThat(git.run("rev-parse", saved.commit() + "^").out().trim()).isEqualTo(start);
        assertThat(git.run("show", saved.ref() + ":src/New.java").out()).isEqualTo("class New {}\n");
        assertThat(git.run("show", saved.ref() + ":src/Main.java").out()).isEqualTo("class Main { int x; }\n");
        // ignored files are not saved; the feature folder is saved as it was at the start
        assertThat(git.exec("cat-file", "-e", saved.ref() + ":target/out.bin").exitCode()).isNotZero();
        assertThat(git.run("show", saved.ref() + ":docs/aisdlc/order-status/questions.json").out()).isEqualTo("{}\n");
        assertThat(saved.tree()).isEqualTo(tree.hash(FEATURE));
        assertThat(tree.diffStat(start, saved.ref())).contains("src/New.java").contains("src/Main.java");
        assertThat(tree.diff(start, saved.ref(), 3).split("\n", -1).length).isLessThanOrEqualTo(4);
        // saving does not change the working tree or the branch
        assertThat(git.headCommit()).isEqualTo(start);
        assertThat(read("src/New.java")).isEqualTo("class New {}\n");
        // and a second attempt gets its own ref
        assertThat(tree.snapshot("P1-T2", 2, start, FEATURE).ref()).isEqualTo("refs/aisdlc/attempts/" + FEATURE + "/P1-T2/2");
        tree.deleteRef(saved.ref());
        assertThat(tree.refExists(saved.ref())).isFalse();
    }

    @Test
    void aRestoreKeepsTheFeatureFolderAndIgnoredFilesAndUndoesTheRest() throws IOException {
        put("src/Main.java", "class Main { int x; }\n");
        Files.delete(repo.resolve("src/Util.java"));
        put("src/New.java", "class New {}\n");
        put("src/staged/Added.java", "class Added {}\n");
        git.add("src/staged/Added.java");
        put("docs/aisdlc/contract/orders-api.effective.yaml", "x: 1\n");
        // kept
        put("docs/aisdlc/order-status/questions.json", "{\"raised\": true}\n");
        put("docs/aisdlc/order-status/plan.md", "# Plan\n");
        put("target/classes/Main.class", "bytes");
        put(".aisdlc/local/order-status.json", "{\"state\": 1}");

        tree.restore(start, FEATURE);

        assertThat(read("src/Main.java")).isEqualTo("class Main {}\n");
        assertThat(read("src/Util.java")).isEqualTo("class Util {}\n");
        assertThat(repo.resolve("src/New.java")).doesNotExist();
        assertThat(repo.resolve("src/staged/Added.java")).doesNotExist();
        assertThat(repo.resolve("docs/aisdlc/contract/orders-api.effective.yaml")).doesNotExist();
        assertThat(read("docs/aisdlc/order-status/questions.json")).isEqualTo("{\"raised\": true}\n");
        assertThat(read("docs/aisdlc/order-status/plan.md")).isEqualTo("# Plan\n");
        assertThat(read("target/classes/Main.class")).isEqualTo("bytes");
        assertThat(read(".aisdlc/local/order-status.json")).isEqualTo("{\"state\": 1}");
        assertThat(tree.unchangedSince(start, FEATURE)).isTrue();
        assertThat(git.headCommit()).isEqualTo(start);
    }

    @Test
    void aRestoreNeverDeletesAnUntrackedParentOfTheFeatureFolder(@TempDir Path other) throws IOException {
        // A-20: before the first documents commit, docs/ itself is untracked. `git clean -fd` with an exclude of the
        // feature folder removed the whole docs/ folder, and the feature folder with it.
        Git g = Git.init(other);
        g.addExclude(Paths.LOCAL_REL + "/");
        Files.writeString(other.resolve("README.md"), "# repo\n");
        g.add("README.md");
        String first = g.commit("initial");
        Path questions = other.resolve("docs/aisdlc/order-status/questions.json");
        Files.createDirectories(questions.getParent());
        Files.writeString(questions, "{\"raised\": true}\n");
        Path brief = other.resolve("docs/aisdlc/order-status/design/chunks/c1.md");
        Files.createDirectories(brief.getParent());
        Files.writeString(brief, "# chunk\n");
        Path stray = other.resolve("docs/notes/stray.md");
        Files.createDirectories(stray.getParent());
        Files.writeString(stray, "stray\n");
        Path code = other.resolve("src/New.java");
        Files.createDirectories(code.getParent());
        Files.writeString(code, "class New {}\n");
        Path local = other.resolve(".aisdlc/local/order-status.json");
        Files.createDirectories(local.getParent());
        Files.writeString(local, "{}");

        new TreeState(other).restore(first, FEATURE);

        assertThat(questions).hasContent("{\"raised\": true}");
        assertThat(brief).exists();
        assertThat(stray).doesNotExist();
        assertThat(other.resolve("docs/notes")).as("a folder left empty is removed").doesNotExist();
        assertThat(code).doesNotExist();
        assertThat(other.resolve("src")).doesNotExist();
        assertThat(local).exists();
        assertThat(new TreeState(other).unchangedSince(first, FEATURE)).isTrue();
    }

    @Test
    void aRestoreCanKeepMoreFolders() throws IOException {
        put("docs/aisdlc/contract/orders-api.effective.yaml", "x: 1\n");
        put("src/New.java", "class New {}\n");
        tree.restore(start, java.util.List.of("docs/aisdlc/order-status/", "docs/aisdlc/contract"));
        assertThat(read("docs/aisdlc/contract/orders-api.effective.yaml")).isEqualTo("x: 1\n");
        assertThat(repo.resolve("src/New.java")).doesNotExist();
    }

    @Test
    void aSavedAttemptCanBeRestoredAndItsRefSurvivesTheRestore() throws IOException {
        put("src/New.java", "class New {}\n");
        TreeState.Saved saved = tree.snapshot("P1-T2", 1, start, FEATURE);
        tree.restore(start, FEATURE);
        assertThat(repo.resolve("src/New.java")).doesNotExist();
        assertThat(tree.refExists(saved.ref())).isTrue();
        assertThat(git.run("show", saved.ref() + ":src/New.java").out()).isEqualTo("class New {}\n");
    }

    @Test
    void worksInARepoWithoutAnyCommitYet(@TempDir Path other) throws IOException {
        Git.init(other);
        Files.writeString(other.resolve("a.txt"), "a\n");
        TreeState t = new TreeState(other);
        String h = t.hash(null);
        assertThat(h).matches("[0-9a-f]{40}");
        Files.writeString(other.resolve("b.txt"), "b\n");
        assertThat(t.hash(null)).isNotEqualTo(h);
    }
}
