package aisdlc.install;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Finds a program on a {@code PATH} value, the way Windows does (with the usual extensions). */
public final class Executables {

    private Executables() {
    }

    /** The extensions tried, in order. Windows prefers a real program over a script; elsewhere the bare name is used. */
    static List<String> extensions(boolean windows) {
        return windows ? List.of(".exe", ".cmd", ".bat", "") : List.of("");
    }

    /** The first match of {@code name} on the {@code PATH} value, or null. */
    public static Path find(String name, String pathValue) {
        return find(name, pathValue, File.separatorChar == '\\');
    }

    public static Path find(String name, String pathValue, boolean windows) {
        if (pathValue == null || pathValue.isBlank()) {
            return null;
        }
        for (String dir : pathValue.split(windows ? ";" : File.pathSeparator)) {
            if (dir.isBlank()) {
                continue;
            }
            String d = dir.strip();
            if (d.length() >= 2 && d.startsWith("\"") && d.endsWith("\"")) {
                d = d.substring(1, d.length() - 1);
            }
            for (String ext : extensions(windows)) {
                try {
                    Path candidate = Path.of(d).resolve(name + ext);
                    if (Files.isRegularFile(candidate)) {
                        return candidate;
                    }
                } catch (InvalidPathException e) {
                    // a bad PATH entry: skip it
                }
            }
        }
        return null;
    }

    /** The command that starts the program: a {@code .cmd} or {@code .bat} file needs {@code cmd.exe /c}. */
    public static List<String> launch(Path program) {
        String n = program.getFileName().toString().toLowerCase(Locale.ROOT);
        List<String> cmd = new ArrayList<>();
        if (n.endsWith(".cmd") || n.endsWith(".bat")) {
            cmd.add("cmd.exe");
            cmd.add("/c");
        }
        cmd.add(program.toString());
        return cmd;
    }
}
