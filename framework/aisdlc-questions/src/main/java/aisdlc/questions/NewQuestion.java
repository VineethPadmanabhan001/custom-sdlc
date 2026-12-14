package aisdlc.questions;

import aisdlc.core.AisdlcException;
import java.util.ArrayList;
import java.util.List;

/**
 * The fields of a question the griller supplies. The jar adds the ID, round and status. Slice 2 adds the track
 * ({@code functional} or {@code technical}; null means functional) and the notes it is about.
 */
public record NewQuestion(String question, String why, String recommended, String answerer, boolean blocking,
        String stakes, List<String> chunks, List<String> findings, List<String> notes, String track) {

    public NewQuestion {
        chunks = chunks == null ? new ArrayList<>() : new ArrayList<>(chunks);
        findings = findings == null ? new ArrayList<>() : new ArrayList<>(findings);
        notes = notes == null ? new ArrayList<>() : new ArrayList<>(notes);
    }

    /** Slice 1's form: no notes, the functional track. */
    public NewQuestion(String question, String why, String recommended, String answerer, boolean blocking,
            String stakes, List<String> chunks, List<String> findings) {
        this(question, why, recommended, answerer, blocking, stakes, chunks, findings, null, null);
    }

    /** The same question on another track. */
    public NewQuestion onTrack(String newTrack) {
        return new NewQuestion(question, why, recommended, answerer, blocking, stakes, chunks, findings, notes, newTrack);
    }

    /** Throws exit 2 for the first problem found; {@code label} names the item in the message. */
    void validate(String label) {
        String p = label.isEmpty() ? "" : label + ": ";
        require(question, "question", p);
        require(why, "why", p);
        require(recommended, "recommended", p);
        if (!Question.ANSWERERS.contains(answerer)) {
            throw AisdlcException.usage(p + "answerer must be one of " + Question.ANSWERERS + ", not '" + answerer + "'");
        }
        if (!Question.STAKES.contains(stakes)) {
            throw AisdlcException.usage(p + "stakes must be one of " + Question.STAKES + ", not '" + stakes + "'");
        }
        if (track != null && !Question.TRACKS.contains(track)) {
            throw AisdlcException.usage(p + "track must be one of " + Question.TRACKS + ", not '" + track + "'");
        }
        for (String c : chunks) {
            if (c == null || !QuestionRules.CHUNK_ID.matcher(c).matches()) {
                throw AisdlcException.usage(p + "chunk ID '" + c + "' is not valid (lower case letters, digits, hyphens; "
                        + "an extra source's chunk is <source>/<chunk>)");
            }
        }
        for (String x : findings) {
            if (x == null || !QuestionRules.FINDING_ID.matcher(x).matches()) {
                throw AisdlcException.usage(p + "finding ID '" + x + "' is not valid (F-001 style)");
            }
        }
        for (String x : notes) {
            if (x == null || !QuestionRules.NOTE_ID.matcher(x).matches()) {
                throw AisdlcException.usage(p + "note ID '" + x + "' is not valid (DN-001 style)");
            }
        }
    }

    private static void require(String value, String name, String prefix) {
        if (value == null || value.isBlank()) {
            throw AisdlcException.usage(prefix + name + " is required and must not be empty");
        }
    }
}
