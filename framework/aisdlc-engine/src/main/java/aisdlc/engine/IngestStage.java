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

/**
 * Stage 1, "Gather inputs" (slice 2, DD-26, T-28, D-077; before that, "Ingest"). The developer adds the design
 * ({@code aisdlc ingest}), other documents ({@code aisdlc input add}) and notes ({@code aisdlc note add}); the stage
 * answers {@code human} {@code gather-inputs}, listing what was added, until the developer says the inputs are complete
 * ({@code aisdlc input done}). Its name in the history and the configuration stays {@code ingest} (O-96).
 */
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

    /** The {@code human} action of stage 1 while the developer adds inputs. */
    public static final String ACTION = "gather-inputs";

    @Override
    public Answer decide(StepContext ctx) {
        FeatureState s = ctx.state();
        GatherInputs inputs = new GatherInputs(engine);
        if (s.inputs != null && s.inputs.doneAt != null) {
            // step 4 (spec 5.5, 9.4; DD-29): the dependency map when it is due, as a mechanical step; it never blocks
            DepsSteps.Built map = new DepsSteps(engine).buildIfDue(ctx.feature(), DepsSteps.MOMENT_GATHER_INPUTS);
            // DD-34's note on the API library now comes with the grilling's first question (D-089, stage 4)
            return ctx.done("Stage 1 (gather inputs) is done: " + inputs.sourceCount(ctx.feature()) + " source(s). "
                    + ctx.nextHint() + (map == null ? "" : "\n" + map.line()));
        }
        List<String> so = inputs.summary(ctx.feature());
        String f = ctx.featureFlag();
        String message = "Gather the inputs, then say they are complete. Inputs so far: "
                + (so.isEmpty() ? "none" : String.join("; ", so)) + ". Add the design with `aisdlc ingest <design.docx>" + f
                + "`, another document, a folder or an allow-listed URL with `aisdlc input add <file|folder|url> "
                + "[--kind functional|technical|both]" + f + "`, and a note with `aisdlc note add --from <file>" + f
                + "`. When the inputs are complete: `aisdlc input done" + f + "`.";
        return ctx.human(ACTION, "aisdlc input done" + f, message);
    }

    /**
     * At least one source; the developer said the inputs are complete; the design's own checks when there is a design
     * (every heading and table accounted for, images listed); each extra source's chunks against its manifest.
     */
    @Override
    public List<String> exitCheck(String feature, FeatureState state) {
        Paths paths = engine.paths();
        List<String> out = new ArrayList<>();
        GatherInputs inputs = new GatherInputs(engine);
        if (inputs.sourceCount(feature) == 0) {
            out.add("the feature has no input: add the design (aisdlc ingest <docx>), a document (aisdlc input add <file>) "
                    + "or a note (aisdlc note add --from <file>)");
        }
        if (state.inputs == null || state.inputs.doneAt == null) {
            out.add("the developer has not said the inputs are complete (aisdlc input done)");
        }
        for (aisdlc.ingest.InputModel.Source src : inputs.list(feature)) {
            for (aisdlc.ingest.InputModel.Chunk c : src.chunks()) {
                if (!Files.isRegularFile(engine.root().resolve(c.file()))) {
                    out.add("source " + src.name() + ": chunk " + c.id() + " has no file " + c.file());
                }
            }
        }
        Path manifestFile = paths.designManifest(feature);
        if (!Files.isRegularFile(manifestFile)) {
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
