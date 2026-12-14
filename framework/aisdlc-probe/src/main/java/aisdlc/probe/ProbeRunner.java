package aisdlc.probe;

import aisdlc.core.AisdlcException;
import aisdlc.core.InstallInfo;
import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import aisdlc.install.InstallEnvironment;
import aisdlc.install.ProbeHandler;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code aisdlc doctor --probe} (spec 15.3, DD-25): runs the probes in order, prints each result as it comes, and writes
 * {@code <user home>\probe\<stamp>\results.json} and {@code results.md} (section 6.10), {@code notes.md} when a check
 * needs a person, and {@code <user home>\platform.local.yaml} (probe keys only).
 *
 * <ul>
 *   <li>{@code auto} probes run; {@code model-calls} probes run only with {@code --allow-model-calls}, and the
 *       premium-request cost is printed first; {@code manual} probes print their steps; {@code ui} and {@code info}
 *       probes print what they are about.</li>
 *   <li>A probe writes only inside the run folder. Its settings are checked here: only a probe key the probe declared,
 *       and only from a {@code pass} or {@code fail} that settled something, reaches the file.</li>
 *   <li>A probe that throws becomes a {@code fail} with the exception's name; the run goes on.</li>
 *   <li>When {@code models.*} changed, the plugins are rendered and installed again.</li>
 *   <li>Everything shown or written passes the {@link Redactor}.</li>
 *   <li>The exit code is 1 when any check failed, else 0. A check that was skipped or left to a person does not fail the
 *       run, but the summary names it, so a pass never hides what was not checked.</li>
 * </ul>
 */
public final class ProbeRunner {

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC);

    private final InstallEnvironment env;
    private final ProbeHandler.Options options;
    private final List<Probe> probes;
    private final Routes routes;
    private final Tuning tuning;

    public ProbeRunner(InstallEnvironment env, ProbeHandler.Options options, List<Probe> probes, Routes routes, Tuning tuning) {
        this.env = env;
        this.options = options;
        this.probes = List.copyOf(probes);
        this.routes = routes;
        this.tuning = tuning;
    }

    /** Runs everything and returns the exit code. */
    public int run() {
        String stamp = stamp();
        Path runDir = runFolder(stamp);
        Redactor redactor = Redactor.forEnvironment(env);
        redactor.folder(runDir, "<run folder>");
        ProbeContext ctx = new ProbeContext(env, options, runDir, redactor, routes, tuning);
        Path settingsFile = env.userHome().platformLocalYaml();
        boolean json = options.json();

        String modelNote = modelCallsNote(ctx);
        if (!json) {
            env.say("aisdlc doctor --probe  " + env.clock().iso());
            env.say("Run folder: " + runDir);
            env.say(redactor.redact(modelNote));
            env.say("");
        }

        List<CheckResult> results = new ArrayList<>();
        Map<String, String> accepted = new LinkedHashMap<>();
        Map<String, String> withheld = new LinkedHashMap<>();
        // what was written before a ui-mode check, so the end of the run still knows what changed (review m10)
        Map<String, String> changedEarly = new LinkedHashMap<>();
        Map<String, String> writtenEarly = new LinkedHashMap<>();
        for (Probe probe : probes) {
            String wait = probe.waitNote();
            if (!json && wait != null && !(probe.mode() == Mode.MODEL_CALLS && !options.allowModelCalls())) {
                env.say("... check " + probe.id() + ": " + wait);
            }
            if (probe.mode() == Mode.UI && !accepted.isEmpty() && !accepted.equals(writtenEarly)) {
                // the UI jar reads ui.sdk and the other settings from the probe layer on disk: write what the earlier
                // checks chose before it starts (review m10)
                try {
                    SettingsFile.changes(settingsFile, accepted).forEach(changedEarly::putIfAbsent);
                    SettingsFile.write(settingsFile, accepted, stamp);
                    writtenEarly.putAll(accepted);
                } catch (RuntimeException e) {
                    // the write at the end of the run fails the same way and says so (the check then reads the old file)
                }
            }
            CheckResult r = runOne(ctx, probe, redactor);
            results.add(r);
            accepted.putAll(r.settings());
            r.settings().forEach((k, v) -> ctx.shared().put(k, v));
            r.withheld().forEach((k, v) -> withheld.put(k, "check " + probe.id() + ": " + v));
            if (!json) {
                env.say(redactor.redact(ProbeReport.line(r)).stripTrailing());
            }
        }

        List<String> notes = new ArrayList<>();
        boolean writeFailed = false;
        Map<String, String> changed = Map.of();
        try {
            changed = new LinkedHashMap<>(changedEarly);
            SettingsFile.changes(settingsFile, accepted).forEach(changed::putIfAbsent);
            SettingsFile.write(settingsFile, accepted, stamp);
        } catch (RuntimeException e) {
            writeFailed = true;
            notes.add("platform.local.yaml was NOT written: " + redactor.redact(String.valueOf(e.getMessage()))
                    + ". Fix or remove the file, then run the probe again.");
        }
        if (!writeFailed && changed.keySet().stream().anyMatch(k -> k.startsWith("models."))) {
            try {
                notes.addAll(PluginReinstaller.run(env, env.locations()));
            } catch (RuntimeException e) {
                notes.add("The models changed, but the plugins could not be rendered again (" + e.getClass().getSimpleName()
                        + "). Run: aisdlc setup --team <name>");
            }
        }

        Map<String, String> left = left(results, accepted);
        ProbeReport report = new ProbeReport(env.clock().iso(), version(ctx), results, redactor.redact(settingsFile.toString()),
                writeFailed ? Map.of() : accepted, withheld, left, notes.stream().map(redactor::redact).toList(), redactor.redact(modelNote));

        String jsonText = Json.pretty(report.toJson()) + "\n"; // every field was redacted before it went in
        TextFiles.write(runDir.resolve("results.json"), jsonText);
        TextFiles.write(runDir.resolve("results.md"), redactor.redact(report.markdown()));
        boolean hasManual = results.stream().anyMatch(c -> c.status() == Status.MANUAL);
        if (hasManual) {
            TextFiles.write(runDir.resolve("notes.md"), notes(results));
        }

        if (json) {
            env.out().print(jsonText);
            env.out().flush();
        } else {
            env.say(redactor.redact(report.summary()).stripTrailing());
            env.say("");
            env.say("Results: " + runDir.resolve("results.json") + " and results.md");
            if (hasManual) {
                env.say("Write what you find for the manual checks in: " + runDir.resolve("notes.md")
                        + " (no host names, user names or company names).");
            }
        }
        return report.failed() || writeFailed ? 1 : 0;
    }

    // ---- one probe ----

    private CheckResult runOne(ProbeContext ctx, Probe probe, Redactor redactor) {
        Outcome o;
        if (probe.mode() == Mode.MODEL_CALLS && !options.allowModelCalls()) {
            o = Outcome.skipped("needs --allow-model-calls (about " + probe.modelRuns(ctx) + " premium request(s)); nothing was run");
        } else {
            try {
                o = probe.run(ctx);
            } catch (Exception | LinkageError e) {
                o = Outcome.fail("the probe stopped with " + e.getClass().getSimpleName() + (e.getMessage() == null ? ""
                        : ": " + e.getMessage()));
            }
            if (o == null) {
                o = Outcome.fail("the probe gave no result");
            }
        }
        Map<String, String> settings = new LinkedHashMap<>();
        Map<String, String> withheld = new LinkedHashMap<>();
        boolean settles = o.status() == Status.PASS || o.status() == Status.FAIL;
        for (Map.Entry<String, String> e : o.settings().entrySet()) {
            String key = e.getKey();
            if (!settles) {
                withheld.put(key, "a finding with status " + o.status().word() + " settles nothing");
            } else if (!probe.mayWrite().contains(key)) {
                withheld.put(key, "the probe did not declare this key");
            } else if (!SettingsFile.isProbeKey(key)) {
                withheld.put(key, e.getValue() + " is the finding, but " + key + " is not a probe key (Config.PROBE_KEYS): set it by hand in platform.yaml");
            } else {
                settings.put(key, redactor.redact(e.getValue()));
            }
        }
        List<String> steps = o.steps().stream().map(redactor::redact).toList();
        return new CheckResult(probe.id(), probe.title(), probe.mode(), o.status(), redactor.redact(o.evidence()), settings, withheld, steps);
    }

    // ---- what the run did not settle ----

    private Map<String, String> left(List<CheckResult> results, Map<String, String> accepted) {
        Map<String, String> left = new LinkedHashMap<>();
        for (Probe p : probes) {
            CheckResult r = results.stream().filter(c -> c.id().equals(p.id())).findFirst().orElse(null);
            for (String key : new java.util.TreeSet<>(p.mayWrite())) {
                if (SettingsFile.isProbeKey(key) && !accepted.containsKey(key) && r != null) {
                    left.put(key, "check " + p.id() + " " + r.status().word() + (r.status() == Status.PASS ? ", and it needed no change" : ""));
                }
            }
        }
        return left;
    }

    // ---- model calls ----

    private String modelCallsNote(ProbeContext ctx) {
        List<String> parts = new ArrayList<>();
        int total = 0;
        for (Probe p : probes) {
            int n = p.modelRuns(ctx);
            // check 9 (mode ui) costs one request, but only with --allow-model-calls: it then counts here too
            if (p.mode() == Mode.MODEL_CALLS || (p.mode() == Mode.UI && n > 0)) {
                total += n;
                parts.add("check " + p.id() + ": " + n);
            }
        }
        if (options.allowModelCalls()) {
            return "Model calls are ON (--allow-model-calls): about " + total + " premium requests, one per run of the Copilot CLI ("
                    + String.join(", ", parts) + "). Check 13 also takes " + tuning.longCallSeconds() + " seconds.";
        }
        return "Model calls are OFF: the model-call checks are skipped. Add --allow-model-calls to run them; they cost about " + total
                + " premium requests (" + String.join(", ", parts) + ").";
    }

    // ---- files ----

    private String stamp() {
        return STAMP.format(env.clock().now());
    }

    private Path runFolder(String stamp) {
        Path dir = env.userHome().probeRun(stamp);
        int n = 2;
        while (Files.exists(dir)) {
            dir = env.userHome().probeRun(stamp + "-" + n++);
        }
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            throw AisdlcException.internal("cannot create the run folder " + dir + ": " + e.getMessage(), e);
        }
        return dir;
    }

    private String version(ProbeContext ctx) {
        InstallInfo r = InstallInfo.read(env.userHome().installJson());
        if (r != null && r.version != null) {
            return r.version;
        }
        String v = Compat.read(ctx.locations()).release();
        return v == null ? "unknown" : v;
    }

    private static String notes(List<CheckResult> results) {
        StringBuilder b = new StringBuilder("# Notes for the manual checks\n\n"
                + "Write what you find next to each check. Yes or no, version numbers, setting names and short notes only."
                + " Leave out host names, user names, company names and any code.\n");
        for (CheckResult c : results) {
            if (c.status() == Status.MANUAL) {
                b.append("\n## Check ").append(c.id()).append(": ").append(c.title()).append("\n\n");
                int n = 1;
                for (String s : c.steps()) {
                    b.append(n++).append(". ").append(s).append("\n   Answer: \n");
                }
            }
        }
        return b.toString();
    }
}
