package aisdlc.ui.web.stages;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The page that asks before a human-only button does its work (slice 1c, B-7; UI redesign plan, step 3b; mock-up 25), for
 * a form posted without JavaScript. It posts the same fields again with {@code confirm=yes}. One template,
 * {@code stage/confirm.html}, for every screen. Each text goes out with {@code th:text} or {@code th:value}.
 *
 * @param question the question, as the page's heading
 * @param facts    what it does, a label and a text each; may be empty
 * @param preview  a text as typed, shown in full, or null
 * @param action   where the form posts
 * @param fields   the fields posted again
 * @param yes      the button's words
 * @param back     the page Cancel goes to
 * @param backName that page's name
 */
public record Confirmation(String question, List<Fact> facts, String preview, String action, List<Field> fields,
                           String yes, String back, String backName) {

    /** The template. */
    public static final String VIEW = "stage/confirm";

    /** A label and its text. */
    public record Fact(String label, String text) {
    }

    /** A hidden field. */
    public record Field(String name, String value) {
    }

    /** A question with its fields; a field without a value is left out. */
    public static Confirmation of(String question, String action, Map<String, String> fields, String yes, String back,
                                  String backName) {
        List<Field> f = new ArrayList<>();
        fields.forEach((k, v) -> {
            if (v != null) {
                f.add(new Field(k, v));
            }
        });
        return new Confirmation(question, List.of(), null, action, List.copyOf(f), yes, back, backName);
    }

    /** With one more line of what it does. */
    public Confirmation fact(String label, String text) {
        List<Fact> f = new ArrayList<>(facts);
        f.add(new Fact(label, text));
        return new Confirmation(question, List.copyOf(f), preview, action, fields, yes, back, backName);
    }

    /** With a text shown as typed. */
    public Confirmation preview(String text) {
        return new Confirmation(question, facts, text, action, fields, yes, back, backName);
    }
}
