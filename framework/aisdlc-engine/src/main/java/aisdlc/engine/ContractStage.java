package aisdlc.engine;

import aisdlc.contract.ContractCheck;
import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/** Stage 3, contract: runs {@code check contract} itself when the findings are missing or older than the pin. */
public final class ContractStage implements StageHandler {

    private final Engine engine;

    public ContractStage(Engine engine) {
        this.engine = engine;
    }

    @Override
    public int stage() {
        return 3;
    }

    /** The message of stage 3 for a feature without a design (slice 2, T-7). */
    static final String NO_DESIGN = "no design mapping table";

    @Override
    public Answer decide(StepContext ctx) {
        String feature = ctx.feature();
        if (!Files.isRegularFile(engine.paths().designManifest(feature))) {
            return ctx.done("Stage 3 (contract) is done: " + NO_DESIGN + " (the feature has no design document), so there "
                    + "is nothing to compare with the contract. " + ctx.nextHint());
        }
        if (!Files.isRegularFile(engine.paths().pinFile())) {
            return ctx.human("run-command", "aisdlc contract pin <path-to-contract.yaml>",
                    "There is no pinned contract yet. Pin it first.");
        }
        String ran = "";
        if (!ContractCheck.isUpToDate(engine.root(), feature)) {
            try {
                ContractCheck.Result r = new ContractCheck(engine.root(), engine.clock()).run(feature);
                new StaleSync(engine).reopenStale(feature);
                ran = " The check ran now: " + r.open() + " open finding(s).";
            } catch (AisdlcException e) {
                return ctx.stop("The contract check could not run.", e.getMessage());
            }
        }
        return ctx.done("Stage 3 (contract) is done: findings.json is up to date." + ran + " " + ctx.nextHint());
    }

    /** The check ran on the contract pinned now. */
    @Override
    public List<String> exitCheck(String feature, FeatureState s) {
        List<String> out = new ArrayList<>();
        if (!Files.isRegularFile(engine.paths().designManifest(feature))) {
            return out; // no design, no mapping table: nothing to check (T-7)
        }
        if (!Files.isRegularFile(engine.paths().findingsJson(feature))) {
            out.add("the contract check has not run (no findings.json); run: aisdlc check contract");
        } else if (!ContractCheck.isUpToDate(engine.root(), feature)) {
            out.add("findings.json was made from another contract than the one pinned now; run: aisdlc check contract");
        }
        return out;
    }
}
