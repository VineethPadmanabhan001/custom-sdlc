package aisdlc.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.FeatureState;
import aisdlc.core.Git;
import aisdlc.core.TextFiles;
import aisdlc.core.UserHome;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * DD-34: the developer works in the application only. Its library (project.libraries, or the developer's answer to the
 * grilling's first question, D-089) gets a note before the first griller round; before the planner runs, the library's
 * clone next to the application gets the linked feature, with the same contract, the inputs complete and the whole
 * record, at its plan (one grilling for both, D-089); and the library's briefs say it is a library.
 */
class LibraryWorkTest {

    static final String F = TestEnv.FEATURE;
    static final String LIB = "api-servicing";

    static final String CLARIFICATIONS = """
            # Clarifications: order-status

            ## Clarifications

            None.

            ## Requirements

            - FR-01: The status of a known order is returned.

            ## Technical requirements

            ### TR-01: The endpoint is built in the API library
            - Statement: The order status endpoint, its service and its tests are in api-servicing.
            - Source: DN-001
            - Status: agreed
            - Repo: api-servicing

            ### TR-02: The application takes the library
            - Statement: servicing depends on api-servicing and starts with it.
            - Source: DN-001
            - Status: agreed
            """;

    @TempDir
    Path tmp;

    TestEnv env;
    Engine home;
    Path libRoot;

    @BeforeEach
    void setUp() throws IOException {
        UserHome user = UserHome.of(tmp.resolve("user-home"));
        env = new TestEnv(tmp.resolve("home"));
        home = env.engineWithUserHome(user);
        env.config("project:\n  libraries: [" + LIB + "]\n");
        // the library's clone, next to the application, as aisdlc clone would leave it
        libRoot = env.root.getParent().resolve(LIB);
        Files.createDirectories(libRoot);
        Git g = new Git(libRoot);
        g.run("init", "-q");
        g.run("checkout", "-q", "-b", "main");
        g.run("-c", "user.name=t", "-c", "user.email=t@example.invalid", "commit", "-q", "--allow-empty", "-m", "skeleton");
        // its remote is a local bare repo named after it: the jar fetches an existing clone, and a test never goes out
        bare = tmp.resolve("remotes").resolve(LIB + ".git");
        Files.createDirectories(bare);
        new Git(bare).run("init", "--bare", "-q");
        g.run("remote", "add", "origin", bare.toString());
        g.run("push", "-q", "-u", "origin", "main");
    }

    Path bare;

    /** Stages 1 to 6 of the application, with the TR that names the library: the step that starts the planner. */
    private Answer upToThePlanner(StepEngine steps) throws IOException {
        env.start();
        env.ingest();
        env.pin();
        env.inputDone();
        env.setStage(1);
        assertThat(steps.step(F, "cli", false).kind).isEqualTo("done");
        TextFiles.write(env.featureDir().resolve("clarifications.md"), CLARIFICATIONS);
        env.setStage(6);
        return steps.step(F, "cli", false);
    }

    @Test
    void anExistingCloneIsSwitchedToItsBaseAndBroughtUpToDateFirst() throws IOException {
        // review W8: the clone is on another branch, and the remote's main has moved on
        Git g = new Git(libRoot);
        g.run("checkout", "-q", "-b", "endpoint-1-work");
        Path other = tmp.resolve("other");
        new Git(tmp).run("clone", "-q", "-b", "main", bare.toString(), other.toString());
        // the CI skeleton: its application class is in src/main/java
        Path app = other.resolve("src/main/java/com/acme/App.java");
        Files.createDirectories(app.getParent());
        TextFiles.write(app, "package com.acme;\n\n@SpringBootApplication\nclass App { }\n");
        Git o = new Git(other);
        o.run("add", "-A");
        o.run("-c", "user.name=t", "-c", "user.email=t@example.invalid", "commit", "-q", "-m", "endpoint 1 merged");
        o.run("push", "-q", "origin", "main");
        String newMain = o.run("rev-parse", "HEAD").out().trim();

        Answer plan = upToThePlanner(new StepEngine(home, StepRegistry.standard(home)));

        assertThat(plan.agent.name).isEqualTo("aisdlc:planner");
        assertThat(plan.message).contains("switched it from endpoint-1-work to main").contains("brought main up to date")
                .contains("open a new Copilot CLI session in " + libRoot).contains("it starts at its plan")
                .contains("you approve its plan and its PRs there");
        assertThat(g.run("rev-parse", "main").out().trim()).isEqualTo(newMain);
        assertThat(g.run("merge-base", "--is-ancestor", newMain, "aisdlc/" + F + "/plan").exitCode())
                .as("the library's feature starts from the latest main").isZero();
        // a library whose skeleton has its application class in src/main/java still gets the library paragraph
        Engine lib = new Engine(libRoot, home.locations(), home.clock(), home.jar(), home.userHome());
        String rel = new Briefs(lib).write("phase-fix", F, Map.of("phase", "P1", "branch", "b", "comments", "c",
                "attempt", "1", "maxAttempts", "4", "previousAttempt", ""));
        assertThat(TextFiles.read(libRoot.resolve(rel))).contains("## This project is an API library")
                .contains("probably from the project's skeleton");
    }

    @Test
    void theLibrarysCloneGoesToTheDevelopersFolderForClonesWhenOneIsChosen() throws IOException {
        // D-090: beside the application by default; after `aisdlc setup --clone-dir <folder>`, in that folder
        assertThat(new LibraryWork(home).cloneFolder(LIB)).isEqualTo(libRoot.toAbsolutePath().normalize());
        assertThat(home.cloneDir()).isNull();

        Path clones = tmp.resolve("clones").toAbsolutePath().normalize();
        aisdlc.core.InstallInfo info = new aisdlc.core.InstallInfo();
        info.cloneDir = clones.toString();
        Files.createDirectories(home.userHome().root());
        info.write(home.userHome().installJson());

        assertThat(home.cloneDir()).isEqualTo(clones);
        assertThat(new LibraryWork(home).cloneFolder(LIB)).isEqualTo(clones.resolve(LIB));
        // an engine with no user-level folder (tests, tools) never reads a developer's choice
        assertThat(new Engine(env.root, home.locations(), home.clock(), home.jar()).cloneDir()).isNull();
    }

    @Test
    void aLibraryFeatureLinkedUnderAnotherNameIsFoundAndUsed() throws IOException {
        // review W7: the developer started it by hand under another name; the next step must not stop again
        Engine lib = new Engine(libRoot, home.locations(), home.clock(), home.jar(), home.userHome());
        StepEngine steps = new StepEngine(home, StepRegistry.standard(home));
        env.start();
        new StartService(lib).start(F + "-api", FeatureState.MODE_FULL, null, null, env.root + "#" + F);
        new Git(libRoot).run("checkout", "-q", "main");
        env.ingest();
        env.pin();
        env.inputDone();
        env.setStage(1);
        steps.step(F, "cli", false);
        TextFiles.write(env.featureDir().resolve("clarifications.md"), CLARIFICATIONS);
        env.setStage(6);

        Answer plan = steps.step(F, "cli", false);

        assertThat(plan.agent.name).isEqualTo("aisdlc:planner");
        assertThat(lib.store().exists(F)).as("no second feature").isFalse();
        assertThat(env.state().history).anyMatch(h -> LibraryWork.STARTED.equals(h.event)
                && "found".equals(h.detail.get("how")) && (F + "-api").equals(h.detail.get("libraryFeature")));
    }

    @Test
    void librariesAreOffWithNoneAndNeverInferredForAnApplicationWithItsOwnControllers() throws IOException {
        // review W6
        env.config("project:\n  libraries: none\n");
        assertThat(ProjectLibraries.of(home, null)).isEmpty();
        assertThat(ProjectLibraries.configured(home)).isFalse();
        assertThat(ProjectLibraries.off(java.util.List.of("none"))).isTrue();
        assertThat(ProjectLibraries.hasOwnControllers(env.root)).isFalse();
        Path c = env.root.resolve("src/main/java/com/acme/StatusController.java");
        Files.createDirectories(c.getParent());
        TextFiles.write(c, "package com.acme;\n\n@RestController\nclass StatusController { }\n");
        assertThat(ProjectLibraries.hasOwnControllers(env.root)).isTrue();
    }

    @Test
    void headingsInsideCodeBlocksAreNotMovedDown() {
        // review W19
        assertThat(Links.demoted("# A\n```yaml\n# a comment\n```\n## B"))
                .isEqualTo("### A\n```yaml\n# a comment\n```\n#### B");
    }

    @Test
    void theApplicationGetsTheNoteThenTheLibraryIsStartedAsALinkedFeatureBeforeThePlanner() throws IOException {
        env.start();
        env.ingest();
        env.pin();
        env.inputDone();
        env.setStage(1);
        StepEngine steps = new StepEngine(home, StepRegistry.standard(home));

        // 1. stage 1 adds no note any more; the setting settles the question, so stage 4 adds the note before the griller
        Answer done = steps.step(F, "cli", false);
        assertThat(done.kind).isEqualTo("done");
        assertThat(done.message).doesNotContain("aisdlc added note");
        env.setStage(4);
        Answer round = steps.step(F, "cli", false);
        assertThat(round.kind).as(round.message).isEqualTo("agent");
        assertThat(round.agent.name).isEqualTo("aisdlc:griller");
        assertThat(round.message).contains("aisdlc added note DN-001").contains(LIB);
        assertThat(TextFiles.read(env.featureDir().resolve("notes.md"))).contains("Repo: " + LIB)
                .contains(LibraryWork.NOTE_SOURCE).contains("groupId and artifactId").contains("SNAPSHOT")
                .contains("From the setting project.libraries.");
        steps.abandon(F, false);

        // 2. stage 6: a TR names the library, so its feature is started there before the planner runs
        TextFiles.write(env.featureDir().resolve("clarifications.md"), CLARIFICATIONS);
        env.setStage(6);
        Answer plan = steps.step(F, "cli", false);
        assertThat(plan.kind).isEqualTo("agent");
        assertThat(plan.agent.name).isEqualTo("aisdlc:planner");
        assertThat(plan.message).contains("The API work of this feature belongs in " + LIB)
                .contains("found its clone at " + libRoot).contains("with the same contract");

        Engine lib = new Engine(libRoot, home.locations(), home.clock(), home.jar(), home.userHome());
        FeatureState ls = lib.store().read(F);
        assertThat(ls.link.homeFeature).isEqualTo(F);
        assertThat(ls.link.homeRepo).isEqualTo(env.root.toString());
        assertThat(ls.contract).isNotNull();
        assertThat(ls.contract.name).isEqualTo(env.state().contract.name);
        assertThat(ls.inputs.doneAt).isNotNull();
        assertThat(lib.git().currentBranch()).isEqualTo("aisdlc/" + F + "/plan");
        // D-089: one grilling for both: the library's feature starts at its plan, from this record
        assertThat(ls.skipped).extracting(k -> k.stage).containsExactly(1, 2, 3, 4, 5);
        String here = env.root.getFileName().toString();
        assertThat(ls.skipped.get(0).reason).contains("grilled in " + F + " of " + here);
        assertThat(LibraryWork.fromHome(ls)).isTrue();
        String record = TextFiles.read(lib.paths().clarificationsMd(F));
        assertThat(record).startsWith("# Clarifications: " + F + "\n").contains("grilled there once for both repos")
                .contains("FR-01");
        String tr1 = record.substring(record.indexOf("### TR-01"), record.indexOf("### TR-02"));
        String tr2 = record.substring(record.indexOf("### TR-02"));
        assertThat(tr1).as("the library's own TR").doesNotContain("Repo:");
        assertThat(tr2).as("the application's TR, left by the library's plan").contains("- Repo: " + here);
        assertThat(plan.message).contains("it starts at its plan");
        assertThat(env.state().history).anyMatch(h -> LibraryWork.STARTED.equals(h.event) && LIB.equals(h.detail.get("repo")));

        // the library builds the whole API: the whole record is in its input, and its briefs say it is a library
        assertThat(inputsText(lib)).contains("The home feature's whole record").contains("FR-01")
                .contains("##### TR-01: The endpoint is built in the API library");
        String rel = new Briefs(lib).write("phase-fix", F, Map.of("phase", "P1", "branch", "b", "comments", "c",
                "attempt", "1", "maxAttempts", "4", "previousAttempt", ""));
        assertThat(TextFiles.read(libRoot.resolve(rel))).contains("## This project is an API library");

        // the application's own briefs say its APIs belong in the library
        assertThat(TextFiles.read(env.root.resolve(plan.agent.brief))).contains("## This application keeps its APIs in a library")
                .contains("`" + LIB + "`");

        // the next step does not start it again
        assertThat(new LibraryWork(home).needed(F, java.util.List.of(LIB))).containsExactly(LIB);
        long started = env.state().history.stream().filter(h -> LibraryWork.STARTED.equals(h.event)).count();
        steps.abandon(F, false);
        steps.step(F, "cli", false);
        assertThat(env.state().history.stream().filter(h -> LibraryWork.STARTED.equals(h.event)).count()).isEqualTo(started);
    }

    /** Stage 4 of an application (no controller of its own) with no setting: the step that should ask where the APIs go. */
    private Answer theFirstGrillingStep(StepEngine steps) throws IOException {
        Path app = env.root.resolve("src/main/java/com/acme/App.java");
        Files.createDirectories(app.getParent());
        TextFiles.write(app, "package com.acme;\n\n@SpringBootApplication\nclass App { }\n");
        env.git.add("src");
        env.git.commit("the application");
        env.config("project:\n  layout: auto\n");
        env.start();
        env.ingest();
        env.inputDone();
        env.setStage(4);
        return steps.step(F, "cli", false);
    }

    @Test
    void theGrillingFirstAsksWhereTheApisGoAndTheAnswerNamesTheLibrary() throws IOException {
        // D-089 (the user, 2026-12-26): no setting; the grilling asks one tier or two tier, and the library
        StepEngine steps = new StepEngine(home, StepRegistry.standard(home));
        Answer ask = theFirstGrillingStep(steps);
        assertThat(ask.kind).as(ask.message).isEqualTo("ask");
        assertThat(ask.ask.type).isEqualTo(Answer.ASK_STRUCTURE);
        assertThat(ask.ask.prompt).contains("Where do the code and the tests of this feature's APIs go?");
        assertThat(ask.ask.detail).contains("What aisdlc found").contains("has no controller of its own")
                .contains("cannot be seen: type its name").contains("there is no second grilling");
        assertThat(ask.ask.choices).extracting(c -> c.value).containsExactly(LibraryWork.HERE, LibraryWork.OTHER);
        assertThat(ask.ask.choices.get(1).needsText()).isTrue();
        assertThatThrownBy(() -> steps.after(F, ask.id, ask.token, "cli", false, AfterReport.choice(LibraryWork.OTHER,
                "the api servicing repo"))).hasMessageContaining("not a repo name");

        steps.after(F, ask.id, ask.token, "cli", false, AfterReport.choice(LibraryWork.OTHER, "`api-servicing`, "));
        assertThat(ProjectLibraries.of(home, F)).containsExactly(LIB);
        Answer round = steps.step(F, "cli", false);
        assertThat(round.kind).as(round.message).isEqualTo("agent");
        assertThat(round.message).contains("aisdlc added note DN-001");
        assertThat(TextFiles.read(env.featureDir().resolve("notes.md"))).contains("Repo: " + LIB)
                .contains("The developer's answer in the grilling.");
        assertThat(env.state().history).anyMatch(h -> LibraryWork.STRUCTURE.equals(h.event)
                && "two".equals(h.detail.get("tier")) && "asked".equals(h.detail.get("how")));
        // a later feature of this repo is offered the same library
        assertThat(ProjectLibraries.candidates(home, "another-feature")).containsExactly(LIB);
    }

    @Test
    void oneTierAddsNoNoteAndIsNotAskedAgain() throws IOException {
        StepEngine steps = new StepEngine(home, StepRegistry.standard(home));
        Answer ask = theFirstGrillingStep(steps);
        steps.after(F, ask.id, ask.token, "cli", false, AfterReport.choice(LibraryWork.HERE, null));
        assertThat(ProjectLibraries.of(home, F)).isEmpty();
        Answer round = steps.step(F, "cli", false);
        assertThat(round.kind).as(round.message).isEqualTo("agent");
        assertThat(round.message).doesNotContain("aisdlc added note");
        assertThat(env.featureDir().resolve("notes.md")).doesNotExist();
    }

    private void aControllerOfItsOwn() throws IOException {
        Path c = env.root.resolve("src/main/java/com/acme/StatusController.java");
        Files.createDirectories(c.getParent());
        TextFiles.write(c, "package com.acme;\n\n@RestController\nclass StatusController { }\n");
    }

    @Test
    void anApplicationWithControllersOfItsOwnIsAskedToo() throws IOException {
        // D-094 (the user, 2026-12-26): only the setting silences the question, so a one-tier application that moves
        // its APIs into a library is not passed over
        aControllerOfItsOwn();
        StepEngine steps = new StepEngine(home, StepRegistry.standard(home));
        Answer ask = theFirstGrillingStep(steps);
        assertThat(ask.kind).as(ask.message).isEqualTo("ask");
        assertThat(ask.ask.type).isEqualTo(Answer.ASK_STRUCTURE);
        assertThat(ask.ask.detail).contains("has controllers of its own in src/main");
        assertThat(ask.ask.choices).extracting(c -> c.value).containsExactly(LibraryWork.HERE, LibraryWork.OTHER);
        steps.after(F, ask.id, ask.token, "cli", false, AfterReport.choice(LibraryWork.HERE, null));
        Answer round = steps.step(F, "cli", false);
        assertThat(round.kind).as(round.message).isEqualTo("agent");
        assertThat(round.agent.name).isEqualTo("aisdlc:griller");
        assertThat(env.state().history).anyMatch(h -> LibraryWork.STRUCTURE.equals(h.event)
                && "one".equals(h.detail.get("tier")) && "asked".equals(h.detail.get("how")));
    }

    @Test
    void theSettingNoneSilencesTheQuestion() throws IOException {
        aControllerOfItsOwn();
        StepEngine steps = new StepEngine(home, StepRegistry.standard(home));
        Path app = env.root.resolve("src/main/java/com/acme/App.java");
        TextFiles.write(app, "package com.acme;\n\n@SpringBootApplication\nclass App { }\n");
        env.git.add("src");
        env.git.commit("the application");
        env.config("project:\n  libraries: none\n");
        env.start();
        env.ingest();
        env.inputDone();
        env.setStage(4);
        Answer round = steps.step(F, "cli", false);
        assertThat(round.kind).as(round.message).isEqualTo("agent");
        assertThat(round.agent.name).isEqualTo("aisdlc:griller");
        assertThat(env.state().history).noneMatch(h -> LibraryWork.STRUCTURE.equals(h.event));
    }

    @Test
    void aRepoWithNoApplicationClassIsNotAsked() throws IOException {
        aControllerOfItsOwn();
        env.git.add("src");
        env.git.commit("a controller, no application class");
        env.config("project:\n  layout: auto\n"); // no setting for the libraries
        env.start();
        env.ingest();
        env.inputDone();
        env.setStage(4);
        Answer round = new StepEngine(home, StepRegistry.standard(home)).step(F, "cli", false);
        assertThat(round.kind).as(round.message).isEqualTo("agent");
        assertThat(env.state().history).noneMatch(h -> LibraryWork.STRUCTURE.equals(h.event));
    }

    @Test
    void anApplicationWithNoLibraryIsAsBefore() throws IOException {
        env.config("project:\n  libraries: []\n");
        env.start();
        env.ingest();
        env.inputDone();
        env.setStage(1);
        Answer done = new StepEngine(home, StepRegistry.standard(home)).step(F, "cli", false);
        assertThat(done.message).doesNotContain("aisdlc added note");
        assertThat(env.featureDir().resolve("notes.md")).doesNotExist();
    }

    @Test
    void aRepoValueNamesTheLibraryByItsNameOrItsAddress() {
        assertThat(LibraryWork.names("api-servicing", LIB)).isTrue();
        assertThat(LibraryWork.names("`api-servicing` (the API library)", LIB)).isTrue();
        assertThat(LibraryWork.names("https://dev.azure.com/acme/shop/_git/api-servicing", LIB)).isTrue();
        assertThat(LibraryWork.names("servicing", LIB)).isFalse();
        assertThat(LibraryWork.names(null, LIB)).isFalse();
    }

    private static String inputsText(Engine lib) throws IOException {
        Path dir = lib.paths().featureDir(F).resolve("inputs");
        StringBuilder sb = new StringBuilder();
        try (Stream<Path> s = Files.walk(dir)) {
            for (Path p : s.filter(Files::isRegularFile).filter(p -> p.toString().endsWith(".md")).toList()) {
                sb.append(TextFiles.read(p)).append('\n');
            }
        }
        return sb.toString();
    }
}
