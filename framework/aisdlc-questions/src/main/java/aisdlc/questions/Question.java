package aisdlc.questions;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import java.util.List;

/** One question the griller recorded (DD-5, DD-6, DD-11). */
@JsonPropertyOrder({"id", "round", "question", "why", "recommended", "answerer", "blocking", "stakes", "refs",
    "status", "answer", "exportedAt", "statusNote"})
public class Question {
    public static final String DEVELOPER = "developer";
    public static final String BA = "ba";
    public static final String API_DESIGNER = "api-designer";
    public static final List<String> ANSWERERS = List.of(DEVELOPER, BA, API_DESIGNER);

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
}
