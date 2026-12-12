package aisdlc.engine.cli;

import aisdlc.core.Json;
import aisdlc.engine.Lifecycle;
import aisdlc.engine.Stages;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;

/** {@code aisdlc state show|advance|skip}. */
@Command(mixinStandardHelpOptions = true, name = "state", description = "Show the state, move to the next stage (human-only), or skip a stage (human-only).",
        subcommands = {StateCommand.Show.class, StateCommand.Advance.class, StateCommand.Skip.class})
public class StateCommand implements Runnable {

    @Spec
    CommandSpec spec;

    @Override
    public void run() {
        throw new ParameterException(spec.commandLine(), "state needs a subcommand: show, advance or skip");
    }

    /** {@code state show}: the state file. */
    @Command(name = "show", description = "Print the feature's state as JSON.")
    public static class Show extends EngineCommand {
        @Override
        protected int run() {
            println(Json.pretty(engine().state(resolveFeature())));
            return 0;
        }
    }

    /** {@code state advance [--override <reason>]}. */
    @Command(name = "advance", description = "Human-only. Run the stage's exit check and move to the next stage. "
            + "A failing check needs --override <reason> (recorded) unless the team made it blocking.")
    public static class Advance extends EngineCommand {

        @Option(names = "--override", paramLabel = "<reason>", description = "Go on although the exit check fails; the reason is recorded.")
        String override;

        @Override
        protected int run() {
            String f = resolveFeature();
            Lifecycle.Moved r = new Lifecycle(engine()).advance(f, override);
            return report(this, r, "advance");
        }
    }

    /** {@code state skip <stage> --reason <r>}. */
    @Command(name = "skip", description = "Human-only. Skip a stage; the skip is recorded with its reason.")
    public static class Skip extends EngineCommand {

        @Parameters(index = "0", paramLabel = "<stage>", description = "The stage number (0 to 5).")
        int stage;

        @Option(names = "--reason", required = true, paramLabel = "<reason>", description = "Why the stage is skipped.")
        String reason;

        @Override
        protected int run() {
            String f = resolveFeature();
            Lifecycle.Moved r = new Lifecycle(engine()).skip(f, stage, reason);
            return report(this, r, "skip");
        }
    }

    private static int report(EngineCommand cmd, Lifecycle.Moved r, String verb) {
        if (cmd.wantsJson()) {
            cmd.sayJson(r.toMap());
            return r.ok() ? 0 : 1;
        }
        if (!r.ok()) {
            cmd.say("The exit check of stage " + r.from() + " (" + Stages.name(r.from()) + ") has " + r.failures().size()
                    + " failure(s):");
            r.failures().forEach(x -> cmd.say("  - " + x));
            if ("blocked".equals(r.status())) {
                cmd.say("The team made this check blocking (checks." + Stages.checkKey(r.from())
                        + ".blocking), so --override does not apply. Fix the failures first.");
            } else {
                cmd.say("To go on anyway, a human runs: aisdlc state " + verb + " --override \"<reason>\"");
            }
            return 1;
        }
        if (!r.failures().isEmpty()) {
            cmd.say("Exit check of stage " + r.from() + " failed (" + r.failures().size() + "); overridden and recorded:");
            r.failures().forEach(x -> cmd.say("  - " + x));
        }
        if (r.complete()) {
            cmd.say(r.handStep());
        } else if (r.to() == r.from()) {
            cmd.say("Stage " + r.from() + " is unchanged.");
        } else {
            cmd.say("Moved from stage " + r.from() + " to stage " + r.to() + " (" + Stages.name(r.to()) + ").");
            if (r.to() > Stages.LAST_BUILT) {
                cmd.say("Stage " + r.to() + " is built in slice 1b.");
            }
        }
        return 0;
    }
}
