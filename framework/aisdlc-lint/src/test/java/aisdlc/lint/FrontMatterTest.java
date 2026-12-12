package aisdlc.lint;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class FrontMatterTest {

    @Test
    void readsScalarsBooleansAndLists() {
        FrontMatter fm = FrontMatter.parse("---\r\nname: x\r\ndescription: \"Quoted: yes\"\r\nflag: true\r\ntools: [\"a\", \"b\"]\r\n---\r\nBody\r\n");
        assertThat(fm.present()).isTrue();
        assertThat(fm.text("name")).isEqualTo("x");
        assertThat(fm.text("description")).isEqualTo("Quoted: yes");
        assertThat(fm.isTrue("flag")).isTrue();
        assertThat(fm.list("tools")).containsExactly("a", "b");
        assertThat(fm.body()).isEqualTo("Body\n");
    }

    @Test
    void noBlockMeansAbsent() {
        assertThat(FrontMatter.parse("Body only\n").present()).isFalse();
        assertThat(FrontMatter.parse("---\nname: x\nno end\n").present()).isFalse();
    }

    @Test
    void fallsBackToLinesWhenYamlFails() {
        FrontMatter fm = FrontMatter.parse("---\nname: x\ndescription: a: b\ntools: [\"web\", \"view\"]\ndisable-model-invocation: true\n---\n");
        assertThat(fm.text("description")).isEqualTo("a: b");
        assertThat(fm.list("tools")).containsExactly("web", "view");
        assertThat(fm.isTrue("disable-model-invocation")).isTrue();
    }

    @Test
    void aCommaTextCountsAsAList() {
        FrontMatter fm = FrontMatter.parse("---\ntools: view, glob\n---\n");
        assertThat(fm.list("tools")).containsExactly("view", "glob");
    }

    @Test
    void textBooleanTrueCounts() {
        assertThat(FrontMatter.parse("---\na: \"true\"\nb: false\n---\n").isTrue("a")).isTrue();
        assertThat(FrontMatter.parse("---\nb: false\n---\n").isTrue("b")).isFalse();
        assertThat(FrontMatter.parse("---\nb: false\n---\n").isTrue("c")).isFalse();
    }
}
