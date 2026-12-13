package aisdlc.ui.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.Ids;
import aisdlc.engine.TestEnv;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Compares what two copies of one repo hold after the same story on two front ends (slice 1c, 13.3): files of the working
 * tree, and each branch's commits (messages, and every file of each commit's tree). Every difference is collected;
 * {@link #assertSame} fails with each one, naming the file (or the branch, commit and file) and its first differing line.
 *
 * <p>Two things are done before texts are compared:
 * <ol>
 *   <li><b>{@link #normalise}</b> replaces only what differs by front end (the brief's list): {@code frontEnd}, step
 *       IDs, token hashes, {@code sdkSessionId}, {@code AI-Model-Reported} against {@code AI-Model-Configured}, and an
 *       answer's source.</li>
 *   <li><b>IDs that follow from those, mapped, not masked.</b> A commit's ID depends on its time and on its files, and the
 *       files hold the differences above, so each copy's commits have their own IDs: the commits of each branch are
 *       paired in order, and the UI's copy's commit IDs (whole, or abbreviated) are read as the CLI's paired ones. A file
 *       whose text is the same after normalising may still have another SHA-256 (another file names it, as the
 *       effective contract names {@code deviations.yaml}'s): that digest is read as the CLI's one. A report that names
 *       another commit, or a digest of a file that really differs, still fails.</li>
 * </ol>
 */
final class Parity {

    /** What differs by front end, and how it is written after normalising (13.3; the brief's list). */
    private static final List<Rule> RULES = List.of(
            // the front end that held a step or a run
            new Rule(Pattern.compile("(\"frontEnd\"\\s*:\\s*)\"(cli|ui)\""), "$1\"<front end>\""),
            new Rule(Pattern.compile("(?m)(\\bfrontEnd:\\s*)(cli|ui)\\b"), "$1<front end>"),
            // step IDs: random per issue (Ids.stepId), and the runner issues its own steps
            new Rule(Pattern.compile("\\bS-[0-9a-f]{12}\\b"), "S-<step>"),
            // token hashes and SDK sessions: every step has its own token; only a UI step has a session
            new Rule(Pattern.compile("(\"tokenHash\"\\s*:\\s*)\"[0-9a-f]*\""), "$1\"<token hash>\""),
            new Rule(Pattern.compile("(\"sdkSessionId\"\\s*:\\s*)(\"[^\"]*\"|null)"), "$1\"<session>\""),
            // the model trailer: the CLI names the configured model, the runner the reported one (O-86)
            new Rule(Pattern.compile("\\bAI-Model-(Reported|Configured):"), "AI-Model-<reported or configured>:"),
            // the same in the audit report's attempts: the runner's row adds the reported model when it equals the tier
            // model (another reported model still differs)
            new Rule(Pattern.compile("([\\w.:/-]+) \\(reported; configured \\1\\)"), "$1"),
            // an answer's source: "developer, in chat" from the CLI, "developer, in the UI" from the UI (O-76; commit 85fc25f)
            new Rule(Pattern.compile("developer, in (chat|the UI)"), "developer, <in chat or in the UI>"));

    /** A run of hex that may be a commit ID or an abbreviation of one. */
    private static final Pattern HEX = Pattern.compile("\\b[0-9a-f]{7,64}\\b");

    private record Rule(Pattern pattern, String replacement) {
    }

    /** Two texts to compare: the CLI's copy's and the UI's copy's. */
    private record Pair(String what, byte[] cli, byte[] ui) {
    }

    private final TestEnv a;
    private final TestEnv b;
    private final List<Pair> pairs = new ArrayList<>();
    private final List<String> differences = new ArrayList<>();
    /** The UI's copy's commit ID to the CLI's paired one. */
    private final Map<String, String> commitIds = new LinkedHashMap<>();
    /** The UI's copy's SHA-256 of a file to the CLI's one, for files whose texts are the same after normalising. */
    private final Map<String, String> digests = new LinkedHashMap<>();
    private int sameBlobs;

    /**
     * @param a the CLI's copy
     * @param b the UI's copy
     */
    Parity(TestEnv a, TestEnv b) {
        this.a = a;
        this.b = b;
    }

    /** The text with only the front-end differences replaced; line ends as LF. */
    static String normalise(String text) {
        String s = text.replace("\r\n", "\n");
        for (Rule r : RULES) {
            s = r.pattern().matcher(s).replaceAll(r.replacement());
        }
        return s;
    }

    /** Each file, at its repo-relative path, must exist in both copies and say the same. */
    void compareFiles(List<String> relPaths) throws IOException {
        for (String rel : relPaths) {
            Path x = a.root.resolve(rel);
            Path y = b.root.resolve(rel);
            if (!Files.isRegularFile(x) || !Files.isRegularFile(y)) {
                differences.add(rel + ": exists in the CLI's copy " + Files.isRegularFile(x) + ", in the UI's copy "
                        + Files.isRegularFile(y));
                continue;
            }
            pairs.add(new Pair(rel, Files.readAllBytes(x), Files.readAllBytes(y)));
        }
    }

    /** Every file of the folder whose name starts with {@code prefix}: the same names in both copies, at least {@code atLeast}. */
    void compareFolder(String relDir, String prefix, int atLeast) throws IOException {
        Map<String, Path> x = FrontEndParityTest.files(a.root.resolve(relDir), prefix);
        Map<String, Path> y = FrontEndParityTest.files(b.root.resolve(relDir), prefix);
        assertThat(x).as("files %s/%s* of the CLI's copy", relDir, prefix).hasSizeGreaterThanOrEqualTo(atLeast);
        if (!x.keySet().equals(y.keySet())) {
            differences.add(relDir + "/" + prefix + "*: the CLI's copy has " + x.keySet() + ", the UI's copy "
                    + y.keySet());
        }
        for (String name : x.keySet()) {
            if (y.containsKey(name)) {
                pairs.add(new Pair(relDir + "/" + name, Files.readAllBytes(x.get(name)), Files.readAllBytes(y.get(name))));
            }
        }
    }

    /**
     * Each branch's commits, oldest first: as many in both copies, and for each, the message and every file of its tree.
     * The commits are paired in order, which also maps their IDs.
     */
    void compareBranches(List<String> branches) {
        for (String branch : branches) {
            List<String> x = commits(a, branch);
            List<String> y = commits(b, branch);
            if (x.size() != y.size()) {
                differences.add("branch " + branch + ": " + x.size() + " commits in the CLI's copy " + subjects(a, x)
                        + ", " + y.size() + " in the UI's copy " + subjects(b, y));
                continue;
            }
            for (int i = 0; i < x.size(); i++) {
                String old = commitIds.putIfAbsent(y.get(i), x.get(i));
                if (old != null && !old.equals(x.get(i))) {
                    differences.add("branch " + branch + ", commit " + (i + 1) + ": the UI's commit " + y.get(i)
                            + " pairs with " + old + " on another branch, and with " + x.get(i) + " here");
                }
                String where = "branch " + branch + ", commit " + (i + 1) + " (" + subject(a, x.get(i)) + ")";
                pairs.add(new Pair(where + ", message", utf8(message(a, x.get(i))), utf8(message(b, y.get(i)))));
                tree(where, x.get(i), y.get(i));
            }
        }
    }

    /** Compares every pair (see the class comment) and fails with every difference. */
    void assertSame() {
        for (Pair p : pairs) {
            if (!Arrays.equals(p.cli(), p.ui()) && normalise(text(p.cli())).equals(normalise(commits(text(p.ui()))))) {
                digests.put(Ids.sha256(p.ui()), Ids.sha256(p.cli()));
            }
        }
        for (Pair p : pairs) {
            compare(p.what(), text(p.cli()), mapped(text(p.ui())));
        }
        assertThat(differences).as("what differs between the CLI's copy and the UI's copy, after normalising only what "
                + "differs by front end").isEmpty();
    }

    /** How many files and messages were compared (identical blobs included). */
    int compared() {
        return pairs.size() + sameBlobs;
    }

    /** The full message of the commit with this subject on the branch. */
    String message(TestEnv env, String branch, String subject) {
        for (String c : commits(env, branch)) {
            if (subject(env, c).equals(subject)) {
                return message(env, c);
            }
        }
        throw new AssertionError("no commit '" + subject + "' on " + branch);
    }

    // ---- helpers ----

    private void compare(String what, String x, String y) {
        String nx = normalise(x);
        String ny = normalise(y);
        if (nx.equals(ny)) {
            return;
        }
        String[] lx = nx.split("\n", -1);
        String[] ly = ny.split("\n", -1);
        int n = 0;
        while (n < lx.length && n < ly.length && lx[n].equals(ly[n])) {
            n++;
        }
        differences.add(what + ": line " + (n + 1) + " differs\n    cli: " + (n < lx.length ? lx[n] : "<end>")
                + "\n    ui:  " + (n < ly.length ? ly[n] : "<end>"));
    }

    /** The UI's copy's text with its commit IDs and digests read as the CLI's paired ones. */
    private String mapped(String ui) {
        String s = commits(ui);
        for (Map.Entry<String, String> e : digests.entrySet()) {
            s = s.replace(e.getKey(), e.getValue());
        }
        return s;
    }

    /** Each commit ID of the UI's copy, whole or abbreviated (at least 7 characters), as the paired CLI commit's. */
    private String commits(String ui) {
        Matcher m = HEX.matcher(ui);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String hex = m.group();
            String cli = null;
            if (hex.length() <= 40) {
                for (Map.Entry<String, String> e : commitIds.entrySet()) {
                    if (e.getKey().startsWith(hex)) {
                        cli = e.getValue().substring(0, hex.length());
                        break;
                    }
                }
            }
            m.appendReplacement(out, Matcher.quoteReplacement(cli == null ? hex : cli));
        }
        m.appendTail(out);
        return out.toString();
    }

    private void tree(String where, String commitA, String commitB) {
        Map<String, String> x = blobs(a, commitA);
        Map<String, String> y = blobs(b, commitB);
        TreeSet<String> paths = new TreeSet<>(x.keySet());
        paths.addAll(y.keySet());
        for (String p : paths) {
            String bx = x.get(p);
            String by = y.get(p);
            if (bx == null || by == null) {
                differences.add(where + ": " + p + " is only in the " + (bx == null ? "UI's" : "CLI's") + " copy");
            } else if (bx.equals(by)) {
                sameBlobs++;
            } else {
                pairs.add(new Pair(where + ", " + p, blob(a, bx), blob(b, by)));
            }
        }
    }

    /** Path to blob ID of every file of the commit's tree (the mode is not compared). */
    private static Map<String, String> blobs(TestEnv env, String commit) {
        Map<String, String> out = new LinkedHashMap<>();
        for (String line : env.git.run("ls-tree", "-r", "--full-tree", commit).out().split("\n")) {
            if (line.isBlank()) {
                continue;
            }
            int tab = line.indexOf('\t');
            String[] meta = line.substring(0, tab).split(" ");
            out.put(line.substring(tab + 1), meta[2]);
        }
        return out;
    }

    /** A blob's exact bytes. */
    private static byte[] blob(TestEnv env, String id) {
        try {
            Process p = new ProcessBuilder("git", "cat-file", "blob", id).directory(env.root.toFile())
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (InputStream in = p.getInputStream()) {
                in.transferTo(out);
            }
            if (p.waitFor() != 0) {
                throw new IllegalStateException("git cat-file blob " + id + " failed");
            }
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static List<String> commits(TestEnv env, String branch) {
        List<String> out = new ArrayList<>();
        for (String line : env.git.run("rev-list", "--reverse", branch).out().split("\n")) {
            if (!line.isBlank()) {
                out.add(line.trim());
            }
        }
        return out;
    }

    private static String message(TestEnv env, String commit) {
        return env.git.run("log", "-1", "--format=%B", commit).out().strip();
    }

    private static String subject(TestEnv env, String commit) {
        return env.git.run("log", "-1", "--format=%s", commit).out().strip();
    }

    private static List<String> subjects(TestEnv env, List<String> commits) {
        return commits.stream().map(c -> subject(env, c)).toList();
    }

    private static String text(byte[] bytes) {
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }
}
