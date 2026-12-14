package aisdlc.plan;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/**
 * What {@code check plan} needs to know about the knowledge base (slice 2, DD-28; O-109), given by the engine so this
 * module needs no catalogue of its own. With it, {@link PlanCheck} adds three warnings, which never fail the check:
 * <ul>
 *   <li>{@code uses-missing-match}: a task's {@code Uses} lacks one of its rule matches (that is not waived);</li>
 *   <li>{@code uses-unknown}: a {@code Uses} entry names an ID the catalogue does not hold;</li>
 *   <li>{@code applied-unused}: a skill in {@code ## Knowledge applied} that no task uses and nobody waived.</li>
 * </ul>
 *
 * @param known   the IDs of the catalogue (a replaced ID counts: it resolves to its replacement)
 * @param resolve an ID to the ID it is used under ({@code knowledge.replace}); identity for any other
 * @param rules   a task's rule matches (layer 1 of the task: a TR whose source is the skill, its operations, its plain
 *                paths), as skill IDs
 * @param chain   the given skills and all they require, each once
 * @param applied the feature's matches, when the record has no {@code ## Knowledge applied} section (quick mode)
 * @param chained the feature's matches made only through {@code requires}: such a skill is used whenever the skill that
 *                requires it is, so {@code applied-unused} names only the skill that matched by itself
 * @param waived  true when a waiver covers the whole skill: {@code (id, null)} for the feature, {@code (id, task)} for one task
 */
public record PlanKnowledge(Set<String> known, Function<String, String> resolve, Function<PlanDoc.Task, List<String>> rules,
                            Function<Collection<String>, List<String>> chain, List<String> applied, Set<String> chained,
                            Waived waived) {

    /** Whether a waiver covers a skill, for the feature ({@code task} null) or for one task. */
    @FunctionalInterface
    public interface Waived {
        boolean test(String id, String task);
    }

    public PlanKnowledge {
        known = Set.copyOf(known);
        applied = List.copyOf(applied);
        chained = Set.copyOf(chained);
    }
}
