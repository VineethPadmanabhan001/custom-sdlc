package aisdlc.engine.cli;

import aisdlc.engine.Engine;
import aisdlc.ingest.FeatureResolver;
import aisdlc.ingest.cli.CommandBase;
import picocli.CommandLine.Option;

/** Base of the engine's commands: {@code --feature}, {@code --json}, the hidden {@code --repo}, and the engine of the repo. */
abstract class EngineCommand extends CommandBase {

    @Option(names = "--feature", paramLabel = "<feature>", description = "The feature (default: the only feature in .aisdlc/local).")
    String feature;

    void say(String line) {
        println(line);
    }

    void sayJson(Object value) {
        printJson(value);
    }

    boolean wantsJson() {
        return json;
    }

    protected Engine engine() {
        return Engine.forRepo(repoRoot());
    }

    /** The feature this command works on. */
    protected String resolveFeature() {
        return FeatureResolver.resolve(repoRoot(), feature);
    }
}
