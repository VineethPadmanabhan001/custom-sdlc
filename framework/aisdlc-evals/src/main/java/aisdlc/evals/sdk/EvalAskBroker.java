package aisdlc.evals.sdk;

import aisdlc.core.Json;
import aisdlc.engine.Answer;
import aisdlc.evals.Grader;
import aisdlc.questions.Question;
import aisdlc.runner.AskBroker;
import aisdlc.runner.AskReply;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

/**
 * The ask broker of the SDK evals (slice 1c, 12.1): the developer, answering at once.
 *
 * <ul>
 *   <li><b>A question</b> that matches a scripted entry ({@link ScriptedAnswers}: the answer key's rules for the issue, key
 *       terms and chunk IDs) gets that entry's words, or its recommended answer when the entry says {@code accept}.</li>
 *   <li><b>Any other question</b> gets its recommended answer.</li>
 *   <li><b>A choice</b> (a patch, a file list, skipped tests) gets {@code accept}. One exception, which 1b's CLI eval also
 *       makes ("reject skipped tests"): a {@code tests} ask whose {@code accept} needs a reason gets {@code reject}.</li>
 * </ul>
 *
 * Every reply is a line of {@code answers.jsonl}: {@code at, feature, step, kind, questionId, reply (answer | accept-recommended
 * | choose), matched (issue 4, by terms | by chunk | null), text, choice}. The broker never waits, so a run with it never parks.
 */
public final class EvalAskBroker implements AskBroker {

    /** One reply, as logged. */
    public record Reply(String feature, String step, String kind, String questionId, String reply, String matched,
                        String text, String choice) {
    }

    private final ScriptedAnswers scripts;
    private final Function<String, Question> lookup;
    private final Path log;
    private final List<Reply> replies = new CopyOnWriteArrayList<>();
    private final Object lock = new Object();

    /**
     * @param scripts the scripted answers; {@link ScriptedAnswers#none()} for none
     * @param lookup  gives a question by ID (for its chunks); may return null, then only its text is matched
     * @param log     {@code answers.jsonl}; an empty file is made at once
     */
    public EvalAskBroker(ScriptedAnswers scripts, Function<String, Question> lookup, Path log) {
        this.scripts = Objects.requireNonNull(scripts, "scripts");
        this.lookup = lookup == null ? id -> null : lookup;
        this.log = Objects.requireNonNull(log, "log");
        try {
            Files.createDirectories(log.toAbsolutePath().getParent());
            if (!Files.exists(log)) {
                Files.createFile(log);
            }
        } catch (IOException e) {
            throw new IllegalStateException("cannot make " + log + ": " + e.getMessage(), e);
        }
    }

    @Override
    public AskReply onAsk(String feature, Answer ask) {
        if (ask == null || ask.ask == null) {
            return AskReply.waitForDeveloper();
        }
        return ask.isChoice() ? choice(feature, ask) : question(feature, ask);
    }

    private AskReply question(String feature, Answer ask) {
        Answer.Ask a = ask.ask;
        Question known = a.questionId == null ? null : lookup.apply(a.questionId);
        String text = known != null ? Grader.matchText(known)
                : (nz(a.question) + "\n" + nz(a.why));
        List<String> chunks = known == null || known.refs == null || known.refs.chunks == null ? List.of() : known.refs.chunks;
        Optional<ScriptedAnswers.Match> m = scripts.find(text, chunks);
        if (m.isPresent() && !m.get().entry().accept()) {
            ScriptedAnswers.Entry e = m.get().entry();
            log(feature, ask, "question", "answer", matched(m.get()), e.answer(), null);
            return AskReply.answer(e.answer());
        }
        log(feature, ask, "question", "accept-recommended", m.map(EvalAskBroker::matched).orElse(null), null, null);
        return AskReply.acceptRecommended();
    }

    private AskReply choice(String feature, Answer ask) {
        Answer.Choice accept = ask.ask.choice("accept");
        String type = ask.ask.type;
        if (accept != null && !(accept.needsText() && Answer.ASK_TESTS.equals(type))) {
            String text = accept.needsText() ? "accepted by the eval's scripted developer" : null;
            log(feature, ask, "choice", "choose", null, text, "accept");
            return AskReply.choose("accept", text);
        }
        Answer.Choice reject = ask.ask.choice("reject");
        if (reject != null) {
            String text = reject.needsText() ? "rejected by the eval's scripted developer" : null;
            log(feature, ask, "choice", "choose", null, text, "reject");
            return AskReply.choose("reject", text);
        }
        log(feature, ask, "choice", "wait", null, null, null);
        return AskReply.waitForDeveloper();
    }

    private static String matched(ScriptedAnswers.Match m) {
        return m.entry().label() + ", by " + (m.how() == ScriptedAnswers.How.TERMS ? "terms" : "chunk");
    }

    private void log(String feature, Answer ask, String kind, String reply, String matched, String text, String choice) {
        String qid = ask.ask == null ? null : ask.ask.questionId;
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("at", Instant.now().toString());
        line.put("feature", feature);
        line.put("step", ask.id);
        line.put("kind", kind);
        line.put("questionId", qid);
        line.put("type", ask.ask == null ? null : ask.ask.type);
        line.put("reply", reply);
        line.put("matched", matched);
        line.put("text", text);
        line.put("choice", choice);
        replies.add(new Reply(feature, ask.id, kind, qid, reply, matched, text, choice));
        try {
            synchronized (lock) {
                Files.writeString(log, Json.compact(line) + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                        StandardOpenOption.APPEND);
            }
        } catch (IOException e) {
            throw new IllegalStateException("cannot write " + log + ": " + e.getMessage(), e);
        }
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    /** Every reply so far, in order. */
    public List<Reply> replies() {
        return new ArrayList<>(replies);
    }

    public Path log() {
        return log;
    }
}
