package aisdlc.ui.web.live;

import aisdlc.core.Json;
import aisdlc.runner.PendingPermission;
import aisdlc.runner.PermissionOffer;
import aisdlc.runner.RunView;
import aisdlc.runner.StageRunner;
import aisdlc.runner.UsageLine;
import aisdlc.runner.activity.AgentView;
import aisdlc.runner.activity.BuildFeed;
import aisdlc.runner.activity.ItemView;
import aisdlc.runner.activity.RunActivity;
import aisdlc.ui.NotFoundException;
import aisdlc.ui.web.approvals.ScreenPermissionBroker;
import aisdlc.ui.web.features.FeatureTargets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * The live run panel (D-060; sections 9.5, 10; WP34).
 *
 * <ul>
 *   <li>{@code GET .../live}: waiting approvals at the top with their three buttons; the agent list, newest first, each
 *       linked to its own page; the last {@value #SNAPSHOT} items; the build lines (important ones, all with
 *       {@code ?builds=all}); <b>Refresh</b>. It works without JavaScript; {@code live.js} then streams.</li>
 *   <li>{@code GET .../live/stream}: SSE {@code answer} (the run's view, first and on each change), {@code item} (with
 *       its sequence number as {@code id}; {@code Last-Event-ID} replays what is still kept), {@code agents},
 *       {@code permission} (the waiting ones first, then each change), {@code build} and {@code usage}.</li>
 *   <li>{@code GET .../live/agents/{key}}, {@code .../live/agents/{key}/stream}: one agent: its items and, as
 *       {@code output}, a shell command's output as it arrives, grouped under its tool call.</li>
 * </ul>
 * It writes nothing. Data goes out as one {@code Json.compact} line per event; no event holds a token (the runner masks
 * them, 6.3).
 */
@Controller
public class LiveController {

    /** How many items the page shows without JavaScript (9.5). */
    public static final int SNAPSHOT = 200;

    private final FeatureTargets targets;
    private final ScreenPermissionBroker broker;
    private final ScreenRunEvents events;
    private final LiveStreams streams;

    public LiveController(FeatureTargets targets, ScreenPermissionBroker broker, ScreenRunEvents events,
                          LiveStreams streams) {
        this.targets = targets;
        this.broker = broker;
        this.events = events;
        this.streams = streams;
    }

    /** One waiting request as the panel shows it: the runner's masked view when its event has come. */
    public record Approval(String requestId, String kind, String command, String path, String url, String toolName,
                           String intention, List<PermissionOffer.Scope> scopes, String since) {

        public boolean offersRun() {
            return !scopes.isEmpty();
        }
    }

    @GetMapping("/r/{repo}/f/{feature}/live")
    public String page(@PathVariable("repo") String repoId, @PathVariable("feature") String feature,
                       @RequestParam(name = "builds", required = false) String builds,
                       @RequestParam(name = "result", required = false) String result, Model model) {
        model.addAttribute("result", result);
        return render(repoId, feature, "all".equals(builds), null, model);
    }

    /**
     * The panel's model and view name; {@code refusal} is shown at the top (the approvals controller renders the panel
     * with status 422 when a click is refused).
     */
    public String render(String repoId, String feature, boolean allBuilds, String refusal, Model model) {
        FeatureTargets.Target t = targets.require(repoId, feature);
        StageRunner runner = targets.runner(t);
        RunActivity activity = runner.activity(feature);
        RunView view = runner.view(feature);
        BuildFeed builds = runner.builds();
        builds.pollNow();
        List<BuildFeed.Line> lines = builds.lines(0).stream().filter(l -> allBuilds || l.important()).toList();
        model.addAttribute("repoId", t.repoId());
        model.addAttribute("feature", feature);
        model.addAttribute("view", view);
        model.addAttribute("agentLabel", view.agent() == null ? null : aisdlc.watch.Agent.shortName(view.agent()));
        model.addAttribute("approvals", approvals(t.repoId(), feature));
        model.addAttribute("agents", activity.agents());
        model.addAttribute("items", activity.snapshot(SNAPSHOT));
        model.addAttribute("lastSeq", activity.lastSeq());
        model.addAttribute("builds", lines);
        model.addAttribute("allBuilds", allBuilds);
        model.addAttribute("refusal", refusal);
        if (!model.containsAttribute("result")) {
            model.addAttribute("result", null);
        }
        return "live/panel";
    }

    @GetMapping("/r/{repo}/f/{feature}/live/stream")
    public SseEmitter stream(@PathVariable("repo") String repoId, @PathVariable("feature") String feature,
                             @RequestHeader(name = "Last-Event-ID", required = false) String lastEventId) {
        FeatureTargets.Target t = targets.require(repoId, feature);
        StageRunner runner = targets.runner(t);
        RunActivity activity = runner.activity(feature);
        LiveStreams.Stream stream = streams.open();
        stream.send(null, "answer", runner.view(feature).json());
        for (PendingPermission p : events.waiting(t.repoId(), feature)) {
            stream.send(null, "permission", p.json());
        }
        stream.onClose(events.listen(t.repoId(), feature, new ScreenRunEvents.Listener() {
            @Override
            public void answer(RunView view) {
                stream.send(null, "answer", view.json());
            }

            @Override
            public void permission(PendingPermission permission) {
                stream.send(null, "permission", permission.json());
            }

            @Override
            public void usage(UsageLine line) {
                stream.send(null, "usage", line.json());
            }
        }));
        stream.onClose(activity.subscribe(lastId(lastEventId), new RunActivity.Listener() {
            @Override
            public void item(ItemView item) {
                stream.send(Long.toString(item.seq()), "item", item.json());
            }

            @Override
            public void agents(List<AgentView> agents) {
                stream.send(null, "agents", agentsJson(agents));
            }
        }));
        stream.onClose(runner.builds().subscribe(0, line -> stream.send(null, "build", line.json())));
        return stream.emitter();
    }

    @GetMapping("/r/{repo}/f/{feature}/live/agents/{key}")
    public String agent(@PathVariable("repo") String repoId, @PathVariable("feature") String feature,
                        @PathVariable("key") String key, Model model) {
        FeatureTargets.Target t = targets.require(repoId, feature);
        RunActivity activity = targets.runner(t).activity(feature);
        AgentView agent = activity.agent(key).orElseThrow(() -> new NotFoundException("no agent " + key));
        List<ItemView> all = activity.agentItems(key, 0);
        model.addAttribute("repoId", t.repoId());
        model.addAttribute("feature", feature);
        model.addAttribute("agent", agent);
        model.addAttribute("calls", calls(all));
        model.addAttribute("lastSeq", all.isEmpty() ? 0 : all.get(all.size() - 1).seq());
        return "live/agent";
    }

    @GetMapping("/r/{repo}/f/{feature}/live/agents/{key}/stream")
    public SseEmitter agentStream(@PathVariable("repo") String repoId, @PathVariable("feature") String feature,
                                  @PathVariable("key") String key,
                                  @RequestHeader(name = "Last-Event-ID", required = false) String lastEventId) {
        FeatureTargets.Target t = targets.require(repoId, feature);
        RunActivity activity = targets.runner(t).activity(feature);
        activity.agent(key).orElseThrow(() -> new NotFoundException("no agent " + key));
        LiveStreams.Stream stream = streams.open();
        stream.onClose(activity.subscribeAgent(key, lastId(lastEventId), new RunActivity.Listener() {
            @Override
            public void item(ItemView item) {
                stream.send(Long.toString(item.seq()), "item", item.json());
            }

            @Override
            public void output(ItemView line) {
                stream.send(Long.toString(line.seq()), "output", line.json());
            }

            @Override
            public void agents(List<AgentView> agents) {
                stream.send(null, "agents", agentsJson(agents));
            }

            @Override
            public void usage(AgentView agent) {
                stream.send(null, "usage", agent.json());
            }
        }));
        return stream.emitter();
    }

    /**
     * One entry of an agent's page: an item, or a group of output lines with no item of its own; the output lines of a
     * tool call go under the item that started it.
     */
    public record Call(ItemView item, String callId, List<ItemView> output) {
    }

    /**
     * The agent's items in order. A tool call's output lines (their {@code detail} is the call's ID) go under the latest
     * {@code tool} item of the same tool that has none yet; else they make a group of their own.
     */
    static List<Call> calls(List<ItemView> items) {
        List<Call> out = new ArrayList<>();
        Map<String, Call> byCall = new LinkedHashMap<>();
        Call lastTool = null;
        for (ItemView v : items) {
            if (v.isOutput()) {
                Call c = byCall.get(v.detail());
                if (c == null) {
                    if (lastTool != null && lastTool.callId() == null && java.util.Objects.equals(lastTool.item().tool(),
                            v.tool())) {
                        int at = out.indexOf(lastTool);
                        c = new Call(lastTool.item(), v.detail(), lastTool.output());
                        out.set(at, c);
                        lastTool = null;
                    } else {
                        c = new Call(null, v.detail(), new ArrayList<>());
                        out.add(c);
                    }
                    byCall.put(v.detail(), c);
                }
                c.output().add(v);
            } else {
                Call c = new Call(v, null, new ArrayList<>());
                out.add(c);
                if ("tool".equals(v.kind())) {
                    lastTool = c;
                }
            }
        }
        return out;
    }

    private List<Approval> approvals(String repoId, String feature) {
        List<Approval> out = new ArrayList<>();
        for (ScreenPermissionBroker.Pending p : broker.pending(repoId, feature)) {
            PendingPermission m = events.waiting(repoId, feature, p.requestId()).orElse(null);
            out.add(m == null
                    ? new Approval(p.requestId(), p.ask().kind(), null, null, null, null, null, p.offer().scopes(),
                            p.since().toString())
                    : new Approval(m.requestId(), m.kind(), m.command(), m.path(), m.url(), m.toolName(), m.intention(),
                            p.offer().scopes(), p.since().toString()));
        }
        return out;
    }

    /** {@code Last-Event-ID} as a sequence number; 0 when absent or not a number. */
    public static long lastId(String header) {
        if (header == null || header.isBlank()) {
            return 0;
        }
        try {
            return Math.max(0, Long.parseLong(header.strip()));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    static String agentsJson(List<AgentView> agents) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (AgentView a : agents) {
            out.add(a.toMap());
        }
        return Json.compact(out);
    }
}
