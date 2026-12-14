package aisdlc.engine.cli;

import aisdlc.core.AisdlcException;
import aisdlc.core.Feature;
import aisdlc.core.Json;
import aisdlc.engine.DocumentLocks;
import aisdlc.engine.Lifecycle;
import aisdlc.engine.StateRebuild;
import aisdlc.engine.Stages;
import java.util.LinkedHashMap;
import java.util.Map;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;

/** {@code aisdlc state show|advance|skip|accept-edit|rebuild}. */
@Command(mixinStandardHelpOptions = true, name = "state", description = "Show the state, move to the next stage (human-only), "
        + "skip a stage (human-only), accept a hand edit of a locked document (human-only), or rebuild a lost state file.",
        subcommands = {StateCommand.Show.class, StateCommand.Advance.class, StateCommand.Skip.class, StateCommand.AcceptEdit.class,
            StateCommand.Rebuild.class})
public class StateCommand implements Runnable {

    @Spec
    CommandSpec spec;

    @Override
    public void run() {
        throw new ParameterException(spec.commandLine(), "state needs a subcommand: show, advance, skip, accept-edit or rebuild");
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

        @Parameters(index = "0", paramLabel = "<stage>", description = "The stage number (0 to 11). Stages 8 to 10 are skipped for the current phase only.")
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

    /** {@code state accept-edit <file> --reason <r>} (O-4): keep a hand edit of a locked document, on purpose. */
    @Command(name = "accept-edit", description = "Human-only. Keep a hand edit of a locked document (plan.md, "
            + "clarifications.md or deviation-patches.yaml) as its accepted version. Records a revision (hand-edit) with the "
            + "reason; for plan.md the revise checks run first.")
    public static class AcceptEdit extends EngineCommand {

        @Parameters(index = "0", paramLabel = "<file>", description = "plan.md, clarifications.md, deviation-patches.yaml, "
                + "notes.md or a file under inputs/ (with or without its folder).")
        String file;

        @Option(names = "--reason", required = true, paramLabel = "<reason>", description = "Why the edit is kept; recorded.")
        String reason;

        @Override
        protected int run() {
            String f = resolveFeature();
            DocumentLocks.Accepted a = new DocumentLocks(engine()).acceptEdit(f, file, reason);
            if (json) {
                Map<String, Object> o = new LinkedHashMap<>();
                o.put("feature", a.feature());
                o.put("document", a.document());
                o.put("revision", a.revision());
                o.put("warnings", a.warnings());
                o.put("notes", a.notes());
                printJson(o);
                return 0;
            }
            if (a.revision() != null) {
                println("Accepted the edit of " + a.document() + " as revision " + a.revision() + ".");
            }
            a.notes().forEach(n -> println("  " + n));
            if (!a.warnings().isEmpty()) {
                println("check plan warns about the accepted plan:");
                a.warnings().forEach(w -> println("  - " + w));
            }
            return 0;
        }
    }

    /** {@code state rebuild}: a new state file from the branches and the ticks of plan.md (O-18). */
    @Command(name = "rebuild", description = "Make a new state file for a feature whose state file was lost, from its "
            + "branches and the ticks of plan.md. PR numbers and attempts are lost; the reports say so.")
    public static class Rebuild extends EngineCommand {

        @Override
        protected int run() {
            String f = feature != null ? Feature.require(feature) : StateRebuild.guessFeature(repoRoot());
            if (f == null) {
                throw AisdlcException.usage("name the feature with --feature <feature>: no single feature folder with a plan.md was found");
            }
            StateRebuild.Result r = new StateRebuild(engine()).rebuild(f);
            if (json) {
                printJson(r.toMap());
                return 0;
            }
            println("Rebuilt the state of " + r.feature() + ": mode " + r.mode() + ", stage " + r.stage() + " (" + Stages.name(r.stage()) + ")"
                    + (r.phase() > 0 ? ", phase P" + r.phase() : "") + "; " + r.tasksDone() + " of " + r.tasksTotal() + " tasks done.");
            r.notes().forEach(n -> println("  " + n));
            return 0;
        }
    }

    private static int report(EngineCommand cmd, Lifecycle.Moved r, String verb) {
        if (cmd.wantsJson()) {
            cmd.sayJson(r.toMap());
            return r.ok() ? 0 : 1;
        }
        if (!r.warnings().isEmpty()) {
            cmd.say("The exit check of stage " + r.from() + " warns (" + r.warnings().size() + "); warnings never stop a move:");
            r.warnings().forEach(x -> cmd.say("  - " + x));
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
