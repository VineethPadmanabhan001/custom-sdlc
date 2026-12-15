package aisdlc.evals.sdk;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.copilot.PermissionAsk;
import aisdlc.copilot.PermissionReply;
import aisdlc.core.Json;
import aisdlc.runner.PendingPermission;
import aisdlc.runner.PermissionOffer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletionStage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Refusals and their log (WP38): every decision of the eval permission broker is a line of permissions.jsonl. */
class EvalPermissionBrokerTest {

    @TempDir
    Path tmp;

    private PermissionAsk ask(String id, String kind, String field, String value) {
        var raw = JsonNodeFactory.instance.objectNode().put(field, value);
        return PermissionAsk.of(id, "session-1", "call-" + id, kind, raw);
    }

    private PermissionReply reply(EvalPermissionBroker b, PermissionAsk a) throws Exception {
        CompletionStage<PermissionReply> s = b.decide("order-status", a, PermissionOffer.onceOnly(a.requestId()));
        return s.toCompletableFuture().get();
    }

    private List<JsonNode> lines(Path file) throws IOException {
        List<JsonNode> out = new ArrayList<>();
        for (String l : Files.readAllLines(file)) {
            if (!l.isBlank()) {
                out.add(Json.parse(l));
            }
        }
        return out;
    }

    @Test
    void itAllowsWhatTheListAllowsAndRefusesTheRestAndLogsEach() throws Exception {
        Path ws = tmp.resolve("ws");
        Files.createDirectories(ws);
        Path log = tmp.resolve("out").resolve("permissions.jsonl");
        EvalPermissionBroker b = new EvalPermissionBroker(AllowList.parse(List.of("shell(aisdlc:*)", "shell(git status)", "write")),
                ws, List.of(), log);
        assertThat(log).as("an empty log exists from the start").exists().isEmptyFile();

        PermissionReply a1 = reply(b, ask("r1", "shell", "fullCommandText", "aisdlc questions add --from q.json"));
        PermissionReply a2 = reply(b, ask("r2", "shell", "fullCommandText", "git status"));
        PermissionReply a3 = reply(b, ask("r3", "write", "fileName", "docs/aisdlc/x/q.json"));
        PermissionReply a4 = reply(b, ask("r4", "read", "path", ws.resolve("README.md").toString()));
        PermissionReply r1 = reply(b, ask("r5", "shell", "fullCommandText", "git push origin main"));
        PermissionReply r2 = reply(b, ask("r6", "url", "url", "https://example.com"));
        PermissionReply r3 = reply(b, ask("r7", "read", "path", ws.getParent().resolve("outside.txt").toString()));

        assertThat(List.of(a1, a2, a3, a4)).allSatisfy(r -> assertThat(r.kind()).isEqualTo(PermissionReply.Kind.ALLOW_ONCE));
        assertThat(List.of(r1, r2, r3)).allSatisfy(r -> assertThat(r.kind()).isEqualTo(PermissionReply.Kind.REJECT));
        assertThat(r1.feedback()).startsWith("refused by the eval's allow list").contains("git push origin main");

        List<JsonNode> l = lines(log);
        assertThat(l).hasSize(7);
        assertThat(l.get(0).path("decision").asText()).isEqualTo("allow");
        assertThat(l.get(0).path("rule").asText()).isEqualTo("shell(aisdlc:*)");
        assertThat(l.get(0).path("by").asText()).isEqualTo("allow-list");
        assertThat(l.get(0).path("feature").asText()).isEqualTo("order-status");
        assertThat(l.get(0).path("command").asText()).isEqualTo("aisdlc questions add --from q.json");
        assertThat(l.get(0).path("raw").path("fullCommandText").asText()).as("the raw field names are kept (L7)").isNotEmpty();
        assertThat(l.get(3).path("rule").asText()).isEqualTo(AllowList.READ_INSIDE);
        assertThat(l.get(4).path("decision").asText()).isEqualTo("reject");
        assertThat(l.get(4).path("rule").isNull()).isTrue();
        assertThat(l.get(4).path("reason").asText()).contains("git push origin main");
        assertThat(l.get(5).path("kind").asText()).isEqualTo("url");
        assertThat(l.get(6).path("reason").asText()).contains("outside the workspace");

        assertThat(b.entries()).hasSize(7);
        assertThat(b.listRefusals()).extracting(EvalPermissionBroker.Entry::requestId).containsExactly("r5", "r6", "r7");
        assertThat(b.guardRefusals()).isEmpty();
    }

    @Test
    void itNeverApprovesForTheSession() throws Exception {
        Path ws = tmp.resolve("ws");
        Files.createDirectories(ws);
        EvalPermissionBroker b = new EvalPermissionBroker(AllowList.parse(AllowList.DEFAULT), ws, List.of(),
                tmp.resolve("p.jsonl"));
        PermissionAsk a = ask("r1", "shell", "fullCommandText", "aisdlc status");
        PermissionOffer offer = new PermissionOffer("r1", List.of(new PermissionOffer.Scope("aisdlc:status", "all `aisdlc status` calls")),
                key -> true);
        PermissionReply r = b.decide("f", a, offer).toCompletableFuture().get();
        assertThat(r.kind()).isEqualTo(PermissionReply.Kind.ALLOW_ONCE);
        assertThat(offer.chosen()).as("no scope is remembered for the run").isNull();
    }

    @Test
    void aRequestTheGuardsRefusedIsLoggedWithItsReasonAndOnlyThatState() throws Exception {
        Path ws = tmp.resolve("ws");
        Files.createDirectories(ws);
        Path log = tmp.resolve("p.jsonl");
        EvalPermissionBroker b = new EvalPermissionBroker(AllowList.parse(AllowList.DEFAULT), ws, List.of(), log);
        PermissionAsk a = ask("g1", "shell", "fullCommandText", "aisdlc state advance");
        PendingPermission refused = PendingPermission.of("order-status", a, List.of(), PendingPermission.State.REFUSED_BY_GUARD,
                "refused by the aisdlc guard: only the developer may run this", Instant.now());
        b.decidedBefore(refused);
        b.decidedBefore(refused.with(PendingPermission.State.ALLOWED_ONCE, "x"));
        b.decidedBefore(null);

        List<JsonNode> l = lines(log);
        assertThat(l).hasSize(1);
        assertThat(l.get(0).path("by").asText()).isEqualTo("guard");
        assertThat(l.get(0).path("decision").asText()).isEqualTo("reject");
        assertThat(l.get(0).path("command").asText()).isEqualTo("aisdlc state advance");
        assertThat(l.get(0).path("reason").asText()).contains("only the developer");
        assertThat(b.guardRefusals()).hasSize(1);
        assertThat(b.listRefusals()).isEmpty();
    }

    @Test
    void aDecisionThatCannotBeLoggedIsARefusal() throws Exception {
        Path ws = tmp.resolve("ws");
        Files.createDirectories(ws);
        Path log = tmp.resolve("p.jsonl");
        EvalPermissionBroker b = new EvalPermissionBroker(AllowList.parse(AllowList.DEFAULT), ws, List.of(), log);
        Files.delete(log);
        Files.createDirectory(log); // the log can no longer be appended to
        PermissionReply r = reply(b, ask("r1", "shell", "fullCommandText", "aisdlc status"));
        assertThat(r.kind()).isEqualTo(PermissionReply.Kind.REJECT);
        assertThat(r.feedback()).contains("could not log");
    }
}
