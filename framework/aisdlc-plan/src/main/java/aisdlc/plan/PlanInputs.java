package aisdlc.plan;

import aisdlc.core.Config;
import aisdlc.core.FeatureState;
import aisdlc.core.Paths;
import aisdlc.core.StateStore;
import aisdlc.core.TextFiles;
import aisdlc.questions.ClarificationsDoc;
import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.List;
import java.util.Set;

/**
 * What {@link PlanCheck} needs besides {@code plan.md}.
 *
 * @param quick              quick mode: requirement {@code QR-01} exists, and there may be one phase only
 * @param clarifications     the parsed {@code clarifications.md}; null when there is none
 * @param maxTasks           {@code plan.phase.maxTasks}
 * @param contractTests      {@code contract.tests}: {@code on}, {@code report} or {@code off}
 * @param contractName       the pinned contract's name; null when the feature has none (the contract checks are then skipped)
 * @param setupPresent       the service already has the generated contract-test setup (section 10.5)
 * @param operations         the operations of the effective contract (the pinned one when tests are off); null when unknown
 * @param knowledge          what the knowledge warnings need (slice 2, DD-28); null: no knowledge warnings
 */
public record PlanInputs(boolean quick, ClarificationsDoc clarifications, int maxTasks, String contractTests,
                         String contractName, boolean setupPresent, List<ContractOperations.Operation> operations,
                         PlanKnowledge knowledge) {

    /** Without knowledge: the form before slice 2's step 3. */
    public PlanInputs(boolean quick, ClarificationsDoc clarifications, int maxTasks, String contractTests,
                      String contractName, boolean setupPresent, List<ContractOperations.Operation> operations) {
        this(quick, clarifications, maxTasks, contractTests, contractName, setupPresent, operations, null);
    }

    /** The same inputs with the knowledge the warnings need (null: none). */
    public PlanInputs withKnowledge(PlanKnowledge k) {
        return new PlanInputs(quick, clarifications, maxTasks, contractTests, contractName, setupPresent, operations, k);
    }

    public static final String SETUP_FILE = "aisdlc-contract.properties";
    private static final Set<String> SKIP_DIRS = Set.of(".git", ".aisdlc", "target", "node_modules", "docs");

    /** Plain inputs for tests and callers that already hold the facts: full mode, tests on, no contract. */
    public static PlanInputs of(ClarificationsDoc clarifications) {
        return new PlanInputs(false, clarifications, 8, "on", null, false, null);
    }

    public boolean contractTestsOn() {
        return !"off".equals(contractTests);
    }

    /** Reads the state, config, clarifications and contract of a feature. A feature without a state file counts as full mode. */
    public static PlanInputs gather(Path repoRoot, String feature) {
        Paths paths = new Paths(repoRoot);
        FeatureState state = new StateStore(repoRoot).exists(feature) ? new StateStore(repoRoot).read(feature) : null;
        Config config = Config.load(repoRoot);
        boolean quick = state != null && FeatureState.MODE_QUICK.equals(state.mode);
        Path cm = paths.clarificationsMd(feature);
        ClarificationsDoc doc = Files.isRegularFile(cm) ? ClarificationsDoc.parse(TextFiles.read(cm)) : null;
        String tests = config.getString("contract.tests", "on");
        String name = state != null && state.contract != null && state.contract.name != null && !state.contract.name.isBlank()
                ? state.contract.name : null;
        List<ContractOperations.Operation> ops = null;
        if (name != null) {
            Path pinned = paths.contractFile(name);
            Path effective = paths.effectiveContract(name);
            Path use = !"off".equals(tests) && Files.isRegularFile(effective) ? effective : pinned;
            if (Files.isRegularFile(use)) {
                ops = ContractOperations.read(use);
            }
        }
        return new PlanInputs(quick, doc, config.getInt("plan.phase.maxTasks", 8), tests, name, setupPresent(repoRoot), ops);
    }

    /** True when any module under the repo has {@code src/test/resources/aisdlc-contract.properties}. */
    public static boolean setupPresent(Path repoRoot) {
        boolean[] found = {false};
        try {
            Files.walkFileTree(repoRoot, java.util.EnumSet.noneOf(java.nio.file.FileVisitOption.class), 8, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    if (!dir.equals(repoRoot) && SKIP_DIRS.contains(dir.getFileName().toString())) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    if (file.getFileName().toString().equals(SETUP_FILE)
                            && file.getParent() != null && file.getParent().endsWith(java.nio.file.Path.of("src", "test", "resources"))) {
                        found[0] = true;
                        return FileVisitResult.TERMINATE;
                    }
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            return false;
        }
        return found[0];
    }
}
