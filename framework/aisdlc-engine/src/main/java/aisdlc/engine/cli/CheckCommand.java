package aisdlc.engine.cli;

import aisdlc.core.Feature;
import aisdlc.core.StateStore;
import aisdlc.engine.CheckboxCheck;
import aisdlc.engine.Engine;
import aisdlc.plan.cli.CheckPlanCommand;
import aisdlc.questions.cli.CheckClarificationsCommand;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Spec;

/** {@code aisdlc check contract|clarifications|plan|state} (A-11: {@code check plan} is WP10's command). */
@Command(mixinStandardHelpOptions = true, name = "check", description = "Run a check: contract (stage 3), clarifications "
        + "(stage 5), plan (stage 6) or state.",
        subcommands = {CheckContractCommand.class, CheckCommand.Clarifications.class, CheckCommand.Plan.class,
            CheckCommand.State.class})
public class CheckCommand implements Runnable {

    /**
     * {@code check clarifications} with the skills the jar matched for the feature (slice 2, DD-28): a skill that
     * {@code ## Knowledge applied} leaves out is {@code knowledge-unlisted}.
     */
    @Command(name = "clarifications", description = "Check clarifications.md (stage 5 exit check).")
    public static class Clarifications extends CheckClarificationsCommand {
        @Override
        protected aisdlc.questions.ClarificationsCheck.Result result(java.nio.file.Path root, String name) {
            return aisdlc.questions.ClarificationsCheck.check(root, name,
                    new aisdlc.engine.KnowledgeLayers(Engine.forRepo(root)).technicalSources(name, true));
        }
    }

    /**
     * {@code check plan} with the knowledge warnings (slice 2, DD-28; O-109) and the {@code Needs} warnings (DD-30), which
     * never fail the check.
     */
    @Command(name = "plan", description = "Check plan.md (stage 6 exit check).")
    public static class Plan extends CheckPlanCommand {
        @Override
        protected aisdlc.plan.PlanCheck.Result result(java.nio.file.Path root, String name) {
            Engine engine = Engine.forRepo(root);
            return aisdlc.plan.PlanCheck.check(root, name, new aisdlc.engine.KnowledgeLayers(engine).planKnowledge(name),
                    new aisdlc.engine.Links(engine).namesForPlan(name));
        }
    }

    @Spec
    CommandSpec spec;

    @Override
    public void run() {
        throw new ParameterException(spec.commandLine(), "check needs a subcommand: contract, clarifications, plan or state");
    }

    /**
     * {@code check state}: was a state file changed outside the jar, and do the plan's ticks match the state's work
     * records ({@link CheckboxCheck}, section 8.9; DD-5).
     */
    @Command(name = "state", description = "Report a state file changed outside the jar, one that cannot be read, a "
            + "plan.md whose ticks do not match the state (a tick made by hand), or notes.md or an input changed by hand.")
    public static class State extends EngineCommand {

        @Override
        protected int run() {
            StateStore store = engine().store();
            List<String> features = feature != null ? List.of(Feature.require(feature)) : store.list();
            List<Map<String, Object>> results = new ArrayList<>();
            boolean ok = true;
            Engine engine = engine();
            for (String f : features) {
                StateStore.Check c = store.check(f);
                List<String> problems = new ArrayList<>(c.problems());
                if (c.ok()) {
                    problems.addAll(new CheckboxCheck(engine).problems(f));
                    for (String file : new aisdlc.engine.InputWatch(engine).changed(f, store.read(f))) {
                        problems.add(file + " changed outside the jar (the notes and the inputs are written only by the jar; "
                                + "put it back, or run aisdlc state accept-edit " + file + " --reason <why>)");
                    }
                }
                boolean fine = problems.isEmpty();
                ok &= fine;
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("feature", f);
                m.put("ok", fine);
                m.put("problems", problems);
                results.add(m);
                if (!json) {
                    println(fine ? "check state " + f + ": passed" : "check state " + f + ": " + problems.size() + " problem(s)");
                    problems.forEach(p -> println("  - " + p));
                }
            }
            if (json) {
                Map<String, Object> o = new LinkedHashMap<>();
                o.put("check", "state");
                o.put("ok", ok);
                o.put("features", results);
                printJson(o);
            } else if (features.isEmpty()) {
                println("check state: no feature is started here");
            }
            return ok ? 0 : 1;
        }
    }
}
