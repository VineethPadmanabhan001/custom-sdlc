package aisdlc.questions;

import aisdlc.core.AisdlcException;
import aisdlc.core.Json;
import aisdlc.core.Paths;
import aisdlc.core.TextFiles;
import java.nio.file.Files;
import java.nio.file.Path;

/** Reads and writes {@code questions.json} and {@code questions.md} for one feature. Validates on every load and save. */
public final class QuestionStore {

    private final Paths paths;
    private final String feature;

    public QuestionStore(Paths paths, String feature) {
        this.paths = paths;
        this.feature = feature;
    }

    public boolean exists() {
        return Files.isRegularFile(json());
    }

    /** The file's content, validated; an empty file object when it does not exist yet. */
    public QuestionsFile load() {
        Path file = json();
        if (!Files.isRegularFile(file)) {
            return new QuestionsFile();
        }
        QuestionsFile f;
        try {
            f = Json.read(file, QuestionsFile.class);
        } catch (AisdlcException e) {
            throw AisdlcException.refused("questions.json cannot be read: " + e.getMessage());
        }
        if (f == null) {
            throw AisdlcException.refused("questions.json is empty");
        }
        QuestionRules.require(f, "questions.json");
        return f;
    }

    /** Validates, then writes both files. Call it while holding the state lock. */
    public void save(QuestionsFile f) {
        f.schema = QuestionsFile.SCHEMA;
        QuestionRules.require(f, "questions.json");
        f.rounds.sort((a, b) -> Integer.compare(a.n, b.n));
        Json.write(json(), f);
        TextFiles.writeAtomic(md(), QuestionsMarkdown.render(feature, f));
    }

    private Path json() {
        return paths.questionsJson(feature);
    }

    private Path md() {
        return paths.questionsMd(feature);
    }
}
