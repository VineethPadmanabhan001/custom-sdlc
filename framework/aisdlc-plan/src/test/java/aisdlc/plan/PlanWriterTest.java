package aisdlc.plan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PlanWriterTest {

    @TempDir
    Path tmp;

    /** The lines that differ, as (index, before, after); fails when the line counts differ by more than {@code grew}. */
    private static List<String> diff(String before, String after, int grew) {
        String[] a = before.split("\n", -1);
        String[] b = after.split("\n", -1);
        assertThat(b.length - a.length).isEqualTo(grew);
        List<String> out = new ArrayList<>();
        if (grew == 0) {
            for (int i = 0; i < a.length; i++) {
                if (!a[i].equals(b[i])) {
                    out.add(i + ": " + a[i] + " -> " + b[i]);
                }
            }
        }
        return out;
    }

    @Test
    void tickChangesOnlyTheBox() {
        String ticked = PlanWriter.tick(Fixtures.PLAN, "P1-T2", true);
        assertThat(diff(Fixtures.PLAN, ticked, 0)).hasSize(1).first().asString().contains("- [ ] P1-T2").contains("- [x] P1-T2");
        assertThat(ticked.replace("- [x] P1-T2", "- [ ] P1-T2")).isEqualTo(Fixtures.PLAN);
        // Again: nothing changes. And back.
        assertThat(PlanWriter.tick(ticked, "P1-T2", true)).isEqualTo(ticked);
        assertThat(PlanWriter.tick(ticked, "P1-T2", false)).isEqualTo(Fixtures.PLAN);
    }

    @Test
    void tickOfAnUnknownTaskIsRefused() {
        assertThatThrownBy(() -> PlanWriter.tick(Fixtures.PLAN, "P9-T9", true)).isInstanceOf(AisdlcException.class)
                .hasMessageContaining("P9-T9");
    }

    @Test
    void finishedByIsAddedAfterTheLastKeyLineAndThenReplaced() {
        String once = PlanWriter.finishedBy(Fixtures.PLAN, "P1-T2", "aisdlc:builder");
        assertThat(once).contains("  - Tests: OrderStatusContractTest, StatusDerivationTest#shippedAndDelivered\n  - Finished by: aisdlc:builder\n\n### P2");
        assertThat(diff(Fixtures.PLAN, once, 1)).isEmpty();
        assertThat(once.replace("  - Finished by: aisdlc:builder\n", "")).isEqualTo(Fixtures.PLAN);
        assertThat(PlanDoc.parse(once).task("P1-T2").orElseThrow().finishedBy()).isEqualTo("aisdlc:builder");

        String twice = PlanWriter.finishedBy(once, "P1-T2", "aisdlc:builder-opus");
        assertThat(diff(once, twice, 0)).hasSize(1);
        assertThat(PlanDoc.parse(twice).task("P1-T2").orElseThrow().finishedBy()).isEqualTo("aisdlc:builder-opus");
        // The other tasks are untouched.
        assertThat(PlanDoc.parse(twice).task("P1-T1").orElseThrow().finishedBy()).isEmpty();
    }

    @Test
    void finishedByOnTheLastTaskOfTheFileSection() {
        String s = PlanWriter.finishedBy(Fixtures.PLAN, "P2-T1", "developer");
        assertThat(s).contains("  - Tests: OrderListContractTest\n  - Finished by: developer\n\n## Deviations");
    }

    @Test
    void firstRevisionReplacesNone() {
        RevisionEntry e = new RevisionEntry("REV-001", "2026-12-13", "late-answer", "Answer GQ-009 differs", "jar (GQ-009)",
                List.of("P2-T2"), List.of(), List.of());
        String s = PlanWriter.appendRevision(Fixtures.PLAN, e);
        assertThat(s).endsWith("## Revision log\n\n### REV-001: 2026-12-13 late-answer\n\n- Reason: Answer GQ-009 differs\n"
                + "- Asked by: jar (GQ-009)\n- Added: P2-T2\n- Changed: none\n- Superseded: none\n");
        assertThat(s).doesNotContain("None.\n");
        // Nothing above the log moved.
        String head = Fixtures.PLAN.substring(0, Fixtures.PLAN.indexOf("None.\n"));
        assertThat(s).startsWith(head);
    }

    @Test
    void laterRevisionsAreAppended() {
        String one = PlanWriter.appendRevision(Fixtures.PLAN, new RevisionEntry("REV-001", "2026-12-13", "comments", "a", "developer",
                List.of(), List.of("P1-T2"), List.of()));
        String two = PlanWriter.appendRevision(one, new RevisionEntry("REV-002", "2026-12-14", "split", "b\nc", "developer (P1-T2)",
                List.of("P1-T3", "P1-T4"), List.of(), List.of("P1-T2")));
        assertThat(two).startsWith(one);
        assertThat(two).endsWith("\n\n### REV-002: 2026-12-14 split\n\n- Reason: b c\n- Asked by: developer (P1-T2)\n"
                + "- Added: P1-T3, P1-T4\n- Changed: none\n- Superseded: P1-T2\n");
        PlanDoc doc = PlanDoc.parse(two);
        assertThat(doc.revisionLog()).extracting(PlanDoc.LogEntry::id).containsExactly("REV-001", "REV-002");
        assertThat(doc.revisionLog().get(1).added()).containsExactly("P1-T3", "P1-T4");
    }

    @Test
    void revisionWithoutTheSectionOrWithoutAFinalNewline() {
        String noLog = Fixtures.PLAN.substring(0, Fixtures.PLAN.indexOf("## Revision log"));
        RevisionEntry e = new RevisionEntry("REV-001", "2026-12-13", "comments", "r", "developer", List.of(), List.of(), List.of());
        String s = PlanWriter.appendRevision(noLog, e);
        assertThat(s).startsWith(noLog.stripTrailing()).contains("\n## Revision log\n\n### REV-001: 2026-12-13 comments");
        assertThat(PlanDoc.parse(s).revisionLog()).hasSize(1);

        String noEnd = Fixtures.PLAN.stripTrailing();
        String t = PlanWriter.appendRevision(noEnd, e);
        assertThat(t).doesNotEndWith("\n");
        assertThat(PlanDoc.parse(t).revisionLog()).hasSize(1);
    }

    @Test
    void entryFromTheState() {
        FeatureState.Revision r = new FeatureState.Revision();
        r.id = "REV-003";
        r.kind = "late-answer";
        r.reason = "Answer differs";
        r.by = "jar";
        r.question = "GQ-007";
        r.at = "2026-12-13T10:00:00Z";
        r.added = List.of("P2-T2");
        RevisionEntry e = RevisionEntry.from(r, null);
        assertThat(e.date()).isEqualTo("2026-12-13");
        assertThat(e.askedBy()).isEqualTo("jar (GQ-007)");
        assertThat(e.lines()).contains("- Added: P2-T2", "### REV-003: 2026-12-13 late-answer");
    }

    @Test
    void crlfFilesKeepTheirLineEndings() {
        String crlf = Fixtures.PLAN.replace("\n", "\r\n");
        String ticked = PlanWriter.tick(crlf, "P1-T2", true);
        assertThat(ticked.replace("[x] P1-T2", "[ ] P1-T2")).isEqualTo(crlf);

        String finished = PlanWriter.finishedBy(crlf, "P1-T2", "aisdlc:builder");
        assertThat(finished).contains("  - Finished by: aisdlc:builder\r\n");
        assertThat(finished.replace("  - Finished by: aisdlc:builder\r\n", "")).isEqualTo(crlf);
        String again = PlanWriter.finishedBy(finished, "P1-T2", "developer");
        assertThat(again).contains("  - Finished by: developer\r\n");

        String logged = PlanWriter.appendRevision(crlf, new RevisionEntry("REV-001", "2026-12-13", "comments", "r", "developer",
                List.of(), List.of(), List.of()));
        assertThat(logged.replace("\r\n", "")).doesNotContain("\n").doesNotContain("\r");
        assertThat(logged).contains("- Superseded: none\r\n");
        assertThat(PlanDoc.parse(logged).revisionLog()).hasSize(1);
    }

    @Test
    void aByteOrderMarkSurvives() throws Exception {
        Path file = tmp.resolve("plan.md");
        Files.write(file, ("﻿" + Fixtures.PLAN).getBytes(StandardCharsets.UTF_8));
        assertThat(new PlanWriter(file).tick("P1-T1", true)).isTrue();
        byte[] bytes = Files.readAllBytes(file);
        assertThat(bytes[0]).isEqualTo((byte) 0xEF);
        assertThat(new String(bytes, StandardCharsets.UTF_8)).startsWith("﻿# Plan: order-status").contains("- [x] P1-T1");
    }

    @Test
    void theFileRoundTripChangesOnlyWhatWasAsked() throws Exception {
        Path file = tmp.resolve("plan.md");
        Files.write(file, Fixtures.PLAN.getBytes(StandardCharsets.UTF_8));
        PlanWriter w = new PlanWriter(file);

        assertThat(w.tick("P1-T1", true)).isTrue();
        assertThat(w.tick("P1-T1", true)).as("already ticked").isFalse();
        assertThat(w.finishedBy("P1-T1", "aisdlc:builder")).isTrue();
        assertThat(w.appendRevision(new RevisionEntry("REV-001", "2026-12-13", "comments", "r", "developer", List.of(), List.of(),
                List.of()))).isTrue();

        String after = Files.readString(file);
        String expected = Fixtures.PLAN.replace("- [ ] P1-T1:", "- [x] P1-T1:")
                .replace("  - Files: pom.xml, src/test/**\n  - Requirements: none\n  - Relies on: none\n  - Tests: none\n",
                        "  - Files: pom.xml, src/test/**\n  - Requirements: none\n  - Relies on: none\n  - Tests: none\n"
                                + "  - Finished by: aisdlc:builder\n")
                .replace("None.\n", "### REV-001: 2026-12-13 comments\n\n- Reason: r\n- Asked by: developer\n- Added: none\n"
                        + "- Changed: none\n- Superseded: none\n");
        assertThat(after).isEqualTo(expected);
        assertThat(Files.list(tmp).count()).as("no temp file left").isEqualTo(1);

        // The jar's own result still passes check plan.
        assertThat(PlanCheck.check(after, Fixtures.inputs()).failures()).isEmpty();
    }
}
