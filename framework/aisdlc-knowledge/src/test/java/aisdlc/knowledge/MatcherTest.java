package aisdlc.knowledge;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MatcherTest {

    private Catalogue catalogue;

    @BeforeEach
    void setUp(@TempDir Path tmp) {
        Path k = tmp.resolve("team/knowledge");
        Fx.skill(k, "integration.s3", Fx.with(Fx.with(Fx.meta("integration.s3"),
                "aisdlc-aliases", "s3, object storage, presigned url"),
                "aisdlc-artifacts", "software.amazon.awssdk:s3"), Fx.BODY);
        Fx.skill(k, "integration.carrier-gateway", Fx.with(Fx.with(Fx.meta("integration.carrier-gateway"),
                "aisdlc-aliases", "carrier gateway, cgw"),
                "aisdlc-artifacts", "com.acme:carrier-client:2"), Fx.BODY);
        Fx.skill(k, "security.endpoint-auth", Fx.with(Fx.with(Fx.with(Fx.with(Fx.meta("security.endpoint-auth"),
                "aisdlc-kind", "practice"),
                "aisdlc-when-operations", "any"),
                "aisdlc-when-files", "**/*Controller.java"),
                "aisdlc-when-code", "@RestController, @RequestMapping, SecurityFilterChain"), Fx.BODY);
        Fx.skill(k, "data.yaml-config", Fx.with(Fx.with(Fx.meta("data.yaml-config"),
                "aisdlc-kind", "practice"),
                "aisdlc-when-files", "*.yaml, src/main/{java,resources}/**/application-?.yml"), Fx.BODY);
        catalogue = Catalogue.scan(List.of(Fx.source("team", tmp.resolve("team"), 0)), Map.of());
        assertThat(catalogue.skills()).hasSize(4);
    }

    private List<String> ids(List<Matcher.Match> matches) {
        return matches.stream().map(Matcher.Match::id).toList();
    }

    @Test
    void anAliasMatchesAsAWholeWordOnly() {
        assertThat(Matcher.text(catalogue, "The service writes the label to S3.", "design.md"))
                .containsExactly(new Matcher.Match("integration.s3", "team", Matcher.BY_ALIAS, "s3", "design.md", null));
        assertThat(Matcher.text(catalogue, "The s3x store and the aws_s3 helper and s3client", "design.md")).isEmpty();
        assertThat(Matcher.text(catalogue, "Files go to aws-s3 (the bucket).", "x")).extracting(Matcher.Match::id)
                .containsExactly("integration.s3");
    }

    @Test
    void aPhraseMatchesAcrossSpacesAndLineEndsWithCaseIgnored() {
        List<Matcher.Match> m = Matcher.text(catalogue, "Keep the PDF in Object\n  Storage for a week.", "inputs/notes");
        assertThat(m).singleElement().satisfies(x -> {
            assertThat(x.by()).isEqualTo(Matcher.BY_ALIAS);
            assertThat(x.what()).isEqualTo("object storage");
            assertThat(x.where()).isEqualTo("inputs/notes");
        });
        assertThat(Matcher.text(catalogue, "object storages and objectstorage", "x")).isEmpty();
        assertThat(Matcher.containsPhrase("Call the Carrier  Gateway.", "carrier gateway")).isTrue();
        assertThat(Matcher.containsPhrase("Call the carrier gateways.", "carrier gateway")).isFalse();
    }

    @Test
    void theIdOrTheNameMatchesAsAName() {
        assertThat(Matcher.text(catalogue, "TR-03 Source: skill security.endpoint-auth", "TR-03"))
                .extracting(Matcher.Match::id, Matcher.Match::by)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("security.endpoint-auth", Matcher.BY_NAME));
        assertThat(Matcher.text(catalogue, "see integration-carrier-gateway", "x")).extracting(Matcher.Match::by)
                .containsExactly(Matcher.BY_NAME);
        // the topic alone is not a name: "endpoint auth" names no skill
        assertThat(Matcher.text(catalogue, "endpoint auth", "x")).isEmpty();
    }

    @Test
    void theEarliestOccurrenceDecidesWhatIsReportedAndEachSkillOnce() {
        List<Matcher.Match> m = Matcher.text(catalogue, "Upload with a presigned URL, then read it from s3 and S3.", "d");
        assertThat(m).singleElement().satisfies(x -> assertThat(x.what()).isEqualTo("presigned url"));
    }

    @Test
    void artifactsMatchByGroupAndArtifactAndReportMajorDrift() {
        List<Matcher.Match> plain = Matcher.artifacts(catalogue, List.of("software.amazon.awssdk:s3:2.25.1", "org.x:y:1"));
        assertThat(plain).singleElement().satisfies(x -> {
            assertThat(x.id()).isEqualTo("integration.s3");
            assertThat(x.by()).isEqualTo(Matcher.BY_ARTIFACT);
            assertThat(x.what()).isEqualTo("software.amazon.awssdk:s3");
            assertThat(x.where()).isEqualTo("software.amazon.awssdk:s3:2.25.1");
            assertThat(x.drift()).isNull();
        });

        assertThat(Matcher.artifacts(catalogue, List.of("com.acme:carrier-client:2.4.0"), "pom.xml")).singleElement()
                .satisfies(x -> {
                    assertThat(x.drift()).isNull();
                    assertThat(x.where()).isEqualTo("pom.xml: com.acme:carrier-client:2.4.0");
                });
        assertThat(Matcher.artifacts(catalogue, List.of("com.acme:carrier-client:3.0.1"))).singleElement()
                .satisfies(x -> {
                    assertThat(x.id()).isEqualTo("integration.carrier-gateway");
                    assertThat(x.drift()).isEqualTo(new Matcher.Drift("com.acme:carrier-client", 2, "3.0.1"));
                });
        assertThat(Matcher.artifacts(catalogue, List.of("com.acme:carrier-client"))).singleElement()
                .satisfies(x -> assertThat(x.drift()).isNull());
        assertThat(Matcher.artifacts(catalogue, List.of("com.acme:carrier", "com.acme"))).isEmpty();
        assertThat(Matcher.majorOf("1.0-SNAPSHOT")).isEqualTo(1);
        assertThat(Matcher.majorOf("v3")).isEqualTo(3);
        assertThat(Matcher.majorOf("${carrier.version}")).isNull();
    }

    @Test
    void aTaskMatchesByOperationsAndByPlainPaths() {
        assertThat(ids(Matcher.task(catalogue, true, List.of()))).containsExactly("security.endpoint-auth");
        assertThat(Matcher.task(catalogue, true, List.of()).get(0).by()).isEqualTo(Matcher.BY_OPERATIONS);
        assertThat(Matcher.task(catalogue, false, List.of())).isEmpty();

        List<Matcher.Match> m = Matcher.task(catalogue, false, List.of("src/main/java/com/acme/OrderController.java"));
        assertThat(m).singleElement().satisfies(x -> {
            assertThat(x.by()).isEqualTo(Matcher.BY_FILES);
            assertThat(x.what()).isEqualTo("**/*Controller.java");
            assertThat(x.where()).isEqualTo("src/main/java/com/acme/OrderController.java");
        });
        // a glob in the plan proves nothing
        assertThat(Matcher.task(catalogue, false, List.of("src/**/*Controller.java", "src/main/java/*.java"))).isEmpty();
    }

    @Test
    void aDiffMatchesByChangedPathsAndAddedCode() {
        assertThat(ids(Matcher.diff(catalogue, List.of("src\\main\\java\\OrderController.java"), List.of())))
                .containsExactly("security.endpoint-auth");
        List<Matcher.Match> code = Matcher.diff(catalogue, List.of("src/main/java/Config.java"),
                List.of("import x;", "    @Bean SecurityFilterChain chain(HttpSecurity http) {"));
        assertThat(code).singleElement().satisfies(x -> {
            assertThat(x.by()).isEqualTo(Matcher.BY_CODE);
            assertThat(x.what()).isEqualTo("SecurityFilterChain");
            assertThat(x.where()).isEqualTo("added line: @Bean SecurityFilterChain chain(HttpSecurity http) {");
        });
        // a token matches whole and with its case
        assertThat(Matcher.diff(catalogue, List.of(), List.of("@RestControllerAdvice", "MySecurityFilterChain x",
                "@restcontroller"))).isEmpty();
        assertThat(ids(Matcher.diff(catalogue, List.of(), List.of("@RestController")))).containsExactly("security.endpoint-auth");
    }

    @Test
    void globsWorkAsDocumented() {
        assertThat(Matcher.globMatches("**/*Controller.java", "OrderController.java")).isTrue();
        assertThat(Matcher.globMatches("**/*Controller.java", "a/b/c/OrderController.java")).isTrue();
        assertThat(Matcher.globMatches("**/*Controller.java", "a/b/c/OrderControllerTest.java")).isFalse();
        assertThat(Matcher.globMatches("src/*.java", "src/a/B.java")).isFalse();
        assertThat(Matcher.globMatches("src/**", "src/a/B.java")).isTrue();
        assertThat(Matcher.globMatches("*.yaml", "deep/down/app.YAML")).isTrue();
        assertThat(Matcher.globMatches("src/main/{java,resources}/**/application-?.yml",
                "./src/main/resources/config/application-1.yml")).isTrue();
        assertThat(Matcher.globMatches("src/main/{java,resources}/**/application-?.yml",
                "src/main/kotlin/application-1.yml")).isFalse();
        assertThat(Matcher.globMatches("[ab]*.txt", "b-notes.txt")).isTrue();
        assertThat(Matcher.globMatches("[!ab]*.txt", "b-notes.txt")).isFalse();
        assertThat(Matcher.isGlob("src/*.java")).isTrue();
        assertThat(Matcher.isGlob("src/A.java")).isFalse();
    }

    @Test
    void anEmptyCatalogueMatchesNothing() {
        assertThat(Matcher.text(Catalogue.empty(), "s3", "x")).isEmpty();
        assertThat(Matcher.artifacts(Catalogue.empty(), List.of("a:b:1"))).isEmpty();
        assertThat(Matcher.task(Catalogue.empty(), true, List.of("a.java"))).isEmpty();
        assertThat(Matcher.diff(Catalogue.empty(), List.of("a.java"), List.of("x"))).isEmpty();
    }
}
