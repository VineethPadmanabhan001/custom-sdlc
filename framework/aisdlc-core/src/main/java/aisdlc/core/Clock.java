package aisdlc.core;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Source of time, injectable so tests can control it. Timestamps are written as ISO-8601 UTC, to the second. */
public interface Clock {

    Instant now();

    /** The current time as text, such as {@code 2026-12-13T10:00:00Z}. */
    default String iso() {
        return now().truncatedTo(ChronoUnit.SECONDS).toString();
    }

    /** The current time plus the given minutes, as text. */
    default String isoPlusMinutes(long minutes) {
        return now().plus(Duration.ofMinutes(minutes)).truncatedTo(ChronoUnit.SECONDS).toString();
    }

    /** True when {@code isoTime} is at or before now. A missing or unreadable time counts as expired. */
    default boolean isExpired(String isoTime) {
        if (isoTime == null || isoTime.isBlank()) {
            return true;
        }
        try {
            return !now().isBefore(Instant.parse(isoTime));
        } catch (java.time.format.DateTimeParseException e) {
            return true;
        }
    }

    static Clock system() {
        return Instant::now;
    }

    /** A clock that always returns the same time. */
    static Clock fixed(Instant at) {
        return () -> at;
    }

    /** A clock that stands still until {@link Manual#advance} or {@link Manual#set} moves it. */
    static Manual manual(Instant start) {
        return new Manual(start);
    }

    /** A clock for tests that can be moved. */
    final class Manual implements Clock {
        private final AtomicReference<Instant> current;

        private Manual(Instant start) {
            this.current = new AtomicReference<>(start);
        }

        @Override
        public Instant now() {
            return current.get();
        }

        public void set(Instant at) {
            current.set(at);
        }

        public void advance(Duration by) {
            current.updateAndGet(i -> i.plus(by));
        }
    }
}
