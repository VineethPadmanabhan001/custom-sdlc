package aisdlc.questions;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import java.util.ArrayList;
import java.util.List;

/** The content of {@code questions.json}. */
@JsonPropertyOrder({"schema", "rounds", "questions"})
public class QuestionsFile {
    public static final int SCHEMA = 1;

    public int schema = SCHEMA;
    public List<Round> rounds = new ArrayList<>();
    public List<Question> questions = new ArrayList<>();

    public Question find(String id) {
        for (Question q : questions) {
            if (q.id.equals(id)) {
                return q;
            }
        }
        return null;
    }

    public Round round(int n) {
        for (Round r : rounds) {
            if (r.n == n) {
                return r;
            }
        }
        return null;
    }

    public Round lastRound() {
        Round last = null;
        for (Round r : rounds) {
            if (last == null || r.n > last.n) {
                last = r;
            }
        }
        return last;
    }
}
