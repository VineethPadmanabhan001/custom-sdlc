package aisdlc.ui;

import aisdlc.core.AisdlcException;
import aisdlc.core.InstallInfo;
import aisdlc.engine.Engine;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Function;
import org.springframework.stereotype.Component;

/**
 * Each repo's {@link Engine}, as the UI builds it (section 9.3; O-75). The engine names the <b>stable {@code aisdlc.jar}
 * from {@code install.json}</b>, never the running UI jar, because {@code start} installs guards that run that jar. The
 * locations, the clock and the user home are the UI's own ({@link UiContext}).
 *
 * <p>{@link #perRepo} keeps one object of a kind per repo, built on first use: the screens keep each repo's
 * {@code StageRunner} there, so there is one runner thread per repo (6.1).
 */
@Component
public final class UiEngines {

    private record Key(String repoId, Class<?> type) { }

    private final UiContext context;
    private final ConcurrentMap<Key, Object> perRepo = new ConcurrentHashMap<>();

    public UiEngines(UiContext context) {
        this.context = context;
    }

    /**
     * The repo's engine. Its jar is the stable jar of {@code install.json}, or null without one: reading state needs no
     * jar, and {@code Start} asks {@link #requireStableJar()} first. Built fresh on each call; it is cheap.
     */
    public Engine forRepo(Path root) {
        Objects.requireNonNull(root, "root");
        return new Engine(root, context.locations(), context.clock(), stableJar(), context.home());
    }

    /** The engine of a repo the UI shows, by its URL ID. */
    public Engine forRepoId(RepoRegistry repos, String repoId) {
        return forRepo(repos.require(repoId).root());
    }

    /** The stable {@code aisdlc.jar} {@code install.json} names, or null when there is no record or no jar in it. */
    public Path stableJar() {
        InstallInfo info = InstallInfo.read(context.home());
        return info == null ? null : info.stableJarPath();
    }

    /**
     * The stable jar, for {@code Start}; refused (exit 3) with "run {@code aisdlc setup}" when {@code install.json} or the
     * jar it names is missing (9.3).
     */
    public Path requireStableJar() {
        InstallInfo info = InstallInfo.read(context.home());
        if (info == null) {
            throw AisdlcException.refused("aisdlc is not set up on this machine (no install.json); run `aisdlc setup`");
        }
        Path jar = info.stableJarPath();
        if (jar == null || !Files.isRegularFile(jar)) {
            throw AisdlcException.refused("the stable aisdlc.jar that install.json names is missing (" + jar
                    + "); run `aisdlc setup`");
        }
        return jar;
    }

    /**
     * One object of {@code type} per repo, built by {@code factory} from the repo's engine on first use and kept for the
     * life of the UI.
     */
    public <T> T perRepo(Path root, Class<T> type, Function<Engine, T> factory) {
        Key key = new Key(RepoRegistry.idOf(root), type);
        return type.cast(perRepo.computeIfAbsent(key, k -> factory.apply(forRepo(root))));
    }
}
