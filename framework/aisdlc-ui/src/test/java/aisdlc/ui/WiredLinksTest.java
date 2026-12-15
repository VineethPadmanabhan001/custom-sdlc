package aisdlc.ui;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** {@link WiredLinks}: it finds each kind of dead link or form, and lets the real ones pass. */
class WiredLinksTest {

    @Test
    void theRoutesAreReadFromTheControllers() {
        assertThat(WiredLinks.routes()).hasSizeGreaterThan(40);
        assertThat(WiredLinks.pattern("/r/{repo}/f/{feature}/questions/{qid}/answer").matcher(
                "/r/0123456789ab/f/order-status/questions/GQ-001/answer").matches()).isTrue();
        assertThat(WiredLinks.pattern("/r/{repo}/f/{feature}/questions").matcher("/r/a/f/b/c/questions").matches())
                .isFalse();
    }

    @Test
    void realLinksAndFormsPass() {
        String page = """
                <link rel="icon" href="data:,"><link rel="stylesheet" href="/app.css">
                <a href="/">Features</a> <a href="/r/0123456789ab/f/order-status/questions?track=technical">Q&amp;A</a>
                <a href="/r/0123456789ab/f/order-status/review/clarifications#b-3">block</a>
                <a href="#your-turn">Your turn</a><section id="your-turn"></section>
                <a href="">Refresh</a> <a href="https://dev.azure.com/org/project/_git/repo/pullrequest/12">PR 12</a>
                <form method="post" action="/r/0123456789ab/f/order-status/next"></form>
                <form method="post" action="/approvals/req-1"></form>
                """;
        assertThat(WiredLinks.unwired(page)).isEmpty();
    }

    @Test
    void deadLinksAndFormsAreFound() {
        assertThat(WiredLinks.unwired("<a href=\"#\">Import</a>")).singleElement().asString()
                .startsWith("a link to nowhere");
        assertThat(WiredLinks.unwired("<a href=\"#gq-007\">Answer</a>")).singleElement().asString()
                .startsWith("a link to an element the page does not have");
        assertThat(WiredLinks.unwired("<a href=\"/r/a/f/b/compare\">Compare versions</a>")).singleElement().asString()
                .startsWith("a link to no GET route");
        assertThat(WiredLinks.unwired("<form method=\"post\" action=\"#\"></form>")).singleElement().asString()
                .startsWith("a form that posts nowhere");
        assertThat(WiredLinks.unwired("<form method=\"post\" action=\"/r/a/f/b/questions\"></form>")).singleElement()
                .asString().startsWith("a form to no POST route");
        assertThat(WiredLinks.unwired("<a href=\"javascript:void(0)\">x</a>")).singleElement().asString()
                .startsWith("a link the UI cannot serve");
    }
}
