package aisdlc.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Slice 1c's optional state fields (spec 6.6; WP28): {@code openStep.pid}, {@code openStep.sdkSessionId} and
 * {@code clarify.commentsSha256}. The schema stays 2: a file without them reads, and they are absent from the file
 * while null.
 */
class StateSlice1cFieldsTest {

    /** A schema-2 file as slice 1b's jar writes it: an open UI step and clarify attempts, none of the new fields. */
    static final String SCHEMA2_WITHOUT_NEW_FIELDS = """
            {
              "schema": 2,
              "feature": "order-status",
              "mode": "full",
              "stage": 5,
              "revision": 4,
              "createdAt": "2026-12-13T09:00:00Z",
              "updatedAt": "2026-12-13T09:30:00Z",
              "phase": 0,
              "branches": { "plan": "aisdlc/order-status/plan" },
              "grill": { "round": 2, "batch": false, "lastRoundAt": "2026-12-13T09:10:00Z", "asked": [] },
              "clarify": { "attempts": 1 },
              "plan": { "attempts": 0, "commentsSha256": null, "revisions": [], "pendingRevise": null },
              "run": { "id": "R-1", "startedAt": "2026-12-13T09:30:00Z", "leaseUntil": "2026-12-13T13:30:00Z", "frontEnd": "ui" },
              "openStep": {
                "id": "S-000000000001",
                "kind": "agent",
                "tokenSha256": "abc",
                "issuedAt": "2026-12-13T09:30:00Z",
                "leaseUntil": "2026-12-13T13:30:00Z",
                "frontEnd": "ui",
                "answer": { "kind": "agent", "id": "S-000000000001" }
              },
              "history": []
            }
            """;

    @TempDir
    Path repo;

    StateStore store;
    Path file;

    @BeforeEach
    void setUp() throws IOException {
        store = new StateStore(repo, Clock.manual(Instant.parse("2026-12-13T10:00:00Z")));
        file = repo.resolve(".aisdlc/local/order-status.json");
        Files.createDirectories(file.getParent());
        Files.writeString(file, SCHEMA2_WITHOUT_NEW_FIELDS);
    }

    @Test
    void aSchema2FileWithoutTheNewFieldsReads() {
        FeatureState s = store.read("order-status");
        assertThat(s.schema).isEqualTo(FeatureState.SCHEMA); // read on the current schema (3 since slice 2)
        assertThat(s.clarify.attempts).isEqualTo(1);
        assertThat(s.clarify.commentsSha256).isNull();
        assertThat(s.openStep.id).isEqualTo("S-000000000001");
        assertThat(s.openStep.frontEnd).isEqualTo("ui");
        assertThat(s.openStep.pid).isNull();
        assertThat(s.openStep.sdkSessionId).isNull();
    }

    @Test
    void whileNullTheNewFieldsStayOutOfTheFile() throws IOException {
        store.update("order-status", s -> s.stage = 5);
        String text = Files.readString(file);
        assertThat(text).doesNotContain("\"pid\"").doesNotContain("sdkSessionId");
        assertThat(text).contains("\"clarify\": {\n    \"attempts\": 1\n  }");
        assertThat(store.read("order-status").schema).isEqualTo(FeatureState.SCHEMA);
    }

    @Test
    void theNewFieldsRoundTripInTheirPlace() throws IOException {
        store.update("order-status", s -> {
            s.openStep.pid = 4242L;
            s.openStep.sdkSessionId = "session-1";
            s.clarify.commentsSha256 = "f00d";
        });
        FeatureState b = store.read("order-status");
        assertThat(b.openStep.pid).isEqualTo(4242L);
        assertThat(b.openStep.sdkSessionId).isEqualTo("session-1");
        assertThat(b.clarify.commentsSha256).isEqualTo("f00d");
        String text = Files.readString(file);
        assertThat(text.indexOf("\"frontEnd\": \"ui\",\n    \"pid\": 4242,\n    \"sdkSessionId\": \"session-1\",\n    \"answer\""))
                .as("pid and sdkSessionId come after frontEnd, before answer").isPositive();
        assertThat(text).contains("\"attempts\": 1,\n    \"commentsSha256\": \"f00d\"");
    }
}
