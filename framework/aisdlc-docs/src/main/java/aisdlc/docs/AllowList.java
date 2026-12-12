package aisdlc.docs;

import aisdlc.core.Config;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The documentation allow list of {@code docs web} (DD-21, Appendix A): the entries of {@code network.docsHosts} that
 * belong to an enabled group. The enabled groups are {@code core} plus {@code network.docsGroups}
 * ({@link Config#docsGroups()}); {@code docsHosts} is read from the platform level only (the {@code Config} drops it
 * from a team or repo file).
 *
 * <p>An entry is a host, optionally with a path prefix ({@code www.ibm.com/docs/}), or a map
 * {@code { host: <entry>, params: [<names>] }} that also allows the named query parameters (O-30). A host matches
 * exactly: {@code spring.io} does not allow {@code www.spring.io}. An entry that is not understood is dropped, never
 * widened, and reported in {@link #warnings()}.
 */
public final class AllowList {

    private static final Pattern HOST = Pattern.compile("[a-z0-9]([a-z0-9.-]*[a-z0-9])?");
    private static final Pattern PARAM = Pattern.compile("[A-Za-z0-9_.\\-\\[\\]]+");
    private static final Pattern PREFIX = Pattern.compile("/[A-Za-z0-9_.~\\-/%]*");

    /**
     * One allowed site. {@code pathPrefix} is {@code "/"} or ends with {@code "/"}; {@code params} is empty for a plain
     * entry (no query string at all).
     */
    public record Entry(String group, String host, String pathPrefix, Set<String> params) {

        public Entry {
            params = Collections.unmodifiableSet(new LinkedHashSet<>(params));
        }

        /** True when the (raw, already checked) path lies under this entry's prefix. */
        boolean coversPath(String path) {
            if (pathPrefix.equals("/")) {
                return path.startsWith("/");
            }
            String bare = pathPrefix.substring(0, pathPrefix.length() - 1);
            return path.startsWith(pathPrefix) || path.equals(bare);
        }

        /** The entry as written in the catalogue: {@code host} or {@code host/prefix/}. */
        public String text() {
            return pathPrefix.equals("/") ? host : host + pathPrefix;
        }
    }

    private final List<Entry> entries;
    private final List<String> warnings;

    private AllowList(List<Entry> entries, List<String> warnings) {
        this.entries = Collections.unmodifiableList(entries);
        this.warnings = Collections.unmodifiableList(warnings);
    }

    /** The list of the merged configuration: {@code network.docsHosts} limited to {@link Config#docsGroups()}. */
    public static AllowList from(Config config) {
        Map<String, Object> hosts;
        try {
            hosts = config.getMap("network.docsHosts");
        } catch (aisdlc.core.AisdlcException e) {
            return new AllowList(new ArrayList<>(), new ArrayList<>(List.of(e.getMessage())));
        }
        return of(hosts, config.docsGroups());
    }

    /** From a {@code docsHosts} map (group to entries) and the enabled groups. */
    public static AllowList of(Map<String, Object> docsHosts, List<String> enabledGroups) {
        List<Entry> entries = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        for (String group : enabledGroups) {
            Object raw = docsHosts.get(group);
            if (raw == null) {
                continue;
            }
            if (!(raw instanceof List<?> list)) {
                warnings.add("network.docsHosts." + group + " must be a list; ignored");
                continue;
            }
            for (Object item : list) {
                Entry e = parse(group, item, warnings);
                if (e != null) {
                    entries.add(e);
                }
            }
        }
        return new AllowList(entries, warnings);
    }

    private static Entry parse(String group, Object item, List<String> warnings) {
        String where = "network.docsHosts." + group;
        String text;
        Set<String> params = new LinkedHashSet<>();
        if (item instanceof String s) {
            text = s;
        } else if (item instanceof Map<?, ?> m) {
            Object host = m.get("host");
            if (!(host instanceof String s)) {
                warnings.add(where + ": a map entry needs a 'host'; ignored");
                return null;
            }
            text = s;
            for (Object key : m.keySet()) {
                if (!"host".equals(key) && !"params".equals(key)) {
                    warnings.add(where + ": entry '" + s + "' has an unknown key '" + key + "'; ignored");
                    return null;
                }
            }
            Object p = m.get("params");
            if (p != null) {
                if (!(p instanceof List<?> pl)) {
                    warnings.add(where + ": 'params' of '" + s + "' must be a list; entry ignored");
                    return null;
                }
                for (Object o : pl) {
                    String name = o == null ? "" : String.valueOf(o).trim();
                    if (!PARAM.matcher(name).matches()) {
                        warnings.add(where + ": parameter name '" + name + "' of '" + s + "' is not valid; entry ignored");
                        return null;
                    }
                    params.add(name);
                }
            }
        } else {
            warnings.add(where + ": an entry must be a host or a map; ignored");
            return null;
        }
        text = text.trim();
        int slash = text.indexOf('/');
        String host = (slash < 0 ? text : text.substring(0, slash)).toLowerCase(Locale.ROOT);
        String prefix = slash < 0 ? "/" : text.substring(slash);
        if (!HOST.matcher(host).matches() || !PREFIX.matcher(prefix).matches() || prefix.contains("//")
                || hasDotSegment(prefix)) {
            warnings.add(where + ": entry '" + text + "' is not a host with an optional path prefix; ignored");
            return null;
        }
        if (!prefix.endsWith("/")) {
            prefix = prefix + "/";
        }
        return new Entry(group, host, prefix, params);
    }

    private static boolean hasDotSegment(String prefix) {
        for (String seg : prefix.split("/")) {
            if (seg.equals(".") || seg.equals("..")) {
                return true;
            }
        }
        return false;
    }

    /** Every entry of the enabled groups, in catalogue order. */
    public List<Entry> entries() {
        return entries;
    }

    /** Entries that were not understood (the entry is dropped; nothing is widened). */
    public List<String> warnings() {
        return warnings;
    }

    /** The entries whose host is {@code host} (lower case) and whose prefix covers {@code rawPath}. */
    List<Entry> matching(String host, String rawPath) {
        List<Entry> out = new ArrayList<>();
        for (Entry e : entries) {
            if (e.host().equals(host) && e.coversPath(rawPath)) {
                out.add(e);
            }
        }
        return out;
    }
}
