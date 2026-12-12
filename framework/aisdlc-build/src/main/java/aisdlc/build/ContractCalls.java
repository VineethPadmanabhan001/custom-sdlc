package aisdlc.build;

import aisdlc.contract.OpenApiModel;
import aisdlc.core.Json;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.BufferedReader;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The contract calls of spec 9.4: the lines of {@code target/aisdlc/contract-calls.jsonl} that the generated recorder
 * writes (6.4), matched to the operations of the effective contract.
 *
 * <p>A call's path is matched to an operation through {@code OpenApiModel}'s path templates, after the contract's
 * {@code servers} base path is removed. A response code {@code 4XX} of the contract matches any 4xx status;
 * {@code default} is ignored. Coverage is the operations, and the documented response codes of the operations that were
 * hit, that no call reached. Violations are the calls with {@code valid: false}.
 */
public final class ContractCalls {

    private static final Set<String> SKIP_DIRS = Set.of(".git", "node_modules", ".aisdlc", ".idea", ".vscode");
    private static final Pattern PARAM = Pattern.compile("\\{[^/}]+}");

    /** One recorded call. */
    public record Call(String method, String path, int status, boolean valid, List<String> violations, String test) {
    }

    /** What the calls say about the contract. {@code unmatched} are calls that matched no operation. */
    public record Analysis(int calls, List<PrecheckResult.Violation> violations, List<String> uncoveredOperations,
                           List<String> uncoveredResponses, List<String> unmatched, Set<String> invalidTests) {
    }

    private ContractCalls() {
    }

    // ---- reading ----

    /** Deletes every {@code target/aisdlc} folder (the jar does this before a run, so old calls do not count). */
    public static void clean(Path root) {
        for (Path dir : find(root, "aisdlc", true)) {
            deleteTree(dir);
        }
    }

    /** Every call of every module, in file order. A line that does not parse is skipped. */
    public static List<Call> read(Path root) {
        List<Call> out = new ArrayList<>();
        for (Path file : find(root, "contract-calls.jsonl", false)) {
            try (BufferedReader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                String line;
                while ((line = r.readLine()) != null) {
                    Call c = parseLine(line);
                    if (c != null) {
                        out.add(c);
                    }
                }
            } catch (IOException e) {
                // a file that cannot be read gives no calls
            }
        }
        return out;
    }

    static Call parseLine(String line) {
        if (line.isBlank()) {
            return null;
        }
        try {
            JsonNode n = Json.parse(line);
            if (!n.isObject() || !n.hasNonNull("method") || !n.hasNonNull("path")) {
                return null;
            }
            List<String> violations = new ArrayList<>();
            JsonNode v = n.get("violations");
            if (v != null && v.isArray()) {
                for (JsonNode x : v) {
                    violations.add(x.isTextual() ? x.asText() : x.hasNonNull("message") ? x.get("message").asText() : x.toString());
                }
            }
            return new Call(n.get("method").asText().toUpperCase(Locale.ROOT), n.get("path").asText(),
                    n.path("status").asInt(0), n.path("valid").asBoolean(true), violations, n.path("test").asText(null));
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** The mode in the first {@code aisdlc-contract.properties} under a {@code src/test/resources} folder, or null. */
    public static String serviceMode(Path root) {
        for (Path file : findProperties(root)) {
            try {
                java.util.Properties p = new java.util.Properties();
                try (var in = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                    p.load(in);
                }
                String mode = p.getProperty("contract.mode");
                if (mode != null && !mode.isBlank()) {
                    return mode.strip().toLowerCase(Locale.ROOT);
                }
            } catch (IOException | IllegalArgumentException e) {
                // try the next one
            }
        }
        return null;
    }

    // ---- matching ----

    /** The base paths of the contract's servers ({@code servers[].url}, or Swagger 2's {@code basePath}), longest first. */
    static List<String> basePaths(OpenApiModel model) {
        Set<String> out = new LinkedHashSet<>();
        JsonNode root = model.root();
        if (root.hasNonNull("basePath")) {
            out.add(cleanBase(root.get("basePath").asText()));
        }
        JsonNode servers = root.get("servers");
        if (servers != null && servers.isArray()) {
            for (JsonNode s : servers) {
                String url = s.path("url").asText("");
                JsonNode vars = s.get("variables");
                if (vars != null && vars.isObject()) {
                    for (Map.Entry<String, JsonNode> e : vars.properties()) {
                        url = url.replace("{" + e.getKey() + "}", e.getValue().path("default").asText(""));
                    }
                }
                out.add(cleanBase(pathOf(url)));
            }
        }
        out.remove("");
        List<String> list = new ArrayList<>(out);
        list.sort(Comparator.comparingInt(String::length).reversed());
        return list;
    }

    private static String pathOf(String url) {
        if (url.startsWith("/")) {
            return url;
        }
        try {
            String p = URI.create(url).getPath();
            return p == null ? "" : p;
        } catch (IllegalArgumentException e) {
            int i = url.indexOf("://");
            int slash = i < 0 ? -1 : url.indexOf('/', i + 3);
            return slash < 0 ? "" : url.substring(slash);
        }
    }

    private static String cleanBase(String p) {
        String t = p == null ? "" : p.strip();
        while (t.endsWith("/")) {
            t = t.substring(0, t.length() - 1);
        }
        return t;
    }

    /** Matches the calls to the model's operations and works out violations and coverage. */
    public static Analysis analyze(OpenApiModel model, List<Call> calls) {
        List<String> bases = basePaths(model);
        List<Template> templates = new ArrayList<>();
        for (OpenApiModel.Operation op : model.operations()) {
            templates.add(new Template(op, regex(op.path())));
        }
        Map<OpenApiModel.Operation, Set<Integer>> hits = new LinkedHashMap<>();
        List<PrecheckResult.Violation> violations = new ArrayList<>();
        List<String> unmatched = new ArrayList<>();
        Set<String> invalidTests = new LinkedHashSet<>();
        for (Call c : calls) {
            String path = strip(c.path(), bases);
            OpenApiModel.Operation op = match(templates, c.method(), path);
            if (op != null) {
                hits.computeIfAbsent(op, k -> new LinkedHashSet<>()).add(c.status());
            } else {
                String label = c.method() + " " + path;
                if (!unmatched.contains(label) && unmatched.size() < 10) {
                    unmatched.add(label);
                }
            }
            if (!c.valid()) {
                String message = c.violations().isEmpty() ? "the response does not match the contract" : String.join("; ", c.violations());
                violations.add(new PrecheckResult.Violation(op != null ? op.label() : c.method() + " " + path, c.status(), c.test(),
                        message.length() > 300 ? message.substring(0, 300) : message));
                if (c.test() != null) {
                    invalidTests.add(c.test());
                }
            }
        }
        List<String> uncoveredOps = new ArrayList<>();
        List<String> uncoveredResponses = new ArrayList<>();
        for (OpenApiModel.Operation op : model.operations()) {
            Set<Integer> statuses = hits.get(op);
            if (statuses == null) {
                uncoveredOps.add(op.label());
                continue;
            }
            for (String code : op.responses().keySet()) {
                if (!code.equalsIgnoreCase("default") && statuses.stream().noneMatch(s -> codeMatches(code, s))) {
                    uncoveredResponses.add(op.label() + " " + code);
                }
            }
        }
        return new Analysis(calls.size(), violations, uncoveredOps, uncoveredResponses, unmatched, invalidTests);
    }

    /** True when the documented response code ({@code 200}, {@code 4XX}) covers the status. */
    static boolean codeMatches(String code, int status) {
        String c = code.strip().toUpperCase(Locale.ROOT);
        if (c.length() == 3 && c.endsWith("XX") && Character.isDigit(c.charAt(0))) {
            return status / 100 == c.charAt(0) - '0';
        }
        return c.equals(String.valueOf(status));
    }

    private record Template(OpenApiModel.Operation op, Pattern regex) {
    }

    private static Pattern regex(String template) {
        StringBuilder b = new StringBuilder("^");
        var m = PARAM.matcher(trimSlash(template));
        int last = 0;
        String t = trimSlash(template);
        while (m.find()) {
            b.append(Pattern.quote(t.substring(last, m.start()))).append("[^/]+");
            last = m.end();
        }
        b.append(Pattern.quote(t.substring(last))).append("$");
        return Pattern.compile(b.toString());
    }

    private static String trimSlash(String p) {
        return p.length() > 1 && p.endsWith("/") ? p.substring(0, p.length() - 1) : p;
    }

    private static String strip(String callPath, List<String> bases) {
        String p = callPath;
        int q = p.indexOf('?');
        if (q >= 0) {
            p = p.substring(0, q);
        }
        for (String base : bases) {
            if (p.equals(base)) {
                p = "/";
                break;
            }
            if (p.startsWith(base + "/")) {
                p = p.substring(base.length());
                break;
            }
        }
        return trimSlash(p.isEmpty() ? "/" : p);
    }

    /** The operation for the method and path; of several that match, the one with the most literal characters. */
    private static OpenApiModel.Operation match(List<Template> templates, String method, String path) {
        OpenApiModel.Operation best = null;
        int bestLiteral = -1;
        for (Template t : templates) {
            if (t.op().method().equalsIgnoreCase(method) && t.regex().matcher(path).matches()) {
                int literal = PARAM.matcher(t.op().path()).replaceAll("").length();
                if (literal > bestLiteral) {
                    best = t.op();
                    bestLiteral = literal;
                }
            }
        }
        return best;
    }

    // ---- files ----

    private static List<Path> find(Path root, String name, boolean directory) {
        List<Path> out = new ArrayList<>();
        try {
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    String n = dir.getFileName() == null ? "" : dir.getFileName().toString();
                    if (!dir.equals(root) && SKIP_DIRS.contains(n)) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    if (directory && n.equals(name) && dir.getParent() != null && dir.getParent().getFileName() != null
                            && dir.getParent().getFileName().toString().equals("target")) {
                        out.add(dir);
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    if (!directory && file.getFileName().toString().equals(name) && file.getParent() != null
                            && file.getParent().getFileName() != null && file.getParent().getFileName().toString().equals("aisdlc")) {
                        out.add(file);
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException exc) {
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            // what was found so far
        }
        out.sort(null);
        return out;
    }

    private static List<Path> findProperties(Path root) {
        List<Path> out = new ArrayList<>();
        try {
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    String n = dir.getFileName() == null ? "" : dir.getFileName().toString();
                    return !dir.equals(root) && (SKIP_DIRS.contains(n) || n.equals("target"))
                            ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    if (file.getFileName().toString().equals("aisdlc-contract.properties")) {
                        out.add(file);
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException exc) {
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            // what was found so far
        }
        out.sort(null);
        return out;
    }

    private static void deleteTree(Path dir) {
        try {
            Files.walkFileTree(dir, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                    Files.deleteIfExists(file);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path d, IOException exc) throws IOException {
                    Files.deleteIfExists(d);
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            // old calls that cannot be deleted may be read again; the run overwrites the file
        }
    }
}
