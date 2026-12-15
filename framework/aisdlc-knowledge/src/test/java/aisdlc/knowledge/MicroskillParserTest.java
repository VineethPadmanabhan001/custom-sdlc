package aisdlc.knowledge;

import com.fasterxml.jackson.databind.JsonNode;
import aisdlc.core.Json;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MicroskillParserTest {

    private static List<String> codes(MicroskillParser.Parsed p) {
        return p.problems().stream().map(Problem::code).distinct().toList();
    }

    @Test
    void aCleanSkillReadsWhole(@TempDir Path tmp) {
        Path k = tmp.resolve("knowledge");
        Path file = Fx.skill(k, "integration.s3", Fx.with(Fx.with(Fx.with(Fx.with(Fx.with(Fx.with(Fx.with(
                Fx.meta("integration.s3"),
                "aisdlc-aliases", "s3, object storage, presigned url"),
                "aisdlc-artifacts", "software.amazon.awssdk:s3, com.acme:carrier-client:2"),
                "aisdlc-requires", "security.secrets, resilience.timeouts"),
                "aisdlc-when-files", "**/*S3*.java"),
                "aisdlc-when-code", "S3Client"),
                "aisdlc-owner", "team-orders"),
                "aisdlc-sample", "true"), Fx.BODY + "\n## References\n- references/example.md\n");
        Fx.write(k.resolve("integration-s3/references/example.md"), "An example.\n");

        MicroskillParser.Parsed p = MicroskillParser.parse(file);
        assertThat(p.problems()).isEmpty();
        assertThat(p.usable()).isTrue();
        Microskill s = p.skill();
        assertThat(s.id()).isEqualTo("integration.s3");
        assertThat(s.name()).isEqualTo("integration-s3");
        assertThat(s.description()).isEqualTo("Works with integration.s3 in a Spring Boot service.");
        assertThat(s.kind()).isEqualTo("integration");
        assertThat(s.aliases()).containsExactly("s3", "object storage", "presigned url");
        assertThat(s.artifacts()).containsExactly(new Microskill.Artifact("software.amazon.awssdk", "s3", null),
                new Microskill.Artifact("com.acme", "carrier-client", 2));
        assertThat(s.artifacts().get(1)).hasToString("com.acme:carrier-client:2");
        assertThat(s.requires()).containsExactly("security.secrets", "resilience.timeouts");
        assertThat(s.whenOperations()).isFalse();
        assertThat(s.whenFiles()).containsExactly("**/*S3*.java");
        assertThat(s.whenCode()).containsExactly("S3Client");
        assertThat(s.owner()).isEqualTo("team-orders");
        assertThat(s.sample()).isTrue();
        assertThat(s.section("use-when")).isEqualTo("The service calls the system.");
        assertThat(s.section("questions")).isEqualTo("- What does the service do when the system is down?");
        assertThat(s.section("references")).isEqualTo("- references/example.md");
        assertThat(s.must()).containsExactly(new Microskill.Rule("M1", "Use the approved client."),
                new Microskill.Rule("M2", "Set a timeout on every call."));
        assertThat(s.checks()).containsExactly(new Microskill.Check("M1", "The code uses the approved client."),
                new Microskill.Check("M2", "Each call has a timeout."));
        assertThat(s.references()).containsExactly("references/example.md");
        assertThat(s.folder()).isEqualTo(k.resolve("integration-s3").toAbsolutePath().normalize());
        assertThat(s.skillMd()).isEqualTo(file.toAbsolutePath().normalize());
        assertThat(s.sha256()).hasSize(64);
    }

    @Test
    void listsMayBeYamlListsAndOperationsAnyIsTrue(@TempDir Path tmp) {
        Path file = tmp.resolve("knowledge/security-endpoint-auth/SKILL.md");
        Fx.write(file, """
                ---
                name: security-endpoint-auth
                description: Secure an API endpoint.
                metadata:
                  aisdlc-id: security.endpoint-auth
                  aisdlc-kind: practice
                  aisdlc-when-operations: any
                  aisdlc-when-files: ["**/*Controller.java", "**/SecurityConfig.java"]
                  aisdlc-when-code: "@RestController, @RequestMapping, SecurityFilterChain"
                ---
                """ + Fx.BODY);
        MicroskillParser.Parsed p = MicroskillParser.parse(file);
        assertThat(p.problems()).isEmpty();
        assertThat(p.skill().whenOperations()).isTrue();
        assertThat(p.skill().whenFiles()).containsExactly("**/*Controller.java", "**/SecurityConfig.java");
        assertThat(p.skill().whenCode()).containsExactly("@RestController", "@RequestMapping", "SecurityFilterChain");
        assertThat(p.skill().owner()).isNull();
        assertThat(p.skill().sample()).isFalse();
    }

    @Test
    void aDescriptionWithAColonStillReads(@TempDir Path tmp) {
        Path file = tmp.resolve("knowledge/integration-amq/SKILL.md");
        Fx.write(file, "---\nname: integration-amq\ndescription: Use it when: the service sends to AMQ\nmetadata:\n"
                + "  aisdlc-id: integration.amq\n  aisdlc-kind: integration\n---\n" + Fx.BODY);
        MicroskillParser.Parsed p = MicroskillParser.parse(file);
        assertThat(p.problems()).isEmpty();
        assertThat(p.skill().description()).isEqualTo("Use it when: the service sends to AMQ");
        assertThat(p.skill().id()).isEqualTo("integration.amq");
    }

    @Test
    void aMissingOrBadFileNeverThrows(@TempDir Path tmp) {
        MicroskillParser.Parsed missing = MicroskillParser.parse(tmp.resolve("knowledge/a-b/SKILL.md"));
        assertThat(codes(missing)).containsExactly(KnowledgeCodes.SECTION);
        assertThat(missing.usable()).isFalse();

        Path file = tmp.resolve("knowledge/a-b/SKILL.md");
        Fx.write(file, "no front matter at all\n");
        MicroskillParser.Parsed bad = MicroskillParser.parse(file);
        assertThat(codes(bad)).contains(KnowledgeCodes.SECTION, KnowledgeCodes.ID);
        assertThat(bad.skill().id()).isNull();
    }

    @Test
    void aMissingSectionIsAStructureProblem(@TempDir Path tmp) {
        Path file = Fx.skill(tmp, "resilience.timeouts", Fx.meta("resilience.timeouts"),
                Fx.BODY.replace("## How\nUse the client library with its default settings.\n\n", ""));
        MicroskillParser.Parsed p = MicroskillParser.parse(file);
        assertThat(codes(p)).containsExactly(KnowledgeCodes.SECTION);
        assertThat(p.problems().get(0).message()).contains("'## How'");
        assertThat(p.usable()).isFalse();
    }

    @Test
    void aMisnamedRepeatedOrEmptySectionIsAStructureProblem(@TempDir Path tmp) {
        Path misnamed = Fx.skill(tmp.resolve("a"), "resilience.timeouts", Fx.meta("resilience.timeouts"),
                Fx.BODY.replace("## How", "## Approach"));
        assertThat(MicroskillParser.parse(misnamed).problems()).extracting(Problem::message)
                .anyMatch(m -> m.contains("'## Approach' is not one of the fixed sections"))
                .anyMatch(m -> m.contains("no '## How'"));

        Path twice = Fx.skill(tmp.resolve("b"), "resilience.timeouts", Fx.meta("resilience.timeouts"),
                Fx.BODY + "\n## How\nMore.\n");
        assertThat(MicroskillParser.parse(twice).problems()).extracting(Problem::message).containsExactly("'## How' appears twice");

        Path empty = Fx.skill(tmp.resolve("c"), "resilience.timeouts", Fx.meta("resilience.timeouts"),
                Fx.BODY.replace("Use the client library with its default settings.\n", ""));
        assertThat(MicroskillParser.parse(empty).problems()).extracting(Problem::message).containsExactly("'## How' is empty");
    }

    @Test
    void headingsIgnoreCaseAndHyphensAndCodeFencesHideHeadings(@TempDir Path tmp) {
        String body = Fx.BODY.replace("## Use when", "## Use-When").replace("## How\n", "## HOW\n```\n## Not a heading\n```\n");
        Path file = Fx.skill(tmp, "resilience.timeouts", Fx.meta("resilience.timeouts"), body);
        MicroskillParser.Parsed p = MicroskillParser.parse(file);
        assertThat(p.problems()).isEmpty();
        assertThat(p.skill().section("how")).startsWith("```\n## Not a heading\n```");
    }

    @Test
    void everyMustRuleNeedsACheckLine(@TempDir Path tmp) {
        Path file = Fx.skill(tmp.resolve("a"), "resilience.timeouts", Fx.meta("resilience.timeouts"),
                Fx.BODY.replace("M2: Each call has a timeout.\n", ""));
        MicroskillParser.Parsed p = MicroskillParser.parse(file);
        assertThat(codes(p)).containsExactly(KnowledgeCodes.MUST_CHECK);
        assertThat(p.problems().get(0).message()).startsWith("M2 has no check line");

        Path extra = Fx.skill(tmp.resolve("b"), "resilience.timeouts", Fx.meta("resilience.timeouts"),
                Fx.BODY + "M3: Nothing to check.\n");
        assertThat(MicroskillParser.parse(extra).problems()).extracting(Problem::message)
                .containsExactly("the check line 'M3:' names no rule under '## Must'");
    }

    @Test
    void rulesAreNumberedInOrderAndMayRunOverTwoLines(@TempDir Path tmp) {
        Path file = Fx.skill(tmp.resolve("a"), "resilience.timeouts", Fx.meta("resilience.timeouts"),
                Fx.BODY.replace("M2. Set a timeout on every call.", "M2. Set a timeout\n    on every call.")
                        .replace("## Must\n", "## Must\nThe rules:\n\n"));
        MicroskillParser.Parsed p = MicroskillParser.parse(file);
        assertThat(p.problems()).isEmpty();
        assertThat(p.skill().must().get(1)).isEqualTo(new Microskill.Rule("M2", "Set a timeout on every call."));

        Path gap = Fx.skill(tmp.resolve("b"), "resilience.timeouts", Fx.meta("resilience.timeouts"),
                Fx.BODY.replace("M2. ", "M3. ").replace("M2: ", "M3: "));
        assertThat(MicroskillParser.parse(gap).problems()).extracting(Problem::message)
                .containsExactly("the rules under '## Must' must be numbered M1, M2, ... in order; found M1, M3");

        Path none = Fx.skill(tmp.resolve("c"), "resilience.timeouts", Fx.meta("resilience.timeouts"),
                Fx.BODY.replace("M1. Use the approved client.\nM2. Set a timeout on every call.", "Use the client.")
                        .replace("M1: The code uses the approved client.\nM2: Each call has a timeout.", "Look at it."));
        assertThat(codes(MicroskillParser.parse(none))).containsExactly(KnowledgeCodes.SECTION);
    }

    @Test
    void theIdTheNameAndTheFolderMustAgree(@TempDir Path tmp) {
        Path badForm = Fx.skill(tmp.resolve("a"), "Integration.S3", Fx.meta("Integration.S3"), Fx.BODY);
        assertThat(codes(MicroskillParser.parse(badForm))).containsExactly(KnowledgeCodes.ID);

        Path noDot = tmp.resolve("b/knowledge/s3/SKILL.md");
        Fx.write(noDot, Fx.md("s3"));
        assertThat(MicroskillParser.parse(noDot).problems()).extracting(Problem::message)
                .anyMatch(m -> m.contains("is not of the form <domain>.<topic>"));

        Path wrongFolder = tmp.resolve("c/knowledge/s3-client/SKILL.md");
        Fx.write(wrongFolder, Fx.md("integration.s3"));
        MicroskillParser.Parsed p = MicroskillParser.parse(wrongFolder);
        assertThat(codes(p)).containsExactly(KnowledgeCodes.ID);
        assertThat(p.problems()).extracting(Problem::message)
                .containsExactly("folder 's3-client' must be the ID with a hyphen for the dot: 'integration-s3'");

        Path wrongName = tmp.resolve("d/knowledge/integration-s3/SKILL.md");
        Fx.write(wrongName, Fx.md("integration.s3").replace("name: integration-s3", "name: s3"));
        assertThat(MicroskillParser.parse(wrongName).problems()).extracting(Problem::message)
                .containsExactly("name 's3' must be the ID with a hyphen for the dot: 'integration-s3'");

        Path noId = tmp.resolve("e/knowledge/integration-s3/SKILL.md");
        Fx.write(noId, Fx.md("integration.s3", Fx.with(Fx.meta("integration.s3"), "aisdlc-id", null), Fx.BODY));
        assertThat(MicroskillParser.parse(noId).problems()).extracting(Problem::message).containsExactly("metadata has no aisdlc-id");
    }

    @Test
    void frontMatterValuesAreChecked(@TempDir Path tmp) {
        Path file = Fx.skill(tmp, "integration.s3", Fx.with(Fx.with(Fx.with(Fx.with(Fx.meta("integration.s3"),
                "aisdlc-kind", "library"),
                "aisdlc-when-operations", "some"),
                "aisdlc-artifacts", "software.amazon.awssdk, com.acme:client:two"),
                "aisdlc-alias", "s3"), Fx.BODY);
        MicroskillParser.Parsed p = MicroskillParser.parse(file);
        assertThat(codes(p)).containsExactly(KnowledgeCodes.SECTION);
        assertThat(p.problems()).extracting(Problem::message)
                .anyMatch(m -> m.contains("metadata key 'aisdlc-alias' is not known"))
                .anyMatch(m -> m.contains("aisdlc-kind 'library'"))
                .anyMatch(m -> m.contains("aisdlc-when-operations 'some'"))
                .anyMatch(m -> m.contains("artifact 'software.amazon.awssdk'"))
                .anyMatch(m -> m.contains("artifact 'com.acme:client:two'"));
        assertThat(p.skill().artifacts()).isEmpty();
    }

    @Test
    void hooksAndMcpServersInTheFrontMatterAreASafetyProblem(@TempDir Path tmp) {
        Path file = tmp.resolve("knowledge/integration-s3/SKILL.md");
        Fx.write(file, Fx.md("integration.s3").replace("metadata:\n", "hooks:\n  start: run.ps1\nmetadata:\n"));
        MicroskillParser.Parsed p = MicroskillParser.parse(file);
        assertThat(codes(p)).containsExactly(KnowledgeCodes.SCRIPT);
        assertThat(p.usable()).isFalse();
    }

    @Test
    void sizeCapsAreQualityProblemsAndLeaveTheSkillUsable(@TempDir Path tmp) {
        Path useWhen = Fx.skill(tmp.resolve("a"), "resilience.timeouts", Fx.meta("resilience.timeouts"),
                Fx.BODY.replace("The service calls the system.", "One.\nTwo.\nThree.\nFour."));
        MicroskillParser.Parsed p = MicroskillParser.parse(useWhen);
        assertThat(codes(p)).containsExactly(KnowledgeCodes.SIZE);
        assertThat(p.usable()).isTrue();

        Path questions = Fx.skill(tmp.resolve("b"), "resilience.timeouts", Fx.meta("resilience.timeouts"),
                Fx.BODY.replace("- What does the service do when the system is down?", "- Q?\n".repeat(9).strip()));
        assertThat(MicroskillParser.parse(questions).problems()).extracting(Problem::message)
                .containsExactly("'## Questions' has 9 lines; at most 8");

        StringBuilder rules = new StringBuilder();
        StringBuilder checks = new StringBuilder();
        for (int i = 1; i <= 13; i++) {
            rules.append("M").append(i).append(". Rule ").append(i).append(".\n");
            checks.append("M").append(i).append(": Check ").append(i).append(".\n");
        }
        Path must = Fx.skill(tmp.resolve("c"), "resilience.timeouts", Fx.meta("resilience.timeouts"),
                Fx.BODY.replace("M1. Use the approved client.\nM2. Set a timeout on every call.\n", rules.toString())
                        .replace("M1: The code uses the approved client.\nM2: Each call has a timeout.\n", checks.toString()));
        assertThat(MicroskillParser.parse(must).problems()).extracting(Problem::message)
                .containsExactly("'## Must' has 13 rules; at most 12");

        Path longFile = Fx.skill(tmp.resolve("d"), "resilience.timeouts", Fx.meta("resilience.timeouts"),
                Fx.BODY.replace("Use the client library with its default settings.\n", "Text.\n\n".repeat(40)));
        assertThat(MicroskillParser.parse(longFile).problems()).extracting(Problem::code).containsExactly(KnowledgeCodes.SIZE);
    }

    @Test
    void anEverydayAliasIsAQualityProblem(@TempDir Path tmp) {
        Path file = Fx.skill(tmp, "integration.s3", Fx.with(Fx.meta("integration.s3"), "aisdlc-aliases",
                "s3, object storage, bucket, Tokens"), Fx.BODY);
        MicroskillParser.Parsed p = MicroskillParser.parse(file);
        assertThat(p.problems()).extracting(Problem::code).containsOnly(KnowledgeCodes.ALIAS);
        assertThat(p.problems()).extracting(Problem::message)
                .anyMatch(m -> m.startsWith("alias 'bucket' is one everyday word"))
                .anyMatch(m -> m.startsWith("alias 'Tokens' is one everyday word"))
                .hasSize(2);
        assertThat(p.usable()).isTrue();
    }

    @Test
    void theHashIgnoresLineEnds(@TempDir Path tmp) {
        Path lf = tmp.resolve("a/knowledge/integration-s3/SKILL.md");
        Path crlf = tmp.resolve("b/knowledge/integration-s3/SKILL.md");
        Fx.write(lf, Fx.md("integration.s3"));
        Fx.write(crlf, Fx.md("integration.s3").replace("\n", "\r\n"));
        assertThat(MicroskillParser.parse(crlf).skill().sha256()).isEqualTo(MicroskillParser.parse(lf).skill().sha256());
        assertThat(MicroskillParser.parse(crlf).problems()).isEmpty();
    }

    /** A comma inside braces is a part of the pattern, in a list and in one text. */
    @Test
    void aPatternWithBracesStaysWhole() {
        JsonNode n = Json.parse("{ \"a\": [\"src/{main,test}/**\", \"x, y\"], \"b\": \"*.yaml, src/{main,test}/**,z\" }");
        assertThat(MicroskillParser.list(n, "a")).containsExactly("src/{main,test}/**", "x", "y");
        assertThat(MicroskillParser.list(n, "b")).containsExactly("*.yaml", "src/{main,test}/**", "z");
    }
}
