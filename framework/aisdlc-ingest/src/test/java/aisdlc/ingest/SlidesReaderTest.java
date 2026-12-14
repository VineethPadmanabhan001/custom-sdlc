package aisdlc.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.Ids;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.apache.poi.sl.usermodel.PictureData;
import org.apache.poi.sl.usermodel.Placeholder;
import org.apache.poi.xslf.usermodel.SlideLayout;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFNotes;
import org.apache.poi.xslf.usermodel.XSLFPictureData;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFSlideLayout;
import org.apache.poi.xslf.usermodel.XSLFTable;
import org.apache.poi.xslf.usermodel.XSLFTableRow;
import org.apache.poi.xslf.usermodel.XSLFTextBox;
import org.apache.poi.xslf.usermodel.XSLFTextShape;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SlidesReaderTest {

    static final byte[] RED = TestSupport.png(0xFF0000);
    static final byte[] BLUE = TestSupport.png(0x0000FF);

    @TempDir
    Path dir;

    /** Three slides: a titled one with bullets, a table, a picture and notes; an untitled one; one reusing the picture. */
    static Path deck(Path file) throws IOException {
        return TestSupport.pptx(file, show -> {
            XSLFSlideLayout layout = show.getSlideMasters().get(0).getLayout(SlideLayout.TITLE_AND_CONTENT);
            XSLFSlide one = show.createSlide(layout);
            one.getPlaceholder(0).setText("Order flow");
            XSLFTextShape body = one.getPlaceholder(1);
            body.clearText();
            body.addNewTextParagraph().addNewTextRun().setText("The client calls the API");
            body.addNewTextParagraph().addNewTextRun().setText("The API reads the OMS");
            XSLFTable table = one.createTable();
            row(table, "Step", "System");
            row(table, "1", "OMS");
            XSLFPictureData red = show.addPicture(RED, PictureData.PictureType.PNG);
            one.createPicture(red);
            XSLFNotes notes = show.getNotesSlide(one);
            for (XSLFTextShape s : notes.getPlaceholders()) {
                if (s.getTextType() == Placeholder.BODY) {
                    s.setText("Say the OMS is slow.");
                }
            }

            XSLFSlide two = show.createSlide();
            XSLFTextBox box = two.createTextBox();
            box.setText("No title here");
            two.createPicture(show.addPicture(BLUE, PictureData.PictureType.PNG));

            XSLFSlide three = show.createSlide(layout);
            three.getPlaceholder(0).setText("Order flow");
            three.getPlaceholder(1).setText("Again");
            three.createPicture(show.addPicture(RED, PictureData.PictureType.PNG));
        });
    }

    private static void row(XSLFTable table, String... cells) {
        XSLFTableRow r = table.addRow();
        for (String c : cells) {
            r.addCell().setText(c);
        }
    }

    @Test
    void oneChunkPerSlideWithItsNumberAndTitle() throws IOException {
        Doc doc = SlidesReader.read(deck(dir.resolve("deck.pptx")));
        List<String> headings = doc.blocks().stream().filter(b -> b instanceof Doc.Heading).map(b -> ((Doc.Heading) b).text()).toList();
        assertThat(headings).containsExactly("Slide 1: Order flow", "Slide 2", "Slide 3: Order flow");
        assertThat(TestSupport.chunkIds(doc)).containsExactly("slide-1-order-flow", "slide-2", "slide-3-order-flow");
    }

    @Test
    void textTableAndNotesInOrderAndTheTitleLeftOut() throws IOException {
        Doc doc = SlidesReader.read(deck(dir.resolve("deck.pptx")));
        String first = TestSupport.chunkTexts(doc).get(0);
        assertThat(first).isEqualTo("## Slide 1: Order flow\n\nThe client calls the API\n\nThe API reads the OMS\n\n"
                + "| Step | System |\n|---|---|\n| 1 | OMS |\n\n![image](../images/1.png)\n\nNotes:\n\nSay the OMS is slow.\n");
        assertThat(TestSupport.chunkTexts(doc).get(1)).isEqualTo("## Slide 2\n\nNo title here\n\n![image](../images/2.png)\n");
        assertThat(TestSupport.chunkTexts(doc).get(2)).doesNotContain("Notes:");
        Manifest.TableEntry t = SourceFiles.build(doc, List.of()).chunks().get(0).tables.get(0);
        assertThat(t.rows).extracting(r -> r.key).containsExactly("1");
    }

    @Test
    void picturesAreImagesNumberedOnceAndOwnedByTheirFirstSlide() throws IOException {
        Doc doc = SlidesReader.read(deck(dir.resolve("deck.pptx")));
        assertThat(doc.images()).hasSize(2);
        Doc.Image red = doc.images().get(0);
        assertThat(red.fileName()).isEqualTo("1.png");
        assertThat(red.sha256()).isEqualTo(Ids.sha256(RED));
        assertThat(doc.images().get(1).sha256()).isEqualTo(Ids.sha256(BLUE));
        assertThat(((Doc.Heading) doc.blocks().get(0)).images()).containsExactly(1);
        List<Manifest.ImageEntry> images = SourceFiles.build(doc, List.of()).images();
        assertThat(images).extracting(i -> i.chunk).containsExactly("slide-1-order-flow", "slide-2");
        assertThat(images).allSatisfy(i -> assertThat(i.needsDescription).isTrue());
        assertThat(TestSupport.chunkTexts(doc).get(2)).contains("![image](../images/1.png)");
    }
}
