package aisdlc.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class HtmlReaderTest {

    private static final String PAGE = """
            <!DOCTYPE html>
            <html><head><title>Page title</title><style>h1 { color: red }</style></head>
            <body>
            <header><h1>Site banner</h1></header>
            <nav><a href="/">Home</a></nav>
            <p>Before the first heading &amp; more.</p>
            <H1 class="x">Interface <b>agreement</b></H1>
            <p>The OMS sends <code>ordStatus</code>.</p>
            <ul><li>One</li><li>Two</li></ul>
            <h2 id="fields">Fields</h2>
            <table>
              <caption>Field list</caption>
              <thead><tr><th>Field</th><th>Rule</th></tr></thead>
              <tbody>
                <tr><td>orderId</td><td>copy a | b</td></tr>
                <tr><td>status</td></tr>
              </tbody>
            </table>
            <p>After the table.</p>
            <h4>Not a chunk</h4>
            <h3>Codes</h3>
            <pre>if (x) {
                return 1;
            }</pre>
            <script>document.write("<h2>fake</h2>")</script>
            <!-- <h2>commented</h2> -->
            <footer>Copyright</footer>
            </body></html>
            """;

    @Test
    void headingsOneToThreeSplitAndTextBeforeThemIsThePreamble() {
        Doc doc = HtmlReader.parse(PAGE);
        assertThat(TestSupport.chunkIds(doc)).containsExactly("preamble", "interface-agreement", "fields", "codes");
        List<Doc.Heading> headings = doc.blocks().stream().filter(b -> b instanceof Doc.Heading).map(b -> (Doc.Heading) b).toList();
        assertThat(headings).extracting(Doc.Heading::level).containsExactly(1, 2, 3);
        assertThat(((Doc.Paragraph) doc.blocks().get(0)).plain()).isEqualTo("Before the first heading & more.");
        String all = String.join("\n", TestSupport.chunkTexts(doc));
        assertThat(all).doesNotContain("Site banner").doesNotContain("Home").doesNotContain("Page title")
                .doesNotContain("fake").doesNotContain("commented").doesNotContain("Copyright").doesNotContain("color");
    }

    @Test
    void textBetweenHeadingsBecomesParagraphsAndListItems() {
        Doc doc = HtmlReader.parse(PAGE);
        String chunk = TestSupport.chunkTexts(doc).get(1);
        assertThat(chunk).startsWith("## Interface agreement\n\nThe OMS sends ordStatus.\n\n- One\n- Two\n")
                .contains("### Fields").contains("After the table.").contains("Not a chunk").contains("#### Codes");
    }

    @Test
    void aSimpleTableBecomesATableInPlace() {
        Doc doc = HtmlReader.parse(PAGE);
        int at = 0;
        while (!(doc.blocks().get(at) instanceof Doc.Table)) {
            at++;
        }
        assertThat(((Doc.Paragraph) doc.blocks().get(at - 1)).plain()).isEqualTo("Field list");
        assertThat(((Doc.Paragraph) doc.blocks().get(at + 1)).plain()).isEqualTo("After the table.");
        Doc.Table t = (Doc.Table) doc.blocks().get(at);
        assertThat(t.rows()).hasSize(3);
        assertThat(t.rows().get(0)).extracting(Doc.Cell::plain).containsExactly("Field", "Rule");
        assertThat(t.rows().get(1)).extracting(Doc.Cell::plain).containsExactly("orderId", "copy a | b");
        assertThat(t.rows().get(1).get(1).markdown()).isEqualTo("copy a \\| b");
        assertThat(t.rows().get(2)).extracting(Doc.Cell::plain).containsExactly("status", "");
        Manifest.ChunkEntry fields = SourceFiles.build(doc, List.of()).chunks().get(2);
        assertThat(fields.tables.get(0).rows).extracting(r -> r.key).containsExactly("orderId", "status");
    }

    @Test
    void preIsKeptAsFencedCode() {
        Doc doc = HtmlReader.parse(PAGE);
        String codes = TestSupport.chunkTexts(doc).get(3);
        assertThat(codes).contains("```\nif (x) {\n    return 1;\n}\n```");
    }

    @Test
    void aHeadLeftOpenEndsAtTheBody() {
        Doc doc = HtmlReader.parse("<html><head><title>T</title><BODY><h1>Real</h1><p>text</p></body>");
        assertThat(TestSupport.chunkIds(doc)).containsExactly("real");
        Doc noBody = HtmlReader.parse("<head><title>T</title><h2>Kept</h2><p>text</p>");
        assertThat(TestSupport.chunkIds(noBody)).containsExactly("preamble", "kept");
    }

    @Test
    void aNestedTableIsReadAsText() {
        Doc doc = HtmlReader.parse("<h1>T</h1><table><tr><td>outer<table><tr><td>inner</td></tr></table></td></tr></table>");
        assertThat(doc.blocks()).noneMatch(b -> b instanceof Doc.Table);
        assertThat(String.join("\n", TestSupport.chunkTexts(doc))).contains("outer").contains("inner");
    }
}
