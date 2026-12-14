package aisdlc.ingest;

import aisdlc.core.AisdlcException;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/**
 * The formats {@code input add} reads (D-076): which reader a file goes to, by its extension (case ignored), and the
 * refusal for every other file.
 */
public final class Readers {

    public static final String DOCX = "docx";
    public static final String MD = "md";
    public static final String TXT = "txt";
    public static final String HTML = "html";
    public static final String XLSX = "xlsx";
    public static final String PPTX = "pptx";
    /** The format of a page fetched from a URL ({@code InputService#addText}). */
    public static final String URL = "url";

    /** Every file format read, in the order the refusal names them. */
    public static final List<String> FILE_FORMATS = List.of(DOCX, XLSX, PPTX, MD, TXT, HTML);

    private Readers() {
    }

    /**
     * The format of a file by its extension: {@code docx}, {@code md} (also {@code .markdown}), {@code txt},
     * {@code html} (also {@code .htm}), {@code xlsx}, {@code pptx}; null for anything else.
     */
    public static String format(Path file) {
        Path name = file.getFileName();
        if (name == null) {
            return null;
        }
        String n = name.toString().toLowerCase(Locale.ROOT);
        int dot = n.lastIndexOf('.');
        if (dot < 0) {
            return null;
        }
        return switch (n.substring(dot + 1)) {
            case "docx" -> DOCX;
            case "md", "markdown" -> MD;
            case "txt" -> TXT;
            case "html", "htm" -> HTML;
            case "xlsx" -> XLSX;
            case "pptx" -> PPTX;
            default -> null;
        };
    }

    /** Reads the file with the reader of its format; exit 2 for a format not read or a file the reader refuses. */
    public static Doc read(Path file, InputSettings s) {
        String format = format(file);
        if (format == null) {
            throw AisdlcException.usage(refusal(file));
        }
        return switch (format) {
            case DOCX -> DocxReader.read(file);
            case MD -> MarkdownReader.read(file);
            case TXT -> TextReader.read(file, s.txtSplitLines());
            case HTML -> HtmlReader.read(file);
            case XLSX -> SheetReader.read(file);
            case PPTX -> SlidesReader.read(file);
            default -> throw AisdlcException.usage(refusal(file));
        };
    }

    /** What to do with a file of a format not read ({@code .doc}, {@code .xls}, {@code .ppt}, {@code .pdf} and the rest). */
    public static String refusal(Path file) {
        Path name = file.getFileName();
        return (name == null ? file.toString() : name.toString())
                + ": this format is not read; save it as .docx, .xlsx, .pptx, .md or .txt and add it again";
    }
}
