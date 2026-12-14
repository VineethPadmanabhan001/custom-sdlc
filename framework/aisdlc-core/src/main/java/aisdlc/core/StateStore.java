package aisdlc.core;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * Reads and writes {@code .aisdlc/local/<feature>.json} (DD-9) with one writer at a time.
 *
 * <ul>
 *   <li>Lock: {@code .aisdlc/local/state.lock}, created with CREATE_NEW; a lock older than 60 seconds is stale and
 *       is broken. A writer waits a few seconds for the lock, then is refused (exit 3).</li>
 *   <li>Write: to a temp file in the same folder, then an atomic rename.</li>
 *   <li>Revision: a write must carry the revision that is on disk; the store then increments it. A stale revision
 *       throws {@link ConflictException}. A new file starts at revision 0 and is written as revision 1.</li>
 *   <li>Schema (O-17, O-114): a file of an older schema is read on the current one ({@link FeatureState#migrate}): empty
 *       new fields, and a schema-2 file at stage 12 (complete then) at stage 13. The first write over an older file keeps
 *       a copy, {@code <feature>.json.schema<n>.bak}. A write over a file with a higher schema is refused (exit 3), so an
 *       older jar cannot drop fields it does not know.</li>
 *   <li>Hash: the SHA-256 of what was last written is kept in {@code <feature>.hash}; {@link #check} reports a state
 *       file changed outside the jar.</li>
 * </ul>
 */
public final class StateStore {

    public static final Duration STALE_AFTER = Duration.ofSeconds(60);

    /** The result of {@link #check}: ok, or a list of problems. */
    public record Check(String feature, boolean ok, List<String> problems) {
    }

    private final Paths paths;
    private final Clock clock;
    private Duration lockWait = Duration.ofSeconds(5);

    public StateStore(Path repoRoot) {
        this(repoRoot, Clock.system());
    }

    public StateStore(Path repoRoot, Clock clock) {
        this.paths = new Paths(repoRoot);
        this.clock = clock;
    }

    /** How long a writer waits for the lock before it is refused (default 5 seconds). */
    public StateStore lockWait(Duration wait) {
        this.lockWait = wait;
        return this;
    }

    public Paths paths() {
        return paths;
    }

    public Clock clock() {
        return clock;
    }

    // ---- reading ----

    public boolean exists(String feature) {
        return Files.isRegularFile(paths.stateFile(feature));
    }

    /** Features that have a state file, sorted. */
    public List<String> list() {
        Path dir = paths.localDir();
        List<String> out = new ArrayList<>();
        if (!Files.isDirectory(dir)) {
            return out;
        }
        try (Stream<Path> s = Files.list(dir)) {
            s.forEach(p -> {
                String n = p.getFileName().toString();
                if (n.endsWith(".json") && Feature.isValid(n.substring(0, n.length() - 5)) && Files.isRegularFile(p)) {
                    out.add(n.substring(0, n.length() - 5));
                }
            });
        } catch (IOException e) {
            throw AisdlcException.internal("cannot list " + dir + ": " + e.getMessage(), e);
        }
        out.sort(null);
        return out;
    }

    /** Reads the state; a usage error (exit 2) when the feature has none. */
    public FeatureState read(String feature) {
        Path file = paths.stateFile(feature);
        if (!Files.isRegularFile(file)) {
            throw AisdlcException.usage("no state for feature '" + feature + "'; start it with: aisdlc start " + feature);
        }
        return Json.read(file, FeatureState.class).migrate();
    }

    // ---- writing ----

    /** Writes a new state (revision 0); an existing one is refused. Returns it with revision 1. */
    public FeatureState create(FeatureState state) {
        Feature.require(state.feature);
        try (Lock ignored = acquire()) {
            if (exists(state.feature)) {
                throw AisdlcException.refused("feature '" + state.feature + "' already has a state file");
            }
            return writeLocked(state);
        }
    }

    /**
     * Writes the state. Its revision must equal the revision on disk (0 when there is no file); on success the
     * object's revision and updatedAt are updated in place.
     */
    public FeatureState write(FeatureState state) {
        Feature.require(state.feature);
        try (Lock ignored = acquire()) {
            return writeLocked(state);
        }
    }

    /** Reads, changes and writes under one lock, so there is no conflict. Returns the written state. */
    public FeatureState update(String feature, Consumer<FeatureState> change) {
        try (Lock ignored = acquire()) {
            FeatureState state = read(feature);
            change.accept(state);
            state.feature = feature;
            return writeLocked(state);
        }
    }

    /** Runs the action while holding the state lock. */
    public <T> T locked(Supplier<T> action) {
        try (Lock ignored = acquire()) {
            return action.get();
        }
    }

    private FeatureState writeLocked(FeatureState state) {
        Path file = paths.stateFile(state.feature);
        long onDisk = 0;
        int diskSchema = 0;
        if (state.schema > FeatureState.SCHEMA) {
            throw newerSchema(state.feature, state.schema);
        }
        if (Files.isRegularFile(file)) {
            try {
                JsonNode node = Json.readTree(file);
                onDisk = node.path("revision").asLong(0);
                diskSchema = node.path("schema").asInt(1);
            } catch (AisdlcException e) {
                throw AisdlcException.refused("state file for '" + state.feature + "' cannot be read (" + e.getMessage()
                        + "); run: aisdlc check state");
            }
            if (diskSchema > FeatureState.SCHEMA) {
                throw newerSchema(state.feature, diskSchema);
            }
        }
        if (onDisk != state.revision) {
            throw new ConflictException("state of '" + state.feature + "' changed since it was read (you hold revision "
                    + state.revision + ", the file is at " + onDisk + "); read it again and retry");
        }
        state.revision = onDisk + 1;
        state.updatedAt = clock.iso();
        state.schema = FeatureState.SCHEMA;
        if (diskSchema > 0 && diskSchema < FeatureState.SCHEMA) {
            keepBackup(file, paths.stateBackup(state.feature, diskSchema));
        }
        String text = Json.pretty(state) + "\n";
        TextFiles.writeAtomic(file, text);
        TextFiles.writeAtomic(paths.hashFile(state.feature), Ids.sha256(text) + "\n");
        return state;
    }

    private static AisdlcException newerSchema(String feature, int schema) {
        return AisdlcException.refused("the state of '" + feature + "' was written by a newer aisdlc (schema " + schema
                + ", this jar writes schema " + FeatureState.SCHEMA + "); run `aisdlc update`");
    }

    /** Copies the old state file next to it, unless a copy is already there. */
    private static void keepBackup(Path file, Path backup) {
        if (Files.exists(backup)) {
            return;
        }
        try {
            Files.copy(file, backup);
        } catch (IOException e) {
            throw AisdlcException.refused("cannot keep a copy of the old state file " + backup + ": " + e.getMessage());
        }
    }

    // ---- check state ----

    /** The logic of {@code aisdlc check state}: was the file changed outside the jar, is it readable and consistent. */
    public Check check(String feature) {
        List<String> problems = new ArrayList<>();
        Path file = paths.stateFile(feature);
        Path hashFile = paths.hashFile(feature);
        boolean hasFile = Files.isRegularFile(file);
        boolean hasHash = Files.isRegularFile(hashFile);
        if (!hasFile) {
            problems.add(hasHash
                    ? "state file is missing although the jar wrote it once; restore it or rebuild from plan.md"
                    : "no state for feature '" + feature + "'");
            return new Check(feature, false, problems);
        }
        if (!hasHash) {
            problems.add("no hash record for the state file (.aisdlc/local/" + feature + ".hash); it was not written by the jar");
        } else {
            String expected = TextFiles.read(hashFile).trim();
            String actual = Ids.sha256(file);
            if (!expected.equals(actual)) {
                problems.add("state file changed outside the jar (hash differs from the last write)");
            }
        }
        try {
            FeatureState s = Json.read(file, FeatureState.class);
            if (s.schema > FeatureState.SCHEMA) {
                problems.add("state written by a newer aisdlc (schema " + s.schema + ", this jar reads up to "
                        + FeatureState.SCHEMA + "); run `aisdlc update`");
            } else if (s.schema < 1) {
                problems.add("unsupported state schema " + s.schema);
            }
            if (!feature.equals(s.feature)) {
                problems.add("state file names feature '" + s.feature + "' but is stored as '" + feature + "'");
            }
            if (s.revision < 1) {
                problems.add("state revision is " + s.revision + "; the jar always writes 1 or more");
            }
        } catch (AisdlcException e) {
            problems.add("state file cannot be read: " + e.getMessage());
        }
        return new Check(feature, problems.isEmpty(), problems);
    }

    // ---- lock ----

    private final class Lock implements AutoCloseable {
        private final Path file;
        private final String owner;

        private Lock(Path file, String owner) {
            this.file = file;
            this.owner = owner;
        }

        @Override
        public void close() {
            try {
                if (owner.equals(Files.readString(file, StandardCharsets.UTF_8))) {
                    Files.deleteIfExists(file);
                }
            } catch (NoSuchFileException e) {
                // someone broke it as stale; nothing to release
            } catch (IOException e) {
                // leave it; it turns stale after 60 seconds
            }
        }
    }

    private Lock acquire() {
        Path lock = paths.lockFile();
        try {
            Files.createDirectories(lock.getParent());
        } catch (IOException e) {
            throw AisdlcException.internal("cannot create " + lock.getParent() + ": " + e.getMessage(), e);
        }
        String owner = ProcessHandle.current().pid() + " " + Ids.randomHex(8) + " " + clock.iso() + "\n";
        long deadline = System.nanoTime() + lockWait.toNanos();
        while (true) {
            try {
                Files.writeString(lock, owner, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
                return new Lock(lock, owner);
            } catch (FileAlreadyExistsException e) {
                if (breakIfStale(lock)) {
                    continue;
                }
            } catch (IOException e) {
                // On Windows a file that is being deleted can refuse a new one for a moment; retry.
                if (System.nanoTime() > deadline) {
                    throw AisdlcException.refused("cannot take the state lock " + lock + ": " + e.getMessage());
                }
            }
            if (System.nanoTime() > deadline) {
                throw AisdlcException.refused("the state is locked by another process (" + lock
                        + "); wait a moment and retry. A lock older than " + STALE_AFTER.toSeconds() + " seconds is broken automatically");
            }
            try {
                Thread.sleep(15);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw AisdlcException.refused("interrupted while waiting for the state lock");
            }
        }
    }

    private boolean breakIfStale(Path lock) {
        try {
            Instant modified = Files.getLastModifiedTime(lock).toInstant();
            if (Duration.between(modified, clock.now()).compareTo(STALE_AFTER) > 0) {
                Files.deleteIfExists(lock);
                return true;
            }
        } catch (NoSuchFileException e) {
            return true; // released meanwhile
        } catch (IOException e) {
            return false;
        }
        return false;
    }
}
