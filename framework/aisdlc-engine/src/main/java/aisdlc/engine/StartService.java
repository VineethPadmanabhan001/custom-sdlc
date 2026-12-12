package aisdlc.engine;

import aisdlc.core.AisdlcException;
import aisdlc.core.Config;
import aisdlc.core.Feature;
import aisdlc.core.FeatureState;
import aisdlc.core.Git;
import aisdlc.core.Paths;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/** {@code aisdlc start}: stage 0. The feature folder, the plan branch, the state, the excludes and the guards. */
public final class StartService {

    /** What a start did. */
    public record Result(String feature, String mode, String branch, String featureDir, String guardForm) {
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("feature", feature);
            m.put("mode", mode);
            m.put("stage", 0);
            m.put("branch", branch);
            m.put("featureDir", featureDir);
            m.put("guards", guardForm);
            return m;
        }
    }

    private final Engine engine;

    public StartService(Engine engine) {
        this.engine = engine;
    }

    public Result start(String feature, String mode) {
        Feature.require(feature);
        String m = mode == null || mode.isBlank() ? FeatureState.MODE_FULL : mode;
        if (!FeatureState.MODE_FULL.equals(m) && !FeatureState.MODE_UNDERSTAND.equals(m)) {
            throw AisdlcException.usage("mode must be 'full' or 'understand' (quick comes in a later slice), not '" + mode + "'");
        }
        Path root = engine.root();
        if (!Files.exists(root.resolve(".git"))) {
            throw AisdlcException.usage(root + " is not a git repository; run git init first");
        }
        if (engine.store().exists(feature)) {
            throw AisdlcException.refused("feature '" + feature + "' is already started (state: .aisdlc/local/" + feature + ".json)");
        }
        Config config = engine.config();
        Paths paths = engine.paths();
        Git git = engine.git();
        String branch = Paths.planBranch(config.getString("branches.prefix", "aisdlc"), feature);
        if (git.branchExists(branch)) {
            throw AisdlcException.refused("branch " + branch + " exists already, but the feature has no state; "
                    + "choose another name or delete the branch");
        }
        for (String line : Paths.EXCLUDES) {
            git.addExclude(line);
        }
        Guards guards = new Guards(engine);
        guards.install();

        git.createAndCheckout(branch, null);
        try {
            Files.createDirectories(paths.featureDir(feature));
        } catch (IOException e) {
            throw AisdlcException.internal("cannot create " + paths.featureDir(feature) + ": " + e.getMessage(), e);
        }
        FeatureState s = FeatureState.create(feature, m, engine.clock());
        s.branches.put("plan", branch);
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("mode", m);
        detail.put("branch", branch);
        s.record(engine.clock(), "start", detail);
        engine.store().create(s);
        return new Result(feature, m, branch, engine.featureRel(feature), config.getString("guards.form", "java"));
    }
}
