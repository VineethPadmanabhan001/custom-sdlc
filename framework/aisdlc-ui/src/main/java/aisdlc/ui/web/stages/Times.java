package aisdlc.ui.web.stages;

import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * A stored time as a person reads it (UI redesign plan, step 3): the state keeps {@code 2026-12-14T09:12:00Z}, the page
 * shows {@code 14 Dec 2026, 09:12} in the machine's own time zone. In every model as {@code when}. A text that is not a
 * time is shown as it is, so nothing is hidden.
 */
public final class Times {

    private static final DateTimeFormatter FULL = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.ENGLISH);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH);

    private static final DateTimeFormatter SECONDS = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ENGLISH);

    private final ZoneId zone;

    public Times(ZoneId zone) {
        this.zone = zone;
    }

    /** In the machine's time zone. */
    public static Times local() {
        return new Times(ZoneId.systemDefault());
    }

    /** {@code 14 Dec 2026, 09:12}. */
    public String at(String iso) {
        return format(iso, FULL);
    }

    /** {@code 14 Dec}. */
    public String day(String iso) {
        return format(iso, DAY);
    }

    /** {@code 09:12}. */
    public String clock(String iso) {
        return format(iso, CLOCK);
    }

    /** {@code 09:12:04}: a step of a run ({@code live.js} writes the same). */
    public String seconds(String iso) {
        return format(iso, SECONDS);
    }

    private String format(String iso, DateTimeFormatter f) {
        ZonedDateTime t = parse(iso);
        return t == null ? iso == null ? "" : iso : f.format(t);
    }

    private ZonedDateTime parse(String iso) {
        if (iso == null || iso.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(iso.strip()).atZone(zone);
        } catch (DateTimeException e) {
            return null;
        }
    }

    /** {@code 3 s}, {@code 4 min 10 s}, {@code 2 h 31 min}, {@code 6 days 4 h}; empty for null or a negative time. */
    public String took(Long millis) {
        if (millis == null || millis < 0) {
            return "";
        }
        Duration d = Duration.ofMillis(millis);
        if (d.toDays() > 0) {
            return d.toDays() + (d.toDays() == 1 ? " day " : " days ") + d.toHoursPart() + " h";
        }
        if (d.toHours() > 0) {
            return d.toHours() + " h " + d.toMinutesPart() + " min";
        }
        if (d.toMinutes() > 0) {
            return d.toMinutes() + " min " + d.toSecondsPart() + " s";
        }
        return d.toSeconds() + " s";
    }
}
