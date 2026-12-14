package aisdlc.install;

import aisdlc.core.Config;
import aisdlc.core.InstallInfo;
import aisdlc.knowledge.Catalogue;
import aisdlc.knowledge.KnowledgeSource;
import aisdlc.knowledge.KnowledgeSources;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * {@code doctor}'s knowledge lines (DD-28; slice 2 spec section 8.5): the catalogue ({@code knowledge}), the unusable
 * entries of the configuration ({@code knowledge.sources}), then one line per source ({@code knowledge-<name>}, the team
 * kit's last as {@code knowledge-team}) with its tag, commit, skill count and the skills left out with the reasons. A
 * missing or stale catalogue is a warning that says what to run. Nothing here fails: knowledge warns, it never blocks.
 * It reads files and git only.
 */
final class KnowledgeChecks {

    private static final String TITLE = "The knowledge catalogue is built and current";

    private final InstallEnvironment env;
    private final Config config;
    private final Path teamDir;
    private final InstallInfo record;

    /**
     * @param config  the merged configuration with the team kit's level; null when it does not load
     * @param teamDir the team kit's root; null when there is none
     * @param record  {@code install.json}; null when there is none
     */
    KnowledgeChecks(InstallEnvironment env, Config config, Path teamDir, InstallInfo record) {
        this.env = env;
        this.config = config;
        this.teamDir = teamDir;
        this.record = record;
    }

    List<DoctorCheck> run() {
        List<DoctorCheck> out = new ArrayList<>();
        if (config == null) {
            out.add(DoctorCheck.info("knowledge", TITLE, "not checked: the configuration does not load"));
            return out;
        }
        KnowledgeInstall.Entries entries = KnowledgeInstall.entries(config);
        boolean teamKnowledge = teamDir != null && Files.isDirectory(teamDir.resolve(KnowledgeSources.FOLDER));
        Path file = env.userHome().catalogueFile();
        Catalogue catalogue = null;
        if (!Files.isRegularFile(file)) {
            if (entries.sources().isEmpty() && !teamKnowledge) {
                out.add(DoctorCheck.info("knowledge", TITLE, "no knowledge source: knowledge.sources is empty and the team kit"
                        + " has no knowledge folder"));
                entriesCheck(entries, out);
                return out;
            }
            out.add(DoctorCheck.warn("knowledge", TITLE, file + " is missing, so agents get no knowledge; run: " + rerun()));
        } else {
            try {
                catalogue = Catalogue.read(file);
            } catch (RuntimeException e) {
                out.add(DoctorCheck.warn("knowledge", TITLE, file + " cannot be read (" + e.getMessage() + "); run: " + rerun()));
            }
            if (catalogue != null) {
                List<String> stale = stale(catalogue, entries, teamKnowledge);
                String counts = catalogue.skills().size() + " skill(s) from " + catalogue.sources().size() + " source(s)"
                        + (catalogue.leftOut().isEmpty() ? "" : ", " + catalogue.leftOut().size() + " left out");
                out.add(stale.isEmpty() ? DoctorCheck.ok("knowledge", TITLE, file + ": " + counts)
                        : DoctorCheck.warn("knowledge", TITLE, "the catalogue is stale (" + String.join("; ", stale)
                                + "); run: " + rerun()));
            }
        }
        entriesCheck(entries, out);
        for (KnowledgeInstall.Configured c : entries.sources()) {
            out.add(sourceCheck(c, catalogue));
        }
        if (teamKnowledge || (catalogue != null && source(catalogue, KnowledgeSource.TEAM) != null)) {
            out.add(teamCheck(catalogue, teamKnowledge));
        }
        return out;
    }

    private static void entriesCheck(KnowledgeInstall.Entries entries, List<DoctorCheck> out) {
        if (!entries.warnings().isEmpty()) {
            out.add(DoctorCheck.warn("knowledge.sources", "The entries of knowledge.sources are usable",
                    String.join("; ", entries.warnings())));
        }
    }

    /** What to run to build the catalogue again. */
    private String rerun() {
        return "aisdlc setup --team " + (record != null && record.team != null && record.team.name != null
                ? record.team.name : "<name>") + " (setup and update build it)";
    }

    private String kitRemote() {
        return record != null && record.team != null ? record.team.repo : null;
    }

    /** Why the catalogue no longer matches the sources on this machine; empty when it does. */
    private List<String> stale(Catalogue catalogue, KnowledgeInstall.Entries entries, boolean teamKnowledge) {
        List<String> out = new ArrayList<>();
        for (Catalogue.Source s : catalogue.sources()) {
            if (s.name().equals(KnowledgeSource.TEAM)) {
                if (!teamKnowledge) {
                    out.add("it holds the team kit's knowledge, which this team kit does not have");
                } else {
                    changed(s, teamDir, out);
                }
                continue;
            }
            KnowledgeInstall.Configured listed = entries.sources().stream().filter(c -> c.name().equals(s.name()))
                    .findFirst().orElse(null);
            if (listed == null) {
                out.add("source " + s.name() + " is no longer in knowledge.sources");
                continue;
            }
            if (SourceUrl.refusal(listed.url(), kitRemote()) != null) {
                out.add("source " + s.name() + " is refused now, but its skills are still in it");
                continue;
            }
            changed(s, env.userHome().knowledgeSourceDir(s.name()), out);
        }
        for (KnowledgeInstall.Configured c : entries.sources()) {
            boolean refused = SourceUrl.refusal(c.url(), kitRemote()) != null;
            if (!refused && source(catalogue, c.name()) == null
                    && ReleaseRepo.isClone(env.userHome().knowledgeSourceDir(c.name()))) {
                out.add("source " + c.name() + " is cloned but not in the catalogue");
            }
        }
        if (teamKnowledge && source(catalogue, KnowledgeSource.TEAM) == null) {
            out.add("the team kit's knowledge folder is not in the catalogue");
        }
        return out;
    }

    /** Adds a reason when the source's folder is gone or its commit is not the one the catalogue records. */
    private void changed(Catalogue.Source s, Path root, List<String> out) {
        if (root == null || !Files.isDirectory(root.resolve(KnowledgeSources.FOLDER))) {
            out.add("source " + s.name() + " has no knowledge folder at " + root);
            return;
        }
        if (s.commit() == null || !ReleaseRepo.isClone(root)) {
            return;
        }
        String now = new ReleaseRepo(env, "knowledge source '" + s.name() + "'").head(root);
        if (now != null && !now.equals(s.commit())) {
            out.add("source " + s.name() + " is at " + KnowledgeInstall.shortSha(now) + ", the catalogue was built at "
                    + KnowledgeInstall.shortSha(s.commit()));
        }
    }

    private DoctorCheck sourceCheck(KnowledgeInstall.Configured c, Catalogue catalogue) {
        String id = "knowledge-" + c.name();
        String title = "Knowledge source " + c.name();
        String refusal = SourceUrl.refusal(c.url(), kitRemote());
        if (refusal != null) {
            return DoctorCheck.warn(id, title, "refused: " + refusal + ". It is left out.");
        }
        Path root = env.userHome().knowledgeSourceDir(c.name());
        if (!ReleaseRepo.isClone(root)) {
            return DoctorCheck.warn(id, title, "not on this machine: setup or update left it out (it could not be cloned,"
                    + " or its first release broke a safety rule of lint-kit; their output said which). Run: " + rerun());
        }
        ReleaseRepo repo = new ReleaseRepo(env, "knowledge source '" + c.name() + "'");
        return listed(id, title, c.name(), repo.tagAtHead(root), repo.head(root), catalogue);
    }

    private DoctorCheck teamCheck(Catalogue catalogue, boolean teamKnowledge) {
        String id = "knowledge-" + KnowledgeSource.TEAM;
        String title = "Knowledge source team (the team kit's knowledge folder)";
        if (!teamKnowledge) {
            return DoctorCheck.warn(id, title, "the catalogue has it, but the team kit has no knowledge folder; run: " + rerun());
        }
        String tag = record != null && record.team != null ? record.team.tag : null;
        String commit = null;
        if (ReleaseRepo.isClone(teamDir)) {
            ReleaseRepo repo = new ReleaseRepo(env, "the team kit");
            commit = repo.head(teamDir);
            String atHead = repo.tagAtHead(teamDir);
            tag = atHead != null ? atHead : tag;
        }
        return listed(id, title, KnowledgeSource.TEAM, tag, commit, catalogue);
    }

    /** {@code v1.2.0 (abc12345), 4 skill(s); left out: x.y (structure: ...)}. */
    private static DoctorCheck listed(String id, String title, String name, String tag, String commit, Catalogue catalogue) {
        String where = (tag == null ? "no release tag" : tag) + " (" + KnowledgeInstall.shortSha(commit) + ")";
        if (catalogue == null) {
            return DoctorCheck.warn(id, title, where + "; no catalogue to count its skills");
        }
        if (source(catalogue, name) == null) {
            return DoctorCheck.warn(id, title, where + ", but not in the catalogue");
        }
        long skills = catalogue.skills().stream().filter(e -> name.equals(e.source())).count();
        List<Catalogue.LeftOut> left = catalogue.leftOut().stream().filter(l -> name.equals(l.source())).toList();
        StringBuilder detail = new StringBuilder(where + ", " + skills + " skill(s)");
        if (!left.isEmpty()) {
            detail.append("; left out: ");
            List<String> parts = new ArrayList<>();
            for (Catalogue.LeftOut l : left) {
                String label = l.id() != null ? l.id() : l.folder() == null ? "?" : l.folder().getFileName().toString();
                parts.add(label + " (" + l.reason() + ": " + l.detail() + ")");
            }
            detail.append(String.join("; ", parts));
        }
        boolean problem = left.stream().anyMatch(l -> !Catalogue.REASON_REPLACED.equals(l.reason()));
        return problem ? DoctorCheck.warn(id, title, detail.toString()) : DoctorCheck.ok(id, title, detail.toString());
    }

    private static Catalogue.Source source(Catalogue catalogue, String name) {
        return catalogue.sources().stream().filter(s -> Objects.equals(s.name(), name)).findFirst().orElse(null);
    }
}
