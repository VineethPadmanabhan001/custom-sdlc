package aisdlc.ingest;

import java.util.List;

/**
 * A Word document reduced to what ingest needs: a flat list of blocks (headings, paragraphs, list items, tables) and
 * the images found in them. Block text keeps a plain form (for IDs, keys and hashes) and a Markdown form.
 *
 * <p>Image links inside Markdown text use the placeholder {@link #IMAGE_ROOT} as the folder; the renderer replaces it
 * with the right relative path for the file it writes.
 */
public record Doc(List<Block> blocks, List<Image> images) {

    /** Placeholder for the images folder inside Markdown text. */
    public static final String IMAGE_ROOT = "@IMG@";

    /** One picture. {@code number} counts from 1 in order of first appearance; the same picture used twice is one image. */
    public record Image(int number, String ext, byte[] data, String sha256, String alt) {
        public String fileName() {
            return number + "." + ext;
        }
    }

    /** A table cell: its plain text and its Markdown text (pipes escaped). */
    public record Cell(String plain, String markdown) {
    }

    /** A block of the body. Images are image numbers; comments are Word comments anchored in the block. */
    public sealed interface Block permits Heading, Paragraph, ListItem, Table {
        List<Integer> images();

        List<String> comments();
    }

    /** Level 0 is the document title; levels 1 to 9 are Heading 1 to Heading 9. */
    public record Heading(int level, String text, List<Integer> images, List<String> comments) implements Block {
    }

    public record Paragraph(String plain, String markdown, List<Integer> images, List<String> comments) implements Block {
    }

    /** A list item; {@code depth} counts from 0; {@code number} is the item's number in an ordered list. */
    public record ListItem(int depth, boolean ordered, int number, String plain, String markdown, List<Integer> images,
                           List<String> comments) implements Block {
    }

    /** Rows of cells; the first row is the header. Every row has the same number of cells. */
    public record Table(List<List<Cell>> rows, List<Integer> images, List<String> comments) implements Block {
    }
}
