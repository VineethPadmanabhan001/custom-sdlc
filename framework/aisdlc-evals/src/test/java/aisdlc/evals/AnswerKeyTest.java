package aisdlc.evals;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.AisdlcException;
import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AnswerKeyTest {

    private static final Set<String> CHUNKS = Set.of("preamble", "purpose-and-scope", "high-level-functional-requirements",
            "consumers-and-security", "api-flow", "integration-mappings", "oms-order-header", "status-derivation",
            "carrier-gateway-shipment", "payment-service-payment-summary", "final-api-mapping",
            "non-functional-requirements", "open-points");

    @Test
    void theShippedKeyHoldsSixteenIssuesAndFiveDeviations() {
        AnswerKey key = AnswerKey.load(Samples.KEY);
        assertThat(key.issues()).extracting(AnswerKey.Issue::id).containsExactly(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16);
        assertThat(key.deviations()).extracting(AnswerKey.Deviation::id).containsExactly("C1", "C2", "C3", "C4", "C5");
        assertThat(key.sample()).isEqualTo("sample-order-status");
    }

    @Test
    void everyIssueHasTitleCategoryChunksAndRules() {
        for (AnswerKey.Issue i : AnswerKey.load(Samples.KEY).issues()) {
            assertThat(i.title()).as("title " + i.id()).isNotBlank();
            assertThat(i.category()).as("category " + i.id()).isIn("Consistency", "Completeness", "Ambiguity", "Security", "NFR", "Scope");
            assertThat(i.chunks()).as("chunks " + i.id()).isNotEmpty().allMatch(CHUNKS::contains);
            assertThat(i.groups()).as("groups " + i.id()).isNotEmpty();
        }
    }

    @Test
    void titlesAndCategoriesAgreeWithTheHumanReadableKey() throws IOException {
        String md = TextFiles.read(Samples.SEEDED);
        Matcher m = Pattern.compile("(?m)^\\| (\\d+) \\| [^|]+ \\| ([^|]+) \\|").matcher(md);
        List<String> categories = new java.util.ArrayList<>();
        while (m.find()) {
            categories.add(m.group(1) + ":" + m.group(2).trim());
        }
        assertThat(categories).hasSize(16);
        List<String> fromKey = AnswerKey.load(Samples.KEY).issues().stream().map(i -> i.id() + ":" + i.category()).collect(Collectors.toList());
        assertThat(fromKey).isEqualTo(categories);
        assertThat(md).contains("| C1 |").contains("| C5 |");
    }

    @Test
    void termsMatchFromTheStartOfAWordWithFlexibleSeparators() {
        var p = AnswerKey.compile("time out", "t");
        assertThat(p.matcher("the Time-Out value").find()).isTrue();
        assertThat(p.matcher("a timeout").find()).isFalse();
        var t = AnswerKey.compile("timeout", "t");
        assertThat(t.matcher("Timeouts are agreed").find()).isTrue();
        assertThat(t.matcher("sometimeout").find()).isFalse();
        var cs = AnswerKey.compile("cs:RETURNED", "t");
        assertThat(cs.matcher("status RETURNED").find()).isTrue();
        assertThat(cs.matcher("it was returned").find()).isFalse();
        var re = AnswerKey.compile("re:\\bz\\b", "t");
        assertThat(re.matcher("a Z suffix").find()).isTrue();
    }

    @Test
    void curlyQuotesAreStraightenedBeforeMatching() {
        var p = AnswerKey.compile("carrier's name", "t");
        assertThat(p.matcher(AnswerKey.normalize("the carrier’s name")).find()).isTrue();
    }

    @Test
    void aMissingKeyAndBrokenKeysAreRefused(@TempDir Path dir) throws IOException {
        assertThatThrownBy(() -> AnswerKey.load(dir.resolve("none.yaml"))).isInstanceOf(AisdlcException.class)
                .hasMessageContaining("not found");
        assertThatThrownBy(() -> AnswerKey.parse(Json.parseYaml("issues: []\n"), "k")).isInstanceOf(AisdlcException.class)
                .hasMessageContaining("deviations");
        assertThatThrownBy(() -> AnswerKey.parse(Json.parseYaml("issues:\n  - {id: 1, title: t, category: c, match: []}\ndeviations: []\n"), "k"))
                .hasMessageContaining("no match rules");
        assertThatThrownBy(() -> AnswerKey.parse(Json.parseYaml("issues:\n  - {id: 1, title: t, category: c, match: [['re:(']]}\ndeviations: []\n"), "k"))
                .hasMessageContaining("bad term");
        assertThatThrownBy(() -> AnswerKey.parse(Json.parseYaml(
                "issues:\n  - {id: 1, title: t, category: c, match: [[a]]}\n  - {id: 1, title: t, category: c, match: [[a]]}\ndeviations: []\n"), "k"))
                .hasMessageContaining("repeated");
        Path file = dir.resolve("k.yaml");
        Files.writeString(file, "issues:\n  - {id: 1, title: t, category: c, match: [[a]]}\ndeviations:\n  - {id: C1, title: t, expect: []}\n");
        assertThatThrownBy(() -> AnswerKey.load(file)).hasMessageContaining("expects nothing");
    }
}
