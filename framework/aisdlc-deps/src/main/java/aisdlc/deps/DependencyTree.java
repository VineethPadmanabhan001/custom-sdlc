package aisdlc.deps;

import aisdlc.core.ProcessRunner;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Maven's resolved graph: {@code mvn -B -q dependency:tree -DoutputType=text -DoutputFile=<tmp> -DappendOutput=true} in
 * the repo, read from the file. The versions and scopes are the ones the service really gets. A multi-module service
 * writes one tree per module; their first lines (depth 0) are the service's own modules.
 */
public final class DependencyTree {

    private static final Pattern LINE = Pattern.compile("^((?:[| ]  |[+\\\\]- )*)(\\S+)(.*)$");

    private DependencyTree() {
    }

    /**
     * One line of the tree. {@code depth} 0 is a module of the service; its {@code type} is the packaging. {@code via} is
     * {@code g:a} of the line it hangs from (null for a module).
     */
    public record Node(String groupId, String artifactId, String type, String classifier, String version, String scope, int depth,
                       String via) {

        public Coords coords() {
            return new Coords(groupId, artifactId, version);
        }
    }

    /** The service's modules (depth 0) and every other line, in the tree's order. {@code failure} is null when Maven succeeded. */
    public record Tree(List<Node> modules, List<Node> nodes, String failure, boolean mavenRan) {

        public boolean ok() {
            return failure == null;
        }
    }

    /** Runs {@code dependency:tree} in the repo; the output file goes into {@code tmpDir} and is deleted after. */
    public static Tree run(Maven maven, Path tmpDir) {
        Path out;
        try {
            Files.createDirectories(tmpDir);
            out = Files.createTempFile(tmpDir, "deps-tree-", ".txt");
        } catch (IOException e) {
            return new Tree(List.of(), List.of(), "cannot create a temporary file for the tree: " + e.getClass().getSimpleName(), false);
        }
        try {
            ProcessRunner.Result r = maven.run(List.of("-B", "-q", "dependency:tree", "-DoutputType=text",
                    "-DoutputFile=" + out.toAbsolutePath(), "-DappendOutput=true"), maven.repoRoot(), Maven.TREE_TIMEOUT);
            List<String> lines = Files.isRegularFile(out) ? Files.readAllLines(out, StandardCharsets.UTF_8) : List.of();
            Tree parsed = parse(lines);
            if (!r.ok()) {
                boolean ran = !r.notStarted() && !r.timedOut();
                return new Tree(parsed.modules(), parsed.nodes(),
                        ran ? "Maven could not resolve the dependency tree (" + Maven.describe(r) + ")" : Maven.describe(r), ran);
            }
            if (parsed.modules().isEmpty()) {
                return new Tree(List.of(), List.of(), "Maven wrote no dependency tree", true);
            }
            return parsed;
        } catch (IOException e) {
            return new Tree(List.of(), List.of(), "cannot read the dependency tree: " + e.getClass().getSimpleName(), true);
        } finally {
            try {
                Files.deleteIfExists(out);
            } catch (IOException e) {
                // a leftover temporary file is harmless
            }
        }
    }

    /** Parses the text output. Lines that are not tree lines are skipped. */
    public static Tree parse(List<String> lines) {
        List<Node> modules = new ArrayList<>();
        List<Node> nodes = new ArrayList<>();
        List<String> above = new ArrayList<>(); // g:a of the last line at each depth
        for (String raw : lines) {
            String line = raw.replace("\r", "");
            if (line.isBlank()) {
                continue;
            }
            Matcher m = LINE.matcher(line);
            if (!m.matches()) {
                continue;
            }
            int depth = m.group(1).length() / 3;
            String[] p = m.group(2).split(":");
            if (depth > above.size()) {
                continue; // a line deeper than any line above it: not a tree line
            }
            String via = depth == 0 ? null : above.get(depth - 1);
            Node n = null;
            if (depth == 0 && p.length == 4) {
                n = new Node(p[0], p[1], p[2], null, p[3], null, 0, null);
            } else if (depth > 0 && p.length == 5) {
                n = new Node(p[0], p[1], p[2], null, p[3], p[4], depth, via);
            } else if (depth > 0 && p.length == 6) {
                n = new Node(p[0], p[1], p[2], p[3], p[4], p[5], depth, via);
            }
            if (n == null) {
                continue;
            }
            while (above.size() > depth) {
                above.remove(above.size() - 1);
            }
            above.add(n.groupId() + ":" + n.artifactId());
            (depth == 0 ? modules : nodes).add(n);
        }
        return new Tree(modules, nodes, null, true);
    }
}
