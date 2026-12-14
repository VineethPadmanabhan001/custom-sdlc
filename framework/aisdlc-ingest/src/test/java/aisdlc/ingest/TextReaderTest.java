package aisdlc.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class TextReaderTest {

    @Test
    void aShortTextIsOneChunkWithParagraphsAtBlankLines() {
        Doc doc = TextReader.parse("\nFirst line\nsecond line\n\n\nThird  paragraph\r\n", 200);
        assertThat(TestSupport.chunkIds(doc)).containsExactly("text");
        assertThat(doc.blocks()).hasSize(3);
        assertThat(((Doc.Heading) doc.blocks().get(0)).text()).isEqualTo("Text");
        Doc.Paragraph p = (Doc.Paragraph) doc.blocks().get(1);
        assertThat(p.markdown()).isEqualTo("First line\nsecond line");
        assertThat(p.plain()).isEqualTo("First line second line");
        assertThat(((Doc.Paragraph) doc.blocks().get(2)).plain()).isEqualTo("Third paragraph");
        assertThat(TestSupport.chunkTexts(doc).get(0)).isEqualTo("## Text\n\nFirst line\nsecond line\n\nThird  paragraph\n");
    }

    @Test
    void exactlyTheLimitIsStillOneChunk() {
        assertThat(TestSupport.chunkIds(TextReader.parse("a\nb\nc", 3))).containsExactly("text");
    }

    @Test
    void aLongerTextIsCutIntoPartsAtTheLastBlankLineWithinTheLimit() {
        // 4 paragraphs of 3 lines, a blank line between: 15 lines; limit 8
        List<String> lines = new ArrayList<>();
        for (int p = 1; p <= 4; p++) {
            for (int l = 1; l <= 3; l++) {
                lines.add("p" + p + " line " + l);
            }
            if (p < 4) {
                lines.add("");
            }
        }
        Doc doc = TextReader.parse(String.join("\n", lines), 8);
        assertThat(TestSupport.chunkIds(doc)).containsExactly("part-1", "part-2");
        List<String> texts = TestSupport.chunkTexts(doc);
        // the blank line after paragraph 2 is line 8 (index 7): the first part holds lines 1 to 7
        assertThat(texts.get(0)).isEqualTo("## Part 1\n\np1 line 1\np1 line 2\np1 line 3\n\np2 line 1\np2 line 2\np2 line 3\n");
        assertThat(texts.get(1)).startsWith("## Part 2\n\np3 line 1").endsWith("p4 line 3\n");
        assertThat(((Doc.Heading) doc.blocks().get(0)).level()).isEqualTo(1);
    }

    @Test
    void withNoBlankLineThePartIsCutAtTheLimit() {
        List<String> lines = new ArrayList<>();
        for (int i = 1; i <= 10; i++) {
            lines.add("line " + i);
        }
        Doc doc = TextReader.parse(String.join("\n", lines), 4);
        assertThat(TestSupport.chunkIds(doc)).containsExactly("part-1", "part-2", "part-3");
        assertThat(TestSupport.chunkTexts(doc).get(0)).isEqualTo("## Part 1\n\nline 1\nline 2\nline 3\nline 4\n");
        assertThat(TestSupport.chunkTexts(doc).get(2)).isEqualTo("## Part 3\n\nline 9\nline 10\n");
    }

    @Test
    void aBlankTextGivesNoBlocks() {
        assertThat(TextReader.parse("\n \n\t\n", 200).blocks()).isEmpty();
    }
}
