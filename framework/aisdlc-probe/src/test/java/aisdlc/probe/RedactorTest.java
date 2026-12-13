package aisdlc.probe;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** WP25: the redactor keeps host names, user names and company names out of what is written. */
class RedactorTest {

    @Test
    void itHidesTheUserTheComputerFoldersAndUrls(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        Redactor r = Redactor.forEnvironment(fx.env());
        String raw = "user " + Fx.USER + " on " + Fx.HOST + " read " + fx.profile.resolve(".m2") + " and " + fx.homeDir.resolve("probe")
                + " via https://" + Fx.MIRROR_HOST + "/repo and \\\\fileserver\\share\\x mail jdoe@acmecorp-fixture.test";

        String clean = r.redact(raw);

        assertThat(clean).doesNotContain(Fx.USER).doesNotContain(Fx.HOST).doesNotContain(Fx.COMPANY).doesNotContain("fileserver")
                .doesNotContain(fx.profile.toString()).doesNotContain(fx.homeDir.toString());
        assertThat(clean).contains("<profile>").contains("<user home>").contains("<url>").contains("<share>").contains("<email>");
        assertThat(r.leaks(clean)).isFalse();
        assertThat(r.leaks(raw)).isTrue();
    }

    @Test
    void aMirrorHostAndItsDomainAreLearned(@TempDir Path tmp) {
        Redactor r = Redactor.forEnvironment(new Fx(tmp).env());
        r.learnHost("nexus." + Fx.COMPANY + ".test");

        String clean = r.redact("UnknownHostException: nexus." + Fx.COMPANY + ".test; the " + Fx.COMPANY + " domain");

        assertThat(clean).doesNotContain(Fx.COMPANY).doesNotContain("nexus." + Fx.COMPANY);
    }

    @Test
    void itLeavesVersionsAndSettingNamesAlone(@TempDir Path tmp) {
        Redactor r = Redactor.forEnvironment(new Fx(tmp).env());

        String text = "protocol 3, CLI 1.0.96, platform.local.yaml, guards.form: java, claude-opus-5.5";

        assertThat(r.redact(text)).isEqualTo(text);
    }

    @Test
    void itIsIdempotentAndNeverThrows(@TempDir Path tmp) {
        Redactor r = Redactor.forEnvironment(new Fx(tmp).env());
        String once = r.redact("see https://x.example.test/a and " + Fx.USER);

        assertThat(r.redact(once)).isEqualTo(once);
        assertThat(r.redact(null)).isEmpty();
        assertThat(r.redact("")).isEmpty();
    }

    @Test
    void shortNamesAreNotLearned(@TempDir Path tmp) {
        Redactor r = Redactor.forEnvironment(new Fx(tmp).env());
        r.learn("ab");

        assertThat(r.redact("a cab ab")).isEqualTo("a cab ab");
    }
}
