package aisdlc.engine;

import static aisdlc.engine.Support.assertExit;
import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.Clock;
import aisdlc.core.Locations;
import aisdlc.core.TextFiles;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** {@link ReviewComments} (slice 1c, 9.8; WP28): the exact text a comment appends, reading the comments back, refusals. */
class ReviewCommentsTest {

    @TempDir
    Path tmp;

    Clock.Manual clock;
    Engine engine;
    ReviewComments comments;
    Path featureDir;

    @BeforeEach
    void setUp() {
        clock = Clock.manual(Instant.parse("2026-12-13T10:00:00Z"));
        Path root = tmp.resolve("repo");
        engine = new Engine(root, Locations.of(null, null), clock, tmp.resolve("aisdlc.jar"));
        comments = new ReviewComments(engine);
        featureDir = root.resolve("docs/aisdlc/order-status");
        TextFiles.write(featureDir.resolve("plan.md"), DocBlocksTest.PLAN);
        TextFiles.write(featureDir.resolve("clarifications.md"), DocBlocksTest.CLARIFICATIONS);
    }

    String file(String name) {
        return TextFiles.read(featureDir.resolve("reviews").resolve(name));
    }

    @Test
    void aCommentAppendsExactlyTheSpecsText() {
        ReviewComments.Comment c = comments.add("order-status", "plan.md", "P1-T2", "Split this task.\r\nIt is too big: $x %PATH%\r\n\r\n");
        // the block's first 80 characters: its text runs to "- Relies on: D-001", 85 characters on one line
        String first = "### On P1-T2: P1-T2: Status of a known order - Files: src/main/java/**/status/** - Relies on:\n"
                + "- At: 2026-12-13T10:00:00Z\n"
                + "\n"
                + "Split this task.\nIt is too big: $x %PATH%\n";
        assertThat(file("plan.md")).isEqualTo(first);
        assertThat(c.anchor()).isEqualTo("P1-T2");
        assertThat(c.at()).isEqualTo("2026-12-13T10:00:00Z");
        assertThat(c.text()).isEqualTo("Split this task.\nIt is too big: $x %PATH%");
        assertThat(c.line()).isEqualTo(1);

        clock.advance(Duration.ofMinutes(5));
        ReviewComments.Comment d = comments.add("order-status", "plan", "deviations#1", "  Keep the header.");
        assertThat(file("plan.md")).isEqualTo(first + "\n"
                + "### On deviations#1: Deviation | Side | Handling | Tasks\n"
                + "- At: 2026-12-13T10:05:00Z\n"
                + "\n"
                + "  Keep the header.\n");
        assertThat(d.line()).isEqualTo(7);
    }

    @Test
    void theExcerptIsTheBlocksFirst80CharactersOnOneLine() {
        String longItem = "- FR-03: " + "very long requirement text ".repeat(6) + "\n  continued on a second line\n";
        TextFiles.write(featureDir.resolve("clarifications.md"), "## Requirements\n\n" + longItem);
        comments.add("order-status", "clarifications.md", "FR-03", "Too long.");
        String head = file("clarifications.md").lines().findFirst().orElseThrow();
        String excerpt = head.substring("### On FR-03: ".length());
        assertThat(excerpt).hasSizeLessThanOrEqualTo(80).startsWith("FR-03: very long requirement text very long")
                .doesNotContain("\n");
        assertThat(excerpt).isEqualTo(DocBlocks.excerpt("FR-03: " + "very long requirement text ".repeat(6)
                + "\ncontinued on a second line"));
    }

    @Test
    void aFileWrittenByHandIsKeptAndSeparated() {
        Path f = featureDir.resolve("reviews/clarifications.md");
        TextFiles.write(f, "My own notes, no newline at the end");
        comments.add("order-status", "clarifications", "C-001", "Who owns F-002?");
        assertThat(TextFiles.read(f)).isEqualTo("My own notes, no newline at the end\n\n"
                + "### On C-001: C-001: Findings recorded\n- At: 2026-12-13T10:00:00Z\n\nWho owns F-002?\n");
        TextFiles.write(f, "Notes\n\n");
        comments.add("order-status", "clarifications", "C-001", "Again.");
        assertThat(TextFiles.read(f)).startsWith("Notes\n\n### On C-001:");
    }

    @Test
    void commentsReadBackAndMatchTheirBlocks() {
        Path f = featureDir.resolve("reviews/clarifications.md");
        TextFiles.write(f, "Written by hand before any comment.\n\n");
        comments.add("order-status", "clarifications.md", "C-001", "First on C-001.");
        comments.add("order-status", "clarifications.md", "FR-02", "On FR-02.\n\nTwo paragraphs.");
        comments.add("order-status", "clarifications.md", "C-001", "Second on C-001.");
        // a block that is gone: comment by hand in the UI's form, on an anchor the document no longer has
        TextFiles.write(f, TextFiles.read(f) + "\n### On D-009: gone\n- At: 2026-12-13T09:00:00Z\n\nOld comment.\n");

        ReviewComments.Review r = comments.review("order-status", "clarifications.md");
        assertThat(r.document()).isEqualTo("clarifications.md");
        assertThat(r.blocks()).extracting(DocBlocks.Block::anchor).contains("C-001", "FR-02");
        assertThat(r.on("C-001")).extracting(ReviewComments.Comment::text).containsExactly("First on C-001.", "Second on C-001.");
        assertThat(r.on("FR-02")).singleElement().satisfies(c -> {
            assertThat(c.text()).isEqualTo("On FR-02.\n\nTwo paragraphs.");
            assertThat(c.excerpt()).isEqualTo("FR-02: An unknown order gives 404.");
            assertThat(c.at()).isEqualTo("2026-12-13T10:00:00Z");
        });
        assertThat(r.on("A-001")).isEmpty();
        assertThat(r.unmatched()).extracting(ReviewComments.Comment::anchor).containsExactly(null, "D-009");
        assertThat(r.unmatched().get(0).text()).isEqualTo("Written by hand before any comment.");
        assertThat(r.unmatched().get(0).line()).isEqualTo(1);
        assertThat(r.unmatched().get(1).text()).isEqualTo("Old comment.");
        assertThat(comments.read("order-status", "clarifications.md")).hasSize(5);
    }

    @Test
    void aFileWithNoCommentFormIsOneHandWrittenComment() {
        assertThat(ReviewComments.parse("")).isEmpty();
        assertThat(ReviewComments.parse("\n\n")).isEmpty();
        assertThat(ReviewComments.parse("Split the lookup.\n")).singleElement().satisfies(c -> {
            assertThat(c.anchor()).isNull();
            assertThat(c.text()).isEqualTo("Split the lookup.");
        });
        // a heading in the form without its At line is not a comment of the UI
        assertThat(ReviewComments.parse("### On P1: x\nno time\n")).singleElement().satisfies(c -> assertThat(c.anchor()).isNull());
        assertThat(comments.read("order-status", "plan.md")).as("no comments file yet").isEmpty();
        assertThat(comments.review("order-status", "plan.md").byAnchor()).isEmpty();
    }

    @Test
    void theEntryTextIsExact() {
        assertThat(ReviewComments.entry("P1-T2", "P1-T2: Status", "2026-12-13T10:00:00Z", "Split it."))
                .isEqualTo("### On P1-T2: P1-T2: Status\n- At: 2026-12-13T10:00:00Z\n\nSplit it.\n");
    }

    @Test
    void onlyTheTwoDocumentsAndRealBlocksTakeComments() {
        assertThat(ReviewComments.document("plan")).isEqualTo("plan.md");
        assertThat(ReviewComments.document("clarifications.md")).isEqualTo("clarifications.md");
        for (String bad : new String[] {"design.md", "../plan.md", "reviews/plan.md", "PLAN.md", "", "plan.md.md"}) {
            assertExit(2, () -> ReviewComments.document(bad));
        }
        assertExit(2, () -> ReviewComments.document(null));
        assertExit(2, () -> comments.add("order-status", "plan.md", "P9-T9", "x")).hasMessageContaining("no block 'P9-T9'");
        assertExit(2, () -> comments.add("order-status", "plan.md", "P1-T2", " \n ")).hasMessageContaining("empty");
        assertExit(2, () -> comments.add("order-status", "plan.md", "P1-T2", null));
        assertExit(2, () -> comments.add("../x", "plan.md", "P1-T2", "x"));
        assertExit(2, () -> comments.add("other-feature", "plan.md", "P1", "x")).hasMessageContaining("does not exist");
        assertThat(Files.exists(featureDir.resolve("reviews"))).as("nothing written").isFalse();
        assertThat(comments.commentsFile("order-status", "plan")).isEqualTo(featureDir.resolve("reviews/plan.md"));
        assertThat(comments.commentsFile("order-status", "clarifications.md"))
                .isEqualTo(featureDir.resolve("reviews/clarifications.md"));
        assertThat(comments.documentFile("order-status", "plan")).isEqualTo(featureDir.resolve("plan.md"));
    }
}
