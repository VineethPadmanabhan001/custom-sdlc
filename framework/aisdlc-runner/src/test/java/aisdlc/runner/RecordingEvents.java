package aisdlc.runner;

import aisdlc.core.Json;
import aisdlc.runner.activity.AgentView;
import aisdlc.runner.activity.BuildFeed;
import aisdlc.runner.activity.ItemView;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * {@link RunEvents} that keeps every call, typed and as the JSON line the UI would send (10.5), so a test can check
 * what was said and scan all of it for a secret.
 */
public final class RecordingEvents implements RunEvents {

    /** One call: its event name ({@code answer}, {@code item}, ...), the feature, and the data as one JSON line. */
    public record Event(String name, String feature, String json) {
    }

    private final List<Event> all = new CopyOnWriteArrayList<>();
    private final List<RunView> views = new CopyOnWriteArrayList<>();
    private final List<ItemView> items = new CopyOnWriteArrayList<>();
    private final List<PendingPermission> permissions = new CopyOnWriteArrayList<>();
    private final List<BuildFeed.Line> builds = new CopyOnWriteArrayList<>();
    private final List<UsageLine> usages = new CopyOnWriteArrayList<>();
    private final List<List<AgentView>> agentLists = new CopyOnWriteArrayList<>();
    private final List<String> threads = new CopyOnWriteArrayList<>();

    @Override
    public void answer(String feature, RunView view) {
        views.add(view);
        add("answer", feature, view.json());
    }

    @Override
    public void item(String feature, ItemView item) {
        items.add(item);
        add("item", feature, item.json());
    }

    @Override
    public void agents(String feature, List<AgentView> agents) {
        agentLists.add(List.copyOf(agents));
        List<Object> maps = new ArrayList<>();
        agents.forEach(a -> maps.add(a.toMap()));
        add("agents", feature, Json.compact(maps));
    }

    @Override
    public void permission(String feature, PendingPermission permission) {
        permissions.add(permission);
        add("permission", feature, permission.json());
    }

    @Override
    public void build(String feature, BuildFeed.Line line) {
        builds.add(line);
        add("build", feature, line.json());
    }

    @Override
    public void usage(String feature, UsageLine line) {
        usages.add(line);
        add("usage", feature, line.json());
    }

    private void add(String name, String feature, String json) {
        threads.add(Thread.currentThread().getName());
        all.add(new Event(name, feature, json));
    }

    public List<Event> all() {
        return List.copyOf(all);
    }

    /** Every event's JSON line, one per line: what a test scans for secrets. */
    public String text() {
        StringBuilder sb = new StringBuilder();
        for (Event e : all) {
            sb.append(e.name()).append(' ').append(e.json()).append('\n');
        }
        return sb.toString();
    }

    public List<RunView> views() {
        return List.copyOf(views);
    }

    /** The statuses the feature's views went through, in order. */
    public List<RunView.Status> statuses(String feature) {
        return views.stream().filter(v -> v.feature().equals(feature)).map(RunView::status).toList();
    }

    public List<ItemView> items() {
        return List.copyOf(items);
    }

    public List<PendingPermission> permissions() {
        return List.copyOf(permissions);
    }

    public List<BuildFeed.Line> builds() {
        return List.copyOf(builds);
    }

    public List<UsageLine> usages() {
        return List.copyOf(usages);
    }

    public List<List<AgentView>> agentLists() {
        return List.copyOf(agentLists);
    }

    /** The names of the threads each event came on. */
    public List<String> threads() {
        return List.copyOf(threads);
    }
}
