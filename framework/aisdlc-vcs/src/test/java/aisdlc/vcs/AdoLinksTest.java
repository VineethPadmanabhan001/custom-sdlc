package aisdlc.vcs;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class AdoLinksTest {

    private static final String QUERY = "/pullrequestcreate?sourceRef=aisdlc/order-status/p1&targetRef=aisdlc/order-status/plan";

    private static String link(String url) {
        return AdoLinks.pullRequestLink(url, "aisdlc/order-status/p1", "aisdlc/order-status/plan").orElse(null);
    }

    @Test
    void httpsForm() {
        assertThat(link("https://dev.azure.com/acme/shop/_git/orders"))
                .isEqualTo("https://dev.azure.com/acme/shop/_git/orders" + QUERY);
    }

    @Test
    void httpsFormWithAUserPart() {
        assertThat(link("https://acme@dev.azure.com/acme/shop/_git/orders"))
                .isEqualTo("https://dev.azure.com/acme/shop/_git/orders" + QUERY);
    }

    @Test
    void sshV3Form() {
        assertThat(link("git@ssh.dev.azure.com:v3/acme/shop/orders"))
                .isEqualTo("https://dev.azure.com/acme/shop/_git/orders" + QUERY);
        assertThat(link("acme@vs-ssh.visualstudio.com:v3/acme/shop/orders"))
                .isEqualTo("https://dev.azure.com/acme/shop/_git/orders" + QUERY);
    }

    @Test
    void olderProjectSubdomainForm() {
        assertThat(link("https://acme.visualstudio.com/shop/_git/orders"))
                .isEqualTo("https://acme.visualstudio.com/shop/_git/orders" + QUERY);
        assertThat(link("https://acme.visualstudio.com/DefaultCollection/shop/_git/orders/"))
                .isEqualTo("https://acme.visualstudio.com/DefaultCollection/shop/_git/orders" + QUERY);
    }

    @Test
    void projectNamesWithSpacesInSshAreEncoded() {
        assertThat(link("git@ssh.dev.azure.com:v3/acme/My Shop/orders"))
                .isEqualTo("https://dev.azure.com/acme/My%20Shop/_git/orders" + QUERY);
    }

    @Test
    void aBranchWithUnsafeCharactersIsEncoded() {
        assertThat(AdoLinks.pullRequestLink("https://dev.azure.com/a/b/_git/c", "x/y&z", "main").orElseThrow())
                .endsWith("sourceRef=x/y%26z&targetRef=main");
    }

    @Test
    void otherRemotesGiveNoLink() {
        assertThat(link("C:\\Users\\someone\\remote.git")).isNull();
        assertThat(link("/tmp/remote.git")).isNull();
        assertThat(link("file:///tmp/remote.git")).isNull();
        assertThat(link("https://example.invalid/team/repo.git")).isNull();
        assertThat(link("git@example.invalid:team/repo.git")).isNull();
        assertThat(link("https://dev.azure.com/acme/shop")).isNull();
        assertThat(link(null)).isNull();
        assertThat(link("")).isNull();
    }

    @Test
    void theHandTextNamesBothBranches() {
        assertThat(AdoLinks.byHandText("aisdlc/order-status/p1", "aisdlc/order-status/plan"))
                .contains("aisdlc/order-status/p1").contains("aisdlc/order-status/plan").contains("by hand");
    }
}
