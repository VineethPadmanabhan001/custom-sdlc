package aisdlc.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class ClockTest {

    private static final Instant T0 = Instant.parse("2026-12-13T10:00:00.789Z");

    @Test
    void isoIsUtcToTheSecond() {
        assertThat(Clock.fixed(T0).iso()).isEqualTo("2026-12-13T10:00:00Z");
        assertThat(Clock.fixed(T0).isoPlusMinutes(240)).isEqualTo("2026-12-13T14:00:00Z");
    }

    @Test
    void manualClockMoves() {
        Clock.Manual c = Clock.manual(T0);
        c.advance(Duration.ofMinutes(5));
        assertThat(c.now()).isEqualTo(T0.plusSeconds(300));
        c.set(T0);
        assertThat(c.now()).isEqualTo(T0);
    }

    @Test
    void expiry() {
        Clock c = Clock.fixed(T0);
        assertThat(c.isExpired("2026-12-13T09:59:59Z")).isTrue();
        assertThat(c.isExpired("2026-12-13T10:00:00Z")).isTrue();
        assertThat(c.isExpired("2026-12-13T10:01:00Z")).isFalse();
        assertThat(c.isExpired(null)).isTrue();
        assertThat(c.isExpired("garbage")).isTrue();
    }

    @Test
    void systemClockIsNearNow() {
        assertThat(Clock.system().now()).isBetween(Instant.now().minusSeconds(5), Instant.now().plusSeconds(5));
    }
}
