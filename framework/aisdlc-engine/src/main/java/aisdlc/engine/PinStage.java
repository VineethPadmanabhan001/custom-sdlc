package aisdlc.engine;

import aisdlc.contract.ContractPin;
import aisdlc.core.FeatureState;
import java.nio.file.Files;
import java.util.List;

/** Stage 2, pin: {@code human} "run {@code aisdlc contract pin}" until {@code pin.json} exists, then {@code done}. */
public final class PinStage implements StageHandler {

    private final Engine engine;

    public PinStage(Engine engine) {
        this.engine = engine;
    }

    @Override
    public int stage() {
        return 2;
    }

    @Override
    public Answer decide(StepContext ctx) {
        if (Files.isRegularFile(engine.paths().pinFile())) {
            return ctx.done("Stage 2 (pin) is done: the contract is pinned. " + ctx.nextHint());
        }
        return ctx.human("run-command", "aisdlc contract pin <path-to-contract.yaml>",
                "Pin the service's contract (a local OpenAPI file in this version).");
    }

    /** The pinned file parses as OpenAPI and is unchanged since the pin. */
    @Override
    public List<String> exitCheck(String feature, FeatureState s) {
        return new ContractPin(engine.root(), engine.clock()).verify();
    }
}
