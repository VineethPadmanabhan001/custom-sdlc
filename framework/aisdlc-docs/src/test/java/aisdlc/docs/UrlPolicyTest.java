package aisdlc.docs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class UrlPolicyTest {

    private static AllowList list() {
        return AllowList.of(Map.of("core", List.of(
                "docs.spring.io",
                "docs.jboss.org/hibernate/",
                "www.ibm.com/docs/",
                Map.of("host", "docs.oracle.com", "params", List.of("version", "lang")),
                "127.0.0.1")), List.of("core"));
    }

    private static final UrlPolicy POLICY = UrlPolicy.of(list(), 300);

    private static void refused(String url, String because) {
        assertThatThrownBy(() -> POLICY.check(url))
                .as(url)
                .isInstanceOf(UrlPolicy.Refusal.class)
                .hasMessageContaining(because);
    }

    @Test
    void anAllowedUrlPasses() {
        UrlPolicy.Checked c = POLICY.check("https://docs.spring.io/spring-boot/reference/index.html");
        assertThat(c.uri().toString()).isEqualTo("https://docs.spring.io/spring-boot/reference/index.html");
        assertThat(c.entries()).hasSize(1);
    }

    @Test
    void anEmptyPathIsTheRoot() {
        assertThat(POLICY.check("https://docs.spring.io").uri().toString()).isEqualTo("https://docs.spring.io/");
    }

    @Test
    void theHostIsCaseInsensitive() {
        assertThat(POLICY.check("https://DOCS.Spring.IO/x").uri().toString()).isEqualTo("https://docs.spring.io/x");
    }

    @Test
    void theFragmentIsDropped() {
        assertThat(POLICY.check("https://docs.spring.io/a#section-2").uri().toString()).isEqualTo("https://docs.spring.io/a");
    }

    @Test
    void theDefaultPortIsAllowedAnyOtherIsNot() {
        assertThat(POLICY.check("https://docs.spring.io:443/a").uri().toString()).isEqualTo("https://docs.spring.io:443/a");
        refused("https://docs.spring.io:8443/a", "port");
        refused("https://docs.spring.io:80/a", "port");
        refused("https://docs.spring.io:/a", "host part");
    }

    // ---- 1. scheme ----

    @Test
    void onlyHttpsIsAllowed() {
        refused("http://docs.spring.io/a", "https");
        refused("ftp://docs.spring.io/a", "https");
        refused("file:///etc/passwd", "https");
        refused("javascript:alert(1)", "https");
        refused("docs.spring.io/a", "https");
        refused("//docs.spring.io/a", "https");
        refused("https:docs.spring.io/a", "https");
    }

    @Test
    void httpToLoopbackIsRefusedWithoutTheTestSwitch() {
        refused("http://127.0.0.1/a", "https");
        refused("http://127.0.0.1:8080/a", "https");
        refused("https://127.0.0.1:8443/a", "port");
    }

    @Test
    void theTestSwitchAllowsHttpToLoopbackOnly() {
        UrlPolicy test = POLICY.allowLoopbackHttpForTests();
        assertThat(test.check("http://127.0.0.1:8080/a").uri().toString()).isEqualTo("http://127.0.0.1:8080/a");
        assertThatThrownBy(() -> test.check("http://docs.spring.io/a")).isInstanceOf(UrlPolicy.Refusal.class)
                .hasMessageContaining("https");
        assertThatThrownBy(() -> test.check("http://localhost:8080/a")).isInstanceOf(UrlPolicy.Refusal.class)
                .hasMessageContaining("allow list");
        // the switch does not open other ports for https
        assertThatThrownBy(() -> test.check("https://docs.spring.io:8443/a")).isInstanceOf(UrlPolicy.Refusal.class);
    }

    // ---- 2. length, user info ----

    @Test
    void aUrlOfTheLimitPassesOneMoreFails() {
        String base = "https://docs.spring.io/";
        String ok = base + "a".repeat(300 - base.length());
        assertThat(POLICY.check(ok).uri().toString()).hasSize(300);
        refused(ok + "a", "longer than 300");
    }

    @Test
    void theLimitCountsTheFragment() {
        refused("https://docs.spring.io/a#" + "x".repeat(300), "longer than 300");
    }

    @Test
    void userInfoIsRefused() {
        refused("https://user@docs.spring.io/a", "user info");
        refused("https://user:pw@docs.spring.io/a", "user info");
        refused("https://docs.spring.io@evil.example/a", "user info");
        refused("https://evil.example@docs.spring.io/a", "user info");
    }

    @Test
    void oddCharactersAreRefused() {
        refused("https://docs.spring.io/a b", "space");
        refused("https://docs.spring.io/a\tb", "space");
        refused("https://docs.spring.io/a\nb", "space");
        refused("https://docs.spring.io/ä", "non-ASCII");
        refused("https://docs.spring.io\\@evil.example/", "not allowed in a URL");
        refused("https://docs.spring.io/a\\b", "not allowed in a URL");
        refused("https://docs.spring.io/a\"b", "not allowed in a URL");
        refused(" https://docs.spring.io/a", "https");
    }

    @Test
    void emptyAndNullAreRefused() {
        refused("", "empty");
        assertThatThrownBy(() -> POLICY.check(null)).isInstanceOf(UrlPolicy.Refusal.class);
    }

    // ---- 3. the allow list ----

    @Test
    void aHostNotOnTheListIsRefused() {
        refused("https://example.com/a", "allow list");
        refused("https://github.com/spring-projects/spring-boot", "allow list");
        refused("https://raw.githubusercontent.com/x", "allow list");
    }

    @Test
    void lookAlikeHostsAreRefused() {
        refused("https://docs.spring.io.evil.example/a", "allow list");
        refused("https://evildocs.spring.io/a", "allow list");
        refused("https://sub.docs.spring.io/a", "allow list");
        refused("https://docs.spring.io./a", "allow list");
        refused("https://docs.spring.io%2eevil.example/a", "");
    }

    @Test
    void ipLiteralsAreRefused() {
        refused("https://10.1.2.3/a", "allow list");
        refused("https://[::1]/a", "");
    }

    @Test
    void aPathPrefixIsEnforced() {
        POLICY.check("https://docs.jboss.org/hibernate/orm/6.4/introduction/html_single/");
        refused("https://docs.jboss.org/", "allow list");
        refused("https://docs.jboss.org/other/x", "allow list");
        refused("https://docs.jboss.org/hibernate-evil/x", "allow list");
        refused("https://www.ibm.com/products/mq", "allow list");
        POLICY.check("https://www.ibm.com/docs/en/ibm-mq");
    }

    @Test
    void dotSegmentsCannotLeaveAPrefix() {
        refused("https://docs.jboss.org/hibernate/../secret", "dot segment");
        refused("https://docs.jboss.org/hibernate/%2e%2e/secret", "dot segment");
        refused("https://docs.jboss.org/hibernate/%2E%2E/secret", "dot segment");
        refused("https://docs.jboss.org/hibernate/./x", "dot segment");
        refused("https://docs.jboss.org/hibernate/.%2e/x", "dot segment");
    }

    @Test
    void encodedSlashesBackslashesAndControlsInThePathAreRefused() {
        refused("https://docs.jboss.org/hibernate/..%2fsecret", "encoded slash");
        refused("https://docs.jboss.org/hibernate/a%2Fb", "encoded slash");
        refused("https://docs.jboss.org/hibernate/a%5cb", "backslash");
        refused("https://docs.jboss.org/hibernate/a%00b", "control");
        refused("https://docs.jboss.org/hibernate/a%0ab", "control");
        refused("https://docs.jboss.org/hibernate/a%zz", "not valid");
        refused("https://docs.jboss.org/hibernate/a%2", "not valid");
    }

    @Test
    void pathParametersAreRefused() {
        refused("https://docs.jboss.org/hibernate/..;/secret", "path parameter");
        refused("https://docs.spring.io/a;jsessionid=1", "path parameter");
    }

    @Test
    void percentEncodedLettersDoNotSlipPastThePrefix() {
        refused("https://docs.jboss.org/%68ibernate/x", "allow list");
    }

    // ---- 4. the query string ----

    @Test
    void aQueryStringIsRefusedForAPlainEntry() {
        refused("https://docs.spring.io/a?q=jwt", "query string");
        refused("https://docs.spring.io/a?", "query string");
        refused("https://docs.spring.io/a?q", "query string");
        refused("https://docs.spring.io/a?#x", "query string");
        refused("https://docs.spring.io/search?query=my+secret+code", "query string");
    }

    @Test
    void aQueryParameterIsAllowedOnlyWhenTheEntryNamesIt() {
        UrlPolicy.Checked c = POLICY.check("https://docs.oracle.com/en/java?version=17");
        assertThat(c.uri().toString()).isEqualTo("https://docs.oracle.com/en/java?version=17");
        POLICY.check("https://docs.oracle.com/a?version=17&lang=en");
        POLICY.check("https://docs.oracle.com/a");
        refused("https://docs.oracle.com/a?q=jwt", "query string");
        refused("https://docs.oracle.com/a?version=17&q=jwt", "query string");
        refused("https://docs.oracle.com/a?Version=17", "query string");
        refused("https://docs.oracle.com/a?%71=1", "query string");
    }

    @Test
    void aNamedParameterMayNotHideAnotherOne() {
        refused("https://docs.oracle.com/a?version=17&&q=1", "empty query parameter");
        refused("https://docs.oracle.com/a?version=17;q=1", "';'");
        refused("https://docs.oracle.com/a?=1", "without a name");
        refused("https://docs.oracle.com/a?version=17&", "empty query parameter");
        refused("https://docs.oracle.com/a?ver%73ion=17&%71=1", "query string");
    }

    @Test
    void anEncodedNameIsDecodedBeforeTheCheck() {
        POLICY.check("https://docs.oracle.com/a?ver%73ion=17");
    }
}
