package aisdlc.ingest;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Gives each chunk of a new export its ID and status (DD-12). Chunks match the previous manifest by content hash
 * first (the ID is kept, status unchanged), then by heading text (the ID is kept, status changed). A chunk left over is
 * new and gets an ID from its heading; an old chunk left over is removed.
 */
final class ChunkMatcher {

    /** What the matcher needs to know about a new chunk. */
    record Candidate(String idBase, String heading, int level, int parent, String sha256) {
    }

    /** IDs and statuses in the order of the candidates, and the IDs of the removed chunks. */
    record Result(List<String> ids, List<String> statuses, List<String> removed) {
    }

    private ChunkMatcher() {
    }

    static Result match(List<Candidate> chunks, List<Manifest.ChunkEntry> old) {
        int n = chunks.size();
        String[] ids = new String[n];
        String[] statuses = new String[n];
        boolean[] used = new boolean[old.size()];

        // 1. the same content: the same chunk, wherever it moved
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < old.size(); j++) {
                if (!used[j] && old.get(j).sha256 != null && old.get(j).sha256.equals(chunks.get(i).sha256())) {
                    ids[i] = old.get(j).id;
                    statuses[i] = Manifest.UNCHANGED;
                    used[j] = true;
                    break;
                }
            }
        }
        // 2. the same heading text (numbers ignored), preferring the same level
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 0; i < n; i++) {
                if (ids[i] != null) {
                    continue;
                }
                Candidate c = chunks.get(i);
                for (int j = 0; j < old.size(); j++) {
                    Manifest.ChunkEntry o = old.get(j);
                    boolean sameHeading = c.idBase().equals(o.id) || c.idBase().equals(ChunkIds.slug(o.heading));
                    if (!used[j] && sameHeading && (pass == 1 || o.level == c.level())) {
                        ids[i] = o.id;
                        statuses[i] = Manifest.CHANGED;
                        used[j] = true;
                        break;
                    }
                }
            }
        }
        // 3. what is left is new
        Set<String> taken = new HashSet<>();
        for (String id : ids) {
            if (id != null) {
                taken.add(id);
            }
        }
        for (int i = 0; i < n; i++) {
            if (ids[i] == null) {
                Candidate c = chunks.get(i);
                String parentId = c.parent() >= 0 ? ids[c.parent()] : null;
                ids[i] = ChunkIds.unique(c.idBase(), parentId, taken);
                statuses[i] = Manifest.NEW;
                taken.add(ids[i]);
            }
        }
        List<String> removed = new ArrayList<>();
        for (int j = 0; j < old.size(); j++) {
            if (!used[j]) {
                removed.add(old.get(j).id);
            }
        }
        return new Result(List.of(ids), List.of(statuses), removed);
    }
}
