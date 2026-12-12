package aisdlc.build;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SurefireReportsTest {

    @TempDir
    Path repo;

    @Test
    void readsSurefireAndFailsafeReportsOfEveryModule() throws Exception {
        Fixtures.report(repo, "", "p.AlphaTest", "ok", "bad:failure:expected 1 but was 2&#10;second line", "boom:error:NullPointerException", "later:skipped");
        Fixtures.write(repo.resolve("web/target/failsafe-reports/TEST-p.WebIT.xml"),
                "<testsuite><testcase name=\"loads()\" classname=\"p.WebIT\"/></testsuite>");
        SurefireReports.Report r = SurefireReports.read(repo, null);
        assertThat(r.files()).isEqualTo(2);
        assertThat(r.run()).isEqualTo(5);
        assertThat(r.cases()).extracting(SurefireReports.Case::id)
                .containsExactlyInAnyOrder("p.AlphaTest#ok", "p.AlphaTest#bad", "p.AlphaTest#boom", "p.AlphaTest#later", "p.WebIT#loads");
        assertThat(r.failing()).extracting(SurefireReports.Case::id).containsExactlyInAnyOrder("p.AlphaTest#bad", "p.AlphaTest#boom");
        assertThat(r.withStatus(TestRunResult.SKIPPED)).extracting(SurefireReports.Case::id).containsExactly("p.AlphaTest#later");
        assertThat(r.cases().stream().filter(c -> c.id().endsWith("#bad")).findFirst().orElseThrow().message())
                .isEqualTo("expected 1 but was 2");
    }

    @Test
    void takesTheMessageFromTheElementTextWhenThereIsNoAttribute() throws Exception {
        Fixtures.write(repo.resolve("target/surefire-reports/TEST-p.B.xml"),
                "<testsuite><testcase name=\"m\" classname=\"p.B\"><failure>\n  java.lang.AssertionError: nope\n\tat x</failure></testcase></testsuite>");
        assertThat(SurefireReports.read(repo, null).cases().get(0).message()).isEqualTo("java.lang.AssertionError: nope");
    }

    @Test
    void ignoresReportsFromBeforeTheRunAndFilesThatAreNotReports() throws Exception {
        Fixtures.report(repo, "", "p.OldTest", "a");
        Path old = repo.resolve("target/surefire-reports/TEST-p.OldTest.xml");
        Files.setLastModifiedTime(old, FileTime.from(Instant.parse("2020-01-01T00:00:00Z")));
        Fixtures.write(repo.resolve("target/surefire-reports/p.OldTest.txt"), "text");
        Fixtures.write(repo.resolve("node_modules/x/target/surefire-reports/TEST-p.Z.xml"), "<testsuite><testcase name=\"z\" classname=\"p.Z\"/></testsuite>");
        assertThat(SurefireReports.read(repo, Instant.parse("2026-01-01T00:00:00Z")).run()).isZero();
        assertThat(SurefireReports.read(repo, null).run()).isEqualTo(1);
    }

    @Test
    void aBrokenReportIsSkippedAndDoctypesAreRefused() throws Exception {
        Fixtures.write(repo.resolve("target/surefire-reports/TEST-p.Broken.xml"), "<testsuite><testcase name=");
        Fixtures.write(repo.resolve("target/surefire-reports/TEST-p.Evil.xml"),
                "<!DOCTYPE x [<!ENTITY e SYSTEM \"file:///etc/passwd\">]><testsuite><testcase name=\"&e;\" classname=\"p.Evil\"/></testsuite>");
        Fixtures.report(repo, "", "p.Good", "fine");
        SurefireReports.Report r = SurefireReports.read(repo, null);
        assertThat(r.cases()).extracting(SurefireReports.Case::id).contains("p.Good#fine").doesNotContain("p.Evil#root:");
    }

    @Test
    void testIdDropsTheEmptyParenthesesOfJUnit5Names() {
        assertThat(SurefireReports.testId("p.C", "m()")).isEqualTo("p.C#m");
        assertThat(SurefireReports.testId("p.C", "m(String)")).isEqualTo("p.C#m(String)");
        assertThat(SurefireReports.testId(null, "x")).isEqualTo("x");
    }
}
