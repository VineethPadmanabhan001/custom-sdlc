package aisdlc.knowledge;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The {@code requires} links between skills (design section 14.4.1): which IDs they name that no skill has, which skills
 * sit on a cycle, and the whole chain below a set of skills. {@link Catalogue} and {@code lint-kit} both use it.
 */
public final class RequiresGraph {

    private final Map<String, List<String>> requires;

    /** @param requires each skill's ID and the IDs it requires, in a stable order */
    public RequiresGraph(Map<String, List<String>> requires) {
        Map<String, List<String>> copy = new LinkedHashMap<>();
        requires.forEach((k, v) -> copy.put(k, List.copyOf(v)));
        this.requires = copy;
    }

    /** The skills of the graph, in its order. */
    public Set<String> ids() {
        return requires.keySet();
    }

    /**
     * For each skill that names an ID that is neither a skill of the graph nor in {@code elsewhere}: those IDs. A skill
     * absent from the map names none.
     */
    public Map<String, List<String>> missing(Set<String> elsewhere) {
        Map<String, List<String>> out = new LinkedHashMap<>();
        requires.forEach((id, reqs) -> {
            List<String> gone = reqs.stream().filter(r -> !requires.containsKey(r) && !elsewhere.contains(r)).distinct().toList();
            if (!gone.isEmpty()) {
                out.put(id, gone);
            }
        });
        return out;
    }

    /**
     * Each skill that sits on a cycle, with one cycle through it ({@code [a, b, a]}). A skill that requires itself is a
     * cycle of one ({@code [a, a]}). A skill that only requires a skill on a cycle is not on it.
     */
    public Map<String, List<String>> cycles() {
        Map<String, List<String>> out = new LinkedHashMap<>();
        for (String start : requires.keySet()) {
            List<String> path = cycleThrough(start);
            if (path != null) {
                out.put(start, path);
            }
        }
        return out;
    }

    /** A shortest path from {@code start} back to it, or null when there is none (a breadth-first search). */
    private List<String> cycleThrough(String start) {
        Map<String, String> parent = new LinkedHashMap<>();
        List<String> queue = new ArrayList<>();
        for (String next : requires.getOrDefault(start, List.of())) {
            if (next.equals(start)) {
                return List.of(start, start);
            }
            if (requires.containsKey(next) && !parent.containsKey(next)) {
                parent.put(next, start);
                queue.add(next);
            }
        }
        for (int i = 0; i < queue.size(); i++) {
            String cur = queue.get(i);
            for (String next : requires.getOrDefault(cur, List.of())) {
                if (next.equals(start)) {
                    List<String> path = new ArrayList<>();
                    path.add(start);
                    for (String p = cur; !p.equals(start); p = parent.get(p)) {
                        path.add(1, p);
                    }
                    path.add(start);
                    return path;
                }
                if (requires.containsKey(next) && !parent.containsKey(next)) {
                    parent.put(next, cur);
                    queue.add(next);
                }
            }
        }
        return null;
    }

    /**
     * The given IDs and every skill they require, all the way down, each once: each ID, then what it requires, depth
     * first, in the order the skills name them. An ID the graph does not have is kept but not followed.
     */
    public List<String> chain(Collection<String> ids) {
        Set<String> out = new LinkedHashSet<>();
        for (String id : ids) {
            visit(id, out);
        }
        return List.copyOf(out);
    }

    private void visit(String id, Set<String> out) {
        if (!out.add(id)) {
            return;
        }
        for (String r : requires.getOrDefault(id, List.of())) {
            visit(r, out);
        }
    }

    /**
     * The skills that require, directly or through others, any of {@code gone}; {@code gone} itself is not in the result.
     * Used to leave out every skill above one that is left out.
     */
    public Set<String> requiring(Set<String> gone) {
        Set<String> out = new LinkedHashSet<>();
        boolean changed = true;
        while (changed) {
            changed = false;
            for (Map.Entry<String, List<String>> e : requires.entrySet()) {
                if (gone.contains(e.getKey()) || out.contains(e.getKey())) {
                    continue;
                }
                for (String r : e.getValue()) {
                    if (gone.contains(r) || out.contains(r)) {
                        out.add(e.getKey());
                        changed = true;
                        break;
                    }
                }
            }
        }
        return out;
    }
}
