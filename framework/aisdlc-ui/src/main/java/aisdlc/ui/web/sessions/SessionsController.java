package aisdlc.ui.web.sessions;

import aisdlc.core.Json;
import aisdlc.runner.activity.AgentView;
import aisdlc.runner.activity.ItemView;
import aisdlc.runner.activity.RunActivity;
import aisdlc.runner.activity.TerminalFeed;
import aisdlc.ui.NotFoundException;
import aisdlc.ui.RepoRegistry;
import aisdlc.ui.web.live.LiveController;
import aisdlc.ui.web.live.LiveStreams;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Terminal sessions (D-060; sections 9.2, 10.3; WP34): the Copilot CLI sessions of a repo, and one session followed as
 * {@code aisdlc watch} follows it.
 *
 * <ul>
 *   <li>{@code GET /r/{repo}/sessions}: the list, live ones first; the hook feed when {@code watch.source} is
 *       {@code hooks} or no session log is found.</li>
 *   <li>{@code GET /r/{repo}/sessions/{id}}: the last 200 items and the agents, read now; with <b>Refresh</b>.</li>
 *   <li>{@code GET /r/{repo}/sessions/{id}/stream}: SSE {@code item} (with the item's sequence number as {@code id}, so a
 *       reconnect with {@code Last-Event-ID} gets what it missed) and {@code agents}. The session log is polled every
 *       500 ms while a stream is open, and no longer.</li>
 * </ul>
 * There is no partial output for a terminal session: the log keeps a command's output only at its end. Nothing is
 * written.
 */
@Controller
public class SessionsController {

    private final RepoRegistry repos;
    private final TerminalSessions sessions;
    private final LiveStreams streams;

    public SessionsController(RepoRegistry repos, TerminalSessions sessions, LiveStreams streams) {
        this.repos = repos;
        this.sessions = sessions;
        this.streams = streams;
    }

    @GetMapping("/r/{repo}/sessions")
    public String list(@PathVariable("repo") String repoId, Model model) {
        RepoRegistry.Repo repo = repos.require(repoId);
        boolean hooksOnly = sessions.hooksOnly(repo.root());
        List<TerminalSessions.SessionRow> rows = sessions.rows(repo.root());
        model.addAttribute("repoId", repo.id());
        model.addAttribute("repoPath", repo.path());
        model.addAttribute("sessions", rows);
        model.addAttribute("hooksOnly", hooksOnly);
        model.addAttribute("hookFeed", hooksOnly || rows.isEmpty() && sessions.hasHookFeed(repo.root()));
        model.addAttribute("hooksId", TerminalSessions.HOOKS);
        return "sessions/list";
    }

    @GetMapping("/r/{repo}/sessions/{id}")
    public String session(@PathVariable("repo") String repoId, @PathVariable("id") String id, Model model) {
        RepoRegistry.Repo repo = repos.require(repoId);
        TerminalFeed feed = feed(repo, id);
        feed.pollNow();
        RunActivity activity = feed.activity();
        model.addAttribute("repoId", repo.id());
        model.addAttribute("repoPath", repo.path());
        model.addAttribute("sessionId", id);
        model.addAttribute("note", feed.note());
        model.addAttribute("source", feed.source().word());
        model.addAttribute("agents", activity.agents());
        model.addAttribute("items", activity.snapshot(LiveController.SNAPSHOT));
        model.addAttribute("lastSeq", activity.lastSeq());
        return "sessions/session";
    }

    @GetMapping("/r/{repo}/sessions/{id}/stream")
    public SseEmitter stream(@PathVariable("repo") String repoId, @PathVariable("id") String id,
                             @RequestHeader(name = "Last-Event-ID", required = false) String lastEventId) {
        RepoRegistry.Repo repo = repos.require(repoId);
        TerminalFeed feed = feed(repo, id);
        LiveStreams.Stream stream = streams.open();
        stream.onClose(feed.subscribe(LiveController.lastId(lastEventId), new RunActivity.Listener() {
            @Override
            public void item(ItemView item) {
                stream.send(Long.toString(item.seq()), "item", item.json());
            }

            @Override
            public void agents(List<AgentView> agents) {
                stream.send(null, "agents", agentsJson(agents));
            }
        }));
        return stream.emitter();
    }

    private TerminalFeed feed(RepoRegistry.Repo repo, String id) {
        return sessions.feed(repo, id).orElseThrow(() -> new NotFoundException("no terminal session " + id));
    }

    static String agentsJson(List<AgentView> agents) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (AgentView a : agents) {
            out.add(a.toMap());
        }
        return Json.compact(out);
    }
}
