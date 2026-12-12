package aisdlc.engine;

import aisdlc.contract.ContractCheck;
import aisdlc.contract.ContractPin;
import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import aisdlc.core.Ids;
import aisdlc.core.Json;
import aisdlc.core.Paths;
import aisdlc.core.TextFiles;
import aisdlc.ingest.Manifest;
import aisdlc.questions.ClarificationsCheck;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The exit check of each stage (DD-8): a list of failures, empty when the stage's work is done. */
public final class ExitChecks {

    private static final Pattern TABLE_SEPARATOR = Pattern.compile("^\\s*\\|?(\\s*:?-{3,}:?\\s*\\|)+(\\s*:?-{3,}:?\\s*)?\\s*$");
    private static final Pattern HEADING_LINE = Pattern.compile("^#{1,6}\\s+(.*?)\\s*#*\\s*$");
    private static final Pattern IMAGE_LINK = Pattern.compile("!\\[[^\\]]*]\\(([^)\\s]+)");

    private final Engine engine;

    public ExitChecks(Engine engine) {
        this.engine = engine;
    }

    /** What the check of {@code stage} is called in overrides and messages. */
    public static String name(int stage) {
        return "exit check of stage " + stage + " (" + Stages.name(stage) + ")";
    }

    public List<String> run(String feature, FeatureState state, int stage) {
        return switch (stage) {
            case 0 -> start(feature, state);
            case 1 -> ingest(feature);
            case 2 -> pin();
            case 3 -> contract(feature);
            case 4 -> grill(feature);
            case 5 -> clarify(feature);
            default -> List.of("stage " + stage + " is built in slice 1b");
        };
    }

    private List<String> start(String feature, FeatureState state) {
        List<String> out = new ArrayList<>();
        if (!Files.isDirectory(engine.paths().featureDir(feature))) {
            out.add("the feature folder " + engine.featureRel(feature) + " does not exist");
        }
        String branch = state.branches.get("plan");
        if (branch == null || !engine.git().branchExists(branch)) {
            out.add("the plan branch " + branch + " does not exist");
        }
        return out;
    }

    private List<String> ingest(String feature) {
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

    private List<String> pin() {
        return new ContractPin(engine.root(), engine.clock()).verify();
    }

    private List<String> contract(String feature) {
        List<String> out = new ArrayList<>();
        if (!Files.isRegularFile(engine.paths().findingsJson(feature))) {
            out.add("the contract check has not run (no findings.json); run: aisdlc check contract");
        } else if (!ContractCheck.isUpToDate(engine.root(), feature)) {
            out.add("findings.json was made from another contract than the one pinned now; run: aisdlc check contract");
        }
        return out;
    }

    private List<String> grill(String feature) {
        if (!Files.isRegularFile(engine.paths().questionsJson(feature))) {
            return List.of();
        }
        return new ArrayList<>(engine.questions(feature).exitCheck().failures());
    }

    private List<String> clarify(String feature) {
        return new ArrayList<>(ClarificationsCheck.check(engine.root(), feature).messages());
    }
}
