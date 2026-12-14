package aisdlc.install;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** WP56: where a knowledge source may be cloned from (D-015; the lead's rule: the team kit's organisation, or local). */
class SourceUrlTest {

    private static final String KIT = "https://dev.azure.com/contoso/platform/_git/team-kit";

    @Test
    void theOrganisationIsReadFromEachAzureDevOpsForm() {
        assertThat(SourceUrl.adoOrganisation("https://dev.azure.com/Contoso/p/_git/r")).hasValue("contoso");
        assertThat(SourceUrl.adoOrganisation("https://me@dev.azure.com/contoso/p/_git/r")).hasValue("contoso");
        assertThat(SourceUrl.adoOrganisation("https://contoso.visualstudio.com/p/_git/r")).hasValue("contoso");
        assertThat(SourceUrl.adoOrganisation("https://contoso.visualstudio.com/DefaultCollection/p/_git/r")).hasValue("contoso");
        assertThat(SourceUrl.adoOrganisation("git@ssh.dev.azure.com:v3/contoso/p/r")).hasValue("contoso");
        assertThat(SourceUrl.adoOrganisation("ssh://git@ssh.dev.azure.com/v3/contoso/p/r")).hasValue("contoso");
        assertThat(SourceUrl.adoOrganisation("contoso@vs-ssh.visualstudio.com:v3/contoso/p/r")).hasValue("contoso");
        // not Azure DevOps: another host, a look-alike host, plain http, a port
        assertThat(SourceUrl.adoOrganisation("https://github.com/contoso/r.git")).isEmpty();
        assertThat(SourceUrl.adoOrganisation("https://dev.azure.com.evil.example/contoso/p/_git/r")).isEmpty();
        assertThat(SourceUrl.adoOrganisation("https://dev.azure.com@evil.example/contoso/p/_git/r")).isEmpty();
        assertThat(SourceUrl.adoOrganisation("http://dev.azure.com/contoso/p/_git/r")).isEmpty();
        assertThat(SourceUrl.adoOrganisation("https://dev.azure.com:8443/contoso/p/_git/r")).isEmpty();
        assertThat(SourceUrl.adoOrganisation(null)).isEmpty();
    }

    @Test
    void anAzureDevOpsUrlOfTheKitsOrganisationIsAllowedInAnyForm() {
        assertThat(SourceUrl.refusal("https://dev.azure.com/contoso/shared/_git/knowledge", KIT)).isNull();
        assertThat(SourceUrl.refusal("https://contoso.visualstudio.com/shared/_git/knowledge", KIT)).isNull();
        assertThat(SourceUrl.refusal("git@ssh.dev.azure.com:v3/contoso/shared/knowledge", KIT)).isNull();
        assertThat(SourceUrl.refusal("https://dev.azure.com/contoso/shared/_git/knowledge",
                "git@ssh.dev.azure.com:v3/CONTOSO/platform/team-kit")).isNull();
    }

    @Test
    void anotherOrganisationOrAnotherHostIsRefused() {
        assertThat(SourceUrl.refusal("https://dev.azure.com/fabrikam/shared/_git/knowledge", KIT))
                .contains("'fabrikam'").contains("'contoso'").contains("D-015");
        assertThat(SourceUrl.refusal("https://github.com/contoso/knowledge.git", KIT))
                .contains("neither an Azure DevOps url").contains("nor a local path");
        assertThat(SourceUrl.refusal("evil.example:knowledge.git", KIT)).isNotNull();
        assertThat(SourceUrl.refusal("--upload-pack=calc.exe", KIT)).isNotNull();
        assertThat(SourceUrl.refusal("", KIT)).contains("no url");
        // a password in the url is refused, and the refusal does not repeat it
        assertThat(SourceUrl.refusal("https://me:s3cret@dev.azure.com/contoso/shared/_git/knowledge", KIT))
                .contains("carries a password").doesNotContain("s3cret");
        // a team kit on a local path names no organisation, so an Azure DevOps source cannot be compared with it
        assertThat(SourceUrl.refusal("https://dev.azure.com/contoso/shared/_git/knowledge", "C:\\kits\\team-kit"))
                .contains("names no Azure DevOps organisation");
        assertThat(SourceUrl.refusal("https://dev.azure.com/contoso/shared/_git/knowledge", null))
                .contains("names no Azure DevOps organisation");
    }

    @Test
    void aLocalPathOrAFileUrlIsAllowedButNotAnotherMachine() {
        assertThat(SourceUrl.refusal("C:\\mirror\\knowledge.git", KIT)).isNull();
        assertThat(SourceUrl.refusal("D:/mirror/knowledge.git", null)).isNull();
        assertThat(SourceUrl.refusal("/srv/git/knowledge.git", null)).isNull();
        assertThat(SourceUrl.refusal("file:///D:/mirror/knowledge.git", null)).isNull();
        assertThat(SourceUrl.refusal("file://localhost/D:/mirror/knowledge.git", null)).isNull();
        // a share or a file URL with a host reaches another machine
        assertThat(SourceUrl.isLocal("\\\\fileserver\\git\\knowledge.git")).isFalse();
        assertThat(SourceUrl.isLocal("//fileserver/git/knowledge.git")).isFalse();
        assertThat(SourceUrl.isLocal("file://fileserver/git/knowledge.git")).isFalse();
        assertThat(SourceUrl.isLocal("file:////fileserver/git/knowledge.git")).isFalse();
        assertThat(SourceUrl.isLocal("knowledge.git")).isFalse();
        assertThat(SourceUrl.refusal("\\\\fileserver\\git\\knowledge.git", KIT)).isNotNull();
    }
}
