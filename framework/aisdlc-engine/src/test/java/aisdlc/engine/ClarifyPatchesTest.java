package aisdlc.engine;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.contract.DeviationsFile;
import aisdlc.core.FeatureState;
import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Stage 5's deviation patches (section 8.4, DD-22, N-9, O-1) and the quick mode's (A-1). */
class ClarifyPatchesTest {

    @TempDir
    Path tmp;

    TestEnv env;

    @BeforeEach
    void setUp() throws IOException {
        env = new TestEnv(tmp);
        DocsFixture.toStage5(env, DocsFixture::clarificationsWithDeviations);
    }

    Answer step() {
        return env.steps.step(TestEnv.FEATURE, "cli", false);
    }

    Answer after(Answer a) {
        return env.steps.after(TestEnv.FEATURE, a.id, a.token, "cli", false);
    }

    Answer choose(Answer a, String choice, String text) throws IOException {
        Path file = null;
        if (text != null) {
            file = env.root.resolve(env.steps.choiceFile(TestEnv.FEATURE, a.id));
            TextFiles.write(file, text + "\n");
        }
        return env.steps.after(TestEnv.FEATURE, a.id, a.token, "cli", false, choice, file);
    }

    void patches(String text) {
        TextFiles.write(env.featureDir().resolve("deviation-patches.yaml"), text);
    }

    @Test
    void aDesignDeviationWithNoPatchSendsTheGrillerBackAndAnAcceptedPatchIsMerged() throws IOException {
        // the clarifications pass, but D-001 and D-002 are design-side with no patch: the griller runs (attempt 1)
        Answer a = step();
        assertThat(a.kind).isEqualTo("agent");
        assertThat(a.agent.name).isEqualTo("aisdlc:griller");
        assertThat(TextFiles.read(env.briefFile(a))).contains("Contract tests are: on.").contains("deviation-patches.yaml")
                .doesNotContain("{{");
        patches(DocsFixture.PATCH_C1 + DocsFixture.PATCH_C5);
        Answer ask = after(a);
        assertThat(ask.kind).isEqualTo("ask");
        assertThat(ask.ask.type).isEqualTo("patch");
        assertThat(ask.ask.prompt).isEqualTo("Accept the contract patch for deviation D-001?");
        assertThat(ask.ask.detail).contains("D-001: Field orderId").contains("Owner: API designers").contains("orderNumber")
                .contains("orderId");
        assertThat(ask.ask.choices).extracting(c -> c.value).containsExactly("accept", "reject");
        assertThat(ask.ask.choices.get(1).needsText).isTrue();
        assertThat(ask.ask.report).contains("--choice <value>").contains("--text-file");
        assertThat(env.state().run).isNotNull();

        Answer second = choose(ask, "accept", null);
        assertThat(second.kind).isEqualTo("ask");
        assertThat(second.ask.prompt).contains("D-002");
        DeviationsFile merged = DeviationsFile.read(env.root.resolve("docs/aisdlc/contract/deviations.yaml"));
        assertThat(merged.deviations).containsOnlyKeys("order-status/D-001");
        assertThat(merged.deviations.get("order-status/D-001").status).isEqualTo("active");
        assertThat(merged.deviations.get("order-status/D-001").acceptedStep).isEqualTo(ask.id);

        Answer done = choose(second, "accept", null);
        assertThat(done.kind).isEqualTo("done");
        assertThat(done.message).contains("Stage 5 (clarify) is done");
        merged = DeviationsFile.read(env.root.resolve("docs/aisdlc/contract/deviations.yaml"));
        assertThat(merged.deviations).containsOnlyKeys("order-status/D-001", "order-status/D-002");
        JsonNode eff = Json.readYamlTree(env.root.resolve("docs/aisdlc/contract/orders-api.effective.yaml"));
        assertThat(eff.at("/components/schemas/OrderStatus/required").toString()).contains("orderId").contains("customerReference")
                .doesNotContain("orderNumber");
        assertThat(env.state().contract.effectiveSha256).isNotNull();
        assertThat(new ExitChecks(env.engine).run(TestEnv.FEATURE, env.state(), 5)).isEmpty();
        assertThat(env.lifecycle.advance(TestEnv.FEATURE, null).ok()).isTrue();
    }

    @Test
    void aRefusedPatchFeedsTheNextClarifyAttempt() throws IOException {
        Answer a = step();
        // D-001's patch touches a path outside its locations
        patches("""
                patches:
                  - deviation: D-001
                    locations: [/components/schemas/OrderStatus/properties/orderNumber]
                    ops:
                      - { op: remove, path: /components/schemas/OrderStatus/required }
                """ + DocsFixture.PATCH_C5.replace("  - deviation", "  - deviation"));
        Answer second = after(a);
        assertThat(second.kind).isEqualTo("agent");
        String brief = TextFiles.read(env.briefFile(second));
        assertThat(brief).contains("patch D-001 is refused").contains("outside-locations");
        assertThat(env.state().clarify.attempts).isEqualTo(2);
        // the griller fixes it
        patches(DocsFixture.PATCH_C1 + DocsFixture.PATCH_C5);
        assertThat(after(second).kind).isEqualTo("ask");
        // a third attempt would not be given: the exit check names the refused patch while it stands
    }

    @Test
    void aRejectionWithItsReasonIsAFailureForTheNextAttempt() throws IOException {
        Answer a = step();
        patches(DocsFixture.PATCH_C1 + DocsFixture.PATCH_C5);
        Answer ask1 = after(a);
        Answer ask2 = choose(ask1, "accept", null);
        assertThat(ask2.ask.prompt).contains("D-002");
        Answer again = choose(ask2, "reject", "customerReference stays optional for now");
        assertThat(again.kind).isEqualTo("agent");
        assertThat(TextFiles.read(env.briefFile(again))).contains("the developer rejected the patch for D-002")
                .contains("customerReference stays optional for now");
        assertThat(env.state().history).anyMatch(h -> h.event.equals("patch.rejected") && "D-002".equals(h.detail.get("deviation")));
        // D-001 stays accepted; the griller drops D-002's patch... but a design deviation needs one, so it rewrites it
        patches(DocsFixture.PATCH_C1 + DocsFixture.PATCH_C5.replace("ops:\n", "ops:\n      - { op: test, path: /components/schemas/OrderStatus/required/0, value: orderId }\n"));
        Answer ask3 = after(again);
        assertThat(ask3.kind).isEqualTo("ask");
        assertThat(ask3.ask.prompt).contains("D-002");
        assertThat(choose(ask3, "accept", null).kind).isEqualTo("done");
    }

    @Test
    void aRejectionAfterTheLastAttemptStopsTheStage() throws IOException {
        Answer a = step();
        patches(DocsFixture.PATCH_C1 + DocsFixture.PATCH_C5);
        Answer ask1 = after(a);
        Answer ask2 = choose(ask1, "accept", null);
        Answer again = choose(ask2, "reject", "no");
        assertThat(again.kind).isEqualTo("agent");
        // the second attempt: the griller changes nothing
        Answer askAgain = after(again);
        assertThat(askAgain.kind).isEqualTo("ask");
        Answer stop = choose(askAgain, "reject", "still no");
        assertThat(stop.kind).isEqualTo("stop");
        assertThat(stop.stop.kind).isEqualTo("check-failed");
        assertThat(stop.reason).contains("still no");
    }

    @Test
    void theChoiceNeedsAReasonToRejectAndTheExitCheckNamesWhatIsOpen() throws IOException {
        Answer a = step();
        assertThat(new ExitChecks(env.engine).run(TestEnv.FEATURE, env.state(), 5)).anyMatch(f -> f.contains("D-001 has Side: design but no patch"))
                .anyMatch(f -> f.contains("D-002 has Side: design but no patch"));
        patches(DocsFixture.PATCH_C1);
        after(a);
        List<String> open = new ExitChecks(env.engine).run(TestEnv.FEATURE, env.state(), 5);
        assertThat(open).anyMatch(f -> f.contains("D-002 has Side: design but no patch")).anyMatch(f -> f.contains("the patch for D-001 is not accepted yet"));
        patches(DocsFixture.PATCH_C1 + "  - deviation: D-002\n    locations: [/info]\n    ops:\n      - { op: replace, path: /nowhere/x, value: 1 }\n");
        assertThat(new ExitChecks(env.engine).run(TestEnv.FEATURE, env.state(), 5)).anyMatch(f -> f.contains("patch D-002 is refused"));
    }

    @Test
    void withContractTestsOffThereAreNoPatchesAtAll() throws IOException {
        // contract.tests is a platform key: a copy of the platform home says off
        Path home = tmp.resolve("platform-off");
        copyTree(env.platformHome, home);
        Path yaml = home.resolve("platform.yaml");
        TextFiles.write(yaml, TextFiles.read(yaml).replace("tests: \"on\"", "tests: \"off\""));
        Engine off = new Engine(env.root, aisdlc.core.Locations.of(home, null), env.clock, env.jar);
        assertThat(new ClarifyPatches(off).failures(TestEnv.FEATURE, env.state())).isEmpty();
        Answer a = new StepEngine(off).step(TestEnv.FEATURE, "cli", false);
        // the clarifications pass, nothing else is asked: stage 5 is done at once
        assertThat(a.kind).isEqualTo("done");
        assertThat(new ExitChecks(off).run(TestEnv.FEATURE, env.state(), 5)).isEmpty();
    }

    private static void copyTree(Path from, Path to) throws IOException {
        try (java.util.stream.Stream<Path> s = java.nio.file.Files.walk(from)) {
            for (Path p : (Iterable<Path>) s::iterator) {
                Path target = to.resolve(from.relativize(p).toString());
                if (java.nio.file.Files.isDirectory(p)) {
                    java.nio.file.Files.createDirectories(target);
                } else {
                    java.nio.file.Files.createDirectories(target.getParent());
                    java.nio.file.Files.copy(p, target);
                }
            }
        }
    }

    // ---- the quick mode (A-1) ----

    FeatureState quick(String api) throws IOException {
        Path other = tmp.resolve("quick");
        TestEnv q = new TestEnv(other);
        this.env = q;
        TextFiles.write(q.featureDir().resolve("quick-description.txt"), "Rename orderNumber to orderId.\n");
        new StartService(q.engine).start(TestEnv.FEATURE, "quick", q.featureDir().resolve("quick-description.txt"), api);
        q.pin();
        q.engine.store().update(TestEnv.FEATURE, s -> s.stage = 5);
        return q.state();
    }

    @Test
    void quickModeWithAnApiChangeRunsTheGrillerOnTheDescriptionAndAsksForEachPatch() throws IOException {
        quick("yes");
        Answer a = step();
        assertThat(a.kind).isEqualTo("agent");
        assertThat(TextFiles.read(env.briefFile(a))).contains("Rename orderNumber to orderId.").contains("quick change")
                .contains("docs/aisdlc/contract/orders-api.yaml").doesNotContain("{{");
        // a patch needs no clarifications item; the title is the patch's own
        patches(DocsFixture.PATCH_C1.replace("  - deviation: D-001\n", "  - deviation: D-001\n    title: The order identifier is orderId\n"));
        Answer ask = after(a);
        assertThat(ask.kind).isEqualTo("ask");
        assertThat(ask.ask.type).isEqualTo("patch");
        assertThat(ask.ask.detail).contains("D-001: The order identifier is orderId").contains("Owner: developer. Side: design.");
        Answer done = choose(ask, "accept", null);
        assertThat(done.kind).isEqualTo("done");
        DeviationsFile.Entry e = DeviationsFile.read(env.root.resolve("docs/aisdlc/contract/deviations.yaml"))
                .deviations.get("order-status/D-001");
        assertThat(e.owner).isEqualTo("developer");
        assertThat(e.side).isEqualTo("design");
        assertThat(e.title).isEqualTo("The order identifier is orderId");
        assertThat(e.clarification).isEqualTo("D-001");
        assertThat(env.root.resolve("docs/aisdlc/contract/orders-api.effective.yaml")).exists();
        assertThat(new ExitChecks(env.engine).run(TestEnv.FEATURE, env.state(), 5)).isEmpty();
    }

    @Test
    void quickModeWithNoPatchesIsDoneAfterOneGrillerRun() throws IOException {
        quick("yes");
        Answer a = step();
        patches("patches: []\n");
        Answer done = after(a);
        assertThat(done.kind).isEqualTo("done");
        assertThat(env.root.resolve("docs/aisdlc/contract/orders-api.effective.yaml")).exists();
        assertThat(DeviationsFile.read(env.root.resolve("docs/aisdlc/contract/deviations.yaml")).deviations).isEmpty();
    }

    @Test
    void quickModeRefusesABadPatchAndStopsAfterTwoAttempts() throws IOException {
        quick("yes");
        Answer a = step();
        patches("patches:\n  - deviation: D-001\n    locations: [/info]\n    ops:\n      - { op: replace, path: /components/x, value: 1 }\n");
        Answer second = after(a);
        assertThat(second.kind).isEqualTo("agent");
        assertThat(TextFiles.read(env.briefFile(second))).contains("patch D-001 is refused").contains("outside-locations");
        Answer stop = after(second);
        assertThat(stop.kind).isEqualTo("stop");
        assertThat(stop.stop.kind).isEqualTo("check-failed");
        assertThat(stop.reason).contains("outside-locations");
    }

    /** Review A12 (FP4): quick mode refuses a location too broad, as full mode does, and shows each patch's own change. */
    @Test
    void quickModeRefusesALocationTooBroadAndShowsThePatchsOwnChange() throws IOException {
        quick("yes");
        Answer a = step();
        patches("patches:\n  - deviation: D-001\n    locations: [/components/schemas/OrderStatus]\n    ops:\n"
                + "      - { op: add, path: /components/schemas/OrderStatus/properties/note, value: { type: string } }\n");
        Answer second = after(a);
        assertThat(second.kind).isEqualTo("agent");
        assertThat(TextFiles.read(env.briefFile(second))).contains("patch D-001 is refused").contains("location-too-broad");
        patches(DocsFixture.PATCH_C1);
        Answer ask = after(second);
        assertThat(ask.kind).isEqualTo("ask");
        assertThat(ask.ask.detail).contains("Before this patch").contains("After this patch");
    }

    @Test
    void quickModeReportsAPatchFileThatCannotBeRead() throws IOException {
        quick("yes");
        Answer a = step();
        patches("something: else\n");
        Answer stop = after(a);
        assertThat(stop.kind).isEqualTo("stop");
        assertThat(stop.stop.kind).isEqualTo("invalid-result");
        assertThat(stop.reason).contains("'patches' list");
    }
}
