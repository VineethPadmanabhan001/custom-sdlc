package aisdlc.ui.web.stages;

import aisdlc.core.Json;
import aisdlc.core.ProcessRunner;
import aisdlc.engine.Engine;
import aisdlc.engine.TaskCommits;
import aisdlc.report.Measures;
import aisdlc.report.ReportEnv;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;

/**
 * Stage 11's work area (UI redesign plan, step 3b; mock-up 17): the feature's measures, worked out from its records by the
 * same class as {@code aisdlc report --measures}, each time the page is drawn.
 *
 * @param tiles   the figures at the top
 * @param times   where the time went
 * @param counts  what happened along the way
 * @param problem why the measures could not be worked out, or null
 */
public record MeasuresPage(List<Tile> tiles, List<Row> times, List<Row> counts, String problem) {

    /** A figure and what it is. */
    public record Tile(String figure, String what) {
    }

    /** A table row. */
    public record Row(String what, String figure, String detail) {
    }

    /** The measures of a feature, for its repo's engine. */
    public static Measures measures(Engine engine) {
        return new Measures(new ReportEnv(engine.root(), engine.locations(), engine.clock(), ProcessRunner.system(),
                TaskCommits.jarVersion()));
    }

    public static MeasuresPage of(Engine engine, String feature) {
        JsonNode m;
        try {
            m = Json.parse(measures(engine).toJson(feature));
        } catch (RuntimeException e) {
            return new MeasuresPage(List.of(), List.of(), List.of(), "The measures could not be worked out from the "
                    + "records.");
        }
        return of(m);
    }

    static MeasuresPage of(JsonNode m) {
        JsonNode lead = m.path("leadTime");
        JsonNode c = m.path("counts");
        boolean ended = !lead.path("end").isNull() && !lead.path("end").isMissingNode();
        int prs = m.path("prs").size();
        int asIs = 0;
        int merged = 0;
        long after = 0;
        long afterAgent = 0;
        int unknown = 0;
        for (JsonNode p : m.path("prs")) {
            if (!p.path("mergedAt").isNull()) {
                merged++;
            }
            if ("as-is".equals(p.path("outcome").asText())) {
                asIs++;
            }
            after += p.path("commitsAfterOpen").path("agent").asLong() + p.path("commitsAfterOpen").path("human").asLong();
            afterAgent += p.path("commitsAfterOpen").path("agent").asLong();
            unknown += p.path("commitsAfterOpen").has("problem") ? 1 : 0;
        }
        int tasks = m.path("tasks").size();
        List<Tile> tiles = new ArrayList<>();
        tiles.add(new Tile(minutes(lead.path("totalMinutes")), ended ? "from start to complete" : "since the feature was "
                + "started"));
        tiles.add(new Tile(minutes(lead.path("agentMinutes")), "of agent work"));
        tiles.add(new Tile(count(prs, "pull request"), merged + " merged, " + asIs + " of them as they were"));
        tiles.add(new Tile(count(c.path("overrides").asInt(), "override"), "each with a reason"));

        List<Row> times = List.of(
                new Row("Agent work", minutes(lead.path("agentMinutes")), "Start and end of each agent run"),
                new Row("Pull request steps by hand", minutes(lead.path("handPrMinutes")),
                        "From prepared to number recorded, per pull request"),
                new Row("Waiting for people to review and merge", minutes(lead.path("waitingMinutes")),
                        "From number recorded to merge found"),
                new Row("The rest", minutes(lead.path("otherMinutes")),
                        "Your answers and reviews, and idle time. By subtraction"));

        JsonNode by = c.path("questionsByAnswerer");
        List<Row> counts = new ArrayList<>();
        counts.add(new Row("Questions asked", figure(c, "questions"), by.path("developer").asInt() + " for you, "
                + by.path("ba").asInt() + " for a BA, " + by.path("api-designer").asInt() + " for an API designer, "
                + by.path("tech-lead").asInt() + " for a tech lead"));
        counts.add(new Row("Differences between design and contract", figure(c, "findings"), "From stage 3"));
        counts.add(new Row("Build attempts", figure(c, "attempts"), "For " + count(tasks, "task") + "; "
                + c.path("failedAttempts").asInt() + " failed, " + c.path("escalations").asInt()
                + " moved to the second builder agent"));
        counts.add(new Row("Review findings", figure(c, "reviewFindings"), "In "
                + count(c.path("reviewRounds").asInt(), "review round")));
        counts.add(new Row("Overrides", figure(c, "overrides"), "Each is recorded with its reason"));
        counts.add(new Row("Plan revisions after the lock", figure(c, "revisions"), "From the plan's revision log"));
        counts.add(new Row("Tasks done by hand", figure(c, "handTasks") + " of " + tasks, "Recorded by you"));
        counts.add(new Row("Changes after a pull request was prepared", count((int) after, "commit"), afterAgent
                + " by an agent, " + (after - afterAgent) + " by a person" + (unknown == 0 ? "" : ". Not known for "
                + count(unknown, "pull request"))));
        return new MeasuresPage(tiles, times, List.copyOf(counts), null);
    }

    private static String figure(JsonNode c, String key) {
        return String.valueOf(c.path(key).asInt());
    }

    private static String count(int n, String word) {
        return n + " " + word + (n == 1 ? "" : "s");
    }

    private static String minutes(JsonNode minutes) {
        long min = Math.round(minutes.asDouble());
        if (min >= 24 * 60) {
            long days = min / (24 * 60);
            return days + (days == 1 ? " day " : " days ") + min % (24 * 60) / 60 + " h";
        }
        return min >= 60 ? min / 60 + " h " + min % 60 + " min" : min + " min";
    }
}
