package aisdlc.ui.web.usage;

import aisdlc.copilot.EngineEvents;
import aisdlc.core.Paths;
import aisdlc.runner.UsageLine;
import aisdlc.runner.UsageRecorder;
import aisdlc.watch.SessionFinder;
import aisdlc.watch.SessionLog;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Terminal runs on the usage page (spec 9.10; O-79, best effort): the repo's Copilot sessions that the UI did not run,
 * with the totals of their {@code assistant.usage} lines, or, for a session with none, of their
 * {@code session.usage_record} lines. A session the UI ran is in a {@code usage.jsonl} of the repo, so it is left out
 * here: it would count twice. The Copilot folder is only read.
 */
@Component
public class TerminalUsage {

    /** The most sessions listed; the totals still count every one. */
    public static final int LISTED = 20;

    /** One terminal session. */
    public record Session(String id, Instant modified, long input, long output, long cacheRead, long cacheWrite,
                          long reasoning, Double credits, int events) {
        /** AI credits as the page shows them (B-21). */
        public String creditsText() {
            return UsageTable.credits(credits);
        }
    }

    /** The sessions found, the newest {@link #LISTED}, and the sum of all of them. */
    public record Found(List<Session> sessions, int count, long input, long output, long cacheRead, long cacheWrite,
                        long reasoning, Double credits) {
        /** AI credits as the page shows them (B-21). */
        public String creditsText() {
            return UsageTable.credits(credits);
        }

        public boolean empty() {
            return sessions.isEmpty();
        }
    }

    private final Path copilotHome;

    /** The Copilot folder as the runner finds it: {@code COPILOT_HOME}, else {@code <user.home>/.copilot}. */
    @Autowired
    public TerminalUsage() {
        this(SessionFinder.copilotHome(null, null, System::getenv));
    }

    public TerminalUsage(Path copilotHome) {
        this.copilotHome = copilotHome;
    }

    /** The terminal sessions of the repo. Never throws: what cannot be read is left out. */
    public Found find(Path repoRoot, Paths paths) {
        Set<String> ui = uiSessions(paths);
        List<Session> all = new ArrayList<>();
        try {
            for (SessionFinder.Session s : new SessionFinder(copilotHome, repoRoot).scan()) {
                if (!ui.contains(s.id())) {
                    all.add(totals(s));
                }
            }
        } catch (RuntimeException e) {
            // a Copilot folder that cannot be read gives what was found
        }
        long in = 0;
        long out = 0;
        long cr = 0;
        long cw = 0;
        Double credits = null;
        long re = 0;
        List<Session> withUsage = new ArrayList<>();
        for (Session s : all) {
            if (s.events() == 0) {
                continue;
            }
            withUsage.add(s);
            in += s.input();
            out += s.output();
            cr += s.cacheRead();
            cw += s.cacheWrite();
            re += s.reasoning();
            if (s.credits() != null) {
                credits = (credits == null ? 0.0 : credits) + s.credits();
            }
        }
        List<Session> shown = withUsage.size() > LISTED ? withUsage.subList(0, LISTED) : withUsage;
        return new Found(List.copyOf(shown), withUsage.size(), in, out, cr, cw, re, credits);
    }

    /** The SDK sessions of every {@code usage.jsonl} of the repo (the UI's own runs, of any feature). */
    private static Set<String> uiSessions(Paths paths) {
        Set<String> ids = new HashSet<>();
        Path dir = paths.usageDir();
        if (!Files.isDirectory(dir)) {
            return ids;
        }
        UsageRecorder recorder = new UsageRecorder(paths);
        try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, "*.jsonl")) {
            for (Path f : files) {
                String name = f.getFileName().toString();
                String feature = name.substring(0, name.length() - ".jsonl".length());
                try {
                    for (UsageLine l : recorder.read(feature)) {
                        if (l.sdkSession() != null) {
                            ids.add(l.sdkSession());
                        }
                    }
                } catch (RuntimeException e) {
                    // not a feature's file: skipped
                }
            }
        } catch (IOException | RuntimeException e) {
            // no list: every session counts as a terminal run
        }
        return ids;
    }

    private static Session totals(SessionFinder.Session s) {
        long in = 0;
        long out = 0;
        long cr = 0;
        long cw = 0;
        long re = 0;
        int usage = 0;
        Double credits = null;
        long rIn = 0;
        long rOut = 0;
        long rCr = 0;
        long rCw = 0;
        long rRe = 0;
        int records = 0;
        Double rCredits = null;
        for (JsonNode e : SessionLog.readAll(s.events())) {
            String type = e.path("type").asText("");
            JsonNode d = e.path("data");
            if ("assistant.usage".equals(type)) {
                in += number(d, "inputTokens", "input_tokens");
                out += number(d, "outputTokens", "output_tokens");
                cr += number(d, "cacheReadTokens", "cache_read_tokens");
                cw += number(d, "cacheWriteTokens", "cache_write_tokens");
                re += number(d, "reasoningTokens", "reasoning_tokens");
                credits = add(credits, EngineEvents.credits(d));
                usage++;
            } else if ("session.usage_record".equals(type)) {
                // CLI 1.0.96 nests the figures under data.usage (B-21); a flat record is read as before
                JsonNode u = d.path("usage").isObject() ? d.path("usage") : d;
                rIn += number(u, "inputTokens", "input_tokens");
                rOut += number(u, "outputTokens", "output_tokens");
                rCr += number(u, "cacheReadTokens", "cache_read_tokens");
                rCw += number(u, "cacheWriteTokens", "cache_write_tokens");
                rRe += number(u, "reasoningTokens", "reasoning_tokens");
                rCredits = add(rCredits, EngineEvents.credits(u));
                records++;
            }
        }
        if (usage == 0 && records > 0) {
            return new Session(s.id(), seconds(s.modified()), rIn, rOut, rCr, rCw, rRe, rCredits, records);
        }
        return new Session(s.id(), seconds(s.modified()), in, out, cr, cw, re, credits, usage);
    }

    private static Double add(Double sum, Double v) {
        return v == null ? sum : Double.valueOf((sum == null ? 0.0 : sum) + v);
    }

    private static Instant seconds(Instant t) {
        return t == null ? null : t.truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
    }

    private static long number(JsonNode d, String camel, String snake) {
        JsonNode v = d.has(camel) ? d.get(camel) : d.get(snake);
        return v == null || !v.canConvertToLong() ? 0 : Math.max(0, v.asLong());
    }
}
