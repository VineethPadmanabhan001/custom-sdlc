package aisdlc.ingest;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import java.util.ArrayList;
import java.util.List;

/**
 * {@code design/manifest.json} (DD-12), and the manifest of an extra source, {@code inputs/<name>/manifest.json}
 * (DD-26). Public fields, fixed key order. {@code name}, {@code kind}, {@code format} and {@code origin} are set only for
 * an extra source; they are left out of the JSON when null, so the design's manifest is written as before slice 2.
 */
@JsonPropertyOrder({"schema", "name", "kind", "format", "origin", "source", "ingestedAt", "chunks", "removedChunks",
    "images"})
public class Manifest {

    public static final int SCHEMA = 1;

    public int schema = SCHEMA;
    /** An extra source's name (its folder under {@code inputs/}); null for the design. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public String name;
    /** An extra source's kind: {@code functional}, {@code technical} or {@code both}; null for the design. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public String kind;
    /** An extra source's format: {@code docx}, {@code md}, {@code txt}, {@code html}, {@code xlsx}, {@code pptx} or {@code url}. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public String format;
    /** Where an extra source came from; null for the design. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public Origin origin;
    public Source source = new Source();
    public String ingestedAt;
    public List<ChunkEntry> chunks = new ArrayList<>();
    public List<String> removedChunks = new ArrayList<>();
    public List<ImageEntry> images = new ArrayList<>();

    @JsonPropertyOrder({"fileName", "sha256"})
    public static class Source {
        public String fileName;
        public String sha256;
    }

    /**
     * Where an extra source came from. {@code path} is the absolute path of the file read (null for a URL);
     * {@code repoPath} the same file relative to the repo root with forward slashes, when it is inside the repo;
     * {@code url} the page fetched (null for a file); {@code sha256} that of the file or of the fetched text;
     * {@code addedAt} when the source was first added; {@code fetchedAt} when the page was fetched (null for a file).
     * Null values are written, so every key is always there.
     */
    @JsonPropertyOrder({"path", "repoPath", "url", "sha256", "addedAt", "fetchedAt"})
    public static class Origin {
        public String path;
        public String repoPath;
        public String url;
        public String sha256;
        public String addedAt;
        public String fetchedAt;
    }

    /** Status values of a chunk after an ingest. */
    public static final String UNCHANGED = "unchanged";
    public static final String CHANGED = "changed";
    public static final String NEW = "new";

    @JsonPropertyOrder({"id", "heading", "level", "parent", "file", "sha256", "status", "tables"})
    public static class ChunkEntry {
        public String id;
        public String heading;
        public int level;
        public String parent;
        public String file;
        public String sha256;
        public String status;
        public List<TableEntry> tables = new ArrayList<>();
    }

    /** A table owned by a chunk: those between the chunk's heading and its first sub-heading. */
    @JsonPropertyOrder({"index", "header", "rows"})
    public static class TableEntry {
        public int index;
        public List<String> header = new ArrayList<>();
        public List<RowEntry> rows = new ArrayList<>();
    }

    @JsonPropertyOrder({"key", "cells", "sha256"})
    public static class RowEntry {
        public String key;
        public List<String> cells = new ArrayList<>();
        public String sha256;
    }

    @JsonPropertyOrder({"file", "sha256", "chunk", "needsDescription"})
    public static class ImageEntry {
        public String file;
        public String sha256;
        public String chunk;
        public boolean needsDescription = true;
    }
}
