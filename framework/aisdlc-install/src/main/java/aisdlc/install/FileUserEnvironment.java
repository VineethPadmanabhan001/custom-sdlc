package aisdlc.install;

import aisdlc.core.Json;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The sandbox form (spec 15.1, the hidden {@code --sandbox} option): the variables go to a JSON file, normally
 * {@code <user home>/user-env.json}, and nothing reaches the registry. The tests of the install and the eval use it.
 */
public final class FileUserEnvironment implements UserEnvironment {

    private final Path file;

    public FileUserEnvironment(Path file) {
        this.file = file;
    }

    public Path file() {
        return file;
    }

    @Override
    public synchronized String get(String name) {
        String actual = actualName(read(), name);
        return actual == null ? null : read().get(actual);
    }

    @Override
    public synchronized void set(String name, String value) {
        Map<String, String> all = read();
        String actual = actualName(all, name);
        if (value == null) {
            if (actual != null) {
                all.remove(actual);
            }
        } else {
            all.put(actual != null ? actual : name, value);
        }
        Json.write(file, all);
    }

    @Override
    public String describe() {
        return file.toString();
    }

    private Map<String, String> read() {
        Map<String, String> all = new LinkedHashMap<>();
        if (Files.isRegularFile(file)) {
            JsonNode node = Json.readTree(file);
            for (Iterator<Map.Entry<String, JsonNode>> it = node.fields(); it.hasNext(); ) {
                Map.Entry<String, JsonNode> e = it.next();
                all.put(e.getKey(), e.getValue().asText());
            }
        }
        return all;
    }

    private static String actualName(Map<String, String> all, String name) {
        for (String k : all.keySet()) {
            if (k.equalsIgnoreCase(name)) {
                return k;
            }
        }
        return null;
    }
}
