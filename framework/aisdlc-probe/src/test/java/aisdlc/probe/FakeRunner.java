package aisdlc.probe;

import aisdlc.core.ProcessRunner;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * The tests' process runner: every program is a fake that records its call; the most recently added rule that matches
 * wins; nothing matches by default and gives exit 0 with no output. Real git is not routed here (the code under test calls
 * {@code aisdlc.core.Git} directly, with local repos).
 */
public final class FakeRunner implements ProcessRunner {

    public final List<Request> calls = new CopyOnWriteArrayList<>();
    private final List<Rule> rules = new ArrayList<>();

    private record Rule(Predicate<List<String>> when, Function<Request, Result> then) {
    }

    public FakeRunner on(Predicate<List<String>> when, Function<Request, Result> then) {
        synchronized (rules) {
            rules.add(0, new Rule(when, then));
        }
        return this;
    }

    public FakeRunner on(Predicate<List<String>> when, Result result) {
        return on(when, r -> result);
    }

    /** A rule for any command line that has each of the given arguments (whole arguments, not parts). */
    public FakeRunner onArgs(Result result, String... tokens) {
        return on(c -> hasAll(c, tokens), result);
    }

    public FakeRunner onArgs(Function<Request, Result> then, String... tokens) {
        return on(c -> hasAll(c, tokens), then);
    }

    public static boolean hasAll(List<String> command, String... tokens) {
        for (String t : tokens) {
            if (command.stream().noneMatch(a -> a.equals(t))) {
                return false;
            }
        }
        return true;
    }

    @Override
    public Result run(Request request) {
        calls.add(request);
        List<Rule> snapshot;
        synchronized (rules) {
            snapshot = new ArrayList<>(rules);
        }
        for (Rule r : snapshot) {
            if (r.when().test(request.command())) {
                return r.then().apply(request);
            }
        }
        return Result.of(0, "");
    }

    /** The calls whose command line holds all the tokens. */
    public List<Request> callsWith(String... tokens) {
        return calls.stream().filter(c -> hasAll(c.command(), tokens)).toList();
    }

    public static Result result(int exit, String out, long ms) {
        return new Result(exit, false, null, ms, out, "", out.isEmpty() ? 0 : out.split("\n", -1).length);
    }
}
