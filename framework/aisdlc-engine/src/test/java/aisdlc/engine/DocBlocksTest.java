package aisdlc.engine;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.engine.DocBlocks.Block;
import aisdlc.engine.DocBlocks.Kind;
import java.util.List;
import org.junit.jupiter.api.Test;

/** {@link DocBlocks} (slice 1c, 9.8; O-77; WP28): the blocks of a review document and their anchors. */
class DocBlocksTest {

    static final String CLARIFICATIONS = """
            # Clarifications: order-status

            Intro line one
            and line two.

            ## Clarifications

            ### C-001: Findings recorded
            - Findings: F-001, F-002
            - Decision: noted.

            ## Corrections to the design

            None.

            ## Deviations from the contract

            ### D-001: Field orderId; the contract has orderNumber
            - Owner: API designers
            - Side: design

            ## Assumptions

            ### A-001: Cancel window
            - Question: GQ-001
            - Stakes: high

            ## Deferred

            ### X-001: Search by date

            ## Requirements

            - FR-01: The status of a known order is returned. Changed by: C-001
            - FR-02: An unknown order gives 404.
            """;

    static final String PLAN = """
            # Plan: order-status

            ## Approach

            - Option A: one mapper class.
            - Chosen: A, because it is small.

            ```text
            # not a heading
            - not an item
            | not | a row |
            ```

            ## Phases

            ### P1: Contract tests and the order lookup

            - [ ] P1-T1: Generate the contract-test setup
              - Kind: contract-setup
              - Files: pom.xml, src/test/**
            - [x] P1-T2: Status of a known order
              - Files: src/main/java/**/status/**
              - Relies on: D-001
            * plain star item

            ### P2: Search

            1. P2-T1: Search orders
               - Tests: SearchTest

            ## Deviations

            | Deviation | Side | Handling | Tasks |
            |---|:---:|---|---|
            | D-001 | design | Build orderId | P1-T2 |

            ---

            ~~~
            open fence with no end
            """;

    static Block at(List<Block> blocks, String anchor) {
        return DocBlocks.find(blocks, anchor).orElseThrow(() -> new AssertionError("no block " + anchor + " in "
                + blocks.stream().map(Block::anchor).toList()));
    }

    @Test
    void clarificationsAnchorsAreTheItemIdsAndTheHeadingSlugsElsewhere() {
        List<Block> b = DocBlocks.parse(CLARIFICATIONS);
        assertThat(b).extracting(Block::anchor).containsExactly(
                "clarifications-order-status", "clarifications-order-status#1",
                "clarifications",
                "C-001", "c-001-findings-recorded#1", "c-001-findings-recorded#2",
                "corrections-to-the-design", "corrections-to-the-design#1",
                "deviations-from-the-contract",
                "D-001", "d-001-field-orderid-the-contract-has-ordernumber#1", "d-001-field-orderid-the-contract-has-ordernumber#2",
                "assumptions",
                "A-001", "a-001-cancel-window#1", "a-001-cancel-window#2",
                "deferred",
                "X-001",
                "requirements",
                "FR-01", "FR-02");
        Block c1 = at(b, "C-001");
        assertThat(c1.kind()).isEqualTo(Kind.HEADING);
        assertThat(c1.level()).isEqualTo(3);
        assertThat(c1.text()).isEqualTo("C-001: Findings recorded");
        assertThat(c1.raw()).isEqualTo("### C-001: Findings recorded");
        assertThat(c1.line()).isEqualTo(8);
        assertThat(c1.section()).isEqualTo("c-001-findings-recorded");
        Block findings = at(b, "c-001-findings-recorded#1");
        assertThat(findings.kind()).isEqualTo(Kind.LIST_ITEM);
        assertThat(findings.text()).isEqualTo("Findings: F-001, F-002");
        assertThat(findings.checked()).isNull();
        Block intro = at(b, "clarifications-order-status#1");
        assertThat(intro.kind()).isEqualTo(Kind.PARAGRAPH);
        assertThat(intro.text()).isEqualTo("Intro line one\nand line two.");
        assertThat(intro.line()).isEqualTo(3);
        assertThat(at(b, "FR-01").text()).isEqualTo("FR-01: The status of a known order is returned. Changed by: C-001");
        assertThat(at(b, "corrections-to-the-design#1").text()).isEqualTo("None.");
    }

    @Test
    void planTasksWithTheirKeysAreOneBlockAndTablesAndFencesAreBlocks() {
        List<Block> b = DocBlocks.parse(PLAN);
        assertThat(b).extracting(Block::anchor).containsExactly(
                "plan-order-status",
                "approach", "approach#1", "approach#2", "approach#3",
                "phases",
                "P1", "P1-T1", "P1-T2", "p1-contract-tests-and-the-order-lookup#3",
                "P2", "P2-T1",
                "deviations", "deviations#1", "D-001",
                "deviations#3");
        Block t1 = at(b, "P1-T1");
        assertThat(t1.kind()).isEqualTo(Kind.LIST_ITEM);
        assertThat(t1.checked()).isFalse();
        assertThat(t1.text()).isEqualTo("P1-T1: Generate the contract-test setup\n- Kind: contract-setup\n- Files: pom.xml, src/test/**");
        assertThat(t1.raw()).isEqualTo("- [ ] P1-T1: Generate the contract-test setup\n  - Kind: contract-setup\n  - Files: pom.xml, src/test/**");
        assertThat(at(b, "P1-T2").checked()).isTrue();
        assertThat(at(b, "P1-T2").text()).startsWith("P1-T2: Status of a known order\n- Files:").endsWith("- Relies on: D-001");
        assertThat(at(b, "p1-contract-tests-and-the-order-lookup#3").text()).isEqualTo("plain star item");
        assertThat(at(b, "P2-T1").text()).isEqualTo("P2-T1: Search orders\n- Tests: SearchTest");
        assertThat(at(b, "P1").text()).isEqualTo("P1: Contract tests and the order lookup");

        Block code = at(b, "approach#3");
        assertThat(code.kind()).isEqualTo(Kind.CODE);
        assertThat(code.text()).isEqualTo("# not a heading\n- not an item\n| not | a row |");
        assertThat(code.raw()).startsWith("```text\n").endsWith("\n```");

        Block header = at(b, "deviations#1");
        assertThat(header.kind()).isEqualTo(Kind.TABLE_ROW);
        assertThat(header.text()).isEqualTo("Deviation | Side | Handling | Tasks");
        Block row = at(b, "D-001");
        assertThat(row.kind()).isEqualTo(Kind.TABLE_ROW);
        assertThat(row.text()).isEqualTo("D-001 | design | Build orderId | P1-T2");
        assertThat(row.raw()).isEqualTo("| D-001 | design | Build orderId | P1-T2 |");
        assertThat(row.section()).isEqualTo("deviations");

        Block open = at(b, "deviations#3");
        assertThat(open.kind()).as("the thematic break is no block; the open fence runs to the end").isEqualTo(Kind.CODE);
        assertThat(open.text()).isEqualTo("open fence with no end");
    }

    @Test
    void everyIdFormIsAnAnchorAndOthersAreNot() {
        for (String id : List.of("C-001", "D-001", "A-001", "X-001", "FR-01", "P1", "P1-T2", "C-1234", "FR-7", "P12-T30")) {
            assertThat(DocBlocks.itemId(id + ": title")).as(id).isEqualTo(id);
            assertThat(DocBlocks.itemId(id)).as(id).isEqualTo(id);
            assertThat(DocBlocks.itemId("**" + id + "** bold")).as(id).isEqualTo(id);
        }
        for (String text : List.of("F-001: a finding", "GQ-001: a question", "Q-001", "C-01: too short", "P1-review", "P1x",
                "Owner: P1-T2", "c-001: lower case", "FR-: none", "Phase 1", "REV-001")) {
            assertThat(DocBlocks.itemId(text)).as(text).isNull();
        }
        assertThat(DocBlocks.itemId("P1-T2 | x")).isEqualTo("P1-T2");
    }

    @Test
    void anchorsAreUniqueEvenWhenIdsAndHeadingsRepeat() {
        List<Block> b = DocBlocks.parse("""
                before any heading

                ## Notes

                - FR-01: first
                - FR-01: again

                ## Notes

                text

                # Top

                under top
                """);
        assertThat(b).extracting(Block::anchor).containsExactly("top#1", "notes", "FR-01", "notes#2", "notes-1", "notes-1#1",
                "top-1", "top-1#1");
        assertThat(b).extracting(Block::anchor).doesNotHaveDuplicates();
    }

    @Test
    void slugsAndExcerpts() {
        assertThat(DocBlocks.slug("C-001: Findings recorded")).isEqualTo("c-001-findings-recorded");
        assertThat(DocBlocks.slug("  Deviations from the contract  ")).isEqualTo("deviations-from-the-contract");
        assertThat(DocBlocks.slug("What's next? (v2)")).isEqualTo("whats-next-v2");
        assertThat(DocBlocks.slug("!!!")).isEqualTo("section");
        String long100 = "word ".repeat(20) + "\nnext line";
        String ex = DocBlocks.excerpt(long100);
        assertThat(ex).hasSizeLessThanOrEqualTo(80).doesNotContain("\n").startsWith("word word");
        assertThat(DocBlocks.excerpt("a\n  b\tc")).isEqualTo("a b c");
        assertThat(DocBlocks.excerpt("x".repeat(80))).hasSize(80);
        assertThat(DocBlocks.excerpt("x".repeat(81))).hasSize(80);
        assertThat(DocBlocks.parse("- [ ] P1-T2: Status\n  - Files: a").get(0).excerpt()).isEqualTo("P1-T2: Status - Files: a");
    }

    @Test
    void crlfAndAByteOrderMarkAreRead() {
        List<Block> b = DocBlocks.parse("﻿# Plan: x\r\n\r\n### P1: First\r\n- [ ] P1-T1: Do\r\n");
        assertThat(b).extracting(Block::anchor).containsExactly("plan-x", "P1", "P1-T1");
        assertThat(DocBlocks.parse("")).isEmpty();
        assertThat(DocBlocks.parse(null)).isEmpty();
    }
}
