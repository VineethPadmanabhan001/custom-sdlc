package aisdlc.deps;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import aisdlc.core.TextFiles;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** WP60: {@code deps find} gives a line and its path, never a whole file, at most {@code --max}. */
class DepsFindTest {

    @TempDir
    Path tmp;

    Fixture fx;
    DepsMap.Result map;

    @BeforeEach
    void setUp() {
        fx = new Fixture(tmp);
        map = fx.map().build();
    }

    private List<String> find(String text, int max) {
        return DepsFind.find(map, fx.cache, text, max).hits().stream().map(DepsFind.Hit::toString).toList();
    }

    @Test
    void textGivesTheLinesThatHoldItWithTheirPathAndNumberAndWithoutCase() {
        assertThat(find("ordered", 20)).containsExactly(
                "com.acme.lib/alpha/2.1.0/sources/com/acme/alpha/AlphaClient.java:6: return \"ordered \" + id;");
        assertThat(find("SHARED FORMAT", 20)).containsExactly(
                "com.acme/acme-root/1/pom.xml:2: <!-- The root of the internal POMs: Rule R1, every service logs with the shared format. -->");
    }

    @Test
    void aClassNameGivesTheLineThatDeclaresItFirst() {
        List<String> hits = find("AlphaClient", 20);
        assertThat(hits.get(0)).isEqualTo("com.acme.lib/alpha/2.1.0/sources/com/acme/alpha/AlphaClient.java:4: public class AlphaClient {");
        assertThat(find("com.acme.alpha.spi.Hook", 20)).first()
                .isEqualTo("com.acme.lib/alpha/2.1.0/sources/com/acme/alpha/spi/Hook.java:3: public interface Hook {");
        // a qualified name that is not there gives no declaration from a file of the same simple name elsewhere
        assertThat(find("com.other.Hook", 20)).isEmpty();
    }

    @Test
    void aClassInTheSignaturesIsFoundThere() {
        assumeTrue(Fixture.jdk(), "needs a JDK (javac and javap)");
        fx.writeBinaryJars();
        map = fx.map().build();

        assertThat(find("BetaService", 20)).first()
                .isEqualTo("com.acme.lib/beta/1.4.0/signatures.txt:4: public class com.acme.beta.BetaService {");
        assertThat(find("com.acme.beta.BetaService", 1)).containsExactly(
                "com.acme.lib/beta/1.4.0/signatures.txt:4: public class com.acme.beta.BetaService {");
        assertThat(find("ping(int)", 20)).containsExactly("com.acme.lib/beta/1.4.0/signatures.txt:6: public java.lang.String ping(int);");
    }

    @Test
    void theHitsStopAtTheMaxAndSayThereAreMore() {
        DepsFind.Found all = DepsFind.find(map, fx.cache, "acme", 200);
        assertThat(all.more()).isFalse();
        assertThat(all.hits().size()).isGreaterThan(5);

        DepsFind.Found two = DepsFind.find(map, fx.cache, "acme", 2);
        assertThat(two.hits()).hasSize(2);
        assertThat(two.more()).isTrue();
        assertThat(two.hits()).isEqualTo(all.hits().subList(0, 2));
        assertThat(DepsFind.find(map, fx.cache, "acme", 0).hits()).hasSize(1); // at least one
        assertThat(DepsFind.find(map, fx.cache, "  ", 20).hits()).isEmpty();
        assertThat(DepsFind.find(null, fx.cache, "acme", 20).hits()).isEmpty();
    }

    @Test
    void aLongLineIsCutAndControlCharactersAreDropped() {
        TextFiles.write(fx.cache.resolve("com.acme.lib/alpha/2.1.0/sources/long.txt"), "needle " + "x".repeat(500) + "\n\u001b[2Jneedle2\n");
        List<String> hits = find("needle", 20);
        assertThat(hits.get(0)).endsWith(" [...]").hasSizeLessThan(300);
        assertThat(hits.get(1)).isEqualTo("com.acme.lib/alpha/2.1.0/sources/long.txt:2: [2Jneedle2");
    }

    @Test
    void onlyTheFoldersOfTheMapsArtifactsAreSearchedAndNotTheCacheRecord() {
        TextFiles.write(fx.cache.resolve("com.other/elsewhere/1/sources/x.java"), "acme-only-here\n");
        assertThat(find("acme-only-here", 20)).isEmpty();
        assertThat(find("\"api\"", 20)).isEmpty(); // deps-cache.json is not searched
        assertThat(find("logo", 20)).isEmpty();
    }
}
