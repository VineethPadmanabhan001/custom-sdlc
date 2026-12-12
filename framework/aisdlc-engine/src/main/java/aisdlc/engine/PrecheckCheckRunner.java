package aisdlc.engine;

import java.util.Optional;

/**
 * The {@link CheckRunner} the commands use: the precheck of {@code aisdlc-build} (section 9). A stub until WP19
 * replaces this file; it answers every check as an infrastructure failure, which is never counted. Keep the class name
 * and the public constructor taking the {@link Engine}: {@link StepRegistry#standard} builds it by that name.
 */
public final class PrecheckCheckRunner implements CheckRunner {

    public PrecheckCheckRunner(Engine engine) {
    }

    @Override
    public CheckResult run(CheckRequest request) {
        return CheckResult.infrastructure(null, request.treeHash(), "unknown",
                "the precheck is built in slice 1b, in a later package (WP19)");
    }

    @Override
    public Optional<CheckResult> find(String feature, String precheckId) {
        return Optional.empty();
    }
}
