package aisdlc.core;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Schema 3 (slice 2, O-114): stage 12 is the retro and a feature is complete at stage 13. A schema-2 state at stage 12 in
 * mode full or quick (complete under the old numbers) reads as stage 13; every other field is kept, also through a write
 * (the install module's migration rewrites old states through {@link FeatureState}).
 */
class StateSchema3Test {

    /** A schema-2 state with every field slice 2 added before step 5, each holding a value. */
    static final String FULL_SCHEMA2 = """
            {
              "schema": 2,
              "feature": "order-status",
              "mode": "full",
              "stage": 12,
              "revision": 41,
              "createdAt": "2026-12-01T10:00:00Z",
              "updatedAt": "2026-12-10T10:00:00Z",
              "phase": 2,
              "quick": null,
              "branches": { "plan": "aisdlc/order-status/plan" },
              "skipped": [ { "stage": 9, "phase": "P2", "reason": "reviewed by hand", "at": "2026-12-05T10:00:00Z" } ],
              "overrides": [ { "stage": 5, "check": "exit check of stage 5 (clarify)", "reason": "accepted", "at": "2026-12-03T10:00:00Z" } ],
              "ingest": { "source": "design.docx", "sha256": "aa", "at": "2026-12-01T11:00:00Z" },
              "inputs": { "doneAt": "2026-12-01T12:00:00Z", "hashes": { "notes.md": "bb", "inputs/standards/manifest.json": "cc" } },
              "knowledge": {
                "applied": [ { "id": "integration.carrier-gateway", "source": "team", "sha256": "dd", "matchedBy": "artifact",
                               "where": "artifact com.acme:carrier-client in pom.xml", "at": "2026-12-02T10:00:00Z",
                               "drift": { "artifact": "com.acme:carrier-client", "major": 2, "version": "3.1.0" } } ],
                "waivers": [ { "id": "security.endpoint-auth", "reason": "the gateway checks it", "task": "P1-T2", "rule": "M2",
                               "at": "2026-12-04T10:00:00Z" } ],
                "gaps": [ { "task": "P2-T1", "id": "security.endpoint-auth", "source": "team", "matchedBy": "files",
                            "where": "files **/*Controller.java matched X", "at": "2026-12-06T10:00:00Z" } ],
                "flags": [ { "skill": "integration.carrier-gateway", "says": "2.x", "but": "the parent manages 3.x", "where": "pom" } ],
                "tasks": { "P1-T2": { "rules": [ { "id": "security.endpoint-auth", "source": "team", "matchedBy": "operations",
                                                  "where": "the task names operations" } ],
                                     "uses": [ "concurrency.parallel-calls" ],
                                     "brief": [ { "id": "security.endpoint-auth", "source": "team", "sha256": "ee", "origin": "rule" } ],
                                     "commits": { "team": "abc" }, "at": "2026-12-04T11:00:00Z" } },
                "reviews": { "P1": { "round": 1, "skills": [ { "id": "security.endpoint-auth", "source": "team", "sha256": "ee",
                                                              "origin": "used" } ],
                                     "changed": [ "security.endpoint-auth" ], "commits": { "team": "abc" }, "at": "2026-12-05T09:00:00Z" } },
                "newSinceClarifications": [ "resilience.timeouts" ],
                "notices": [ "Knowledge gap in P2-T1" ]
              },
              "contract": { "name": "orders-api", "pinnedSha256": "p", "checkedSha256": "c", "effectiveSha256": "e",
                            "redUntil": { "task": "P1-T3", "since": "2026-12-04T10:00:00Z", "reason": "late answer" } },
              "grill": { "round": 2, "batch": false, "lastRoundAt": "2026-12-02T12:00:00Z", "asked": [ "GQ-001" ],
                         "tracks": { "functional": { "round": 2, "issuedAt": "2026-12-02T12:00:00Z", "reportedAt": "2026-12-02T12:10:00Z",
                                                     "sources": "s1" },
                                     "technical": { "round": 2, "issuedAt": "2026-12-02T12:20:00Z", "reportedAt": "2026-12-02T12:30:00Z",
                                                    "sources": "s2", "attempts": 1 } },
                         "due": [ "technical" ] },
              "clarify": { "attempts": 1, "commentsSha256": "ff" },
              "phases": [ { "id": "P1", "title": "First", "branch": "aisdlc/order-status/p1", "base": "aisdlc/order-status/plan",
                            "baseCommit": "111", "createdAt": "2026-12-04T10:00:00Z",
                            "review": { "rounds": 2, "lastRoundAt": "2026-12-05T10:00:00Z", "lastFixAt": "2026-12-05T11:00:00Z" } } ],
              "work": { "P1-T2": { "kind": "task", "phase": "P1", "startCommit": "111", "status": "done", "failed": 1,
                                   "pendingCheck": { "kind": "tests" },
                                   "attempts": [ { "n": 1, "step": "S-1", "agent": "aisdlc:builder", "model": "m", "reportedModel": "r",
                                                   "issuedAt": "2026-12-04T10:00:00Z", "reportedAt": "2026-12-04T10:30:00Z",
                                                   "result": "red", "counted": true, "precheck": "PC-0001", "ref": "refs/x",
                                                   "summary": "compile" } ],
                                   "redRuns": [ "T-0001" ], "commit": "222", "finishedBy": "agent" } },
              "prechecks": [ { "id": "PC-0001", "at": "2026-12-04T10:31:00Z", "treeHash": "t", "result": "red", "counted": true,
                               "work": "P1-T2" } ],
              "acceptedSkips": [ { "test": "A#b", "reason": "flaky", "at": "2026-12-04T10:40:00Z", "step": "S-2" } ],
              "documents": { "plan": { "acceptedBlob": "b1", "lockedAt": "2026-12-04T09:00:00Z" },
                             "clarifications": { "acceptedBlob": "b2", "lockedAt": "2026-12-03T09:00:00Z" },
                             "patches": { "acceptedBlob": "b3", "lockedAt": "2026-12-03T09:00:00Z" },
                             "pendingAgents": [ "aisdlc:planner" ] },
              "plan": { "attempts": 1, "commentsSha256": "cs",
                        "revisions": [ { "id": "REV-1", "kind": "late-answer", "reason": "r", "by": "jar", "question": "GQ-009",
                                         "task": "P1-T3", "at": "2026-12-04T12:00:00Z", "added": [ "P1-T4" ], "changed": [],
                                         "superseded": [] } ],
                        "pendingRevise": { "id": "REV-2", "kind": "comments", "reason": "x", "question": null, "task": null,
                                           "attempts": 0 } },
              "lateAnswers": { "processed": [ "GQ-009" ], "pending": [ "GQ-010" ] },
              "prs": [ { "kind": "phase", "phase": "P1", "branch": "aisdlc/order-status/p1", "target": "aisdlc/order-status/plan",
                         "preparedAt": "2026-12-06T10:00:00Z", "headCommit": "333", "file": "f", "link": "l", "number": 102,
                         "recordedAt": "2026-12-06T10:05:00Z",
                         "retargets": [ { "target": "main", "preparedAt": "2026-12-07T10:00:00Z", "recordedAt": "2026-12-07T10:01:00Z" } ],
                         "merged": { "at": "2026-12-08T10:00:00Z", "commit": "444", "by": "developer" }, "outcome": "minor",
                         "completedIntoPhaseBranch": false } ],
              "fix": { "phase": "P1", "n": 1, "commentsSha256": "fc", "startedAt": "2026-12-07T09:00:00Z",
                       "returnTo": { "branch": "main", "stage": 12 } },
              "mechanical": { "kind": "precheck", "id": "PC-0009", "startedAt": "2026-12-07T09:30:00Z", "pid": 77 },
              "completedAt": "2026-12-10T10:00:00Z",
              "rebuiltAt": "2026-12-09T10:00:00Z",
              "link": { "homeRepo": "D:/repos/orders", "homeRepoId": "0123456789ab", "homeFeature": "order-status", "at": "2026-12-01T10:00:00Z" },
              "needs": [ { "task": "P2-T1", "need": "util-x#P1", "reason": "built by hand", "at": "2026-12-04T10:00:00Z" } ],
              "run": { "id": "R-1", "startedAt": "2026-12-10T09:00:00Z", "leaseUntil": "2026-12-10T13:00:00Z", "frontEnd": "ui" },
              "openStep": { "id": "S-9", "kind": "agent", "tokenSha256": "tk", "issuedAt": "2026-12-10T09:00:00Z",
                            "leaseUntil": "2026-12-10T13:00:00Z", "frontEnd": "ui", "pid": 4242, "sdkSessionId": "sess",
                            "answer": { "kind": "agent" } },
              "history": [ { "at": "2026-12-10T10:00:00Z", "event": "feature.complete", "detail": {} } ]
            }
            """;

    @TempDir
    Path repo;

    StateStore store;
    Path file;

    @BeforeEach
    void setUp() throws IOException {
        Git.init(repo);
        store = new StateStore(repo, Clock.manual(Instant.parse("2026-12-15T10:00:00Z")));
        file = repo.resolve(".aisdlc/local/order-status.json");
        Files.createDirectories(file.getParent());
    }

    private void write(String text) throws IOException {
        Files.writeString(file, text);
    }

    @Test
    void aSchema2StateAtStage12ReadsAsComplete13() throws IOException {
        write(FULL_SCHEMA2);
        FeatureState s = store.read("order-status");
        assertThat(FeatureState.SCHEMA).isEqualTo(3);
        assertThat(s.schema).isEqualTo(3);
        assertThat(s.stage).isEqualTo(13);
        assertThat(s.completedAt).isEqualTo("2026-12-10T10:00:00Z");
        assertThat(s.retro).as("no retro ran on an old state").isNull();
        assertThat(Files.readString(file)).as("reading changes nothing on disk").isEqualTo(FULL_SCHEMA2);
    }

    @Test
    void aSchema2StateInQuickModeAtStage12ReadsAs13Too() throws IOException {
        write(FULL_SCHEMA2.replace("\"mode\": \"full\"", "\"mode\": \"quick\""));
        assertThat(store.read("order-status").stage).isEqualTo(13);
    }

    @Test
    void aSchema2StateAtStage11KeepsItsStage() throws IOException {
        write(FULL_SCHEMA2.replace("\"stage\": 12,", "\"stage\": 11,"));
        FeatureState s = store.read("order-status");
        assertThat(s.stage).isEqualTo(11);
        assertThat(s.schema).isEqualTo(3);
    }

    @Test
    void anUnderstandStateKeepsItsStage() throws IOException {
        write(FULL_SCHEMA2.replace("\"mode\": \"full\"", "\"mode\": \"understand\"").replace("\"stage\": 12,", "\"stage\": 6,"));
        assertThat(store.read("order-status").stage).isEqualTo(6);
    }

    @Test
    void aSchema3StateAtStage12IsAtTheRetro() throws IOException {
        write(FULL_SCHEMA2.replace("\"schema\": 2,", "\"schema\": 3,"));
        assertThat(store.read("order-status").stage).isEqualTo(12);
    }

    @Test
    void aSchema1StateAtStage12ReadsAs13() throws IOException {
        write(FULL_SCHEMA2.replace("\"schema\": 2,", "\"schema\": 1,"));
        assertThat(store.read("order-status").stage).isEqualTo(13);
    }

    @Test
    void rewritingKeepsEveryOtherFieldAndABackup() throws IOException {
        write(FULL_SCHEMA2);
        JsonNode before = Json.parse(FULL_SCHEMA2);
        store.update("order-status", s -> { }); // what RepoRegistry.migrate does for each older state
        JsonNode after = Json.readTree(file);
        assertThat(after.get("schema").asInt()).isEqualTo(3);
        assertThat(after.get("stage").asInt()).isEqualTo(13);
        assertThat(after.get("revision").asLong()).isEqualTo(42);
        assertThat(after.path("fix").path("returnTo").path("stage").asInt()).as("a fix opened when complete").isEqualTo(13);
        ((com.fasterxml.jackson.databind.node.ObjectNode) before.path("fix").path("returnTo")).put("stage", 13);
        List<String> lost = new ArrayList<>();
        kept("", before, after, Set.of("schema", "stage", "revision", "updatedAt"), lost);
        assertThat(lost).as("fields dropped or changed by the rewrite").isEmpty();
        assertThat(after.has("retro")).as("no retro key until a retro runs").isFalse();
        assertThat(repo.resolve(".aisdlc/local/order-status.json.schema2.bak")).hasContent(FULL_SCHEMA2);
        assertThat(store.read("order-status").stage).as("read again: no second bump").isEqualTo(13);
        assertThat(store.check("order-status").ok()).isTrue();
    }

    @Test
    void theRetroRoundTrips() throws IOException {
        write(FULL_SCHEMA2.replace("\"schema\": 2,", "\"schema\": 3,"));
        store.update("order-status", s -> {
            FeatureState.Retro r = s.retroOrNew();
            r.seen.add("gap:P2-T1:security.endpoint-auth");
            FeatureState.RetroRun run = new FeatureState.RetroRun();
            run.step = "S-77";
            run.issuedAt = "2026-12-15T10:00:00Z";
            run.signals = 3;
            run.newSignals = 1;
            run.keys.add("gap:P2-T1:security.endpoint-auth");
            run.suggestions = 2;
            r.runs.add(run);
            r.report = ".aisdlc/local/retro/order-status.md";
            r.json = ".aisdlc/local/retro/order-status.json";
        });
        String text = Files.readString(file);
        assertThat(text.indexOf("\"retro\"")).isGreaterThan(text.indexOf("\"knowledge\"")).isLessThan(text.indexOf("\"contract\""));
        FeatureState back = store.read("order-status");
        assertThat(back.retro.seen).containsExactly("gap:P2-T1:security.endpoint-auth");
        assertThat(back.retro.run("S-77").suggestions).isEqualTo(2);
        assertThat(back.retro.run("S-77").reportedAt).isNull();
        assertThat(back.retro.report).isEqualTo(".aisdlc/local/retro/order-status.md");
    }

    /** Every field of {@code before} is in {@code after} with the same value, apart from the top-level {@code skip}. */
    private static void kept(String path, JsonNode before, JsonNode after, Set<String> skip, List<String> lost) {
        if (after == null || after.isMissingNode()) {
            lost.add(path + " is gone");
            return;
        }
        if (before.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> it = before.fields();
            while (it.hasNext()) {
                Map.Entry<String, JsonNode> e = it.next();
                if (path.isEmpty() && skip.contains(e.getKey())) {
                    continue;
                }
                if (e.getValue().isNull()) {
                    if (after.has(e.getKey()) && !after.get(e.getKey()).isNull()) {
                        lost.add(path + "/" + e.getKey() + " was null");
                    }
                    continue;
                }
                kept(path + "/" + e.getKey(), e.getValue(), after.get(e.getKey()), skip, lost);
            }
        } else if (before.isArray()) {
            if (!after.isArray() || after.size() != before.size()) {
                lost.add(path + " has " + after.size() + " items, not " + before.size());
                return;
            }
            for (int i = 0; i < before.size(); i++) {
                kept(path + "[" + i + "]", before.get(i), after.get(i), skip, lost);
            }
        } else if (!before.equals(after)) {
            lost.add(path + ": " + before + " became " + after);
        }
    }
}
