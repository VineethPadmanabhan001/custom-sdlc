package aisdlc.engine.cli;

import aisdlc.core.StateStore;
import aisdlc.engine.Engine;
import aisdlc.engine.StatusService;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import picocli.CommandLine.Command;

/** {@code aisdlc status [--feature f] [--json]}. */
@Command(name = "status", description = "Show the stage, mode, open questions, stale items, findings, the open run and its age, overrides and skips.")
public class StatusCommand extends EngineCommand {

    @Override
    protected int run() {
        Engine engine = engine();
        StateStore store = engine.store();
        List<String> features = feature != null ? List.of(resolveFeature()) : store.list();
        if (features.isEmpty()) {
            if (json) {
                Map<String, Object> o = new LinkedHashMap<>();
                o.put("features", List.of());
                printJson(o);
            } else {
                println("No feature is started here. Start one with: aisdlc start <feature>");
            }
            return 0;
        }
        StatusService svc = new StatusService(engine);
        List<Map<String, Object>> all = new ArrayList<>();
        for (String f : features) {
            StatusService.Report r = svc.report(f);
            all.add(r.data());
            if (!json) {
                if (features.size() > 1) {
                    println("");
                }
                r.lines().forEach(this::println);
            }
        }
        if (json) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("features", all);
            printJson(o);
        }
        return 0;
    }
}
