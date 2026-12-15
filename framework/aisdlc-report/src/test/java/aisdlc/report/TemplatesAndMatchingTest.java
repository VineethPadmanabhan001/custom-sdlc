package aisdlc.report;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TemplatesAndMatchingTest {

    @TempDir
    Path tmp;

    private static Set<String> placeholders(String template) throws Exception {
        String text = Files.readString(Fx.PLATFORM.resolve("templates").resolve(template));
        Matcher m = Pattern.compile("\\{\\{\\s*([A-Za-z0-9_.-]+)\\s*}}").matcher(text);
        Set<String> out = new TreeSet<>();
        while (m.find()) {
            out.add(m.group(1));
        }
        return out;
    }

    @Test
    void theAuditReportTemplateUsesOnlyTheseNames() throws Exception {
        assertThat(placeholders("audit-report.md")).containsExactlyInAnyOrder("feature", "shortName", "branch", "base",
                "covers", "mode", "contractTests", "frameworkVersion", "teamKitCommit", "generatedAt", "tasks", "attempts",
                "overrides", "revisions", "assumptions", "deviations", "requirementMap", "review", "rework", "rebuilt",
                "knowledge"); // slice 2, DD-28: empty for a feature with no knowledge
    }

    @Test
    void thePrDescriptionTemplateUsesOnlyTheseNames() throws Exception {
        assertThat(placeholders("pr-description.md")).containsExactlyInAnyOrder("title", "covers", "aiAssisted",
                "agentTasks", "assumptions", "deviations", "contractTests", "changes", "redUntil", "stackRule",
                "knowledge", // slice 2, DD-28: empty for a feature with no knowledge
                "linked"); // slice 2, DD-30: empty for a feature with no linked feature
    }

    @Test
    void theFirstLineOfThePrTemplateIsTheTitle() throws Exception {
        assertThat(Files.readString(Fx.PLATFORM.resolve("templates/pr-description.md")).lines().findFirst().orElse(""))
                .isEqualTo("{{title}}");
    }

    @Test
    void everyPlaceholderIsFilledForEveryBranch() throws Exception {
        Fx f = Fx.full(tmp);
        for (String b : new String[] {Fx.PLAN_BRANCH, Fx.P1, Fx.P2}) {
            assertThat(new AuditReport(f.env()).render(Fx.FEATURE, b)).doesNotContain("{{");
            assertThat(new PrDescription(f.env()).render(Fx.FEATURE, b)).doesNotContain("{{");
        }
    }

    @Test
    void aTeamKitTemplateOverridesThePlatformOne() throws Exception {
        Fx f = Fx.full(tmp);
        Files.createDirectories(f.teamDir.resolve("templates"));
        Files.writeString(f.teamDir.resolve("templates/pr-description.md"), "Team title {{title}}\n\n{{stackRule}}\n");
        String text = new PrDescription(f.env()).render(Fx.FEATURE, Fx.P1);
        assertThat(text).startsWith("Team title P1:").contains("Target branch");
    }

    @Test
    void testSelectorsMatchClassesAndMethodsOfFullyQualifiedIds() {
        String id = "com.acme.OrderStatusContractTest#knownOrder";
        assertThat(RequirementMap.matches("OrderStatusContractTest", id)).isTrue();
        assertThat(RequirementMap.matches("com.acme.OrderStatusContractTest", id)).isTrue();
        assertThat(RequirementMap.matches("OrderStatusContractTest#knownOrder", id)).isTrue();
        assertThat(RequirementMap.matches("OrderStatusContractTest#other", id)).isFalse();
        assertThat(RequirementMap.matches("StatusContractTest", id)).isFalse();
        assertThat(RequirementMap.matches("Test", "com.acme.OrderStatusContractTest")).isFalse();
    }

    @Test
    void tablesEscapePipesAndLineBreaks() {
        assertThat(Md.cell("a|b\nc")).isEqualTo("a\\|b c");
        assertThat(Md.cell(null)).isEqualTo("-");
        assertThat(Md.cell("  ")).isEqualTo("-");
        assertThat(Md.table(java.util.List.of("A"), java.util.List.of())).isEqualTo("None.");
    }
}
