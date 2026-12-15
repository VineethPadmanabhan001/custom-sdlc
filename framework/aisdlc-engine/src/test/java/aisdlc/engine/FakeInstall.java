package aisdlc.engine;

import aisdlc.core.Config;
import aisdlc.core.ProcessRunner;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The local Maven install of a linked feature for tests (slice 2, DD-30; WP65): it starts no process, records each call,
 * and answers with {@link #result}. {@link TestEnv} installs one on its engine, so no engine test can start Maven.
 */
public final class FakeInstall implements Engine.Installer {

    /** What the next install gives: success by default. */
    public volatile ProcessRunner.Result result = ProcessRunner.Result.success("");
    /** When set, the install throws it (a broken disk, a bug): the workflow must go on all the same. */
    public volatile RuntimeException throwing;
    /** The repo of each install, in order. */
    public final List<Path> calls = new CopyOnWriteArrayList<>();

    /** The next install fails as Maven does: exit 1 with an error line. */
    public FakeInstall failing() {
        result = ProcessRunner.Result.of(1, "[ERROR] Failed to execute goal install: the repo cannot be reached");
        return this;
    }

    @Override
    public ProcessRunner.Result install(Path repoRoot, Config config) {
        calls.add(repoRoot);
        if (throwing != null) {
            throw throwing;
        }
        return result;
    }
}
