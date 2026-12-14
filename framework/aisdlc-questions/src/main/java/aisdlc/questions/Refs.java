package aisdlc.questions;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import java.util.ArrayList;
import java.util.List;

/**
 * What a question is about: chunk IDs (a design chunk, or {@code <source>/<chunk>} of an extra source, slice 2), finding
 * IDs, and note IDs ({@code DN-001}, slice 2; absent from the file when empty).
 */
@JsonPropertyOrder({"chunks", "findings", "notes"})
public class Refs {
    public List<String> chunks = new ArrayList<>();
    public List<String> findings = new ArrayList<>();
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public List<String> notes = new ArrayList<>();

    public Refs() {
    }

    public Refs(List<String> chunks, List<String> findings) {
        this.chunks = new ArrayList<>(chunks);
        this.findings = new ArrayList<>(findings);
    }

    public Refs(List<String> chunks, List<String> findings, List<String> notes) {
        this(chunks, findings);
        this.notes = new ArrayList<>(notes == null ? List.of() : notes);
    }
}
