package aisdlc.engine;

import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import aisdlc.core.Ids;
import aisdlc.core.Json;
import aisdlc.core.Paths;
import aisdlc.core.TextFiles;
import aisdlc.ingest.Manifest;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Stage 1, ingest: {@code human} "run {@code aisdlc ingest}" until {@code design/manifest.json} exists, then {@code done}. */
public final class IngestStage implements StageHandler {

    private static final Pattern TABLE_SEPARATOR = Pattern.compile("^\\s*\\|?(\\s*:?-{3,}:?\\s*\\|)+(\\s*:?-{3,}:?\\s*)?\\s*$");
    private static final Pattern HEADING_LINE = Pattern.compile("^#{1,6}\\s+(.*?)\\s*#*\\s*$");
    private static final Pattern IMAGE_LINK = Pattern.compile("!\\[[^\\]]*]\\(([^)\\s]+)");

    private final Engine engine;

    public IngestStage(Engine engine) {
        this.engine = engine;
    }

    @Override
    public int stage() {
        return 1;
    }

    @Override
    public Answer decide(StepContext ctx) {
        if (Files.isRegularFile(engine.paths().designManifest(ctx.feature()))) {
            return ctx.done("Stage 1 (ingest) is done: the design is in " + ctx.featureRel() + "design/. " + ctx.nextHint());
        }
        return ctx.human("run-command", "aisdlc ingest <path-to-design.docx>",
                "Ingest the design: save it as .docx and run the command.");
    }

    /** Every heading and table accounted for; images listed. */
    @Override
    public List<String> exitCheck(String feature, FeatureState state) {
        Paths paths = engine.paths();
        List<String> out = new ArrayList<>();
        Path manifestFile = paths.designManifest(feature);
        if (!Files.isRegularFile(manifestFile)) {
            out.add("the design has not been ingested (no design/manifest.json); run: aisdlc ingest <docx>");
            return out;
        }
        Manifest m;
        try {
            m = Json.read(manifestFile, Manifest.class);
        } catch (AisdlcException e) {
            out.add("design/manifest.json cannot be read: " + e.getMessage());
            return out;
        }
        Path designDir = paths.designDir(feature);
        Path designMd = paths.designMarkdown(feature);
        if (!Files.isRegularFile(designMd)) {
            out.add("design/design.md is missing");
            return out;
        }
        Set<String> headings = new HashSet<>();
        int tableLines = 0;
        String md = TextFiles.read(designMd);
        boolean fenced = false;
        Set<String> linked = new HashSet<>();
        for (String line : md.split("\n")) {
            if (line.startsWith("```")) {
                fenced = !fenced;
                continue;
            }
            if (fenced) {
                continue;
            }
            Matcher h = HEADING_LINE.matcher(line);
            if (h.matches()) {
                headings.add(loose(h.group(1)));
            }
            if (TABLE_SEPARATOR.matcher(line).matches()) {
                tableLines++;
            }
            Matcher img = IMAGE_LINK.matcher(line);
            while (img.find()) {
                linked.add(img.group(1));
            }
        }
        int tables = 0;
        for (Manifest.ChunkEntry c : m.chunks) {
            Path file = designDir.resolve(c.file == null ? "" : c.file);
            if (!Files.isRegularFile(file)) {
                out.add("chunk " + c.id + ": its file " + c.file + " is missing");
            } else if (c.sha256 != null && !Ids.sha256(TextFiles.read(file)).equals(c.sha256)) {
                out.add("chunk " + c.id + ": its file changed after the ingest (hash differs from the manifest)");
            }
            if (c.level >= 1 && !headings.contains(loose(c.heading))) {
                out.add("heading '" + c.heading + "' is in the manifest but not in design.md");
            }
            tables += c.tables.size();
        }
        if (tableLines != tables) {
            out.add("design.md holds " + tableLines + " table(s) but the manifest lists " + tables);
        }
        Set<String> listed = new HashSet<>();
        for (Manifest.ImageEntry i : m.images) {
            listed.add(i.file);
            if (!Files.isRegularFile(designDir.resolve(i.file))) {
                out.add("image " + i.file + " is listed in the manifest but the file is missing");
            }
        }
        for (String l : linked) {
            if (l.startsWith("images/") && !listed.contains(l)) {
                out.add("design.md shows " + l + " but the manifest does not list it");
            }
        }
        return out;
    }

    private static String loose(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", "");
    }
}
