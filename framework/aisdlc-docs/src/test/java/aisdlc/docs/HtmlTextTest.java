package aisdlc.docs;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class HtmlTextTest {

    @Test
    void tagsBecomeTextWithBlockBreaks() {
        String html = "<html><head><title>T</title></head><body><h1>Head</h1><p>One <b>bold</b> and <a href=\"x\">link</a>.</p><p>Two</p></body></html>";
        assertThat(HtmlText.toText(html)).isEqualTo("T\nHead\nOne bold and link.\nTwo");
    }

    @Test
    void scriptStyleNavHeaderAndFooterAreDropped() {
        String html = "<body><header><h1>Site</h1></header><nav><ul><li>Home</li><nav>inner</nav><li>More</li></ul></nav>"
                + "<style>p{color:red}</style><script>var x = '</p>'; if (a < b) {}</script>"
                + "<main><p>Keep me</p></main><footer>Copyright</footer></body>";
        assertThat(HtmlText.toText(html)).isEqualTo("Keep me");
    }

    @Test
    void anUnclosedDroppedElementDropsTheRestNotLeaksIt() {
        assertThat(HtmlText.toText("<p>a</p><nav><p>b</p>")).isEqualTo("a");
    }

    @Test
    void scriptWithUpperCaseClosingTagIsDropped() {
        assertThat(HtmlText.toText("<p>a</p><SCRIPT>alert(1)</SCRIPT><p>b</p>")).isEqualTo("a\nb");
    }

    @Test
    void commentsAndDoctypeAreDropped() {
        assertThat(HtmlText.toText("<!DOCTYPE html><!-- <p>hidden</p> --><p>seen</p><!-- open")).isEqualTo("seen");
    }

    @Test
    void entitiesAreDecoded() {
        assertThat(HtmlText.toText("<p>a &amp; b &lt;c&gt; &quot;d&quot; &#65;&#x42; &copy; &unknown; &amp</p>"))
                .isEqualTo("a & b <c> \"d\" AB © &unknown; &amp");
    }

    @Test
    void entityDecodedMarkupIsNotMarkup() {
        assertThat(HtmlText.toText("<p>&lt;script&gt;alert(1)&lt;/script&gt;</p>")).isEqualTo("<script>alert(1)</script>");
    }

    @Test
    void whitespaceIsFolded() {
        assertThat(HtmlText.toText("<p>  a \n\t b&nbsp;&nbsp;c  </p>\n\n\n<p>d</p>")).isEqualTo("a b c\nd");
    }

    @Test
    void preKeepsItsLinesAndIndent() {
        String text = HtmlText.toText("<pre>line1\n    indented\n\nlast</pre><p>after</p>");
        assertThat(text).isEqualTo("line1\n    indented\n\nlast\nafter");
    }

    @Test
    void listItemsGetBullets() {
        assertThat(HtmlText.toText("<ul><li>a</li><li>b</li></ul>")).isEqualTo("- a\n- b");
    }

    @Test
    void attributesWithAngleBracketsDoNotEndTheTag() {
        assertThat(HtmlText.toText("<a title=\"x > y\">link</a> text")).isEqualTo("link text");
    }

    @Test
    void aLoneLessThanIsText() {
        assertThat(HtmlText.toText("<p>1 < 2 and 3 <4</p>")).isEqualTo("1 < 2 and 3 <4");
    }

    @Test
    void controlAndInvisibleCharactersAreRemoved() {
        String text = HtmlText.toText("<p>a\u001b[31mred\u0007 b​c‮d⁦e﻿f</p>");
        assertThat(text).isEqualTo("a[31mred bcdef");
    }

    @Test
    void plainTextIsSanitisedOnly() {
        assertThat(HtmlText.plain("a\r\nb\rc\u001b d")).isEqualTo("a\nb\nc d");
    }

    @Test
    void cutNeverSplitsASurrogatePair() {
        String s = "ab😀cd";
        assertThat(HtmlText.cut(s, 3)).isEqualTo("ab");
        assertThat(HtmlText.cut(s, 4)).isEqualTo("ab😀");
        assertThat(HtmlText.cut(s, 100)).isEqualTo(s);
        assertThat(HtmlText.cut(s, 0)).isEmpty();
    }

    @Test
    void aLargePageWithManyScriptsIsFast() {
        StringBuilder sb = new StringBuilder("<body>");
        for (int i = 0; i < 5000; i++) {
            sb.append("<script>var a=").append(i).append(";</script><p>row ").append(i).append("</p>");
        }
        long start = System.nanoTime();
        String text = HtmlText.toText(sb.toString());
        assertThat(text).startsWith("row 0\nrow 1");
        assertThat((System.nanoTime() - start) / 1_000_000).isLessThan(5000);
    }
}
