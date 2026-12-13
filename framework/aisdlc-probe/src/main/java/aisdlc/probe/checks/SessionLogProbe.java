package aisdlc.probe.checks;

import aisdlc.probe.Mode;
import aisdlc.probe.Outcome;
import aisdlc.probe.ProbeContext;
import aisdlc.watch.SessionFinder;
import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Check 18: does the CLI keep each session's event log ({@code session-state/<id>/events.jsonl}) with
 * {@code subagent.started} lines and a {@code parentToolCallId} on tool calls? That is what {@code aisdlc watch} reads.
 * The probe only reads: it looks at the newest few session folders under the Copilot home (the sessions of earlier
 * checks in this run are among them) and counts; it copies nothing out.
 *
 * <p>{@code watch.source}: {@code session-log} when events were found with {@code subagent.started} and
 * {@code parentToolCallId}; {@code hooks} when session folders exist and none has an {@code events.jsonl}; nothing when
 * there are no sessions, or none with a subagent yet (the evidence says to run a short session and the probe again).
 */
final class SessionLogProbe extends BaseProbe {

    private static final int NEWEST = 8;
    private static final long MAX_BYTES = 8L * 1024 * 1024;

    SessionLogProbe() {
        super("18", "The CLI keeps a session event log with subagent lines", Mode.AUTO, "watch.source");
    }

    @Override
    public Outcome run(ProbeContext ctx) {
        String configured = ctx.config().getString("watch.copilotHome");
        Path home = configured == null || configured.isBlank() ? ctx.env().copilotHome()
                : SessionFinder.copilotHome(null, configured, ctx.env().env());
        SessionFinder finder = new SessionFinder(home, ctx.runDir());
        Path state = finder.stateDir();
        if (!Files.isDirectory(state)) {
            return Outcome.skipped("there is no session-state folder under the Copilot home: no session has run yet. Run one short session"
                    + " (copilot, one prompt, /exit) and then run this probe again. watch.source is left unset.");
        }
        List<Path> sessions = newest(state);
        if (sessions.isEmpty()) {
            return Outcome.skipped("session-state holds no session folder. Run one short session and then run this probe again."
                    + " watch.source is left unset.");
        }
        int withEvents = 0;
        int withSubagent = 0;
        int withParent = 0;
        int live = 0;
        for (Path dir : sessions) {
            if (SessionFinder.live(dir)) {
                live++;
            }
            Path events = dir.resolve(SessionFinder.EVENTS);
            if (!Files.isRegularFile(events)) {
                continue;
            }
            withEvents++;
            boolean[] found = scan(events);
            if (found[0]) {
                withSubagent++;
            }
            if (found[1]) {
                withParent++;
            }
        }
        String counts = "looked at the " + sessions.size() + " newest session folders: " + withEvents + " with an events.jsonl, "
                + withSubagent + " with subagent.started lines, " + withParent + " with parentToolCallId on tool calls";
        if (withEvents == 0) {
            return Outcome.pass(counts + ". The CLI keeps no event log here, so the feed comes from the guard's hooks (less detail)",
                    Outcome.setting("watch.source", "hooks"));
        }
        if (withSubagent > 0 && withParent > 0) {
            return Outcome.pass(counts + ". aisdlc watch can read the session log", Outcome.setting("watch.source", "session-log"));
        }
        return Outcome.pass(counts + ". The log exists, but no session shows a subagent yet, so watch.source is left at auto."
                + " Run a session that starts a subagent (--allow-model-calls does) and run this probe again.");
    }

    private static List<Path> newest(Path state) {
        List<Path> dirs = new ArrayList<>();
        try (DirectoryStream<Path> s = Files.newDirectoryStream(state, Files::isDirectory)) {
            s.forEach(dirs::add);
        } catch (IOException | RuntimeException e) {
            return List.of();
        }
        dirs.sort(Comparator.comparing(SessionLogProbe::modified).reversed());
        return dirs.subList(0, Math.min(NEWEST, dirs.size()));
    }

    private static java.nio.file.attribute.FileTime modified(Path dir) {
        try {
            Path ev = dir.resolve(SessionFinder.EVENTS);
            return Files.getLastModifiedTime(Files.exists(ev) ? ev : dir);
        } catch (IOException e) {
            return java.nio.file.attribute.FileTime.fromMillis(0);
        }
    }

    /** {subagent.started seen, parentToolCallId seen}, reading at most {@link #MAX_BYTES} bytes. */
    private static boolean[] scan(Path events) {
        boolean sub = false;
        boolean parent = false;
        long read = 0;
        try (BufferedReader r = Files.newBufferedReader(events, StandardCharsets.UTF_8)) {
            String line;
            while ((line = r.readLine()) != null && read < MAX_BYTES) {
                read += line.length() + 1;
                sub |= line.contains("\"subagent.started\"");
                parent |= line.contains("\"parentToolCallId\"") && !line.contains("\"parentToolCallId\":null");
                if (sub && parent) {
                    break;
                }
            }
        } catch (IOException | RuntimeException e) {
            // an unreadable log counts as no lines
        }
        return new boolean[] {sub, parent};
    }
}
