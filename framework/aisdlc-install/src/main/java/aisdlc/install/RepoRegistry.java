package aisdlc.install;

import aisdlc.core.AisdlcException;
import aisdlc.core.Clock;
import aisdlc.core.FeatureState;
import aisdlc.core.Json;
import aisdlc.core.StateStore;
import aisdlc.core.UserHome;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * The repos {@code aisdlc start} was run in ({@code <user home>\repos.json}, O-16), as {@code update} needs them: which
 * have an open run, and whose state files are on an older schema.
 */
final class RepoRegistry {

    /** A feature with an open run or step whose lease has not run out. */
    record OpenRun(Path repo, String feature, String since) { }

    /** What the migration did. */
    record Migration(List<String> migrated, List<String> warnings) { }

    private final UserHome home;
    private final Clock clock;

    RepoRegistry(UserHome home, Clock clock) {
        this.home = home;
        this.clock = clock;
    }

    /** The registered repos that still exist, and a note for each that does not. */
    List<Path> repos(List<String> warnings) {
        List<Path> out = new ArrayList<>();
        Path file = home.reposJson();
        if (!Files.isRegularFile(file)) {
            return out;
        }
        JsonNode root;
        try {
            root = Json.readTree(file);
        } catch (AisdlcException e) {
            warnings.add("repos.json cannot be read (" + e.getMessage() + "); no repo was checked");
            return out;
        }
        for (JsonNode r : root.path("repos")) {
            String p = r.path("path").asText("");
            if (p.isBlank()) {
                continue;
            }
            Path repo = Path.of(p);
            if (Files.isDirectory(repo.resolve(".aisdlc"))) {
                out.add(repo);
            } else {
                warnings.add("repo " + repo + " is listed in repos.json but has no .aisdlc folder any more; skipped");
            }
        }
        return out;
    }

    List<OpenRun> openRuns(List<String> warnings) {
        List<OpenRun> open = new ArrayList<>();
        for (Path repo : repos(warnings)) {
            StateStore store = new StateStore(repo, clock);
            for (String feature : store.list()) {
                try {
                    FeatureState s = store.read(feature);
                    if (s.run != null && !clock.isExpired(s.run.leaseUntil)) {
                        open.add(new OpenRun(repo, feature, s.run.startedAt));
                    } else if (s.openStep != null && !clock.isExpired(s.openStep.leaseUntil)) {
                        open.add(new OpenRun(repo, feature, s.openStep.issuedAt));
                    }
                } catch (RuntimeException e) {
                    warnings.add("cannot read the state of " + feature + " in " + repo + ": " + e.getMessage());
                }
            }
        }
        return open;
    }

    /** Writes every older-schema state file again on the current schema (the first write keeps its {@code .schema1.bak}). */
    Migration migrate() {
        List<String> migrated = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        for (Path repo : repos(warnings)) {
            StateStore store = new StateStore(repo, clock);
            for (String feature : store.list()) {
                try {
                    int schema = Json.readTree(store.paths().stateFile(feature)).path("schema").asInt(1);
                    if (schema < FeatureState.SCHEMA) {
                        store.update(feature, s -> { });
                        migrated.add(repo + " : " + feature + " (schema " + schema + " -> " + FeatureState.SCHEMA + ")");
                    }
                } catch (RuntimeException e) {
                    warnings.add("cannot migrate " + feature + " in " + repo + ": " + e.getMessage());
                }
            }
        }
        return new Migration(migrated, warnings);
    }
}
