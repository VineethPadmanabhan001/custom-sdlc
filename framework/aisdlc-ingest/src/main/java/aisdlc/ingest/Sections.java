package aisdlc.ingest;

import java.util.ArrayList;
import java.util.List;

/**
 * Splits the blocks of a document into chunks: one per heading of level 1 to 3, holding the blocks up to the next
 * heading of the same or a higher level (so a chunk includes its sub-sections), plus a preamble for whatever comes
 * before the first such heading (the title, a front table).
 */
final class Sections {

    /**
     * One chunk. {@code start} to {@code end} (exclusive) is the chunk's text; {@code start} to {@code ownEnd} is what
     * the chunk owns itself: its tables and images are those before its first sub-heading. {@code parent} is the index
     * of the enclosing section in the list, or -1.
     */
    record Section(String idBase, String heading, int level, int start, int end, int ownEnd, int parent) {
    }

    private Sections() {
    }

    static boolean isChunkHeading(Doc.Block b) {
        return b instanceof Doc.Heading h && h.level() >= 1 && h.level() <= 3;
    }

    static List<Section> split(List<Doc.Block> blocks) {
        List<Integer> heads = new ArrayList<>();
        for (int i = 0; i < blocks.size(); i++) {
            if (isChunkHeading(blocks.get(i))) {
                heads.add(i);
            }
        }
        List<Section> out = new ArrayList<>();
        int firstHead = heads.isEmpty() ? blocks.size() : heads.get(0);
        if (firstHead > 0) {
            String title = "Preamble";
            if (blocks.get(0) instanceof Doc.Heading h && h.level() == 0) {
                title = h.text();
            }
            out.add(new Section(ChunkIds.PREAMBLE, title, 0, 0, firstHead, firstHead, -1));
        }
        int offset = out.size();
        for (int k = 0; k < heads.size(); k++) {
            int i = heads.get(k);
            Doc.Heading h = (Doc.Heading) blocks.get(i);
            int end = blocks.size();
            for (int m = k + 1; m < heads.size(); m++) {
                if (((Doc.Heading) blocks.get(heads.get(m))).level() <= h.level()) {
                    end = heads.get(m);
                    break;
                }
            }
            int ownEnd = k + 1 < heads.size() ? heads.get(k + 1) : blocks.size();
            int parent = -1;
            for (int m = k - 1; m >= 0; m--) {
                if (((Doc.Heading) blocks.get(heads.get(m))).level() < h.level()) {
                    parent = m + offset;
                    break;
                }
            }
            out.add(new Section(ChunkIds.slug(h.text()), h.text(), h.level(), i, end, ownEnd, parent));
        }
        return out;
    }
}
