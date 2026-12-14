package aisdlc.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Schema 2 (O-17), and schema 3 since slice 2 (O-114): migration on read, a backup on the first write, and no writing
 * over a newer schema. A schema-1 file reads on the current schema.
 */
class StateSchema2Test {

    @TempDir
    Path repo;

    Clock.Manual clock;
    StateStore store;
    Path stateFile;

    @BeforeEach
    void setUp() throws IOException {
        Git.init(repo);
        clock = Clock.manual(Instant.parse("2026-12-13T10:00:00Z"));
        store = new StateStore(repo, clock);
        stateFile = repo.resolve(".aisdlc/local/order-status.json");
        Files.createDirectories(stateFile.getParent());
        try (InputStream in = getClass().getResourceAsStream("/aisdlc/core/state-schema1.json")) {
            Files.write(stateFile, in.readAllBytes());
        }
    }

    @Test
    void aSchema1FileReadsAsSchema2WithEmptyNewFields() {
        FeatureState s = store.read("order-status");
        assertThat(s.schema).isEqualTo(FeatureState.SCHEMA);
        // what the file held is untouched
        assertThat(s.stage).isEqualTo(5);
        assertThat(s.revision).isEqualTo(7);
        assertThat(s.grill.asked).containsExactly("GQ-001", "GQ-002");
        assertThat(s.contract.name).isEqualTo("orders-api");
        assertThat(s.history).hasSize(1);
        // the new fields are empty
        assertThat(s.phase).isZero();
        assertThat(s.quick).isNull();
        assertThat(s.phases).isEmpty();
        assertThat(s.work).isEmpty();
        assertThat(s.prechecks).isEmpty();
        assertThat(s.acceptedSkips).isEmpty();
        assertThat(s.documents).isNotNull();
        assertThat(s.documents.plan.acceptedBlob).isNull();
        assertThat(s.documents.plan.lockedAt).isNull();
        assertThat(s.documents.clarifications.lockedAt).isNull();
        assertThat(s.documents.patches.lockedAt).isNull();
        assertThat(s.documents.pendingAgents).isEmpty();
        assertThat(s.plan.attempts).isZero();
        assertThat(s.plan.commentsSha256).isNull();
        assertThat(s.plan.revisions).isEmpty();
        assertThat(s.plan.pendingRevise).isNull();
        assertThat(s.lateAnswers.processed).isEmpty();
        assertThat(s.lateAnswers.pending).isEmpty();
        assertThat(s.contract.effectiveSha256).isNull();
        assertThat(s.contract.redUntil).isNull();
        assertThat(s.prs).isEmpty();
        assertThat(s.fix).isNull();
        assertThat(s.mechanical).isNull();
        assertThat(s.completedAt).isNull();
        assertThat(s.rebuiltAt).isNull();
    }

    @Test
    void readingDoesNotChangeTheFile() throws IOException {
        String before = Files.readString(stateFile);
        store.read("order-status");
        assertThat(Files.readString(stateFile)).isEqualTo(before);
        assertThat(repo.resolve(".aisdlc/local/order-status.json.schema1.bak")).doesNotExist();
    }

    @Test
    void theFirstWriteKeepsACopyAndWritesTheCurrentSchema() throws IOException {
        String old = Files.readString(stateFile);
        FeatureState s = store.read("order-status");
        s.stage = 6;
        store.write(s);
        Path backup = repo.resolve(".aisdlc/local/order-status.json.schema1.bak");
        assertThat(backup).exists();
        assertThat(Files.readString(backup)).isEqualTo(old);
        JsonNode now = Json.readTree(stateFile);
        assertThat(now.get("schema").asInt()).isEqualTo(FeatureState.SCHEMA);
        assertThat(now.get("revision").asLong()).isEqualTo(8);
        assertThat(now.get("stage").asInt()).isEqualTo(6);
        assertThat(now.has("phases")).isTrue();
        assertThat(now.has("documents")).isTrue();
        // a second write leaves the backup as it was
        s.stage = 7;
        store.write(s);
        assertThat(Files.readString(backup)).isEqualTo(old);
        assertThat(store.check("order-status").ok()).isTrue();
    }

    @Test
    void updateMigratesAndBacksUpToo() {
        store.update("order-status", st -> st.stage = 6);
        assertThat(repo.resolve(".aisdlc/local/order-status.json.schema1.bak")).exists();
        assertThat(store.read("order-status").schema).isEqualTo(FeatureState.SCHEMA);
    }

    @Test
    void aNewFileIsOnTheCurrentSchemaAndHasNoBackup() {
        store.create(FeatureState.create("other", "full", clock));
        assertThat(store.read("other").schema).isEqualTo(FeatureState.SCHEMA);
        assertThat(repo.resolve(".aisdlc/local/other.json.schema1.bak")).doesNotExist();
    }

    @Test
    void aNewerSchemaIsRefusedOnWriteAndLeftAlone() throws IOException {
        FeatureState s = store.read("order-status");
        String text = Files.readString(stateFile).replace("\"schema\": 1", "\"schema\": 4");
        Files.writeString(stateFile, text);
        s.stage = 6;
        assertThatThrownBy(() -> store.write(s))
                .isInstanceOfSatisfying(AisdlcException.class, e -> {
                    assertThat(e.exitCode()).isEqualTo(3);
                    assertThat(e.getMessage()).contains("newer aisdlc").contains("aisdlc update");
                });
        assertThatThrownBy(() -> store.update("order-status", st -> st.stage = 9))
                .isInstanceOfSatisfying(AisdlcException.class, e -> assertThat(e.exitCode()).isEqualTo(3));
        assertThat(Files.readString(stateFile)).isEqualTo(text);
        assertThat(repo.resolve(".aisdlc/local/order-status.json.schema1.bak")).doesNotExist();
        // reading it is still possible
        assertThat(store.read("order-status").stage).isEqualTo(5);
    }

    @Test
    void checkAcceptsSchema1And2AndFlagsANewerOne() throws IOException {
        TextFiles.writeAtomic(repo.resolve(".aisdlc/local/order-status.hash"), Ids.sha256(stateFile) + "\n");
        assertThat(store.check("order-status").ok()).isTrue();
        Files.writeString(stateFile, Files.readString(stateFile).replace("\"schema\": 1", "\"schema\": 4"));
        TextFiles.writeAtomic(repo.resolve(".aisdlc/local/order-status.hash"), Ids.sha256(stateFile) + "\n");
        assertThat(store.check("order-status").problems()).anyMatch(p -> p.contains("newer aisdlc"));
    }

    @Test
    void theNewFieldsRoundTrip() {
        FeatureState s = store.read("order-status");
        s.mode = FeatureState.MODE_QUICK;
        s.phase = 1;
        s.quick = new FeatureState.Quick();
        s.quick.description = "add a field";
        s.quick.apiChange = true;
        FeatureState.Phase p = new FeatureState.Phase();
        p.id = "P1";
        p.title = "First";
        p.branch = "aisdlc/order-status/p1";
        p.base = "aisdlc/order-status/plan";
        p.baseCommit = "abc";
        p.review.rounds = 2;
        s.phases.add(p);
        FeatureState.Work w = new FeatureState.Work();
        w.kind = "task";
        w.phase = "P1";
        w.failed = 1;
        w.pendingCheck = new java.util.LinkedHashMap<>(java.util.Map.of("kind", "precheck"));
        FeatureState.Attempt a = new FeatureState.Attempt();
        a.n = 1;
        a.agent = "aisdlc:builder";
        a.result = "red";
        a.counted = true;
        w.attempts.add(a);
        w.redRuns.add("T-0004");
        s.work.put("P1-T2", w);
        FeatureState.PrecheckEntry pc = new FeatureState.PrecheckEntry();
        pc.id = "PC-0001";
        s.addPrecheck(pc);
        s.documents.pendingAgents.add("aisdlc:planner");
        s.plan.pendingRevise = new FeatureState.PendingRevise();
        s.plan.pendingRevise.id = "REV-002";
        s.contract.redUntil = new FeatureState.RedUntil();
        s.contract.redUntil.task = "P2-T4";
        FeatureState.Pr pr = new FeatureState.Pr();
        pr.kind = "phase";
        pr.number = 101;
        FeatureState.Retarget rt = new FeatureState.Retarget();
        rt.target = "main";
        pr.retargets.add(rt);
        pr.merged = new FeatureState.Merged();
        pr.merged.by = "message";
        s.prs.add(pr);
        s.fix = new FeatureState.Fix();
        s.fix.returnTo = new FeatureState.ReturnTo();
        s.fix.returnTo.stage = 9;
        s.mechanical = new FeatureState.Mechanical();
        s.mechanical.pid = 1234;
        store.write(s);

        FeatureState b = store.read("order-status");
        assertThat(b.mode).isEqualTo("quick");
        assertThat(b.quick.apiChange).isTrue();
        assertThat(b.phases.get(0).review.rounds).isEqualTo(2);
        assertThat(b.phaseById("P1").title).isEqualTo("First");
        assertThat(b.work.get("P1-T2").attempts.get(0).result).isEqualTo("red");
        assertThat(b.work.get("P1-T2").pendingCheck).containsEntry("kind", "precheck");
        assertThat(b.work.get("P1-T2").status).isEqualTo("open");
        assertThat(b.prechecks).hasSize(1);
        assertThat(b.documents.pendingAgents).containsExactly("aisdlc:planner");
        assertThat(b.plan.pendingRevise.id).isEqualTo("REV-002");
        assertThat(b.contract.redUntil.task).isEqualTo("P2-T4");
        assertThat(b.prs.get(0).number).isEqualTo(101);
        assertThat(b.prs.get(0).retargets.get(0).target).isEqualTo("main");
        assertThat(b.prs.get(0).merged.by).isEqualTo("message");
        assertThat(b.fix.returnTo.stage).isEqualTo(9);
        assertThat(b.mechanical.pid).isEqualTo(1234);
    }

    @Test
    void theStateKeepsTheLast200PrecheckEntries() {
        FeatureState s = FeatureState.create("order-status", "full", clock);
        for (int i = 1; i <= 230; i++) {
            FeatureState.PrecheckEntry e = new FeatureState.PrecheckEntry();
            e.id = String.format("PC-%04d", i);
            s.addPrecheck(e);
        }
        assertThat(s.prechecks).hasSize(200);
        assertThat(s.prechecks.get(0).id).isEqualTo("PC-0031");
        assertThat(s.prechecks.get(199).id).isEqualTo("PC-0230");
    }

    @Test
    void nullsInAFileBecomeEmptyValues() throws IOException {
        Files.writeString(stateFile, Files.readString(stateFile).replace("\"schema\": 1,",
                "\"schema\": 2, \"phases\": null, \"work\": null, \"documents\": null, \"plan\": null, \"prs\": null,"));
        FeatureState s = store.read("order-status");
        assertThat(s.phases).isEmpty();
        assertThat(s.work).isEmpty();
        assertThat(s.documents.pendingAgents).isEmpty();
        assertThat(s.plan.revisions).isEmpty();
        assertThat(s.prs).isEmpty();
    }
}
