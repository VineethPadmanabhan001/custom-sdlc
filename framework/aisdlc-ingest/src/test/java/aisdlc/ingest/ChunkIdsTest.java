package aisdlc.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ChunkIdsTest {

    @Test
    void numbersAreDroppedAndTextIsSlugged() {
        assertThat(ChunkIds.slug("5.2 Status derivation")).isEqualTo("status-derivation");
        assertThat(ChunkIds.slug("6. Final API mapping")).isEqualTo("final-api-mapping");
        assertThat(ChunkIds.slug("10) Rollout & risks!")).isEqualTo("rollout-risks");
        assertThat(ChunkIds.slug("Übersicht der Schnittstellen")).isEqualTo("ubersicht-der-schnittstellen");
        assertThat(ChunkIds.slug("2026 plan")).isEqualTo("2026-plan");
        assertThat(ChunkIds.slug("***")).isEqualTo("section");
    }

    @Test
    void idsAreCappedAtSixtyCharactersWithoutATrailingHyphen() {
        String id = ChunkIds.slug("1 " + "word ".repeat(30));
        assertThat(id.length()).isLessThanOrEqualTo(60);
        assertThat(id).doesNotEndWith("-").matches("[a-z0-9-]+");
        assertThat(ChunkIds.isValid(id)).isTrue();
        assertThat(ChunkIds.isValid("Bad_ID")).isFalse();
    }

    @Test
    void duplicatesTakeTheParentPrefixThenANumber() {
        assertThat(ChunkIds.unique("notes", "beta", Set.of())).isEqualTo("notes");
        assertThat(ChunkIds.unique("notes", "beta", Set.of("notes"))).isEqualTo("beta-notes");
        assertThat(ChunkIds.unique("notes", null, Set.of("notes"))).isEqualTo("notes-2");
        assertThat(ChunkIds.unique("notes", "beta", Set.of("notes", "beta-notes"))).isEqualTo("beta-notes-2");
        String longBase = "a".repeat(58);
        assertThat(ChunkIds.unique(longBase, "parent", Set.of(longBase)).length()).isLessThanOrEqualTo(60);
    }

    @Test
    void matcherKeepsIdsByHashThenHeading() {
        Manifest.ChunkEntry a = old("alpha", "1. Alpha", 1, "h1");
        Manifest.ChunkEntry b = old("beta", "2. Beta", 1, "h2");
        Manifest.ChunkEntry c = old("gone", "3. Gone", 1, "h3");
        List<ChunkMatcher.Candidate> now = List.of(
                new ChunkMatcher.Candidate("beta", "1. Beta", 1, -1, "h2"),       // moved and renumbered: same content
                new ChunkMatcher.Candidate("alpha", "2. Alpha", 1, -1, "h1-new"), // edited
                new ChunkMatcher.Candidate("fresh", "3. Fresh", 1, -1, "h9"));
        ChunkMatcher.Result r = ChunkMatcher.match(now, List.of(a, b, c));
        assertThat(r.ids()).containsExactly("beta", "alpha", "fresh");
        assertThat(r.statuses()).containsExactly("unchanged", "changed", "new");
        assertThat(r.removed()).containsExactly("gone");
    }

    private static Manifest.ChunkEntry old(String id, String heading, int level, String sha) {
        Manifest.ChunkEntry e = new Manifest.ChunkEntry();
        e.id = id;
        e.heading = heading;
        e.level = level;
        e.sha256 = sha;
        return e;
    }
}
