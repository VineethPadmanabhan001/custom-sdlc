package aisdlc.ui.web.inputs;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Paths typed into a form (T-27: a path on this machine, never an upload). A path pasted with quotes is accepted, as the
 * CLI accepts it (slice 2, 5.1): one pair of surrounding {@code "} or {@code '} is removed, and a lone {@code "} at either
 * end too. A relative path is read from the repo's root folder: the UI has no current folder of its own that means
 * anything to the developer.
 */
public final class InputPaths {

    private InputPaths() {
    }

    /** The path as typed, without its quotes and the spaces around it; empty for null. */
    public static String unquote(String raw) {
        String s = raw == null ? "" : raw.strip();
        if (s.length() >= 2 && (s.charAt(0) == '"' || s.charAt(0) == '\'') && s.charAt(s.length() - 1) == s.charAt(0)) {
            return s.substring(1, s.length() - 1).strip();
        }
        if (s.startsWith("\"")) {
            s = s.substring(1).strip();
        }
        if (s.endsWith("\"")) {
            s = s.substring(0, s.length() - 1).strip();
        }
        return s;
    }

    /**
     * The typed path as a path on this machine: unquoted, and when relative, under {@code root}.
     *
     * @throws IllegalArgumentException when it is empty or not a path on this machine
     */
    public static Path resolve(Path root, String raw) {
        String s = unquote(raw);
        if (s.isEmpty()) {
            throw new IllegalArgumentException("give a path on this machine");
        }
        try {
            Path p = Path.of(s);
            return (p.isAbsolute() ? p : root.resolve(p)).toAbsolutePath().normalize();
        } catch (InvalidPathException e) {
            throw new IllegalArgumentException("not a path on this machine: " + s);
        }
    }

    /**
     * The lines of a path field (one path per line), each unquoted; a relative one is given under {@code root}, so the
     * jar reads it from the repo. A line that is not a path is passed on as typed, for the jar to skip with its reason.
     * Blank lines are dropped.
     */
    public static List<String> lines(Path root, String field) {
        List<String> out = new ArrayList<>();
        if (field == null) {
            return out;
        }
        for (String line : field.split("\\R")) {
            String s = unquote(line);
            if (s.isEmpty()) {
                continue;
            }
            try {
                Path p = Path.of(s);
                out.add(p.isAbsolute() ? s : root.resolve(p).toAbsolutePath().normalize().toString());
            } catch (InvalidPathException e) {
                out.add(s);
            }
        }
        return out;
    }
}
