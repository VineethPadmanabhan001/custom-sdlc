package aisdlc.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class MarkdownReaderTest {

    private static final String SAMPLE = String.join("\n",
            "---",
            "title: Interface agreement",
            "owner: team-x",
            "---",
            "Agreed between the **OMS** team and the API team.",
            "",
            "# Scope",
            "The API reads orders. See [the design](https://example.com/design) and `GET /v1/orders`.",
            "Second line of the same paragraph.",
            "",
            "## Fields",
            "",
            "| Field | Type | Rule |",
            "|:---|---|--:|",
            "| orderId | string | copy `ordId` |",
            "| status | enum | map a \\| b |",
            "| short |",
            "",
            "### Error codes",
            "- 404: not found",
            "  - nested detail",
            "- 500: *server* error",
            "1. first",
            "2. second",
            "",
            "```java",
            "# not a heading",
            "| not | a table |",
            "```",
            "",
            "#### Fine print",
            "Kept in its parent chunk.",
            "",
            "# Open points ##",
            "> Is the carrier call in scope?",
            "");

    @Test
    void headingsSplitChunksAtLevelsOneToThreeWithAPreamble() {
        Doc doc = MarkdownReader.parse(SAMPLE);
        assertThat(TestSupport.chunkIds(doc)).containsExactly("preamble", "scope", "fields", "error-codes", "open-points");
        List<Doc.Heading> headings = doc.blocks().stream().filter(b -> b instanceof Doc.Heading).map(b -> (Doc.Heading) b).toList();
        assertThat(headings).extracting(Doc.Heading::level).containsExactly(1, 2, 3, 4, 1);
        assertThat(headings).extracting(Doc.Heading::text)
                .containsExactly("Scope", "Fields", "Error codes", "Fine print", "Open points");
    }

    @Test
    void frontMatterIsDroppedAndParagraphsKeepTheirMarkdown() {
        Doc doc = MarkdownReader.parse(SAMPLE);
        Doc.Paragraph first = (Doc.Paragraph) doc.blocks().get(0);
        assertThat(first.markdown()).isEqualTo("Agreed between the **OMS** team and the API team.");
        assertThat(first.plain()).isEqualTo("Agreed between the OMS team and the API team.");
        Doc.Paragraph scope = (Doc.Paragraph) doc.blocks().get(2);
        assertThat(scope.markdown()).isEqualTo("The API reads orders. See [the design](https://example.com/design) and "
                + "`GET /v1/orders`.\nSecond line of the same paragraph.");
        assertThat(scope.plain()).isEqualTo("The API reads orders. See the design and GET /v1/orders. Second line of the same paragraph.");
        assertThat(String.join("\n", TestSupport.chunkTexts(doc))).doesNotContain("owner: team-x");
    }

    @Test
    void pipeTablesBecomeTablesPaddedToTheHeader() {
        Doc doc = MarkdownReader.parse(SAMPLE);
        Doc.Table t = doc.blocks().stream().filter(b -> b instanceof Doc.Table).map(b -> (Doc.Table) b).findFirst().orElseThrow();
        assertThat(t.rows()).hasSize(4).allSatisfy(r -> assertThat(r).hasSize(3));
        assertThat(t.rows().get(0)).extracting(Doc.Cell::plain).containsExactly("Field", "Type", "Rule");
        assertThat(t.rows().get(1)).extracting(Doc.Cell::plain).containsExactly("orderId", "string", "copy ordId");
        assertThat(t.rows().get(1).get(2).markdown()).isEqualTo("copy `ordId`");
        assertThat(t.rows().get(2).get(2).plain()).isEqualTo("map a | b");
        assertThat(t.rows().get(2).get(2).markdown()).isEqualTo("map a \\| b");
        assertThat(t.rows().get(3)).extracting(Doc.Cell::plain).containsExactly("short", "", "");

        Manifest.ChunkEntry fields = SourceFiles.build(doc, List.of()).chunks().get(2);
        assertThat(fields.id).isEqualTo("fields");
        assertThat(fields.tables.get(0).rows).extracting(r -> r.key).containsExactly("orderId", "status", "short");
        assertThat(TestSupport.chunkTexts(doc).get(2)).contains("| Field | Type | Rule |\n|---|---|---|\n| orderId | string | copy `ordId` |\n"
                + "| status | enum | map a \\| b |");
    }

    @Test
    void fencedCodeIsKeptWholeAndListsStayLists() {
        Doc doc = MarkdownReader.parse(SAMPLE);
        Doc.Paragraph code = doc.blocks().stream().filter(b -> b instanceof Doc.Paragraph p && p.markdown().startsWith("```"))
                .map(b -> (Doc.Paragraph) b).findFirst().orElseThrow();
        assertThat(code.markdown()).isEqualTo("```java\n# not a heading\n| not | a table |\n```");
        assertThat(code.plain()).isEqualTo("# not a heading\n| not | a table |");

        List<Doc.ListItem> items = doc.blocks().stream().filter(b -> b instanceof Doc.ListItem).map(b -> (Doc.ListItem) b).toList();
        assertThat(items).extracting(Doc.ListItem::plain)
                .containsExactly("404: not found", "nested detail", "500: server error", "first", "second");
        assertThat(items).extracting(Doc.ListItem::depth).containsExactly(0, 1, 0, 0, 0);
        assertThat(items).extracting(Doc.ListItem::ordered).containsExactly(false, false, false, true, true);
        assertThat(items.get(4).number()).isEqualTo(2);
        assertThat(items.get(2).markdown()).isEqualTo("500: *server* error");

        String errors = TestSupport.chunkTexts(doc).get(3);
        assertThat(errors).startsWith("#### Error codes\n").contains("- 404: not found\n  - nested detail\n- 500: *server* error\n1. first\n2. second")
                .contains("##### Fine print").contains("```java\n# not a heading\n| not | a table |\n```");
    }

    @Test
    void closingHashesAndQuoteMarksAreTakenOffThePlainText() {
        Doc doc = MarkdownReader.parse(SAMPLE);
        Doc.Paragraph quote = (Doc.Paragraph) doc.blocks().get(doc.blocks().size() - 1);
        assertThat(quote.markdown()).isEqualTo("> Is the carrier call in scope?");
        assertThat(quote.plain()).isEqualTo("Is the carrier call in scope?");
    }

    @Test
    void plainTextKeepsIdentifiersAndArithmetic() {
        assertThat(MarkdownReader.plain("Use order_id and 2 * 3 * 4; __really__ ~~not~~ \\*literal\\*"))
                .isEqualTo("Use order_id and 2 * 3 * 4; really not *literal*");
        assertThat(MarkdownReader.plain("![Flow](images/flow.png) <https://example.com>")).isEqualTo("Flow https://example.com");
    }

    @Test
    void aHashWithoutASpaceIsTextAndAnUnclosedFenceRunsToTheEnd() {
        Doc doc = MarkdownReader.parse("#hashtag\n\n~~~\n# inside\n");
        assertThat(doc.blocks()).hasSize(2).allMatch(b -> b instanceof Doc.Paragraph);
        assertThat(((Doc.Paragraph) doc.blocks().get(1)).markdown()).isEqualTo("~~~\n# inside");
        assertThat(TestSupport.chunkIds(doc)).containsExactly("preamble");
    }

    @Test
    void windowsLineEndingsReadAsUnixOnes() {
        Doc doc = MarkdownReader.parse("\uFEFF# A\r\nline one\r\nline two\r\n\r\n| x | y |\r\n|---|---|\r\n| 1 | 2 |\r\n");
        assertThat(TestSupport.chunkIds(doc)).containsExactly("a");
        assertThat(((Doc.Paragraph) doc.blocks().get(1)).markdown()).isEqualTo("line one\nline two");
        assertThat(doc.blocks().get(2)).isInstanceOf(Doc.Table.class);
    }

    @Test
    void emptyTextGivesNoBlocks() {
        assertThat(MarkdownReader.parse("").blocks()).isEmpty();
        assertThat(MarkdownReader.parse("﻿\n\n  \n").blocks()).isEmpty();
    }
}
