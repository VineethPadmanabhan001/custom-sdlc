package aisdlc.knowledge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.AisdlcException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class KnowledgeFindTest {

    private Catalogue catalogue;

    @BeforeEach
    void setUp(@TempDir Path tmp) {
        Path k = tmp.resolve("team/knowledge");
        Fx.skill(k, "integration.s3", Fx.with(Fx.meta("integration.s3"), "aisdlc-aliases", "s3, object storage"), Fx.BODY);
        Fx.skill(k, "resilience.timeouts", Fx.with(Fx.meta("resilience.timeouts"), "aisdlc-aliases", "call timeouts"),
                Fx.BODY);
        Fx.requiring(k, "concurrency.parallel-calls", "resilience.timeouts");
        Fx.skill(k, "resilience.retries", Fx.with(Fx.meta("resilience.retries"), "aisdlc-aliases", "retry calls, backoff"),
                Fx.BODY);
        catalogue = Catalogue.scan(List.of(Fx.source("team", tmp.resolve("team"), 0)), Map.of());
    }

    private static List<String> ids(List<KnowledgeFind.Found> found) {
        return found.stream().map(f -> f.skill().id()).toList();
    }

    @Test
    void everyWordMustMatch() {
        assertThat(ids(KnowledgeFind.find(catalogue, "object storage"))).containsExactly("integration.s3");
        assertThat(ids(KnowledgeFind.find(catalogue, "object kafka"))).isEmpty();
        assertThat(ids(KnowledgeFind.find(catalogue, "S3"))).containsExactly("integration.s3");
    }

    @Test
    void resultsAreRankedByMatchesThenById() {
        // "calls": parallel-calls (ID), retries ("retry calls"), timeouts ("call timeouts" is "call", which "calls" does not start)
        List<KnowledgeFind.Found> calls = KnowledgeFind.find(catalogue, "calls");
        assertThat(ids(calls)).containsExactly("concurrency.parallel-calls", "resilience.retries");
        // "resilience": the two resilience skills, one match each, by ID
        assertThat(ids(KnowledgeFind.find(catalogue, "resilience"))).containsExactly("resilience.retries", "resilience.timeouts");
        // "time" starts "timeouts" in the ID, the description and the alias of resilience.timeouts
        List<KnowledgeFind.Found> time = KnowledgeFind.find(catalogue, List.of("time"), 10);
        assertThat(ids(time)).containsExactly("resilience.timeouts");
        assertThat(time.get(0).matches()).isEqualTo(3);
    }

    @Test
    void atMostMaxCardsAndSmallWordsAreDropped() {
        assertThat(KnowledgeFind.find(catalogue, "spring", 10)).hasSize(4);
        assertThat(KnowledgeFind.find(catalogue, "spring", 2)).hasSize(2);
        assertThat(ids(KnowledgeFind.find(catalogue, "how to use the s3"))).isEmpty();
        assertThat(ids(KnowledgeFind.find(catalogue, "the s3"))).containsExactly("integration.s3");
        assertThat(KnowledgeFind.find(catalogue, "the and of")).isEmpty();
        assertThat(KnowledgeFind.find(catalogue, "   ")).isEmpty();
    }

    @Test
    void eachResultCarriesItsCard() {
        KnowledgeFind.Found f = KnowledgeFind.find(catalogue, "parallel").get(0);
        assertThat(f.card().text()).isEqualTo("""
                concurrency.parallel-calls (team): Works with concurrency.parallel-calls in a Spring Boot service.
                  Use when: The service calls the system.
                  Requires: resilience.timeouts
                """);
    }

    @Test
    void theSectionCutterGivesOneSectionOrTheCard() {
        Microskill s = catalogue.skill("integration.s3").orElseThrow();
        assertThat(SectionCutter.section(s, "must")).isEqualTo("M1. Use the approved client.\nM2. Set a timeout on every call.");
        assertThat(SectionCutter.withHeading(s, "check")).isEqualTo(
                "## Check\n\nM1: The code uses the approved client.\nM2: Each call has a timeout.\n");
        assertThat(SectionCutter.section(s, "references")).isEmpty();
        assertThat(SectionCutter.withHeading(s, "references")).isEmpty();
        assertThat(SectionCutter.card(s, "team").text()).doesNotContain("Requires:").contains("Use when: The service calls");
        assertThatThrownBy(() -> SectionCutter.section(s, "examples")).isInstanceOf(AisdlcException.class)
                .hasMessageContaining("not a microskill section");
        assertThat(SectionCutter.heading("use-when")).isEqualTo("Use when");
    }
}
