package aisdlc.questions;

import aisdlc.core.AisdlcException;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** Rules about questions: ordering, what counts as open, and validation of a loaded file. */
public final class QuestionRules {

    public static final Pattern ID = Pattern.compile("^GQ-\\d{3,}$");
    public static final Pattern FINDING_ID = Pattern.compile("^F-\\d+$");
    /** A design chunk ID, or an extra source's {@code <source>/<chunk>} (slice 2, T-7). */
    public static final Pattern CHUNK_ID = Pattern.compile("^([a-z0-9][a-z0-9-]*/)?[a-z0-9][a-z0-9-]*$");
    /** A developer note's ID (slice 2, DD-26). */
    public static final Pattern NOTE_ID = Pattern.compile("^DN-\\d{3,}$");

    /** Blocking first, then stakes high to low, then the ID's number. */
    public static final Comparator<Question> ORDER = Comparator
            .comparing((Question q) -> !q.blocking)
            .thenComparingInt(q -> stakesRank(q.stakes))
            .thenComparingInt(q -> number(q.id))
            .thenComparing(q -> q.id);

    private QuestionRules() {
    }

    /**
     * Open means still waiting for an answer: status {@code open} and no answer recorded. A recorded answer settles
     * the question for the developer even before the griller sets its status.
     */
    public static boolean isOpen(Question q) {
        return Question.OPEN.equals(q.status) && q.answer == null;
    }

    public static boolean isExternal(Question q) {
        return Question.BA.equals(q.answerer) || Question.API_DESIGNER.equals(q.answerer)
                || Question.TECH_LEAD.equals(q.answerer);
    }

    static int stakesRank(String stakes) {
        int i = Question.STAKES.indexOf(stakes);
        return i < 0 ? Question.STAKES.size() : i;
    }

    static int number(String id) {
        try {
            return Integer.parseInt(id.substring(id.indexOf('-') + 1));
        } catch (RuntimeException e) {
            return Integer.MAX_VALUE;
        }
    }

    /** All problems in the file; empty when it is valid. */
    public static List<String> problems(QuestionsFile f) {
        List<String> out = new ArrayList<>();
        if (f.schema != QuestionsFile.SCHEMA) {
            out.add("unsupported schema " + f.schema + " (this jar reads " + QuestionsFile.SCHEMA + ")");
        }
        Set<Integer> rounds = new HashSet<>();
        for (Round r : f.rounds) {
            if (r == null || r.n < 1) {
                out.add("a round has a number below 1");
                continue;
            }
            if (!rounds.add(r.n)) {
                out.add("round " + r.n + " appears twice");
            }
            if (!isIso(r.at)) {
                out.add("round " + r.n + " has no valid time");
            }
        }
        Set<String> ids = new HashSet<>();
        for (Question q : f.questions) {
            if (q == null || q.id == null || !ID.matcher(q.id).matches()) {
                out.add("question with a bad ID: " + (q == null ? "null" : q.id) + " (expected GQ-001 style)");
                continue;
            }
            if (!ids.add(q.id)) {
                out.add(q.id + ": the ID appears twice");
            }
            checkQuestion(q, rounds, out);
        }
        return out;
    }

    private static void checkQuestion(Question q, Set<Integer> rounds, List<String> out) {
        String p = q.id + ": ";
        if (!rounds.contains(q.round)) {
            out.add(p + "round " + q.round + " is not listed in rounds");
        }
        if (blank(q.question)) {
            out.add(p + "question text is empty");
        }
        if (blank(q.why)) {
            out.add(p + "why is empty");
        }
        if (blank(q.recommended)) {
            out.add(p + "recommended is empty");
        }
        if (!Question.ANSWERERS.contains(q.answerer)) {
            out.add(p + "answerer '" + q.answerer + "' is not one of " + Question.ANSWERERS);
        }
        if (!Question.STAKES.contains(q.stakes)) {
            out.add(p + "stakes '" + q.stakes + "' is not one of " + Question.STAKES);
        }
        if (q.track != null && !Question.TRACKS.contains(q.track)) {
            out.add(p + "track '" + q.track + "' is not one of " + Question.TRACKS);
        }
        if (!Question.STATUSES.contains(q.status)) {
            out.add(p + "status '" + q.status + "' is not one of " + Question.STATUSES);
        }
        if (q.refs == null || q.refs.chunks == null || q.refs.findings == null) {
            out.add(p + "refs must hold chunks and findings lists");
        } else {
            for (String c : q.refs.chunks) {
                if (c == null || !CHUNK_ID.matcher(c).matches()) {
                    out.add(p + "bad chunk ID '" + c + "'");
                }
            }
            for (String x : q.refs.findings) {
                if (x == null || !FINDING_ID.matcher(x).matches()) {
                    out.add(p + "bad finding ID '" + x + "'");
                }
            }
            for (String x : q.refs.notes == null ? List.<String>of() : q.refs.notes) {
                if (x == null || !NOTE_ID.matcher(x).matches()) {
                    out.add(p + "bad note ID '" + x + "'");
                }
            }
        }
        if (q.exportedAt != null && !isIso(q.exportedAt)) {
            out.add(p + "exportedAt is not a valid time");
        }
        if (q.answer == null) {
            if (Question.ANSWERED.equals(q.status) || Question.FOLLOW_UP.equals(q.status)
                    || Question.ASSUMPTION.equals(q.status)) {
                out.add(p + "status '" + q.status + "' needs a recorded answer");
            }
        } else {
            checkAnswer(q, p, out);
        }
    }

    private static void checkAnswer(Question q, String p, List<String> out) {
        Answer a = q.answer;
        if (blank(a.text)) {
            out.add(p + "answer text is empty");
        }
        if (blank(a.by)) {
            out.add(p + "answer has no 'by'");
        }
        if (!Answer.CHAT.equals(a.source) && !Answer.IMPORT.equals(a.source) && !Answer.UI.equals(a.source)
                && !Answer.UI_ENTRY.equals(a.source)) {
            out.add(p + "answer source '" + a.source + "' is not one the jar writes; answers are recorded only with "
                    + "'aisdlc questions answer', 'aisdlc questions import' or the UI's Q&A screen");
        } else if (Answer.CHAT.equals(a.source) && !Question.DEVELOPER.equals(a.by)) {
            out.add(p + "an answer from chat must be by 'developer', not '" + a.by + "'");
        } else if (Answer.UI.equals(a.source) && !Question.DEVELOPER.equals(a.by)) {
            out.add(p + "an answer typed in the UI must be by 'developer', not '" + a.by + "'");
        }
        if (!isIso(a.at)) {
            out.add(p + "answer has no valid time");
        }
        if (a.vsAssumption != null && !Answer.AS_ASSUMED.equals(a.vsAssumption)
                && !Answer.DIFFERENT.equals(a.vsAssumption)) {
            out.add(p + "vsAssumption '" + a.vsAssumption + "' is not as-assumed, different or null");
        }
    }

    /** Throws exit 3 when the file is not valid. */
    public static void require(QuestionsFile f, String fileName) {
        List<String> problems = problems(f);
        if (!problems.isEmpty()) {
            throw AisdlcException.refused(fileName + " is not valid (it is written only by the jar; do not edit it by hand):\n  - "
                    + String.join("\n  - ", problems));
        }
    }

    static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    static boolean isIso(String s) {
        if (s == null) {
            return false;
        }
        try {
            Instant.parse(s);
            return true;
        } catch (DateTimeParseException e) {
            return false;
        }
    }
}
