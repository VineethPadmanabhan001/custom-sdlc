package aisdlc.knowledge;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CatalogueTest {

    private static List<String> ids(Catalogue c) {
        return c.skills().stream().map(Catalogue.Entry::id).toList();
    }

    private static Catalogue.LeftOut leftOut(Catalogue c, String id) {
        return c.leftOut().stream().filter(l -> id.equals(l.id())).findFirst().orElseThrow();
    }

    @Test
    void theSameIdInTwoSourcesKeepsTheEarlierAndNamesBoth(@TempDir Path tmp) {
        Path shared = tmp.resolve("shared");
        Path team = tmp.resolve("team");
        Fx.skill(shared.resolve("knowledge"), "integration.s3");
        Fx.skill(team.resolve("knowledge"), "integration.s3");
        Fx.skill(team.resolve("knowledge"), "integration.amq");

        Catalogue c = Catalogue.scan(List.of(Fx.source("shared", shared, 0), Fx.source("team", team, 1)), Map.of());
        assertThat(ids(c)).containsExactly("integration.s3", "integration.amq");
        assertThat(c.get("integration.s3").orElseThrow().source()).isEqualTo("shared");
        Catalogue.LeftOut dup = leftOut(c, "integration.s3");
        assertThat(dup.source()).isEqualTo("team");
        assertThat(dup.reason()).isEqualTo(Catalogue.REASON_DUPLICATE);
        assertThat(dup.codes()).containsExactly(KnowledgeCodes.DUPLICATE);
        assertThat(c.warnings()).singleElement().satisfies(w -> assertThat(w)
                .startsWith("knowledge-duplicate: integration.s3 in 'team'").contains("'shared'"));
    }

    @Test
    void theSameFolderNameInTwoSourcesIsADuplicateToo(@TempDir Path tmp) {
        Path a = tmp.resolve("a");
        Path b = tmp.resolve("b");
        Fx.skill(a.resolve("knowledge"), "data.store-x");
        Fx.skill(b.resolve("knowledge"), "data-store.x");
        Catalogue c = Catalogue.scan(List.of(Fx.source("a", a, 0), Fx.source("b", b, 1)), Map.of());
        assertThat(ids(c)).containsExactly("data.store-x");
        assertThat(leftOut(c, "data-store.x").detail()).contains("folder name 'data-store-x'");
    }

    @Test
    void anEarlierSkillLeftOutForStructureStillKeepsItsId(@TempDir Path tmp) {
        Path shared = tmp.resolve("shared");
        Path team = tmp.resolve("team");
        Fx.skill(shared.resolve("knowledge"), "integration.s3", Fx.meta("integration.s3"), Fx.BODY.replace("## How", "## Way"));
        Fx.skill(team.resolve("knowledge"), "integration.s3");
        Catalogue c = Catalogue.scan(List.of(Fx.source("shared", shared, 0), Fx.source("team", team, 1)), Map.of());
        assertThat(c.skills()).isEmpty();
        assertThat(c.leftOut()).extracting(Catalogue.LeftOut::reason)
                .containsExactly(Catalogue.REASON_STRUCTURE, Catalogue.REASON_DUPLICATE);
    }

    @Test
    void aStructureFailureLeavesOutTheSkillAndEverySkillAboveIt(@TempDir Path tmp) {
        Path k = tmp.resolve("team/knowledge");
        Fx.skill(k, "resilience.timeouts", Fx.meta("resilience.timeouts"), Fx.BODY.replace("M2: Each call has a timeout.\n", ""));
        Fx.requiring(k, "integration.provider-x", "resilience.timeouts");
        Fx.requiring(k, "integration.provider-y", "integration.provider-x");
        Fx.skill(k, "security.token-service");

        Catalogue c = Catalogue.scan(List.of(Fx.source("team", tmp.resolve("team"), 0)), Map.of());
        assertThat(ids(c)).containsExactly("security.token-service");
        Catalogue.LeftOut base = leftOut(c, "resilience.timeouts");
        assertThat(base.reason()).isEqualTo(Catalogue.REASON_STRUCTURE);
        assertThat(base.codes()).containsExactly(KnowledgeCodes.MUST_CHECK);
        assertThat(leftOut(c, "integration.provider-x").reason()).isEqualTo(Catalogue.REASON_REQUIRES);
        assertThat(leftOut(c, "integration.provider-x").detail()).isEqualTo("requires 'resilience.timeouts', which is left out");
        assertThat(leftOut(c, "integration.provider-y").detail()).isEqualTo("requires 'integration.provider-x', which is left out");
        assertThat(c.warnings()).hasSize(3);
    }

    @Test
    void aRequiresThatNoSourceHasIsAStructureFailure(@TempDir Path tmp) {
        Path k = tmp.resolve("team/knowledge");
        Fx.requiring(k, "integration.provider-x", "security.secrets, resilience.timeouts");
        Fx.skill(k, "resilience.timeouts");
        Fx.requiring(k, "integration.provider-y", "integration.provider-x");
        Catalogue c = Catalogue.scan(List.of(Fx.source("team", tmp.resolve("team"), 0)), Map.of());
        assertThat(ids(c)).containsExactly("resilience.timeouts");
        Catalogue.LeftOut x = leftOut(c, "integration.provider-x");
        assertThat(x.reason()).isEqualTo(Catalogue.REASON_STRUCTURE);
        assertThat(x.codes()).containsExactly(KnowledgeCodes.REQUIRES);
        assertThat(x.detail()).isEqualTo("requires 'security.secrets', which no source has");
        assertThat(leftOut(c, "integration.provider-y").reason()).isEqualTo(Catalogue.REASON_REQUIRES);
    }

    @Test
    void aCycleLeavesOutEverySkillOnItAndAbove(@TempDir Path tmp) {
        Path k = tmp.resolve("team/knowledge");
        Fx.requiring(k, "domain.a", "domain.b");
        Fx.requiring(k, "domain.b", "domain.c");
        Fx.requiring(k, "domain.c", "domain.a");
        Fx.requiring(k, "domain.d", "domain.a");
        Fx.requiring(k, "domain.self", "domain.self");
        Fx.skill(k, "domain.e");
        Catalogue c = Catalogue.scan(List.of(Fx.source("team", tmp.resolve("team"), 0)), Map.of());
        assertThat(ids(c)).containsExactly("domain.e");
        assertThat(leftOut(c, "domain.a").codes()).containsExactly(KnowledgeCodes.CYCLE);
        assertThat(leftOut(c, "domain.a").detail()).endsWith("domain.a -> domain.b -> domain.c -> domain.a");
        assertThat(leftOut(c, "domain.c").codes()).containsExactly(KnowledgeCodes.CYCLE);
        assertThat(leftOut(c, "domain.self").detail()).endsWith("domain.self -> domain.self");
        assertThat(leftOut(c, "domain.d").reason()).isEqualTo(Catalogue.REASON_REQUIRES);
    }

    @Test
    void aReplacementLeavesOutTheReplacedSkillAndRequiresFollowIt(@TempDir Path tmp) {
        Path shared = tmp.resolve("shared");
        Path team = tmp.resolve("team");
        Fx.skill(shared.resolve("knowledge"), "errors.exception-handling");
        Fx.requiring(shared.resolve("knowledge"), "integration.provider-x", "errors.exception-handling");
        Fx.skill(team.resolve("knowledge"), "errors.exception-handling-team-x");

        Catalogue c = Catalogue.scan(List.of(Fx.source("shared", shared, 0), Fx.source("team", team, 1)),
                Map.of("errors.exception-handling", "errors.exception-handling-team-x"));
        assertThat(ids(c)).containsExactly("integration.provider-x", "errors.exception-handling-team-x");
        Catalogue.LeftOut r = leftOut(c, "errors.exception-handling");
        assertThat(r.reason()).isEqualTo(Catalogue.REASON_REPLACED);
        assertThat(r.detail()).isEqualTo("replaced by 'errors.exception-handling-team-x' (knowledge.replace)");
        assertThat(c.warnings()).isEmpty();
        assertThat(c.replaced()).containsEntry("errors.exception-handling", "errors.exception-handling-team-x");
        assertThat(c.resolve("errors.exception-handling")).isEqualTo("errors.exception-handling-team-x");
        assertThat(c.requiresChain(List.of("integration.provider-x")))
                .containsExactly("integration.provider-x", "errors.exception-handling-team-x");
        assertThat(c.requiresChain(List.of("errors.exception-handling"))).containsExactly("errors.exception-handling-team-x");
    }

    @Test
    void aReplacementThatIsNotThereKeepsTheSkillWithAWarning(@TempDir Path tmp) {
        Path team = tmp.resolve("team");
        Fx.skill(team.resolve("knowledge"), "errors.exception-handling");
        Catalogue c = Catalogue.scan(List.of(Fx.source("team", team, 0)),
                Map.of("errors.exception-handling", "errors.other", "errors.nowhere", "errors.exception-handling"));
        assertThat(ids(c)).containsExactly("errors.exception-handling");
        assertThat(c.replaced()).isEmpty();
        assertThat(c.warnings()).anyMatch(w -> w.contains("'errors.exception-handling' is kept, because its replacement"
                + " 'errors.other' is not in the catalogue")).anyMatch(w -> w.contains("'errors.nowhere', which no source has"));
    }

    @Test
    void theRequiresChainIsWholeAndOrdered(@TempDir Path tmp) {
        Path k = tmp.resolve("team/knowledge");
        Fx.requiring(k, "integration.provider-x", "security.token-service, resilience.timeouts");
        Fx.requiring(k, "security.token-service", "security.secrets");
        Fx.skill(k, "security.secrets");
        Fx.skill(k, "resilience.timeouts");
        Fx.skill(k, "concurrency.parallel-calls");
        Catalogue c = Catalogue.scan(List.of(Fx.source("team", tmp.resolve("team"), 0)), Map.of());
        assertThat(c.requiresChain(List.of("integration.provider-x", "concurrency.parallel-calls", "not.there")))
                .containsExactly("integration.provider-x", "security.token-service", "security.secrets",
                        "resilience.timeouts", "concurrency.parallel-calls");
    }

    @Test
    void theFileReadsBackAsItWasWritten(@TempDir Path tmp) {
        Path shared = tmp.resolve("shared");
        Path team = tmp.resolve("team");
        Fx.skill(shared.resolve("knowledge"), "integration.carrier-gateway", Fx.with(Fx.with(Fx.with(Fx.with(
                Fx.meta("integration.carrier-gateway"),
                "aisdlc-aliases", "carrier gateway, cgw"),
                "aisdlc-artifacts", "com.acme:carrier-client:2, com.acme:carrier-model"),
                "aisdlc-owner", "integration guild"),
                "aisdlc-requires", "resilience.timeouts"), Fx.BODY);
        Fx.skill(team.resolve("knowledge"), "resilience.timeouts", Fx.with(Fx.with(Fx.with(Fx.with(
                Fx.meta("resilience.timeouts"),
                "aisdlc-kind", "practice"),
                "aisdlc-when-operations", "any"),
                "aisdlc-when-files", "**/*Client.java"),
                "aisdlc-when-code", "RestClient"), Fx.BODY);
        Fx.skill(team.resolve("knowledge"), "integration.carrier-gateway");
        Catalogue c = Catalogue.scan(List.of(Fx.source("shared", shared, 0), Fx.source("team", team, 1)),
                Map.of("not.here", "resilience.timeouts"));
        Path file = tmp.resolve("home/knowledge/catalogue.json");
        c.write(file);
        Catalogue back = Catalogue.read(file);
        assertThat(back.skills()).isEqualTo(c.skills());
        assertThat(back.leftOut()).isEqualTo(c.leftOut());
        assertThat(back.sources()).isEqualTo(c.sources());
        assertThat(back.warnings()).isEqualTo(c.warnings()).isNotEmpty();
        assertThat(back.replaced()).isEqualTo(c.replaced());
        Catalogue.Entry e = back.get("integration.carrier-gateway").orElseThrow();
        assertThat(e.owner()).isEqualTo("integration guild");
        assertThat(e.artifacts()).containsExactly(new Microskill.Artifact("com.acme", "carrier-client", 2),
                new Microskill.Artifact("com.acme", "carrier-model", null));
        assertThat(back.get("resilience.timeouts").orElseThrow().whenOperations()).isTrue();
        assertThat(aisdlc.core.TextFiles.read(file)).contains("\"when\": {").doesNotContain("\r");
    }

    @Test
    void loadReadsTheFileOrScansWhenItIsMissingOrBad(@TempDir Path tmp) {
        Path team = tmp.resolve("team");
        Fx.skill(team.resolve("knowledge"), "resilience.timeouts");
        List<KnowledgeSource> sources = List.of(Fx.source("team", team, 0));
        Path file = tmp.resolve("catalogue.json");

        assertThat(ids(Catalogue.load(file, sources, Map.of()))).containsExactly("resilience.timeouts");

        Catalogue.empty().write(file);
        assertThat(Catalogue.load(file, sources, Map.of()).skills()).isEmpty();

        Fx.write(file, "{ not json");
        Catalogue bad = Catalogue.load(file, sources, Map.of());
        assertThat(ids(bad)).containsExactly("resilience.timeouts");
        assertThat(bad.warnings()).singleElement().satisfies(w -> assertThat(w).contains("cannot be read"));
    }

    @Test
    void aSkillCanBeReadBackFromItsFolder(@TempDir Path tmp) {
        Path team = tmp.resolve("team");
        Fx.skill(team.resolve("knowledge"), "resilience.timeouts");
        Catalogue c = Catalogue.scan(List.of(Fx.source("team", team, 0)), Map.of());
        Optional<Microskill> s = c.skill("resilience.timeouts");
        assertThat(s).isPresent();
        assertThat(s.get().must()).hasSize(2);
        assertThat(c.skill("not.there")).isEmpty();
        assertThat(c.contains("resilience.timeouts")).isTrue();
    }

    @Test
    void aFolderWithoutSkillMdIsNotASkillAndAMissingFolderIsAWarning(@TempDir Path tmp) {
        Path team = tmp.resolve("team");
        Fx.skill(team.resolve("knowledge"), "resilience.timeouts");
        Fx.write(team.resolve("knowledge/shared-files/notes.md"), "Notes.\n");
        Fx.write(team.resolve("knowledge/README.md"), "Read me.\n");
        Catalogue c = Catalogue.scan(List.of(Fx.source("team", team, 0), Fx.source("gone", tmp.resolve("gone"), 1)), Map.of());
        assertThat(ids(c)).containsExactly("resilience.timeouts");
        assertThat(c.leftOut()).isEmpty();
        assertThat(c.warnings()).singleElement().satisfies(w -> assertThat(w).startsWith("knowledge source 'gone' has no folder"));
        assertThat(c.sources()).extracting(Catalogue.Source::name).containsExactly("team", "gone");
    }
}
