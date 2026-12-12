package aisdlc.ingest;

import aisdlc.core.AisdlcException;
import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * The ingested design of one feature, read from {@code <featureDir>/design/manifest.json} and the chunk files: chunks,
 * tables and rows. Table cells are plain text; rows are keyed by their first column.
 */
public final class DesignModel {

    /** One row of a table. */
    public record Row(String key, List<String> cells, String sha256) {
        /** The cell in column {@code index}, or an empty string past the end. */
        public String cell(int index) {
            return index >= 0 && index < cells.size() ? cells.get(index) : "";
        }
    }

    public record Table(int index, List<String> header, List<Row> rows) {
        /** The index of the column whose header equals {@code name} (ignoring case), or -1. */
        public int column(String name) {
            for (int i = 0; i < header.size(); i++) {
                if (header.get(i).strip().equalsIgnoreCase(name)) {
                    return i;
                }
            }
            return -1;
        }

        public Optional<Row> row(String key) {
            return rows.stream().filter(r -> r.key().equals(key)).findFirst();
        }
    }

    /** A chunk; {@code tables} are the tables it owns (before its first sub-heading). */
    public record Chunk(String id, String heading, int level, String parent, String status, String sha256, Path file,
                        List<Table> tables) {
        /** The chunk's Markdown, including its sub-sections. */
        public String text() {
            return TextFiles.read(file);
        }
    }

    /** A table together with the chunk that owns it. */
    public record TableRef(Chunk chunk, Table table) {
    }

    private final Path designDir;
    private final Manifest manifest;
    private final List<Chunk> chunks;

    private DesignModel(Path designDir, Manifest manifest) {
        this.designDir = designDir;
        this.manifest = manifest;
        List<Chunk> list = new ArrayList<>();
        for (Manifest.ChunkEntry e : manifest.chunks) {
            List<Table> tables = new ArrayList<>();
            for (Manifest.TableEntry t : e.tables) {
                List<Row> rows = new ArrayList<>();
                for (Manifest.RowEntry r : t.rows) {
                    rows.add(new Row(r.key, List.copyOf(r.cells), r.sha256));
                }
                tables.add(new Table(t.index, List.copyOf(t.header), List.copyOf(rows)));
            }
            list.add(new Chunk(e.id, e.heading, e.level, e.parent, e.status, e.sha256, designDir.resolve(e.file), List.copyOf(tables)));
        }
        this.chunks = List.copyOf(list);
    }

    /** Loads the design of the feature folder {@code docs/aisdlc/<feature>}; exit 2 when it was not ingested. */
    public static DesignModel load(Path featureDir) {
        Path designDir = featureDir.resolve("design");
        Path file = designDir.resolve("manifest.json");
        if (!Files.isRegularFile(file)) {
            throw AisdlcException.usage("no ingested design in " + designDir + "; run: aisdlc ingest <docx>");
        }
        Manifest m = Json.read(file, Manifest.class);
        if (m.schema != Manifest.SCHEMA) {
            throw AisdlcException.usage(file + " has schema " + m.schema + "; this jar reads " + Manifest.SCHEMA);
        }
        return new DesignModel(designDir, m);
    }

    public Manifest manifest() {
        return manifest;
    }

    public String sourceSha256() {
        return manifest.source.sha256;
    }

    public List<Chunk> chunks() {
        return chunks;
    }

    public Optional<Chunk> chunk(String id) {
        return chunks.stream().filter(c -> c.id().equals(id)).findFirst();
    }

    /** The chunk whose heading starts with the section number, such as {@code 5.2}. */
    public Optional<Chunk> chunkByNumber(String number) {
        java.util.regex.Pattern p = java.util.regex.Pattern.compile("^" + java.util.regex.Pattern.quote(number.strip()) + "\\.?(\\s|$)");
        return chunks.stream().filter(c -> p.matcher(c.heading().strip()).find()).findFirst();
    }

    /** Every table of every chunk, in document order. */
    public List<TableRef> tables() {
        List<TableRef> out = new ArrayList<>();
        for (Chunk c : chunks) {
            for (Table t : c.tables()) {
                out.add(new TableRef(c, t));
            }
        }
        return out;
    }

    public Optional<TableRef> findTable(Predicate<TableRef> test) {
        return tables().stream().filter(test).findFirst();
    }

    /** The first table whose first header cell starts with the text, ignoring case. */
    public Optional<TableRef> findTableByFirstHeader(String prefix) {
        String p = prefix.toLowerCase(Locale.ROOT);
        return findTable(r -> !r.table().header().isEmpty()
                && r.table().header().get(0).strip().toLowerCase(Locale.ROOT).startsWith(p));
    }

    /** Where the design's files are: {@code <featureDir>/design}. */
    public Path designDir() {
        return designDir;
    }
}
