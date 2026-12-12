package aisdlc.guard;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.Clock;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GuardStateTest {

    @TempDir
    Path repo;

    private final Instant t0 = Instant.parse("2026-12-13T10:00:00Z");

    @Test
    void noFileMeansAbsent() {
        GuardState s = GuardState.read(repo);
        assertThat(s.present()).isFalse();
        assertThat(s.runActive(Clock.fixed(t0))).isFalse();
        assertThat(s.webTools()).isEqualTo(GuardState.DEFAULT_WEB_TOOLS);
    }

    @Test
    void writeThenReadRoundTrips() {
        GuardState.AgentStep step = new GuardState.AgentStep("aisdlc:griller", 4, "order-status");
        GuardState.write(repo, new GuardState.Run("R-1", "2026-12-13T12:00:00Z", step), List.of("browse_page"));
        GuardState s = GuardState.read(repo);
        assertThat(s.present()).isTrue();
        assertThat(s.run().id()).isEqualTo("R-1");
        assertThat(s.agentStep()).isEqualTo(step);
        assertThat(s.webTools()).containsExactly("browse_page");
        assertThat(s.runActive(Clock.fixed(t0))).isTrue();
    }

    @Test
    void theSlice1bFieldsRoundTrip() throws Exception {
        GuardState.AgentStep step = new GuardState.AgentStep("team-x:coder", "builder", 8, "order-status", "P1-T2",
                List.of("plan.md", "clarifications.md", "deviation-patches.yaml"), List.of("plan.md"));
        GuardState.write(repo, new GuardState.Run("R-1", "2026-12-13T12:00:00Z", step), null);
        GuardState s = GuardState.read(repo);
        assertThat(s.agentStep()).isEqualTo(step);
        assertThat(s.agentStep().role()).isEqualTo("builder");
        assertThat(s.agentStep().work()).isEqualTo("P1-T2");
        assertThat(s.agentStep().locked()).containsExactly("plan.md", "clarifications.md", "deviation-patches.yaml");
        assertThat(s.agentStep().unlocked()).containsExactly("plan.md");
        // schema stays 1, and the fields sit in agentStep under the names of spec section 6.9
        var json = aisdlc.core.Json.readTree(GuardState.file(repo));
        assertThat(json.get("schema").asInt()).isEqualTo(1);
        assertThat(json.at("/run/agentStep").fieldNames()).toIterable()
                .containsExactly("agent", "role", "stage", "feature", "work", "locked", "unlocked");
        assertThat(json.at("/run/agentStep/unlocked").isArray()).isTrue();
    }

    @Test
    void aOneAFileHasNoRoleAndReadsWithEmptyLists() throws Exception {
        Files.createDirectories(GuardState.file(repo).getParent());
        Files.writeString(GuardState.file(repo), "{ \"schema\": 1, \"run\": { \"id\": \"R-1\", \"leaseUntil\": \"2026-12-13T12:00:00Z\","
                + " \"agentStep\": { \"agent\": \"aisdlc:griller\", \"stage\": 4, \"feature\": \"x\" } } }");
        GuardState.AgentStep step = GuardState.read(repo).agentStep();
        assertThat(step).isEqualTo(new GuardState.AgentStep("aisdlc:griller", 4, "x"));
        assertThat(step.role()).isNull();
        assertThat(step.work()).isNull();
        assertThat(step.locked()).isEmpty();
        assertThat(step.unlocked()).isEmpty();
        // writing a 1a-shaped step gives the 1a shape back
        GuardState.write(repo, new GuardState.Run("R-1", "2026-12-13T12:00:00Z", step), null);
        assertThat(aisdlc.core.Json.readTree(GuardState.file(repo)).at("/run/agentStep").fieldNames()).toIterable()
                .containsExactly("agent", "stage", "feature");
    }

    @Test
    void leaseDecidesWhetherARunIsActive() {
        GuardState.write(repo, new GuardState.Run("R-1", "2026-12-13T10:30:00Z", null), null);
        GuardState s = GuardState.read(repo);
        Clock.Manual clock = Clock.manual(t0);
        assertThat(s.runActive(clock)).isTrue();
        clock.advance(Duration.ofMinutes(29));
        assertThat(s.runActive(clock)).isTrue();
        clock.advance(Duration.ofMinutes(1));
        assertThat(s.runActive(clock)).isFalse();
    }

    @Test
    void offsetsInTheLeaseAreUnderstood() {
        GuardState.write(repo, new GuardState.Run("R-1", "2026-12-13T16:00:00+05:30", null), null);
        assertThat(GuardState.read(repo).runActive(Clock.fixed(t0))).isTrue();
        assertThat(GuardState.read(repo).runActive(Clock.fixed(Instant.parse("2026-12-13T10:30:00Z")))).isFalse();
    }

    @Test
    void missingOrBadLeaseCountsAsExpired() {
        GuardState.write(repo, new GuardState.Run("R-1", null, null), null);
        assertThat(GuardState.read(repo).runActive(Clock.fixed(t0))).isFalse();
        GuardState.write(repo, new GuardState.Run("R-1", "tomorrow", null), null);
        assertThat(GuardState.read(repo).runActive(Clock.fixed(t0))).isFalse();
    }

    @Test
    void noRunMeansIdle() {
        GuardState.write(repo, null, null);
        GuardState s = GuardState.read(repo);
        assertThat(s.present()).isTrue();
        assertThat(s.run()).isNull();
        assertThat(s.runActive(Clock.fixed(t0))).isFalse();
    }

    @Test
    void anUnreadableFileFailsClosed() throws Exception {
        Files.createDirectories(GuardState.file(repo).getParent());
        for (String bad : new String[] {"", "{ nope", "[1]", "\"x\""}) {
            Files.writeString(GuardState.file(repo), bad);
            GuardState s = GuardState.read(repo);
            assertThat(s.present()).isTrue();
            assertThat(s.unreadable()).isTrue();
            assertThat(s.runActive(Clock.fixed(t0))).isTrue();
        }
    }

    @Test
    void locateFindsTheRootFromASubfolder() throws Exception {
        Path sub = repo.resolve("a/b");
        Files.createDirectories(sub);
        assertThat(RepoContext.locate(sub)).isNull();
        Files.createDirectories(repo.resolve(".git"));
        assertThat(RepoContext.locate(sub)).isEqualTo(repo.toAbsolutePath().normalize());
        GuardState.write(repo, null, null);
        assertThat(RepoContext.locate(sub)).isEqualTo(repo.toAbsolutePath().normalize());
    }
}
