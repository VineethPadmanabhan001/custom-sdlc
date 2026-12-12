package aisdlc.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DocxReaderTest {

    @TempDir
    Path dir;

    private Doc read(java.util.function.Consumer<XWPFDocument> build) throws IOException {
        Path file = dir.resolve("t.docx");
        try (XWPFDocument doc = new XWPFDocument(); var out = Files.newOutputStream(file)) {
            build.accept(doc);
            doc.write(out);
        }
        return DocxReader.read(file);
    }

    @Test
    void inlineFormattingBecomesMarkdownAndPlainTextStaysPlain() throws IOException {
        Doc doc = read(d -> {
            XWPFParagraph p = d.createParagraph();
            p.createRun().setText("Call ");
            XWPFRun code = p.createRun();
            code.setText("GET /x");
            code.setFontFamily("Consolas");
            p.createRun().setText(" now, ");
            XWPFRun bold = p.createRun();
            bold.setText("really");
            bold.setBold(true);
            p.createRun().setText(" and ");
            XWPFRun it = p.createRun();
            it.setText("softly ");
            it.setItalic(true);
            p.createRun().setText("please.");
        });
        Doc.Paragraph p = (Doc.Paragraph) doc.blocks().get(0);
        assertThat(p.plain()).isEqualTo("Call GET /x now, really and softly please.");
        assertThat(p.markdown()).isEqualTo("Call `GET /x` now, **really** and *softly* please.");
    }

    @Test
    void numberedAndNestedListsKeepTheirNumbersAndDepth() throws IOException {
        Doc doc = read(d -> {
            java.math.BigInteger abs = null;
            org.apache.poi.xwpf.usermodel.XWPFNumbering numbering = d.createNumbering();
            org.openxmlformats.schemas.wordprocessingml.x2006.main.CTAbstractNum a =
                    org.openxmlformats.schemas.wordprocessingml.x2006.main.CTAbstractNum.Factory.newInstance();
            a.setAbstractNumId(java.math.BigInteger.ZERO);
            a.addNewLvl().setIlvl(java.math.BigInteger.ZERO);
            a.getLvlArray(0).addNewNumFmt().setVal(org.openxmlformats.schemas.wordprocessingml.x2006.main.STNumberFormat.DECIMAL);
            a.addNewLvl().setIlvl(java.math.BigInteger.ONE);
            a.getLvlArray(1).addNewNumFmt().setVal(org.openxmlformats.schemas.wordprocessingml.x2006.main.STNumberFormat.BULLET);
            abs = numbering.addAbstractNum(new org.apache.poi.xwpf.usermodel.XWPFAbstractNum(a));
            java.math.BigInteger num = numbering.addNum(abs);
            for (String[] item : new String[][] {{"one", "0"}, {"nested", "1"}, {"two", "0"}}) {
                XWPFParagraph p = d.createParagraph();
                p.setNumID(num);
                p.setNumILvl(new java.math.BigInteger(item[1]));
                p.createRun().setText(item[0]);
            }
            d.createParagraph().createRun().setText("break");
            XWPFParagraph again = d.createParagraph();
            again.setNumID(num);
            again.setNumILvl(java.math.BigInteger.ZERO);
            again.createRun().setText("restart");
        });
        List<Doc.Block> b = doc.blocks();
        assertThat(((Doc.ListItem) b.get(0))).extracting(Doc.ListItem::number, Doc.ListItem::depth, Doc.ListItem::ordered)
                .containsExactly(1, 0, true);
        assertThat(((Doc.ListItem) b.get(1))).extracting(Doc.ListItem::depth, Doc.ListItem::ordered).containsExactly(1, false);
        assertThat(((Doc.ListItem) b.get(2)).number()).isEqualTo(2);
        assertThat(((Doc.ListItem) b.get(4)).number()).isEqualTo(1);
        String md = Markdown.render(b, "images");
        assertThat(md).contains("1. one\n  - nested\n2. two").contains("break").contains("1. restart");
    }

    @Test
    void tablesArePaddedAndPipesAreEscaped() throws IOException {
        Doc doc = read(d -> {
            var t = d.createTable(2, 3);
            t.getRow(0).getCell(0).setText("Key");
            t.getRow(0).getCell(1).setText("A|B");
            t.getRow(1).getCell(0).setText("k1");
            t.getRow(1).getCell(1).setText("x | y");
        });
        Doc.Table t = (Doc.Table) doc.blocks().get(0);
        assertThat(t.rows().get(1).get(1).plain()).isEqualTo("x | y");
        assertThat(t.rows().get(1).get(1).markdown()).isEqualTo("x \\| y");
        assertThat(t.rows().get(0)).hasSize(3);
        assertThat(Markdown.render(doc.blocks(), "images"))
                .isEqualTo("| Key | A\\|B |  |\n|---|---|---|\n| k1 | x \\| y |  |\n");
    }

    @Test
    void sniffNamesTheFormat() throws IOException {
        Path html = dir.resolve("a.doc");
        Files.writeString(html, "<html><body>x</body></html>");
        assertThat(DocxReader.sniff(html)).isEqualTo("Word HTML export");
        Files.write(html, new byte[] {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, 0, 0});
        assertThat(DocxReader.sniff(html)).contains("97-2003");
        Files.write(html, new byte[0]);
        assertThat(DocxReader.sniff(html)).isEqualTo("empty file");
        Files.writeString(html, "plain text");
        assertThat(DocxReader.sniff(html)).isEqualTo("unknown format");
    }
}
