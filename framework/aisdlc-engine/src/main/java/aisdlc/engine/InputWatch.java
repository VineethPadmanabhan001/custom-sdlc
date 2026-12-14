package aisdlc.engine;

import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Watches the files the jar writes for the inputs, {@code notes.md} and everything under {@code inputs/} (slice 2, T-35),
 * the way {@link DocumentLocks} watches the locked documents: the jar keeps the SHA-256 of each as it last wrote it
 * ({@code inputs.hashes}), and before each step a difference answers {@code stop} {@code hand-edit}. The developer puts
 * the file back, or keeps the change on purpose with {@code aisdlc state accept-edit <file> --reason} (human-only).
 * A note is the developer's own word (DD-5), so nobody may change one silently.
 */
public final class InputWatch implements StepInterceptor {

    static final String ACCEPTED = "input.accepted-edit";

    private final Engine engine;

    public InputWatch(Engine engine) {
        this.engine = engine;
    }

    @Override
    public Optional<Answer> before(StepContext ctx) {
        List<String> changed = changed(ctx.feature(), ctx.state());
        if (changed.isEmpty()) {
            return Optional.empty();
        }
        String rel = ctx.featureRel();
        String message = "Input files the jar wrote were changed outside it: " + String.join(", ", changed)
                + ". The notes and the extra sources are written only by the jar (DD-26).";
        String reason = "Changed: " + String.join(", ", changed) + ". A note is the developer's own word, and a source is the "
                + "copy the jar took. Put each file back as it "
                + "was (git restore), or keep the change on purpose with the command below.";
        List<String> options = new ArrayList<>();
        options.add("put back " + String.join(", ", changed) + " (git restore " + rel + "...)");
        options.add("aisdlc state accept-edit " + rel + changed.get(0) + " --reason \"<why>\"" + ctx.featureFlag());
        return Optional.of(ctx.stop(Answer.STOP_HAND_EDIT, message, reason, null, options));
    }

    /** The watched files (paths in the feature folder) that differ from what the jar last wrote, or appeared or went. */
    public List<String> changed(String feature, FeatureState s) {
        if (s.inputs == null || s.inputs.hashes == null) {
            return List.of();
        }
        Map<String, String> now = new GatherInputs(engine).currentHashes(feature);
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, String> e : s.inputs.hashes.entrySet()) {
            if (!e.getValue().equals(now.get(e.getKey()))) {
                out.add(e.getKey());
            }
        }
        for (String k : now.keySet()) {
            if (!s.inputs.hashes.containsKey(k)) {
                out.add(k);
            }
        }
        return out;
    }

    /** True for a file {@code state accept-edit} hands to this class: {@code notes.md} or a path under {@code inputs/}. */
    public static boolean covers(String file) {
        if (file == null) {
            return false;
        }
        String f = file.replace('\\', '/');
        return f.equals("notes.md") || f.endsWith("/notes.md") || f.startsWith("inputs/") || f.contains("/inputs/");
    }

    /** {@code state accept-edit notes.md|inputs/...}: the files as they are now become what the jar last wrote. */
    public String acceptEdit(String feature, String file, String reason) {
        if (reason == null || reason.isBlank()) {
            throw AisdlcException.usage("state accept-edit needs --reason <why>");
        }
        FeatureState s = engine.store().read(feature);
        if (s.openStep != null && !engine.clock().isExpired(s.openStep.leaseUntil)) {
            throw AisdlcException.refused("a step is open (" + s.openStep.kind + " " + s.openStep.id
                    + "); report it, or a human ends it with `aisdlc step --abandon`");
        }
        List<String> changed = changed(feature, s);
        if (changed.isEmpty()) {
            throw AisdlcException.usage("the notes and the input files have no change against what the jar wrote; "
                    + "nothing to accept");
        }
        engine.store().update(feature, st -> {
            new GatherInputs(engine).rehash(feature, st);
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("files", changed);
            d.put("file", file);
            d.put("reason", reason.strip());
            st.record(engine.clock(), ACCEPTED, d);
        });
        return "The input files as they are now are accepted: " + String.join(", ", changed) + ".";
    }
}
