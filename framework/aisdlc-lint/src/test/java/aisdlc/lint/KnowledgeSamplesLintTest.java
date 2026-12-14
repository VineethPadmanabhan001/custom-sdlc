package aisdlc.lint;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.knowledge.Catalogue;
import aisdlc.knowledge.KnowledgeSources;
import aisdlc.knowledge.Matcher;
import aisdlc.knowledge.MicroskillParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * The five sample microskills of WP57 (slice 2 spec section 8.6) read and lint clean, strict included. The copy in
 * {@code src/test/resources/wp57-samples} is their text as WP57 wrote it; the platform's own folder
 * ({@code platform/samples/team-kit}) is linted too wherever it is in the tree.
 */
class KnowledgeSamplesLintTest {

    static final Path COPY = Path.of("src", "test", "resources", "wp57-samples").toAbsolutePath().normalize();
    static final Path PLATFORM = Path.of("..", "platform", "samples", "team-kit").toAbsolutePath().normalize();

    static Stream<Path> roots() {
        List<Path> roots = new ArrayList<>(List.of(COPY));
        if (Files.isDirectory(PLATFORM.resolve("knowledge"))) {
            roots.add(PLATFORM);
        }
        return roots.stream();
    }

    @ParameterizedTest
    @MethodSource("roots")
    void theSamplesLintCleanAsAKnowledgeOnlyRepoEvenStrict(Path root) {
        LintResult r = new KitLinter().lint(root, LintOptions.defaults());
        assertThat(r.knowledgeOnly()).isTrue();
        assertThat(r.findings()).as("findings in %s", root).isEmpty();
        assertThat(new KitLinter().lint(root, LintOptions.defaults().withStrict(true)).ok()).isTrue();
    }

    @ParameterizedTest
    @MethodSource("roots")
    void theSamplesMakeACatalogueWithNothingLeftOut(Path root) {
        Catalogue c = Catalogue.scan(List.of(KnowledgeSources.of("team", root, 0)), Map.of());
        assertThat(c.leftOut()).isEmpty();
        assertThat(c.warnings()).isEmpty();
        assertThat(c.skills()).extracting(Catalogue.Entry::id).containsExactly("concurrency.parallel-calls",
                "integration.carrier-gateway", "resilience.timeouts", "security.endpoint-auth", "security.token-service");
        assertThat(c.skills()).allSatisfy(e -> assertThat(e.sample()).isTrue());
        assertThat(c.requiresChain(List.of("integration.carrier-gateway"))).containsExactly("integration.carrier-gateway",
                "security.token-service", "resilience.timeouts");
        for (Catalogue.Entry e : c.skills()) {
            MicroskillParser.Parsed p = MicroskillParser.parse(e.skillMd());
            assertThat(p.problems()).as(e.id()).isEmpty();
            assertThat(p.skill().must()).as(e.id()).isNotEmpty();
            assertThat(p.skill().checks()).as(e.id()).hasSameSizeAs(p.skill().must());
            assertThat(p.skill().references()).as(e.id()).hasSize(1);
        }
        // the name rule finds the carrier gateway in a design; no rule sees parallel calls (the planner's judgement)
        assertThat(Matcher.text(c, "Flow step 4 calls the Carrier Gateway. Carrier and payment calls run side by side.",
                "design.md")).extracting(Matcher.Match::id).containsExactly("integration.carrier-gateway");
        assertThat(Matcher.task(c, true, List.of("src/main/java/com/acme/OrderController.java")))
                .extracting(Matcher.Match::id).containsExactly("security.endpoint-auth");
    }
}
