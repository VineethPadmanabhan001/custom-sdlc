package aisdlc.questions;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import java.util.List;

/** One question the griller recorded (DD-5, DD-6, DD-11). */
@JsonPropertyOrder({"id", "round", "track", "question", "why", "recommended", "answerer", "blocking", "stakes", "refs",
    "status", "answer", "exportedAt", "statusNote"})
public class Question {
    public static final String DEVELOPER = "developer";
    public static final String BA = "ba";
    public static final String API_DESIGNER = "api-designer";
    /** The tech lead, who answers technical questions (slice 2, DD-27). External, like the BA and the API designer. */
    public static final String TECH_LEAD = "tech-lead";
    public static final List<String> ANSWERERS = List.of(DEVELOPER, BA, API_DESIGNER, TECH_LEAD);

    /** The two requirement tracks (DD-27). */
    public static final String FUNCTIONAL = "functional";
    public static final String TECHNICAL = "technical";
    public static final List<String> TRACKS = List.of(FUNCTIONAL, TECHNICAL);

    public static final List<String> STAKES = List.of("high", "medium", "low");

    public static final String OPEN = "open";
    public static final String ANSWERED = "answered";
    public static final String FOLLOW_UP = "follow-up";
    public static final String ASSUMPTION = "assumption";
    public static final String DEFERRED = "deferred";
    public static final String STALE = "stale";
    public static final List<String> STATUSES = List.of(OPEN, ANSWERED, FOLLOW_UP, ASSUMPTION, DEFERRED, STALE);
    /** The statuses the griller may set with {@code set-status}. */
    public static final List<String> SETTABLE = List.of(ANSWERED, FOLLOW_UP, ASSUMPTION, DEFERRED);

    public String id;
    public int round;
    /**
     * The track (DD-27): {@code technical}, or null for {@code functional}, so a question file written before slice 2, and
     * the questions of a feature with no technical source, stay as they were. Read it through {@link #track()}.
     */
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    public String track;
    public String question;
    public String why;
    public String recommended;
    public String answerer;
    public boolean blocking;
    public String stakes;
    public Refs refs = new Refs();
    public String status = OPEN;
    public Answer answer;
    public String exportedAt;
    public String statusNote;

    /** The question's track: {@code functional} or {@code technical}. */
    public String track() {
        return TECHNICAL.equals(track) ? TECHNICAL : FUNCTIONAL;
    }

    /** The stored form of a track: null for functional. */
    public static String storedTrack(String track) {
        return TECHNICAL.equals(track) ? TECHNICAL : null;
    }
}
