package aisdlc.lint;

import aisdlc.core.Json;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The front matter of a skill or agent file: the block between a first line {@code ---} and the next line {@code ---}.
 * Read as YAML; when the block is not valid YAML (a plain value holding {@code ": "}, which the Copilot CLI accepts),
 * each {@code key: value} line is read on its own.
 *
 * @param present true when the file starts with a front matter block
 * @param values  the keys and values (empty when absent)
 * @param body    the text after the block (the whole text when there is none)
 */
public record FrontMatter(boolean present, ObjectNode values, String body) {

    private static final Pattern KEY_LINE = Pattern.compile("^([A-Za-z0-9_-]+):[ \\t]*(.*)$");

    public static FrontMatter parse(String text) {
        String t = text.replace("\r\n", "\n");
        if (t.startsWith("﻿")) {
            t = t.substring(1);
        }
        if (!t.startsWith("---\n")) {
            return new FrontMatter(false, Json.mapper().createObjectNode(), t);
        }
        int end = -1;
        int from = 4;
        while (from <= t.length()) {
            int nl = t.indexOf('\n', from);
            String line = nl < 0 ? t.substring(from) : t.substring(from, nl);
            if (line.stripTrailing().equals("---")) {
                end = from;
                break;
            }
            if (nl < 0) {
                break;
            }
            from = nl + 1;
        }
        if (end < 0) {
            return new FrontMatter(false, Json.mapper().createObjectNode(), t);
        }
        String block = t.substring(4, end);
        int bodyStart = t.indexOf('\n', end);
        String body = bodyStart < 0 ? "" : t.substring(bodyStart + 1);
        return new FrontMatter(true, readBlock(block), body);
    }

    private static ObjectNode readBlock(String block) {
        try {
            JsonNode node = Json.parseYaml(block);
            if (node != null && node.isObject()) {
                return (ObjectNode) node;
            }
            if (node == null || node.isMissingNode() || node.isNull()) {
                return Json.mapper().createObjectNode();
            }
        } catch (RuntimeException e) {
            // fall through to the line reader
        }
        return readLines(block);
    }

    private static ObjectNode readLines(String block) {
        ObjectNode out = Json.mapper().createObjectNode();
        for (String line : block.split("\n")) {
            Matcher m = KEY_LINE.matcher(line);
            if (!m.matches()) {
                continue;
            }
            String key = m.group(1);
            String value = m.group(2).strip();
            if (value.startsWith("[") && value.endsWith("]")) {
                try {
                    out.set(key, Json.parse(value));
                    continue;
                } catch (RuntimeException e) {
                    // keep it as text
                }
            }
            if (value.equals("true") || value.equals("false")) {
                out.put(key, Boolean.parseBoolean(value));
            } else {
                out.put(key, unquote(value));
            }
        }
        return out;
    }

    private static String unquote(String v) {
        if (v.length() >= 2 && ((v.startsWith("\"") && v.endsWith("\"")) || (v.startsWith("'") && v.endsWith("'")))) {
            return v.substring(1, v.length() - 1);
        }
        return v;
    }

    /** The value as text, or null when the key is absent or not a scalar. */
    public String text(String key) {
        JsonNode n = values.get(key);
        return n == null || n.isNull() || !n.isValueNode() ? null : n.asText();
    }

    /** True when the value is the boolean true or the text {@code true}. */
    public boolean isTrue(String key) {
        JsonNode n = values.get(key);
        return n != null && (n.isBoolean() ? n.booleanValue() : n.isTextual() && n.asText().strip().equalsIgnoreCase("true"));
    }

    /** A list value, or a comma-separated text split into a list; empty when absent. */
    public List<String> list(String key) {
        List<String> out = new ArrayList<>();
        JsonNode n = values.get(key);
        if (n == null || n.isNull()) {
            return out;
        }
        if (n.isArray()) {
            n.forEach(e -> out.add(e.asText().strip()));
        } else if (n.isValueNode()) {
            for (String part : n.asText().split(",")) {
                if (!part.isBlank()) {
                    out.add(part.strip());
                }
            }
        }
        return out;
    }
}
