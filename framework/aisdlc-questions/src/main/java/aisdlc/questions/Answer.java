package aisdlc.questions;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;

/** A recorded answer. Only the jar writes it: {@code source} is one of {@link #CHAT} and {@link #IMPORT}. */
@JsonPropertyOrder({"text", "by", "source", "at", "vsAssumption"})
public class Answer {
    public static final String CHAT = "developer, in chat";
    public static final String IMPORT = "import";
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
