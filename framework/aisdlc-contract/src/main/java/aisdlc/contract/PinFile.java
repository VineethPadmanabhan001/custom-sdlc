package aisdlc.contract;

import aisdlc.core.Json;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import java.nio.file.Files;
import java.nio.file.Path;

/** {@code docs/aisdlc/contract/pin.json}: where the pinned contract came from and its hash. */
@JsonPropertyOrder({"source", "file", "sha256", "pinnedAt"})
public class PinFile {

    public Source source = new Source();
    public String file;
    public String sha256;
    public String pinnedAt;

    @JsonPropertyOrder({"kind", "path"})
    public static class Source {
        public String kind = "local";
        public String path;
    }

    /** The name of the contract: the pinned file name without {@code .yaml}. */
    public String name() {
        return file != null && file.endsWith(".yaml") ? file.substring(0, file.length() - 5) : file;
    }

    /** Reads the file, or returns null when there is none. */
    public static PinFile read(Path file) {
        return Files.isRegularFile(file) ? Json.read(file, PinFile.class) : null;
    }
}
