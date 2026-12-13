package aisdlc.lint.cli;

import aisdlc.core.AisdlcException;
import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import aisdlc.lint.WritingCheck;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.stream.Stream;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;

/**
 * {@code aisdlc lint-writing <file|folder>... [--min <percent>] [--json]} (A-29): scores instructions to the models
 * against the writing rules of {@link WritingCheck} and lists each sentence that fails. A folder means every
 * {@code .md} file under it. Exit 0 when every file meets the minimum, 1 when one does not.
 */
@Command(name = "lint-writing", description = "Score instruction files against the plain-English writing rules (sentence length,"
        + " active voice, one action per instruction, paragraph length, words to avoid) and list each sentence that fails.")
public class LintWritingCommand implements Callable<Integer> {

    @Parameters(arity = "1..*", paramLabel = "<path>", description = "Markdown files, or folders whose .md files are read.")
    List<Path> paths;

    @Option(names = "--min", paramLabel = "<percent>", description = "The share of sentences that must pass (default: 80).")
    double min = WritingCheck.DEFAULT_MIN_SCORE;

    @Option(names = "--json", description = "Print one JSON object instead of text.")
    boolean json;

    @Spec
    CommandSpec spec;

    @Override
    public Integer call() {
        if (min < 0 || min > 100) {
            throw AisdlcException.usage("--min must be from 0 to 100, not " + min);
        }
        List<Path> files = new ArrayList<>();
        for (Path p : paths) {
            if (Files.isDirectory(p)) {
                try (Stream<Path> s = Files.walk(p)) {
                    s.filter(f -> Files.isRegularFile(f) && f.getFileName().toString().endsWith(".md")).sorted().forEach(files::add);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            } else if (Files.isRegularFile(p)) {
                files.add(p);
            } else {
                throw AisdlcException.usage("not found: " + p);
            }
        }
        boolean ok = true;
        int sentences = 0;
        int passing = 0;
        List<Map<String, Object>> list = new ArrayList<>();
        StringBuilder text = new StringBuilder();
        for (Path f : files) {
            WritingCheck.Score s = WritingCheck.score(TextFiles.read(f));
            boolean meets = s.meets(min);
            ok &= meets;
            sentences += s.sentences();
            passing += s.passing();
            String name = f.toString().replace('\\', '/');
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("file", name);
            o.put("sentences", s.sentences());
            o.put("passing", s.passing());
            o.put("score", s.percent());
            o.put("ok", meets);
            List<Map<String, Object>> fl = new ArrayList<>();
            for (WritingCheck.Finding x : s.findings()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("line", x.line());
                m.put("rules", x.codes());
                m.put("words", x.words());
                m.put("text", x.text());
                fl.add(m);
            }
            o.put("findings", fl);
            list.add(o);
            text.append(meets ? "OK   " : "FAIL ").append(s.percent()).append("%  ").append(name).append(" (")
                    .append(s.passing()).append(" of ").append(s.sentences()).append(" sentences)\n");
            for (WritingCheck.Finding x : s.findings()) {
                text.append("       line ").append(x.line()).append("  ").append(String.join(", ", x.codes())).append(" (")
                        .append(x.words()).append(" words): ").append(x.text()).append('\n');
            }
        }
        double total = sentences == 0 ? 100.0 : Math.floor(passing * 1000.0 / sentences) / 10.0;
        if (json) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("min", min);
            o.put("ok", ok);
            o.put("sentences", sentences);
            o.put("passing", passing);
            o.put("score", total);
            o.put("files", list);
            print(Json.pretty(o));
        } else {
            print(text + "lint-writing: " + (ok ? "OK" : "FAILED") + " - " + files.size() + " file(s), " + total + "% of "
                    + sentences + " sentences pass; each file needs at least " + min + "%");
        }
        return ok ? 0 : 1;
    }

    private void print(String line) {
        PrintWriter out = spec.commandLine().getOut();
        out.print(line + "\n");
        out.flush();
    }
}
