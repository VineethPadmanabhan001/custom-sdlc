package aisdlc.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StateStoreTest {

    static final Instant T0 = Instant.parse("2026-12-13T10:00:00Z");

    @TempDir
    Path repo;

    Clock.Manual clock;
    StateStore store;

    @BeforeEach
    void setUp() {
        Git.init(repo);
        clock = Clock.manual(T0);
        store = new StateStore(repo, clock);
    }

    private FeatureState created() {
        return store.create(FeatureState.create("order-status", "full", clock));
    }

    @Test
    void createWritesRevisionOneAndTheFixedKeyOrder() throws Exception {
        FeatureState s = created();
        assertThat(s.revision).isEqualTo(1);
        Path file = repo.resolve(".aisdlc/local/order-status.json");
        String text = Files.readString(file);
        assertThat(text).doesNotContain("\r").endsWith("}\n");
        List<String> keys = List.of("schema", "feature", "mode", "stage", "revision", "createdAt", "updatedAt", "phase",
                "quick", "branches", "skipped", "overrides", "ingest", "contract", "grill", "clarify", "phases", "work",
                "prechecks", "acceptedSkips", "documents", "plan", "lateAnswers", "prs", "fix", "mechanical",
                "completedAt", "rebuiltAt", "run", "openStep", "history");
        int last = -1;
        for (String k : keys) {
            int at = text.indexOf("\n  \"" + k + "\"");
            assertThat(at).as("key %s", k).isGreaterThan(last);
            last = at;
        }
        FeatureState back = store.read("order-status");
        assertThat(back.feature).isEqualTo("order-status");
        assertThat(back.schema).isEqualTo(2);
        assertThat(back.mode).isEqualTo("full");
        assertThat(back.stage).isZero();
        assertThat(back.createdAt).isEqualTo("2026-12-13T10:00:00Z");
        assertThat(store.exists("order-status")).isTrue();
        assertThat(store.list()).containsExactly("order-status");
    }

    @Test
    void createRefusesAnExistingFeature() {
        created();
        assertThatThrownBy(this::created)
                .isInstanceOfSatisfying(AisdlcException.class, e -> assertThat(e.exitCode()).isEqualTo(3));
    }

    @Test
    void writeIncrementsRevisionAndUpdatesTimestamp() {
        FeatureState s = created();
        clock.advance(Duration.ofMinutes(1));
        s.stage = 1;
        store.write(s);
        assertThat(s.revision).isEqualTo(2);
        assertThat(s.updatedAt).isEqualTo("2026-12-13T10:01:00Z");
        FeatureState back = store.read("order-status");
        assertThat(back.revision).isEqualTo(2);
        assertThat(back.stage).isEqualTo(1);
        assertThat(back.createdAt).isEqualTo("2026-12-13T10:00:00Z");
    }

    @Test
    void staleRevisionThrowsConflict() {
        created();
        FeatureState a = store.read("order-status");
        FeatureState b = store.read("order-status");
        a.stage = 1;
        store.write(a);
        b.stage = 2;
        assertThatThrownBy(() -> store.write(b))
                .isInstanceOf(ConflictException.class)
                .isInstanceOfSatisfying(AisdlcException.class, e -> assertThat(e.exitCode()).isEqualTo(3));
        assertThat(store.read("order-status").stage).isEqualTo(1);
    }

    @Test
    void writingARevisionedStateWhenTheFileIsGoneIsAConflict() throws Exception {
        FeatureState s = created();
        Files.delete(repo.resolve(".aisdlc/local/order-status.json"));
        assertThatThrownBy(() -> store.write(s)).isInstanceOf(ConflictException.class);
    }

    @Test
    void updateReadsChangesAndWritesUnderOneLock() {
        created();
        FeatureState s = store.update("order-status", st -> {
            st.stage = 4;
            st.grill.round = 1;
            st.grill.asked.add("GQ-003");
            st.skipped.add(new FeatureState.Skip(1, "no docx", clock.iso()));
            st.overrides.add(new FeatureState.Override(3, "contract", "known", clock.iso()));
            st.record(clock, "step.issued", new LinkedHashMap<>(Map.of("id", "S-1")));
        });
        assertThat(s.revision).isEqualTo(2);
        FeatureState back = store.read("order-status");
        assertThat(back.stage).isEqualTo(4);
        assertThat(back.grill.asked).containsExactly("GQ-003");
        assertThat(back.skipped).singleElement().satisfies(k -> assertThat(k.reason).isEqualTo("no docx"));
        assertThat(back.overrides).singleElement().satisfies(o -> assertThat(o.check).isEqualTo("contract"));
        assertThat(back.history).singleElement().satisfies(h -> {
            assertThat(h.event).isEqualTo("step.issued");
            assertThat(h.detail).containsEntry("id", "S-1");
        });
    }

    @Test
    void roundTripOfEveryStateSection() {
        created();
        store.update("order-status", st -> {
            st.branches.put("plan", "aisdlc/order-status/plan");
            st.ingest = new FeatureState.Ingest();
            st.ingest.source = "x.docx";
            st.ingest.sha256 = "ab";
            st.ingest.at = clock.iso();
            st.contract = new FeatureState.ContractRef();
            st.contract.name = "orders-api";
            st.run = new FeatureState.Run();
            st.run.id = "R-1";
            st.run.frontEnd = "cli";
            st.openStep = new FeatureState.OpenStep();
            st.openStep.id = "S-1";
            st.openStep.kind = "ask";
            st.openStep.answer.put("questionId", "GQ-003");
            st.clarify.attempts = 1;
        });
        FeatureState b = store.read("order-status");
        assertThat(b.branches).containsEntry("plan", "aisdlc/order-status/plan");
        assertThat(b.ingest.source).isEqualTo("x.docx");
        assertThat(b.contract.name).isEqualTo("orders-api");
        assertThat(b.contract.checkedSha256).isNull();
        assertThat(b.run.id).isEqualTo("R-1");
        assertThat(b.openStep.answer).containsEntry("questionId", "GQ-003");
        assertThat(b.clarify.attempts).isEqualTo(1);
        FeatureState copy = b.copy();
        copy.stage = 9;
        assertThat(b.stage).isNotEqualTo(9);
        assertThat(copy.openStep.id).isEqualTo("S-1");
    }

    @Test
    void readOfMissingFeatureIsAUsageError() {
        assertThatThrownBy(() -> store.read("nothing"))
                .isInstanceOfSatisfying(AisdlcException.class, e -> {
                    assertThat(e.exitCode()).isEqualTo(2);
                    assertThat(e.getMessage()).contains("aisdlc start nothing");
                });
        assertThat(store.exists("nothing")).isFalse();
        assertThat(store.list()).isEmpty();
    }

    @Test
    void listIgnoresGuardStateAndOtherFiles() throws Exception {
        created();
        store.create(FeatureState.create("another-one", "understand", clock));
        Files.writeString(repo.resolve(".aisdlc/local/guard.json"), "{}");
        Files.writeString(repo.resolve(".aisdlc/local/notes.txt"), "x");
        assertThat(store.list()).containsExactly("another-one", "order-status");
    }

    @Test
    void lockIsReleasedAfterEachWriteAndNoTempFilesRemain() throws Exception {
        created();
        assertThat(repo.resolve(".aisdlc/local/state.lock")).doesNotExist();
        try (Stream<Path> s = Files.list(repo.resolve(".aisdlc/local"))) {
            assertThat(s.map(p -> p.getFileName().toString()).toList())
                    .containsExactlyInAnyOrder("order-status.json", "order-status.hash");
        }
    }

    @Test
    void aFreshLockRefusesWithExit3() throws Exception {
        created();
        Path lock = repo.resolve(".aisdlc/local/state.lock");
        Files.writeString(lock, "someone else\n");
        Files.setLastModifiedTime(lock, FileTime.from(T0.minusSeconds(10)));
        StateStore quick = new StateStore(repo, clock).lockWait(Duration.ofMillis(150));
        assertThatThrownBy(() -> quick.update("order-status", s -> s.stage = 1))
                .isInstanceOfSatisfying(AisdlcException.class, e -> {
                    assertThat(e.exitCode()).isEqualTo(3);
                    assertThat(e.getMessage()).contains("locked");
                });
        assertThat(lock).exists();
        assertThat(store.read("order-status").stage).isZero();
    }

    @Test
    void aStaleLockIsBroken() throws Exception {
        created();
        Path lock = repo.resolve(".aisdlc/local/state.lock");
        Files.writeString(lock, "dead process\n");
        Files.setLastModifiedTime(lock, FileTime.from(T0.minusSeconds(61)));
        store.update("order-status", s -> s.stage = 2);
        assertThat(store.read("order-status").stage).isEqualTo(2);
        assertThat(lock).doesNotExist();
    }

    @Test
    void aLockOfExactlySixtySecondsIsNotYetStale() throws Exception {
        created();
        Path lock = repo.resolve(".aisdlc/local/state.lock");
        Files.writeString(lock, "x\n");
        Files.setLastModifiedTime(lock, FileTime.from(T0.minusSeconds(60)));
        StateStore quick = new StateStore(repo, clock).lockWait(Duration.ofMillis(100));
        assertThatThrownBy(() -> quick.update("order-status", s -> s.stage = 1)).isInstanceOf(AisdlcException.class);
    }

    @Test
    void concurrentUpdatesDoNotLoseWrites() throws Exception {
        created();
        StateStore real = new StateStore(repo).lockWait(Duration.ofSeconds(30));
        int threads = 6;
        int perThread = 10;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<?>> fs = new java.util.ArrayList<>();
            for (int t = 0; t < threads; t++) {
                fs.add(pool.submit(() -> {
                    for (int i = 0; i < perThread; i++) {
                        real.update("order-status", s -> s.clarify.attempts++);
                    }
                }));
            }
            for (Future<?> f : fs) {
                f.get();
            }
        } finally {
            pool.shutdownNow();
        }
        FeatureState s = real.read("order-status");
        assertThat(s.clarify.attempts).isEqualTo(threads * perThread);
        assertThat(s.revision).isEqualTo(1 + threads * perThread);
        assertThat(real.check("order-status").ok()).isTrue();
    }

    @Test
    void lockedRunsTheActionUnderTheLock() {
        String seen = store.locked(() -> Files.exists(repo.resolve(".aisdlc/local/state.lock")) ? "held" : "free");
        assertThat(seen).isEqualTo("held");
        assertThat(repo.resolve(".aisdlc/local/state.lock")).doesNotExist();
    }

    // ---- check state ----

    @Test
    void checkIsOkAfterAWriteAndKeepsHashOfLastWrite() throws Exception {
        created();
        assertThat(store.check("order-status")).satisfies(c -> {
            assertThat(c.ok()).isTrue();
            assertThat(c.problems()).isEmpty();
        });
        Path hash = repo.resolve(".aisdlc/local/order-status.hash");
        assertThat(Files.readString(hash).trim()).isEqualTo(Ids.sha256(repo.resolve(".aisdlc/local/order-status.json")));
        store.update("order-status", s -> s.stage = 1);
        assertThat(store.check("order-status").ok()).isTrue();
        assertThat(Files.readString(hash).trim()).isEqualTo(Ids.sha256(repo.resolve(".aisdlc/local/order-status.json")));
    }

    @Test
    void checkReportsAFileChangedOutsideTheJar() throws Exception {
        created();
        Path file = repo.resolve(".aisdlc/local/order-status.json");
        Files.writeString(file, Files.readString(file).replace("\"stage\": 0", "\"stage\": 5"));
        StateStore.Check c = store.check("order-status");
        assertThat(c.ok()).isFalse();
        assertThat(c.problems()).anyMatch(p -> p.contains("changed outside the jar"));
        assertThat(c.feature()).isEqualTo("order-status");
    }

    @Test
    void checkReportsMissingHashMissingFileAndUnreadableFile() throws Exception {
        assertThat(store.check("order-status").problems()).anyMatch(p -> p.contains("no state"));
        created();
        Path file = repo.resolve(".aisdlc/local/order-status.json");
        Path hash = repo.resolve(".aisdlc/local/order-status.hash");
        Files.delete(hash);
        assertThat(store.check("order-status").problems()).anyMatch(p -> p.contains("no hash record"));
        Files.writeString(hash, Ids.sha256(file) + "\n");
        assertThat(store.check("order-status").ok()).isTrue();
        Files.writeString(file, "{not json");
        Files.writeString(hash, Ids.sha256(file) + "\n");
        assertThat(store.check("order-status").problems()).anyMatch(p -> p.contains("cannot be read"));
        Files.delete(file);
        assertThat(store.check("order-status").problems()).anyMatch(p -> p.contains("missing"));
    }

    @Test
    void checkReportsWrongFeatureNameSchemaAndRevision() throws Exception {
        created();
        Path file = repo.resolve(".aisdlc/local/order-status.json");
        Path hash = repo.resolve(".aisdlc/local/order-status.hash");
        String text = Files.readString(file)
                .replace("\"feature\": \"order-status\"", "\"feature\": \"other\"")
                .replace("\"schema\": 2", "\"schema\": 7")
                .replace("\"revision\": 1", "\"revision\": 0");
        Files.writeString(file, text);
        Files.writeString(hash, Ids.sha256(file) + "\n");
        assertThat(store.check("order-status").problems()).hasSize(3);
    }

    @Test
    void writingAnUnreadableStateIsRefused() throws Exception {
        FeatureState s = created();
        Files.writeString(repo.resolve(".aisdlc/local/order-status.json"), "{broken");
        assertThatThrownBy(() -> store.write(s))
                .isInstanceOfSatisfying(AisdlcException.class, e -> assertThat(e.exitCode()).isEqualTo(3));
    }

    @Test
    void invalidFeatureNamesAreRejectedEarly() {
        assertThatThrownBy(() -> store.read("../evil")).isInstanceOf(AisdlcException.class);
        FeatureState bad = new FeatureState();
        bad.feature = "Bad Name";
        assertThatThrownBy(() -> store.write(bad)).isInstanceOf(AisdlcException.class);
    }
}
