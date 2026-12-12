package aisdlc.engine.cli;

import aisdlc.contract.FindingsFile;
import aisdlc.engine.Engine;
import aisdlc.engine.StaleSync;
import java.util.HashMap;
import java.util.Map;
import picocli.CommandLine.Command;

/**
 * {@code aisdlc check contract}: the contract module's check, then findings that a re-ingest had marked stale and that the
 * check saw again are open again (the check itself leaves a stale finding as it is).
 */
@Command(name = "contract", description = "Compare the design's final API mapping with the pinned contract (stage 3).")
public class CheckContractCommand extends aisdlc.contract.cli.CheckContractCommand {

    @Override
    protected int run() {
        Engine engine = Engine.forRepo(repoRoot());
        Map<String, String> before = generatedAt(engine);
        int code = super.run();
        if (code == 0) {
            Map<String, String> after = generatedAt(engine);
            for (Map.Entry<String, String> e : after.entrySet()) {
                if (!e.getValue().equals(before.get(e.getKey()))) {
                    new StaleSync(engine).reopenStale(e.getKey());
                }
            }
        }
        return code;
    }

    private static Map<String, String> generatedAt(Engine engine) {
        Map<String, String> m = new HashMap<>();
        for (String f : engine.store().list()) {
            FindingsFile file = FindingsFile.read(engine.paths().findingsJson(f));
            m.put(f, file == null ? "" : String.valueOf(file.generatedAt));
        }
        return m;
    }
}
