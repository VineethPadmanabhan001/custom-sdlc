package aisdlc.lint;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** A-29: the writing rules for instructions to the models, and the score. */
class WritingCheckTest {

    private static List<String> codes(String text) {
        return WritingCheck.score(text).findings().stream().flatMap(f -> f.codes().stream()).toList();
    }

    @Test
    void shortActiveSentencesPass() {
        WritingCheck.Score s = WritingCheck.score("Read the brief. Run the tests with `aisdlc test`.\n\nThe jar records the result.\n");
        assertThat(s.sentences()).isEqualTo(3);
        assertThat(s.passing()).isEqualTo(3);
        assertThat(s.percent()).isEqualTo(100.0);
        assertThat(s.findings()).isEmpty();
    }

    @Test
    void anInstructionHasAtMostTwentyWordsAndADescriptionTwentyFive() {
        String twentyOne = "Run " + "the tests ".repeat(10).strip() + ".";
        assertThat(WritingCheck.words(twentyOne)).isEqualTo(21);
        assertThat(codes(twentyOne)).containsExactly(WritingCheck.LONG_INSTRUCTION);
        String twenty = "Run " + "the tests ".repeat(9).strip() + " now.";
        assertThat(codes(twenty)).isEmpty();
        String desc25 = "The jar " + "keeps the record ".repeat(7).strip() + " here.";
        assertThat(WritingCheck.words(desc25)).isEqualTo(24);
        assertThat(codes(desc25)).isEmpty();
        String desc26 = "The jar " + "keeps the record ".repeat(8).strip() + ".";
        assertThat(WritingCheck.words(desc26)).isEqualTo(26);
        assertThat(codes(desc26)).containsExactly(WritingCheck.LONG_SENTENCE);
    }

    @Test
    void aConditionBeforeTheMainClauseStillMakesAnInstruction() {
        assertThat(WritingCheck.isInstruction("If the test fails, run it again.")).isTrue();
        assertThat(WritingCheck.isInstruction("Do not change the contract.")).isTrue();
        assertThat(WritingCheck.isInstruction("The builder writes the code.")).isFalse();
        assertThat(WritingCheck.isInstruction("If the test fails, the jar stops.")).isFalse();
    }

    @Test
    void theInstructionsOwnVerbIsActive() {
        assertThat(codes("The file is written by the jar.")).as("a description may be passive").isEmpty();
        assertThat(codes("Make sure that the file is written.")).as("only the main clause counts").isEmpty();
        assertThat(codes("Check the work against what was asked.")).isEmpty();
        assertThat(codes("If you were not given a brief, stop.")).as("the passive is in the condition").isEmpty();
        assertThat(codes("Always be guided by the brief.")).containsExactly(WritingCheck.PASSIVE);
    }

    @Test
    void anInstructionGivesOneAction() {
        assertThat(codes("Read the brief and run the tests.")).containsExactly(WritingCheck.TWO_INSTRUCTIONS);
        assertThat(codes("Read the brief, then stop.")).containsExactly(WritingCheck.TWO_INSTRUCTIONS);
        assertThat(codes("Read the brief and the plan.")).isEmpty();
    }

    @Test
    void aParagraphHasAtMostSixSentences() {
        WritingCheck.Score s = WritingCheck.score("One. Two. Three. Four. Five. Six. Seven. Eight.\n");
        assertThat(s.sentences()).isEqualTo(8);
        assertThat(s.passing()).isEqualTo(6);
        assertThat(s.findings()).allMatch(f -> f.codes().equals(List.of(WritingCheck.LONG_PARAGRAPH)));
        assertThat(WritingCheck.score("One. Two. Three.\n\nFour. Five. Six. Seven.\n").passing()).isEqualTo(7);
    }

    @Test
    void wordsWithAPlainerFormFail() {
        assertThat(codes("Use the jar in order to record it.")).containsExactly("avoid-word (in order to)");
        assertThat(codes("The jar will utilize the file.")).containsExactly("avoid-word (utilize)");
        assertThat(codes("The jar uses the file.")).isEmpty();
    }

    @Test
    void codeTablesHeadingsCommentsAndFrontMatterAreNotRead() {
        String text = "---\nname: x\ndescription: A very long description that would fail the rules if it were read as a"
                + " sentence of the text at all.\n---\n# A heading that is long enough to fail if it were read as prose\n\n"
                + "```\nRun this very long command line with many many arguments that would fail the instruction limit.\n```\n"
                + "| a table cell with a very long text that would fail the descriptive limit of twenty five words if read |\n"
                + "<!-- a comment that would fail the rule because it is far too long to be one sentence of an instruction -->\n"
                + "Run the tests.\n";
        WritingCheck.Score s = WritingCheck.score(text);
        assertThat(s.sentences()).isEqualTo(1);
        assertThat(s.passing()).isEqualTo(1);
    }

    @Test
    void codeLinksAndPlaceholdersCountAsOneWordAndAbbreviationsDoNotSplit() {
        assertThat(WritingCheck.sentences("Run `aisdlc step --front-end cli --feature x` now.")).containsExactly("Run CODE now.");
        assertThat(WritingCheck.sentences("See [the drive loop](references/drive.md) first.")).containsExactly("See the drive loop first.");
        assertThat(WritingCheck.sentences("Read {{brief}} and <file>.")).containsExactly("Read X and X.");
        assertThat(WritingCheck.sentences("Use a short name, e.g. a verb. Then stop.")).containsExactly("Use a short name, e.g. a verb.",
                "Then stop.");
        assertThat(WritingCheck.sentences("Version 1.0.96 runs. It stops.")).containsExactly("Version 1.0.96 runs.", "It stops.");
    }

    @Test
    void eachListItemIsAParagraph() {
        String text = "- One. Two. Three. Four.\n- Five. Six. Seven.\n  Eight.\n";
        WritingCheck.Score s = WritingCheck.score(text);
        assertThat(s.sentences()).isEqualTo(8);
        assertThat(s.passing()).isEqualTo(8);
        assertThat(s.findings()).isEmpty();
    }

    @Test
    void theScoreIsTheShareOfPassingSentencesRoundedDown() {
        String text = "Run the tests. Read the brief. Stop.\n\nRead the brief and run the tests.\n\n"
                + "Record each finding. Write the plan.\n";
        WritingCheck.Score s = WritingCheck.score(text);
        assertThat(s.sentences()).isEqualTo(6);
        assertThat(s.passing()).isEqualTo(5);
        assertThat(s.percent()).isEqualTo(83.3);
        assertThat(s.meets(80.0)).isTrue();
        assertThat(s.meets(85.0)).isFalse();
        assertThat(s.findings()).singleElement().satisfies(f -> {
            assertThat(f.line()).isEqualTo(3);
            assertThat(f.words()).isEqualTo(7);
        });
        assertThat(WritingCheck.score("").percent()).isEqualTo(100.0);
    }
}
