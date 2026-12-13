package aisdlc.questions;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;

/**
 * A recorded answer. Only the jar writes it: {@code source} is one of {@link #CHAT}, {@link #IMPORT}, {@link #UI} and
 * {@link #UI_ENTRY}.
 */
@JsonPropertyOrder({"text", "by", "source", "at", "vsAssumption"})
public class Answer {
    public static final String CHAT = "developer, in chat";
    public static final String IMPORT = "import";
    /** The developer's own answer, typed on the UI's Q&A screen (slice 1c, O-76); {@code by} is {@code developer}. */
    public static final String UI = "developer, in the UI";
    /**
     * An answer a BA or API designer gave, entered for them on the UI's Q&A screen (DD-5, O-76); {@code by} is the
     * answerer's name. It is the UI's form of {@code questions import}.
     */
    public static final String UI_ENTRY = "entered in the UI";
    public static final String AS_ASSUMED = "as-assumed";
    public static final String DIFFERENT = "different";

    public String text;
    public String by;
    public String source;
    public String at;
    /** {@code as-assumed}, {@code different}, or null when nobody said. */
    public String vsAssumption;

    public Answer() {
    }

    public Answer(String text, String by, String source, String at, String vsAssumption) {
        this.text = text;
        this.by = by;
        this.source = source;
        this.at = at;
        this.vsAssumption = vsAssumption;
    }
}
