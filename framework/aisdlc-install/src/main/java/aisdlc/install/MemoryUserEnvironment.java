package aisdlc.install;

import java.util.LinkedHashMap;
import java.util.Map;

/** Variables kept in memory: the fake user environment of the tests. Names compare case-insensitively, as on Windows. */
public final class MemoryUserEnvironment implements UserEnvironment {

    private final Map<String, String> values = new LinkedHashMap<>();
    private final java.util.List<String> writes = new java.util.ArrayList<>();

    public MemoryUserEnvironment() {
    }

    public MemoryUserEnvironment(Map<String, String> initial) {
        initial.forEach(this::put);
    }

    @Override
    public synchronized String get(String name) {
        return values.get(key(name));
    }

    @Override
    public synchronized void set(String name, String value) {
        put(name, value);
        writes.add(name);
    }

    private void put(String name, String value) {
        if (value == null) {
            values.remove(key(name));
        } else {
            values.put(key(name), value);
        }
    }

    /** Names written through {@link #set}, in order (for assertions). */
    public synchronized java.util.List<String> writes() {
        return java.util.List.copyOf(writes);
    }

    @Override
    public String describe() {
        return "memory";
    }

    private static String key(String name) {
        return name.toLowerCase(java.util.Locale.ROOT);
    }
}
