package aisdlc.questions;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import java.util.ArrayList;
import java.util.List;

/** What a question is about: design chunk IDs and finding IDs. */
@JsonPropertyOrder({"chunks", "findings"})
public class Refs {
    public List<String> chunks = new ArrayList<>();
    public List<String> findings = new ArrayList<>();

    public Refs() {
    }

    public Refs(List<String> chunks, List<String> findings) {
        this.chunks = new ArrayList<>(chunks);
        this.findings = new ArrayList<>(findings);
    }
}
