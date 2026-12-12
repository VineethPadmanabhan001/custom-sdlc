package aisdlc.ingest;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import java.util.ArrayList;
import java.util.List;

/** {@code design/manifest.json} (DD-12). Public fields, fixed key order. */
@JsonPropertyOrder({"schema", "source", "ingestedAt", "chunks", "removedChunks", "images"})
public class Manifest {

    public static final int SCHEMA = 1;

    public int schema = SCHEMA;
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
