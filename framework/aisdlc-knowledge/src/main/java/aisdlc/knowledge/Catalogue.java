package aisdlc.knowledge;

import aisdlc.core.AisdlcException;
import aisdlc.core.Config;
import aisdlc.core.Json;
import aisdlc.core.UserHome;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * One catalogue over every knowledge source (design section 14.4.7; slice 2 spec section 8.1): per skill its ID, name,
 * source, owner, description, aliases, artifacts, requires, when-rules, the SHA-256 of its {@code SKILL.md} and its
 * folder; the skills left out, each with the reason; each source's name and commit. Setup and update write it to
 * {@code <user home>\knowledge\catalogue.json}; {@link #load} reads that file, or scans the sources when it is missing.
 *
 * <p>What leaves a skill out ({@link #scan}), in this order:
 * <ol>
 *   <li>{@code duplicate}: its ID or its folder name is already taken by an earlier skill (sources in their order, then
 *       folders by name). The earlier one is used, and the warning names both (DD-13). A team kit never takes over a
 *       shared skill by reusing its ID, even when the shared one is left out for another reason;</li>
 *   <li>{@code structure} (or {@code safety}): a problem of that group in its own file ({@link MicroskillParser});</li>
 *   <li>{@code replaced}: {@code knowledge.replace} maps its ID to another skill's ID. When the replacement is not in
 *       the catalogue, the skill is kept and a warning says so;</li>
 *   <li>{@code structure} again: it requires an ID that no source has ({@code knowledge-requires}), or it sits on a
 *       {@code requires} cycle ({@code knowledge-cycle});</li>
 *   <li>{@code requires}: it requires, directly or through others, a skill that is left out.</li>
 * </ol>
 * A {@code requires} entry that names a replaced skill leads to its replacement.
 */
public final class Catalogue {

    /** The version of the file's layout. */
    public static final int SCHEMA = 1;

    public static final String REASON_DUPLICATE = "duplicate";
    public static final String REASON_STRUCTURE = "structure";
    public static final String REASON_SAFETY = "safety";
    public static final String REASON_REPLACED = "replaced";
    public static final String REASON_REQUIRES = "requires";

    /** A skill in the catalogue. */
    public record Entry(String id, String name, String source, String owner, String description, String kind,
                        List<String> aliases, List<Microskill.Artifact> artifacts, List<String> requires,
                        boolean whenOperations, List<String> whenFiles, List<String> whenCode, boolean sample,
                        String sha256, Path folder) {

        public Entry {
            aliases = List.copyOf(aliases);
            artifacts = List.copyOf(artifacts);
            requires = List.copyOf(requires);
            whenFiles = List.copyOf(whenFiles);
            whenCode = List.copyOf(whenCode);
        }

        /** Its {@code SKILL.md}. */
        public Path skillMd() {
            return folder.resolve("SKILL.md");
        }
    }

    /**
     * A skill left out of the catalogue.
     *
     * @param id     its ID; null when the file names none
     * @param source the source it came from
     * @param folder its folder
     * @param reason one of {@code duplicate}, {@code structure}, {@code safety}, {@code replaced}, {@code requires}
     * @param codes  the problem codes behind the reason (empty for {@code replaced})
     * @param detail what happened, in plain words
     */
    public record LeftOut(String id, String source, Path folder, String reason, List<String> codes, String detail) {
        public LeftOut {
            codes = List.copyOf(codes);
        }
    }

    /** A source as the catalogue records it. */
    public record Source(String name, Path folder, String commit, int order) { }

    private final List<Source> sources;
    private final List<Entry> skills;
    private final List<LeftOut> leftOut;
    private final Map<String, String> replaced;
    private final List<String> warnings;
    private final Map<String, Entry> byId = new LinkedHashMap<>();

    private Catalogue(List<Source> sources, List<Entry> skills, List<LeftOut> leftOut, Map<String, String> replaced,
                      List<String> warnings) {
        this.sources = List.copyOf(sources);
        this.skills = List.copyOf(skills);
        this.leftOut = List.copyOf(leftOut);
        this.replaced = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(replaced));
        this.warnings = List.copyOf(warnings);
        for (Entry e : skills) {
            byId.put(e.id(), e);
        }
    }

    /** An empty catalogue: no source, no skill. */
    public static Catalogue empty() {
        return new Catalogue(List.of(), List.of(), List.of(), Map.of(), List.of());
    }

    // ---- reading -------------------------------------------------------------------------------------------------

    /** The sources, in search order. */
    public List<Source> sources() {
        return sources;
    }

    /** The skills in the catalogue, in search order (sources in order, then folders by name). */
    public List<Entry> skills() {
        return skills;
    }

    /** The skills left out, with the reason. */
    public List<LeftOut> leftOut() {
        return leftOut;
    }

    /** The replacements that took effect: a replaced ID to its replacement ID ({@code knowledge.replace}). */
    public Map<String, String> replaced() {
        return replaced;
    }

    /** One line for each skill left out (a replaced skill is not one) and each problem with the configuration. */
    public List<String> warnings() {
        return warnings;
    }

    /** The skill with this ID; empty when the catalogue has none (a replaced ID is not followed here, see {@link #resolve}). */
    public Optional<Entry> get(String id) {
        return Optional.ofNullable(byId.get(id));
    }

    /** True when the catalogue holds this ID. */
    public boolean contains(String id) {
        return byId.containsKey(id);
    }

    /** The ID a skill is used under: a replaced ID gives its replacement ({@code knowledge.replace}); any other is itself. */
    public String resolve(String id) {
        String cur = id;
        Set<String> seen = new LinkedHashSet<>();
        while (replaced.containsKey(cur) && seen.add(cur)) {
            cur = replaced.get(cur);
        }
        return cur;
    }

    /**
     * The given skills and every skill they require, all the way down, each once (design section 14.4.1: choosing one
     * skill never leaves out its base). Each ID goes through {@link #resolve} first; an ID the catalogue does not hold is
     * dropped. The order: each given skill, then what it requires, depth first.
     */
    public List<String> requiresChain(Collection<String> ids) {
        List<String> resolved = new ArrayList<>();
        for (String id : ids) {
            String r = resolve(id);
            if (byId.containsKey(r)) {
                resolved.add(r);
            }
        }
        return graph().chain(resolved);
    }

    private RequiresGraph graph() {
        Map<String, List<String>> edges = new LinkedHashMap<>();
        for (Entry e : skills) {
            edges.put(e.id(), e.requires().stream().map(this::resolve).filter(byId::containsKey).toList());
        }
        return new RequiresGraph(edges);
    }

    /** The skill read from its folder now; empty when the ID is not in the catalogue. */
    public Optional<MicroskillParser.Parsed> parse(String id) {
        return get(id).map(e -> MicroskillParser.parse(e.skillMd()));
    }

    /** The skill read from its folder now; empty when the ID is not in the catalogue. */
    public Optional<Microskill> skill(String id) {
        return parse(id).map(MicroskillParser.Parsed::skill);
    }

    // ---- scanning ------------------------------------------------------------------------------------------------

    private record Candidate(KnowledgeSource source, Path folder, MicroskillParser.Parsed parsed) {
        String id() {
            String id = parsed.skill().id();
            return id == null || id.isBlank() ? null : id;
        }

        String where() {
            return "'" + source.name() + "' (" + slash(folder) + ")";
        }
    }

    /**
     * Builds the catalogue from the sources, in memory.
     *
     * @param sources the sources in search order ({@link KnowledgeSources#locate})
     * @param replace {@code knowledge.replace}: a replaced ID to its replacement ID
     */
    public static Catalogue scan(List<KnowledgeSource> sources, Map<String, String> replace) {
        List<String> warnings = new ArrayList<>();
        List<Candidate> all = new ArrayList<>();
        for (KnowledgeSource s : sources) {
            if (!Files.isDirectory(s.folder())) {
                warnings.add("knowledge source '" + s.name() + "' has no folder " + slash(s.folder()) + "; it adds no skill");
                continue;
            }
            for (Path folder : skillFolders(s.folder())) {
                all.add(new Candidate(s, folder, MicroskillParser.parse(folder.resolve("SKILL.md"))));
            }
        }

        Map<Candidate, LeftOut> out = new java.util.IdentityHashMap<>();

        // 1. duplicates: the earlier source wins (DD-13)
        Map<String, Candidate> byId = new LinkedHashMap<>();
        Map<String, Candidate> byFolder = new LinkedHashMap<>();
        for (Candidate c : all) {
            String folderKey = c.folder().getFileName().toString().toLowerCase(Locale.ROOT);
            Candidate earlier = c.id() == null ? null : byId.get(c.id());
            String what = "ID '" + c.id() + "'";
            if (earlier == null) {
                earlier = byFolder.get(folderKey);
                what = "folder name '" + c.folder().getFileName() + "'";
            }
            if (earlier != null) {
                String detail = "the " + what + " is also in " + earlier.where() + ", which comes first and is used";
                out.put(c, new LeftOut(c.id(), c.source().name(), c.folder(), REASON_DUPLICATE,
                        List.of(KnowledgeCodes.DUPLICATE), detail));
                warnings.add(KnowledgeCodes.DUPLICATE + ": " + label(c) + " in " + c.where() + " is left out: " + detail);
                continue;
            }
            if (c.id() != null) {
                byId.put(c.id(), c);
            }
            byFolder.put(folderKey, c);
        }

        // 2. problems in the skill's own file
        for (Candidate c : all) {
            if (out.containsKey(c) || c.parsed().usable()) {
                continue;
            }
            List<Problem> blocking = c.parsed().blocking();
            boolean safety = blocking.stream().anyMatch(p -> KnowledgeCodes.isSafety(p.code()));
            List<String> codes = blocking.stream().map(Problem::code).distinct().toList();
            String detail = String.join("; ", blocking.stream().map(Problem::toString).toList());
            out.put(c, new LeftOut(c.id(), c.source().name(), c.folder(), safety ? REASON_SAFETY : REASON_STRUCTURE, codes,
                    detail));
            warnings.add(label(c) + " in " + c.where() + " is left out: " + detail);
        }

        Map<String, Candidate> kept = new LinkedHashMap<>();
        for (Candidate c : all) {
            if (!out.containsKey(c)) {
                kept.put(c.id(), c);
            }
        }
        Set<String> everyId = new LinkedHashSet<>();
        for (Candidate c : all) {
            if (c.id() != null) {
                everyId.add(c.id());
            }
        }

        // 3. knowledge.replace
        Map<String, String> applied = applyReplace(replace, kept, everyId, warnings);
        for (Map.Entry<String, String> r : applied.entrySet()) {
            Candidate c = kept.remove(r.getKey());
            out.put(c, new LeftOut(c.id(), c.source().name(), c.folder(), REASON_REPLACED, List.of(),
                    "replaced by '" + r.getValue() + "' (knowledge.replace)"));
        }

        // 4. requires: an ID no source has, and cycles
        Map<String, List<String>> edges = new LinkedHashMap<>();
        for (Candidate c : kept.values()) {
            edges.put(c.id(), c.parsed().skill().requires().stream().map(id -> follow(applied, id)).toList());
        }
        RequiresGraph graph = new RequiresGraph(edges);
        Set<String> gone = new LinkedHashSet<>();
        for (Map.Entry<String, List<String>> m : graph.missing(Set.of()).entrySet()) {
            List<String> nowhere = m.getValue().stream().filter(id -> !everyId.contains(id)).toList();
            if (nowhere.isEmpty()) {
                continue;   // each one is in a source but left out: step 5
            }
            Candidate c = kept.get(m.getKey());
            String detail = "requires " + quoted(nowhere) + ", which no source has";
            out.put(c, new LeftOut(c.id(), c.source().name(), c.folder(), REASON_STRUCTURE, List.of(KnowledgeCodes.REQUIRES),
                    detail));
            warnings.add(KnowledgeCodes.REQUIRES + ": " + label(c) + " in " + c.where() + " is left out: " + detail);
            gone.add(c.id());
        }
        for (Map.Entry<String, List<String>> cycle : graph.cycles().entrySet()) {
            if (gone.contains(cycle.getKey())) {
                continue;
            }
            Candidate c = kept.get(cycle.getKey());
            String detail = "its requires come back to it: " + String.join(" -> ", cycle.getValue());
            out.put(c, new LeftOut(c.id(), c.source().name(), c.folder(), REASON_STRUCTURE, List.of(KnowledgeCodes.CYCLE),
                    detail));
            warnings.add(KnowledgeCodes.CYCLE + ": " + label(c) + " in " + c.where() + " is left out: " + detail);
            gone.add(c.id());
        }
        gone.forEach(kept::remove);

        // 5. every skill that requires a left-out skill, all the way up
        boolean changed = true;
        while (changed) {
            changed = false;
            for (Candidate c : new ArrayList<>(kept.values())) {
                String missing = edges.get(c.id()).stream().filter(id -> !kept.containsKey(id)).findFirst().orElse(null);
                if (missing != null) {
                    String detail = "requires '" + missing + "', which is left out";
                    out.put(c, new LeftOut(c.id(), c.source().name(), c.folder(), REASON_REQUIRES,
                            List.of(KnowledgeCodes.REQUIRES), detail));
                    warnings.add(label(c) + " in " + c.where() + " is left out: " + detail);
                    kept.remove(c.id());
                    changed = true;
                }
            }
        }

        List<Entry> entries = new ArrayList<>();
        List<LeftOut> left = new ArrayList<>();
        for (Candidate c : all) {
            LeftOut lo = out.get(c);
            if (lo != null) {
                left.add(lo);
            } else {
                entries.add(entry(c));
            }
        }
        List<Source> srcs = sources.stream().map(s -> new Source(s.name(), s.folder(), s.commit(), s.order())).toList();
        return new Catalogue(srcs, entries, left, applied, warnings);
    }

    /** The replacements that can take effect; each other entry of {@code knowledge.replace} gives a warning. */
    private static Map<String, String> applyReplace(Map<String, String> replace, Map<String, Candidate> kept,
                                                    Set<String> everyId, List<String> warnings) {
        Map<String, String> applied = new LinkedHashMap<>();
        if (replace == null) {
            return applied;
        }
        for (Map.Entry<String, String> r : replace.entrySet()) {
            String from = r.getKey() == null ? "" : r.getKey().strip();
            String to = r.getValue() == null ? "" : r.getValue().strip();
            if (from.isEmpty() || to.isEmpty() || from.equals(to)) {
                warnings.add("knowledge.replace: '" + from + "' -> '" + to + "' is not a replacement; ignored");
                continue;
            }
            if (!kept.containsKey(from)) {
                warnings.add("knowledge.replace names '" + from + "', which " + (everyId.contains(from)
                        ? "is left out for another reason" : "no source has") + "; ignored");
                continue;
            }
            String end = to;
            Set<String> seen = new LinkedHashSet<>(List.of(from));
            boolean loop = false;
            while (replace.containsKey(end)) {
                if (!seen.add(end)) {
                    loop = true;
                    break;
                }
                end = replace.get(end) == null ? "" : replace.get(end).strip();
            }
            if (loop) {
                warnings.add("knowledge.replace: the replacements of '" + from + "' come back to it; ignored");
            } else if (!kept.containsKey(to)) {
                warnings.add("knowledge.replace: '" + from + "' is kept, because its replacement '" + to
                        + "' is not in the catalogue");
            } else {
                applied.put(from, to);
            }
        }
        return applied;
    }

    private static String follow(Map<String, String> applied, String id) {
        String cur = id;
        Set<String> seen = new LinkedHashSet<>();
        while (applied.containsKey(cur) && seen.add(cur)) {
            cur = applied.get(cur);
        }
        return cur;
    }

    private static Entry entry(Candidate c) {
        Microskill s = c.parsed().skill();
        return new Entry(s.id(), s.name(), c.source().name(), s.owner(), s.description(), s.kind(), s.aliases(),
                s.artifacts(), s.requires(), s.whenOperations(), s.whenFiles(), s.whenCode(), s.sample(), s.sha256(),
                s.folder());
    }

    /** The skill folders of a {@code knowledge/} folder: its sub-folders that hold a {@code SKILL.md}, by name. */
    public static List<Path> skillFolders(Path knowledgeFolder) {
        if (!Files.isDirectory(knowledgeFolder)) {
            return List.of();
        }
        try (Stream<Path> s = Files.list(knowledgeFolder)) {
            return s.filter(Files::isDirectory)
                    .filter(p -> !p.getFileName().toString().startsWith("."))
                    .filter(p -> Files.isRegularFile(p.resolve("SKILL.md")))
                    .map(p -> p.toAbsolutePath().normalize())
                    .sorted()
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String label(Candidate c) {
        return c.id() != null ? c.id() : c.folder().getFileName().toString();
    }

    private static String quoted(List<String> ids) {
        return String.join(", ", ids.stream().map(id -> "'" + id + "'").toList());
    }

    static String slash(Path p) {
        return p == null ? null : p.toString().replace('\\', '/');
    }

    // ---- the file ------------------------------------------------------------------------------------------------

    /** Writes the catalogue as JSON (atomically). */
    public void write(Path file) {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("schema", SCHEMA);
        List<Object> srcs = new ArrayList<>();
        for (Source s : sources) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("name", s.name());
            o.put("folder", slash(s.folder()));
            o.put("commit", s.commit());
            o.put("order", s.order());
            srcs.add(o);
        }
        doc.put("sources", srcs);
        List<Object> list = new ArrayList<>();
        for (Entry e : skills) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("id", e.id());
            o.put("name", e.name());
            o.put("source", e.source());
            o.put("owner", e.owner());
            o.put("description", e.description());
            o.put("kind", e.kind());
            o.put("aliases", e.aliases());
            List<Object> arts = new ArrayList<>();
            for (Microskill.Artifact a : e.artifacts()) {
                Map<String, Object> ao = new LinkedHashMap<>();
                ao.put("group", a.group());
                ao.put("artifact", a.artifact());
                ao.put("major", a.major());
                arts.add(ao);
            }
            o.put("artifacts", arts);
            o.put("requires", e.requires());
            Map<String, Object> when = new LinkedHashMap<>();
            when.put("operations", e.whenOperations());
            when.put("files", e.whenFiles());
            when.put("code", e.whenCode());
            o.put("when", when);
            o.put("sample", e.sample());
            o.put("sha256", e.sha256());
            o.put("folder", slash(e.folder()));
            list.add(o);
        }
        doc.put("skills", list);
        List<Object> left = new ArrayList<>();
        for (LeftOut l : leftOut) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("id", l.id());
            o.put("source", l.source());
            o.put("folder", slash(l.folder()));
            o.put("reason", l.reason());
            o.put("codes", l.codes());
            o.put("detail", l.detail());
            left.add(o);
        }
        doc.put("leftOut", left);
        doc.put("replaced", replaced);
        doc.put("warnings", warnings);
        Json.write(file, doc);
    }

    /** Reads a catalogue file. A file that is not a catalogue is a usage error (exit 2). */
    public static Catalogue read(Path file) {
        JsonNode doc = Json.readTree(file);
        if (doc == null || !doc.isObject() || !doc.path("skills").isArray()) {
            throw AisdlcException.usage(file + " is not a knowledge catalogue");
        }
        List<Source> sources = new ArrayList<>();
        for (JsonNode s : doc.path("sources")) {
            sources.add(new Source(s.path("name").asText(), path(s.get("folder")), textOrNull(s.get("commit")),
                    s.path("order").asInt(sources.size())));
        }
        List<Entry> skills = new ArrayList<>();
        for (JsonNode e : doc.path("skills")) {
            List<Microskill.Artifact> arts = new ArrayList<>();
            for (JsonNode a : e.path("artifacts")) {
                JsonNode major = a.get("major");
                arts.add(new Microskill.Artifact(a.path("group").asText(), a.path("artifact").asText(),
                        major == null || major.isNull() ? null : major.asInt()));
            }
            JsonNode when = e.path("when");
            skills.add(new Entry(e.path("id").asText(), textOrNull(e.get("name")), textOrNull(e.get("source")),
                    textOrNull(e.get("owner")), textOrNull(e.get("description")), textOrNull(e.get("kind")),
                    strings(e.get("aliases")), arts, strings(e.get("requires")), when.path("operations").asBoolean(false),
                    strings(when.get("files")), strings(when.get("code")), e.path("sample").asBoolean(false),
                    textOrNull(e.get("sha256")), path(e.get("folder"))));
        }
        List<LeftOut> left = new ArrayList<>();
        for (JsonNode l : doc.path("leftOut")) {
            left.add(new LeftOut(textOrNull(l.get("id")), textOrNull(l.get("source")), path(l.get("folder")),
                    l.path("reason").asText(), strings(l.get("codes")), textOrNull(l.get("detail"))));
        }
        Map<String, String> replaced = new LinkedHashMap<>();
        doc.path("replaced").fields().forEachRemaining(f -> replaced.put(f.getKey(), f.getValue().asText()));
        return new Catalogue(sources, skills, left, replaced, strings(doc.get("warnings")));
    }

    /**
     * The catalogue file when it exists, else a scan of the sources (a test, or a machine with no {@code setup} yet). A
     * file that cannot be read is scanned over too, with a warning.
     */
    public static Catalogue load(Path file, List<KnowledgeSource> sources, Map<String, String> replace) {
        if (file != null && Files.isRegularFile(file)) {
            try {
                return read(file);
            } catch (AisdlcException e) {
                Catalogue scanned = scan(sources, replace);
                List<String> w = new ArrayList<>();
                w.add("the catalogue " + slash(file) + " cannot be read (" + e.getMessage() + "); the sources were read instead");
                w.addAll(scanned.warnings());
                return new Catalogue(scanned.sources, scanned.skills, scanned.leftOut, scanned.replaced, w);
            }
        }
        return scan(sources, replace);
    }

    /**
     * The catalogue of this machine: {@code <user home>\knowledge\catalogue.json}, else a scan of the sources that
     * {@link KnowledgeSources#locate} finds, with its warnings.
     *
     * @param home    the user home; null when there is none
     * @param teamDir the team kit's root; null when there is none
     */
    public static Catalogue load(Config config, UserHome home, Path teamDir) {
        Path file = home == null ? null : home.catalogueFile();
        if (file != null && Files.isRegularFile(file)) {
            try {
                return read(file);
            } catch (AisdlcException e) {
                return withLocated(config, home, teamDir, "the catalogue " + slash(file) + " cannot be read ("
                        + e.getMessage() + "); the sources were read instead");
            }
        }
        return withLocated(config, home, teamDir, null);
    }

    private static Catalogue withLocated(Config config, UserHome home, Path teamDir, String first) {
        KnowledgeSources.Located located = KnowledgeSources.locate(config, home, teamDir);
        Catalogue scanned = scan(located.sources(), replaceOf(config));
        List<String> w = new ArrayList<>();
        if (first != null) {
            w.add(first);
        }
        w.addAll(located.warnings());
        w.addAll(scanned.warnings());
        return new Catalogue(scanned.sources, scanned.skills, scanned.leftOut, scanned.replaced, w);
    }

    /** {@code knowledge.replace} from the configuration, as text. */
    public static Map<String, String> replaceOf(Config config) {
        Map<String, String> out = new LinkedHashMap<>();
        config.getMap("knowledge.replace").forEach((k, v) -> out.put(k, v == null ? null : String.valueOf(v)));
        return out;
    }

    private static Path path(JsonNode n) {
        return n == null || n.isNull() || n.asText().isEmpty() ? null : Path.of(n.asText());
    }

    private static String textOrNull(JsonNode n) {
        return n == null || n.isNull() ? null : n.asText();
    }

    private static List<String> strings(JsonNode n) {
        List<String> out = new ArrayList<>();
        if (n != null && n.isArray()) {
            n.forEach(e -> out.add(e.asText()));
        }
        return out;
    }
}
