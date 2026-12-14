package aisdlc.ingest;

import aisdlc.core.AisdlcException;
import aisdlc.core.Ids;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.apache.poi.sl.usermodel.Placeholder;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFGroupShape;
import org.apache.poi.xslf.usermodel.XSLFNotes;
import org.apache.poi.xslf.usermodel.XSLFPictureData;
import org.apache.poi.xslf.usermodel.XSLFPictureShape;
import org.apache.poi.xslf.usermodel.XSLFShape;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTable;
import org.apache.poi.xslf.usermodel.XSLFTableCell;
import org.apache.poi.xslf.usermodel.XSLFTableRow;
import org.apache.poi.xslf.usermodel.XSLFTextParagraph;
import org.apache.poi.xslf.usermodel.XSLFTextShape;
import org.openxmlformats.schemas.presentationml.x2006.main.CTPicture;

/**
 * Reads a PowerPoint deck ({@code .pptx}) into a {@link Doc} (O-104): one chunk per slide, under a level-1 heading
 * {@code Slide <n>: <title>} (or {@code Slide <n>} when the slide has no title). Then, in the order of the slide's
 * shapes (groups opened), a paragraph per text paragraph (the title left out), each table as a table, and each picture
 * as an image link; last, when the slide has notes, a paragraph {@code Notes:} and the notes' paragraphs. Pictures are
 * numbered in order of first appearance, the same picture used twice is one image, and the slide's heading lists them.
 * The slide number, date, header and footer placeholders are left out.
 */
public final class SlidesReader {

    private static final Set<Placeholder> TITLES = Set.of(Placeholder.TITLE, Placeholder.CENTERED_TITLE,
            Placeholder.VERTICAL_TEXT_TITLE);
    private static final Set<Placeholder> LEFT_OUT = Set.of(Placeholder.SLIDE_NUMBER, Placeholder.DATETIME,
            Placeholder.FOOTER, Placeholder.HEADER, Placeholder.SLIDE_IMAGE);
    private static final Map<String, String> EXTENSIONS = Map.of("image/png", "png", "image/jpeg", "jpg",
            "image/jpg", "jpg", "image/gif", "gif", "image/bmp", "bmp", "image/tiff", "tiff", "image/x-emf", "emf",
            "image/x-wmf", "wmf", "image/svg+xml", "svg");

    private final List<Doc.Block> blocks = new ArrayList<>();
    private final List<Doc.Image> images = new ArrayList<>();
    private final Map<String, Integer> imageBySha = new HashMap<>();

    private SlidesReader() {
    }

    /** Reads the file; exit 2 when it is not an OOXML deck. */
    public static Doc read(Path file) {
        String kind = DocxReader.sniff(file);
        if (!kind.startsWith("OOXML")) {
            throw AisdlcException.usage(file.getFileName() + " is not an OOXML .pptx (" + kind
                    + "); open it in PowerPoint, save it as .pptx and add it again");
        }
        try (InputStream in = Files.newInputStream(file); XMLSlideShow show = new XMLSlideShow(in)) {
            SlidesReader r = new SlidesReader();
            int n = 0;
            for (XSLFSlide slide : show.getSlides()) {
                r.slide(++n, slide);
            }
            return new Doc(List.copyOf(r.blocks), List.copyOf(r.images));
        } catch (IOException | RuntimeException e) {
            throw AisdlcException.usage("cannot read " + file.getFileName() + " as a PowerPoint deck: " + e.getMessage());
        }
    }

    private void slide(int n, XSLFSlide slide) {
        List<XSLFShape> shapes = new ArrayList<>();
        flatten(slide.getShapes(), shapes);
        XSLFTextShape titleShape = null;
        for (XSLFShape s : shapes) {
            if (s instanceof XSLFTextShape t && is(TITLES, t.getPlaceholder())
                    && !Blocks.clean(t.getText()).isEmpty()) {
                titleShape = t;
                break;
            }
        }
        String title = titleShape == null ? "" : Blocks.clean(titleShape.getText());
        List<Doc.Block> body = new ArrayList<>();
        List<Integer> pictures = new ArrayList<>();
        for (XSLFShape s : shapes) {
            if (s == titleShape) {
                continue;
            }
            if (s instanceof XSLFTable t) {
                Doc.Table table = table(t);
                if (table != null) {
                    body.add(table);
                }
            } else if (s instanceof XSLFPictureShape p) {
                Doc.Image img = register(p);
                if (img != null) {
                    if (!pictures.contains(img.number())) {
                        pictures.add(img.number());
                    }
                    String link = "![" + img.alt() + "](" + Doc.IMAGE_ROOT + "/" + img.fileName() + ")";
                    body.add(new Doc.Paragraph(img.alt(), link, List.of(img.number()), List.of()));
                }
            } else if (s instanceof XSLFTextShape t && !is(LEFT_OUT, t.getPlaceholder())) {
                paragraphs(t, body);
            }
        }
        XSLFNotes notes = slide.getNotes();
        if (notes != null) {
            List<Doc.Block> said = new ArrayList<>();
            for (XSLFShape s : notes.getShapes()) {
                if (s instanceof XSLFTextShape t && t.getPlaceholder() == Placeholder.BODY) {
                    paragraphs(t, said);
                }
            }
            if (!said.isEmpty()) {
                body.add(Blocks.paragraph("Notes:", "Notes:"));
                body.addAll(said);
            }
        }
        String heading = "Slide " + n + (title.isEmpty() ? "" : ": " + title);
        blocks.add(new Doc.Heading(1, heading, List.copyOf(pictures), List.of()));
        blocks.addAll(body);
    }

    /** True when the shape is a placeholder of one of the types (a shape that is no placeholder has none). */
    private static boolean is(Set<Placeholder> types, Placeholder p) {
        return p != null && types.contains(p);
    }

    private static void flatten(List<XSLFShape> shapes, List<XSLFShape> out) {
        for (XSLFShape s : shapes) {
            if (s instanceof XSLFGroupShape g) {
                flatten(g.getShapes(), out);
            } else {
                out.add(s);
            }
        }
    }

    private static void paragraphs(XSLFTextShape shape, List<Doc.Block> out) {
        for (XSLFTextParagraph p : shape.getTextParagraphs()) {
            String text = Blocks.clean(p.getText());
            if (!text.isEmpty()) {
                out.add(Blocks.paragraph(text, text));
            }
        }
    }

    private static Doc.Table table(XSLFTable t) {
        List<List<String>> rows = new ArrayList<>();
        for (XSLFTableRow row : t.getRows()) {
            List<String> cells = new ArrayList<>();
            for (XSLFTableCell cell : row.getCells()) {
                cells.add(Blocks.clean(cell.getText()));
            }
            if (cells.stream().anyMatch(c -> !c.isEmpty())) {
                rows.add(cells);
            }
        }
        return Blocks.table(rows);
    }

    private Doc.Image register(XSLFPictureShape picture) {
        XSLFPictureData data = picture.getPictureData();
        if (data == null || data.getData() == null) {
            return null;
        }
        byte[] bytes = data.getData();
        String sha = Ids.sha256(bytes);
        Integer known = imageBySha.get(sha);
        if (known != null) {
            return images.get(known - 1);
        }
        Doc.Image image = new Doc.Image(images.size() + 1, extension(data), bytes, sha, alt(picture));
        images.add(image);
        imageBySha.put(sha, image.number());
        return image;
    }

    /** The file extension the picture's content type names, else POI's suggestion, else {@code bin}. */
    static String extension(XSLFPictureData data) {
        String type = data.getContentType() == null ? "" : data.getContentType().toLowerCase(Locale.ROOT).strip();
        String known = EXTENSIONS.get(type);
        if (known != null) {
            return known;
        }
        String sub = type.contains("/") ? type.substring(type.indexOf('/') + 1) : "";
        sub = sub.replaceFirst("^x-", "").replaceAll("[+;].*$", "").replaceAll("[^a-z0-9]", "");
        if (!sub.isEmpty()) {
            return sub;
        }
        String suggested = data.suggestFileExtension();
        return suggested == null || suggested.isBlank() ? "bin" : suggested.toLowerCase(Locale.ROOT);
    }

    /** The picture's alt text (its description), or "image". */
    private static String alt(XSLFPictureShape picture) {
        String raw = "";
        if (picture.getXmlObject() instanceof CTPicture ct && ct.getNvPicPr() != null && ct.getNvPicPr().getCNvPr() != null
                && ct.getNvPicPr().getCNvPr().getDescr() != null) {
            raw = ct.getNvPicPr().getCNvPr().getDescr();
        }
        String alt = raw.replaceAll("[\\[\\]\\r\\n]+", " ").strip();
        return alt.isEmpty() ? "image" : alt;
    }
}
