package aisdlc.runner;

import aisdlc.core.Config;
import aisdlc.core.Git;
import aisdlc.engine.AttemptLoop;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Function;

/**
 * Which reads of an agent need no approval in the web UI (D-082): those inside the repo, when {@code approvals.repoReads} is
 * {@code allow}. The terminal's Copilot CLI does not ask for them either.
 *
 * <p>Some still ask, each time: a file that {@code approvals.askFirst} names (a key, a keystore, an {@code .env}), and a
 * folder that holds one, since a search through it could print it. Files that git ignores do not count for a folder: the
 * CLI's search skips them. A path that leaves the repo through a link is outside.
 *
 * <p>It fails closed: whatever cannot be read or resolved asks.
 */
public final class ReadRule {

    /** {@code approvals.repoReads}: {@code allow} or {@code ask}. */
    public static final String REPO_READS = "approvals.repoReads";
    /** {@code approvals.askFirst}: file names ({@code *.pem}) or paths from the repo's root ({@code secrets/**}). */
    public static final String ASK_FIRST = "approvals.askFirst";

    /** Every read asks. */
    public static final ReadRule ASK = new ReadRule(false, List.of(), dir -> null);

    private final boolean allow;
    private final List<String> askFirst;
    private final Function<String, List<String>> files;

    /**
     * @param allow    true when reads inside the repo need no approval
     * @param askFirst the patterns that ask all the same
     * @param files    the files under a folder of the repo, all as paths from its root; null when they cannot be listed
     */
    ReadRule(boolean allow, List<String> askFirst, Function<String, List<String>> files) {
        this.allow = allow;
        this.askFirst = askFirst.stream().filter(Objects::nonNull).map(x -> x.strip().replace('\\', '/').toLowerCase(Locale.ROOT))
                .filter(x -> !x.isEmpty()).toList();
        this.files = files;
    }

    /** The rule of a repo's settings. */
    public static ReadRule of(Config config, Git git) {
        return new ReadRule("allow".equalsIgnoreCase(config.getString(REPO_READS, "ask")), config.getStringList(ASK_FIRST),
                dir -> list(git, dir));
    }

    private static List<String> list(Git git, String dir) {
        Git.Result r = git.exec("--literal-pathspecs", "ls-files", "-z", "--cached", "--others", "--exclude-standard", "--",
                dir.isEmpty() ? "." : dir);
        return r.exitCode() != 0 ? null : List.of(r.out().split("\0"));
    }

    /** True when the read needs no approval. */
    public boolean allows(Path repoRoot, String path) {
        return allow && !asksFirst(repoRoot, path);
    }

    /** True when the read always asks: outside the repo, not to be resolved, or one of the files named for it. */
    public boolean asksFirst(Path repoRoot, String path) {
        if (path == null || path.isBlank()) {
            return true;
        }
        try {
            Path root = repoRoot.toRealPath();
            Path given = Path.of(path.strip());
            Path p = real((given.isAbsolute() ? given : repoRoot.resolve(given)).normalize());
            if (!p.startsWith(root)) {
                return true;
            }
            String rel = root.relativize(p).toString().replace('\\', '/');
            if (named(rel)) {
                return true;
            }
            if (askFirst.isEmpty() || !Files.isDirectory(p)) {
                return false;
            }
            List<String> under = files.apply(rel);
            return under == null || under.stream().anyMatch(this::named);
        } catch (IOException | InvalidPathException | SecurityException e) {
            return true;
        }
    }

    /** The path with its links and short names resolved, as far as it exists. */
    private static Path real(Path p) throws IOException {
        List<Path> missing = new ArrayList<>();
        Path at = p;
        while (at != null && !Files.exists(at)) {
            missing.add(0, at.getFileName());
            at = at.getParent();
        }
        if (at == null) {
            throw new IOException("no such drive");
        }
        Path out = at.toRealPath();
        for (Path m : missing) {
            out = out.resolve(m);
        }
        return out;
    }

    private boolean named(String rel) {
        String p = rel.toLowerCase(Locale.ROOT);
        String name = p.substring(p.lastIndexOf('/') + 1);
        for (String g : askFirst) {
            if (AttemptLoop.matchesAny(List.of(g), g.contains("/") ? p : name)) {
                return true;
            }
        }
        return false;
    }
}
