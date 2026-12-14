package aisdlc.engine.cli;

import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import aisdlc.core.TextFiles;
import aisdlc.engine.Engine;
import aisdlc.engine.HumanActions;
import aisdlc.engine.KnowledgeLayers;
import aisdlc.engine.KnowledgeReads;
import aisdlc.knowledge.Catalogue;
import aisdlc.knowledge.KnowledgeFind;
import aisdlc.knowledge.Microskill;
import aisdlc.knowledge.SectionCutter;
import aisdlc.plan.PlanDoc;
import aisdlc.questions.ClarificationsDoc;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;

/**
 * {@code aisdlc knowledge find|show|list|matches|waive} (slice 2 spec 8.2, DD-28). Every read of the knowledge goes
 * through the jar (T-9): {@code find} and {@code show} append one line each to {@code .aisdlc/local/knowledge/reads.jsonl}.
 * {@code find} and {@code show} are for agents and people; {@code list} and {@code matches} for people; {@code waive} is
 * human-only (DD-5): the guard asks the developer for it, and the jar refuses it while an agent step is open.
 */
@Command(mixinStandardHelpOptions = true, name = "knowledge", description = "The knowledge base: find a microskill, show "
        + "one, list the catalogue, show the feature's matches, or waive a match (human-only).",
        subcommands = {KnowledgeCommand.Find.class, KnowledgeCommand.Show.class, KnowledgeCommand.ListSkills.class,
            KnowledgeCommand.Matches.class, KnowledgeCommand.Waive.class})
public class KnowledgeCommand implements Runnable {

    @Spec
    CommandSpec spec;

    @Override
    public void run() {
        throw new ParameterException(spec.commandLine(), "knowledge needs a subcommand: find, show, list, matches or waive");
    }

    /** The feature a read is logged with: {@code --feature}, else the one with an open step, else the only one; or null. */
    static String readFeature(Engine engine, String given) {
        if (given != null && !given.isBlank()) {
            return given;
        }
        List<String> all = engine.store().list();
        for (String f : all) {
            FeatureState s = engine.store().read(f);
            if (s.openStep != null && !engine.clock().isExpired(s.openStep.leaseUntil)) {
                return f;
            }
        }
        return all.size() == 1 ? all.get(0) : null;
    }

    static void log(Engine engine, String feature, String kind, String id, String section, String ref, String words,
                    int hits) {
        KnowledgeReads reads = new KnowledgeReads(engine);
        reads.append(new KnowledgeReads.Read(engine.clock().iso(), feature, reads.openStep(feature), kind, id, section, ref,
                words, hits));
    }

    static Map<String, Object> card(SectionCutter.Card c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", c.id());
        m.put("source", c.source());
        m.put("description", c.description());
        m.put("useWhen", c.useWhen() == null ? null : c.useWhen().strip());
        m.put("requires", c.requires());
        return m;
    }

    /** {@code knowledge find <words>}: the cards of the best matches, at most ten; logged. */
    @Command(name = "find", description = "Find microskills by words in their ID, description and aliases. Prints the "
            + "card of each (at most 10). Logged.")
    public static class Find extends EngineCommand {

        @Parameters(arity = "1..*", paramLabel = "<words>", description = "The words to find; every word must match.")
        List<String> words;

        @Override
        protected int run() {
            Engine engine = engine();
            Catalogue c = new KnowledgeLayers(engine).catalogue();
            List<KnowledgeFind.Found> found = KnowledgeFind.find(c, words, KnowledgeFind.DEFAULT_MAX);
            String text = String.join(" ", words);
            log(engine, readFeature(engine, feature), KnowledgeReads.FIND, null, null, null, text, found.size());
            if (json) {
                List<Map<String, Object>> list = new ArrayList<>();
                for (KnowledgeFind.Found f : found) {
                    Map<String, Object> m = card(f.card());
                    m.put("matches", f.matches());
                    list.add(m);
                }
                Map<String, Object> o = new LinkedHashMap<>();
                o.put("words", text);
                o.put("found", list);
                printJson(o);
                return 0;
            }
            if (found.isEmpty()) {
                println(c.skills().isEmpty() ? "No knowledge: the catalogue holds no skill." : "No skill matches: " + text);
                return 0;
            }
            for (KnowledgeFind.Found f : found) {
                print(f.card().text());
            }
            return 0;
        }

        private void print(String text) {
            out().print(text.endsWith("\n") ? text : text + "\n");
            out().flush();
        }
    }

    /** {@code knowledge show <id> [--section s] [--ref file]}: the card, one section, or one reference file; logged. */
    @Command(name = "show", description = "Show a microskill: its card, one section (--section use-when|questions|must|"
            + "how|check|references), or one reference file (--ref <file>). Logged.")
    public static class Show extends EngineCommand {

        @Parameters(index = "0", paramLabel = "<id>", description = "The skill's ID, such as security.endpoint-auth.")
        String id;

        @Option(names = "--section", paramLabel = "<section>", description = "use-when, questions, must, how, check or "
                + "references.")
        String section;

        @Option(names = "--ref", paramLabel = "<file>", description = "A reference file of the skill, as its References name it.")
        String ref;

        @Override
        protected int run() {
            if (section != null && ref != null) {
                throw AisdlcException.usage("give --section or --ref, not both");
            }
            Engine engine = engine();
            KnowledgeLayers layers = new KnowledgeLayers(engine);
            Catalogue c = layers.catalogue();
            String resolved = c.resolve(id.strip());
            Optional<Catalogue.Entry> entry = c.get(resolved);
            String f = readFeature(engine, feature);
            if (entry.isEmpty()) {
                log(engine, f, KnowledgeReads.SHOW, id, section, ref, null, 0);
                throw AisdlcException.usage("no skill " + id + " is in the knowledge catalogue (aisdlc knowledge find <words> "
                        + "finds an ID)");
            }
            Catalogue.Entry e = entry.get();
            String text;
            String what;
            if (ref != null) {
                text = reference(e, ref);
                what = "ref";
            } else if (section != null) {
                String key = section.strip().toLowerCase(java.util.Locale.ROOT);
                SectionCutter.heading(key); // a usage error for an unknown key
                Microskill skill = c.skill(resolved).orElseThrow(() -> AisdlcException.usage("the skill " + resolved
                        + " cannot be read now"));
                text = SectionCutter.withHeading(skill, key);
                if (text.isEmpty()) {
                    text = "## " + SectionCutter.heading(key) + "\n\n(empty)\n";
                }
                what = "section";
            } else {
                text = SectionCutter.card(e).text();
                what = "card";
            }
            log(engine, f, KnowledgeReads.SHOW, resolved, section, ref, null, 1);
            if (json) {
                Map<String, Object> o = new LinkedHashMap<>();
                o.put("id", resolved);
                o.put("source", e.source());
                o.put("show", what);
                o.put("section", section);
                o.put("ref", ref);
                o.put("text", text);
                printJson(o);
                return 0;
            }
            out().print(text.endsWith("\n") ? text : text + "\n");
            out().flush();
            return 0;
        }

        /** One reference file of the skill: a file of its folder (no {@code ..}, no absolute path). */
        private static String reference(Catalogue.Entry e, String ref) {
            String r = ref.strip().replace('\\', '/');
            if (r.isEmpty() || r.startsWith("/") || r.matches("^[A-Za-z]:.*") || List.of(r.split("/")).contains("..")) {
                throw AisdlcException.usage("--ref names a file of the skill's folder, relative to it, without '..': '" + ref
                        + "'");
            }
            if (r.equalsIgnoreCase("SKILL.md")) {
                throw AisdlcException.usage("--ref names a reference file; show the skill's sections with --section");
            }
            Path folder = e.folder();
            Path file = folder == null ? null : folder.resolve(r).normalize();
            if (file == null || !file.startsWith(folder) || !Files.isRegularFile(file)) {
                throw AisdlcException.usage("the skill " + e.id() + " has no reference file " + ref);
            }
            return TextFiles.read(file);
        }
    }

    /** {@code knowledge list}: the catalogue, with each skill's source and owner, the skills left out, and the sources. */
    @Command(name = "list", description = "List the catalogue: each skill's ID, source and owner; the skills left out, "
            + "with the reason; and each source's commit.")
    public static class ListSkills extends EngineCommand {

        @Override
        protected int run() {
            Catalogue c = new KnowledgeLayers(engine()).catalogue();
            if (json) {
                Map<String, Object> o = new LinkedHashMap<>();
                List<Map<String, Object>> sources = new ArrayList<>();
                for (Catalogue.Source s : c.sources()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("name", s.name());
                    m.put("commit", s.commit());
                    sources.add(m);
                }
                o.put("sources", sources);
                List<Map<String, Object>> skills = new ArrayList<>();
                for (Catalogue.Entry e : c.skills()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", e.id());
                    m.put("source", e.source());
                    m.put("owner", e.owner());
                    m.put("kind", e.kind());
                    m.put("description", e.description());
                    m.put("sample", e.sample());
                    skills.add(m);
                }
                o.put("skills", skills);
                List<Map<String, Object>> left = new ArrayList<>();
                for (Catalogue.LeftOut l : c.leftOut()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", l.id());
                    m.put("source", l.source());
                    m.put("reason", l.reason());
                    m.put("detail", l.detail());
                    left.add(m);
                }
                o.put("leftOut", left);
                o.put("replaced", c.replaced());
                printJson(o);
                return 0;
            }
            if (c.sources().isEmpty() && c.skills().isEmpty()) {
                println("No knowledge source: the team kit has no knowledge/ folder and knowledge.sources lists none.");
                return 0;
            }
            for (Catalogue.Source s : c.sources()) {
                println("Source " + KnowledgeLayers.sourceLine(s.name(), s.commit()));
            }
            println(c.skills().size() + " skill(s):");
            for (Catalogue.Entry e : c.skills()) {
                println("  " + e.id() + " (" + e.source() + (e.owner() == null ? "" : ", owner " + e.owner())
                        + (e.sample() ? ", sample" : "") + "): " + (e.description() == null ? "" : e.description()));
            }
            if (!c.leftOut().isEmpty()) {
                println(c.leftOut().size() + " skill(s) left out:");
                for (Catalogue.LeftOut l : c.leftOut()) {
                    println("  " + (l.id() == null ? String.valueOf(l.folder()) : l.id()) + " (" + l.source() + "): "
                            + l.reason() + ": " + l.detail());
                }
            }
            for (Map.Entry<String, String> r : c.replaced().entrySet()) {
                println("Replaced: " + r.getKey() + " by " + r.getValue() + " (knowledge.replace)");
            }
            return 0;
        }
    }

    /**
     * {@code knowledge matches}: the feature's rule matches (as stored, or as the rules see them now before the first
     * moment), and each task's: rule matches, the plan's {@code Uses}, and what its brief carries with its origin.
     */
    @Command(name = "matches", description = "Show the feature's rule matches and each task's skills, with where each "
            + "came from (rule, planner, requires), the waivers and the gaps.")
    public static class Matches extends EngineCommand {

        @Override
        protected int run() {
            Engine engine = engine();
            String f = resolveFeature();
            KnowledgeLayers layers = new KnowledgeLayers(engine);
            FeatureState s = engine.state(f);
            List<FeatureState.Applied> applied = s.knowledge != null ? s.knowledge.applied : layers.previewFeature(f);
            List<KnowledgeLayers.TaskSkills> tasks = new ArrayList<>();
            Path planFile = engine.paths().planMd(f);
            if (Files.isRegularFile(planFile)) {
                PlanDoc plan = PlanDoc.read(planFile);
                Path cm = engine.paths().clarificationsMd(f);
                ClarificationsDoc clar = Files.isRegularFile(cm) ? ClarificationsDoc.parse(TextFiles.read(cm)) : null;
                for (PlanDoc.Task t : plan.tasks()) {
                    if (!t.isSuperseded()) {
                        tasks.add(layers.task(t, clar, s));
                    }
                }
            }
            if (json) {
                Map<String, Object> o = new LinkedHashMap<>();
                o.put("feature", f);
                o.put("applied", applied);
                List<Map<String, Object>> list = new ArrayList<>();
                for (KnowledgeLayers.TaskSkills t : tasks) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("task", t.task());
                    m.put("rules", t.rules());
                    m.put("uses", t.uses());
                    m.put("brief", t.brief());
                    list.add(m);
                }
                o.put("tasks", list);
                o.put("waivers", s.knowledge == null ? List.of() : s.knowledge.waivers);
                o.put("gaps", s.knowledge == null ? List.of() : s.knowledge.gaps);
                o.put("newSinceClarifications", s.knowledge == null ? List.of() : s.knowledge.newSinceClarifications);
                printJson(o);
                return 0;
            }
            println("Feature " + f + ":");
            if (applied.isEmpty()) {
                println("  no skill matched the feature");
            }
            for (FeatureState.Applied a : applied) {
                println("  " + a.id + " (" + a.source + "): " + a.matchedBy + ", " + a.where
                        + (a.drift == null ? "" : "; " + a.drift.artifact + " is at " + a.drift.version + ", the skill is for "
                        + "major version " + a.drift.major));
            }
            for (KnowledgeLayers.TaskSkills t : tasks) {
                if (t.isEmpty()) {
                    println("Task " + t.task() + ": no skill");
                    continue;
                }
                println("Task " + t.task() + ":");
                for (FeatureState.Match m : t.rules()) {
                    println("  rule match " + m.id + " (" + m.source + "): " + m.where);
                }
                if (!t.uses().isEmpty()) {
                    println("  Uses: " + String.join(", ", t.uses()));
                }
                for (FeatureState.BriefSkill b : t.brief()) {
                    println("  in the brief: " + b.id + " (" + b.source + ", from " + b.origin + ")");
                }
            }
            if (s.knowledge != null) {
                for (FeatureState.Waiver w : s.knowledge.waivers) {
                    println("Waived: " + w.id + (w.rule == null ? "" : " " + w.rule) + (w.task == null ? " for the feature"
                            : " for " + w.task) + ": " + w.reason);
                }
                for (FeatureState.Gap g : s.knowledge.gaps) {
                    println("Gap in " + g.task + ": " + g.id + " (" + g.where + ")");
                }
                if (!s.knowledge.newSinceClarifications.isEmpty()) {
                    println("New knowledge since the clarifications: " + String.join(", ", s.knowledge.newSinceClarifications));
                }
            }
            return 0;
        }
    }

    /** {@code knowledge waive <id> --reason <text> [--task <task>] [--rule <Mn>]}: human-only (DD-5). */
    @Command(name = "waive", description = "Human-only. Waive a microskill for the feature (a false match), for one task "
            + "(--task), or one rule of it (--rule M2). A waiver of a rule closes the review findings that cite it.")
    public static class Waive extends EngineCommand {

        @Parameters(index = "0", paramLabel = "<id>", description = "The skill's ID.")
        String id;

        @Option(names = "--reason", required = true, paramLabel = "<text>", description = "Why; recorded.")
        String reason;

        @Option(names = "--task", paramLabel = "<task>", description = "Only for this task, such as P1-T2.")
        String task;

        @Option(names = "--rule", paramLabel = "<Mn>", description = "Only this rule of the skill's Must section, such as M2.")
        String rule;

        @Override
        protected int run() {
            String f = resolveFeature();
            String line = new HumanActions(engine()).knowledgeWaive(f, id, reason, task, rule);
            if (json) {
                Map<String, Object> o = new LinkedHashMap<>();
                o.put("feature", f);
                o.put("id", id);
                o.put("task", task);
                o.put("rule", rule);
                o.put("message", line);
                printJson(o);
            } else {
                println(line);
            }
            return 0;
        }
    }
}
