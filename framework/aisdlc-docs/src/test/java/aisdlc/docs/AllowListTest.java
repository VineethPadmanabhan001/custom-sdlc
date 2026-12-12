package aisdlc.docs;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.Config;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AllowListTest {

    private static Map<String, Object> hosts() {
        return Map.of(
                "core", List.of("docs.spring.io", "docs.jboss.org/hibernate/", Map.of("host", "docs.oracle.com/en/java", "params", List.of("version", "lang"))),
                "azure", List.of("learn.microsoft.com"),
                "data", List.of("redis.io"));
    }

    @Test
    void onlyEnabledGroupsAreInTheList() {
        AllowList l = AllowList.of(hosts(), List.of("core", "azure"));
        assertThat(l.entries()).extracting(AllowList.Entry::host)
                .containsExactly("docs.spring.io", "docs.jboss.org", "docs.oracle.com", "learn.microsoft.com");
    }

    @Test
    void anEntryHasAPathPrefixThatEndsWithASlash() {
        AllowList l = AllowList.of(hosts(), List.of("core"));
        assertThat(l.entries().get(1).pathPrefix()).isEqualTo("/hibernate/");
        assertThat(l.entries().get(0).pathPrefix()).isEqualTo("/");
        assertThat(l.entries().get(2).pathPrefix()).isEqualTo("/en/java/");
        assertThat(l.entries().get(2).params()).containsExactlyInAnyOrder("version", "lang");
        assertThat(l.entries().get(0).params()).isEmpty();
    }

    @Test
    void aHostMatchesExactlyNotItsSubdomains() {
        AllowList l = AllowList.of(hosts(), List.of("core"));
        assertThat(l.matching("docs.spring.io", "/x")).hasSize(1);
        assertThat(l.matching("www.docs.spring.io", "/x")).isEmpty();
        assertThat(l.matching("spring.io", "/x")).isEmpty();
        assertThat(l.matching("evil-docs.spring.io", "/x")).isEmpty();
    }

    @Test
    void aPathPrefixMatchesOnASegmentBoundary() {
        AllowList l = AllowList.of(hosts(), List.of("core"));
        assertThat(l.matching("docs.jboss.org", "/hibernate/orm/6.0/")).hasSize(1);
        assertThat(l.matching("docs.jboss.org", "/hibernate")).hasSize(1);
        assertThat(l.matching("docs.jboss.org", "/hibernate-evil/")).isEmpty();
        assertThat(l.matching("docs.jboss.org", "/other/")).isEmpty();
    }

    @Test
    void entriesThatAreNotUnderstoodAreDroppedWithAWarning() {
        Map<String, Object> bad = Map.of("core", List.of("https://docs.spring.io", "*.spring.io", "a b.com",
                "ok.example/../x", Map.of("host", "p.example", "params", "version"), Map.of("params", List.of("a")),
                Map.of("host", "q.example", "extra", 1), 42, "fine.example"));
        AllowList l = AllowList.of(bad, List.of("core"));
        assertThat(l.entries()).extracting(AllowList.Entry::host).containsExactly("fine.example");
        assertThat(l.warnings()).hasSize(8);
    }

    @Test
    void aGroupThatIsNotAListIsIgnored() {
        AllowList l = AllowList.of(Map.of("core", "docs.spring.io"), List.of("core"));
        assertThat(l.entries()).isEmpty();
        assertThat(l.warnings()).hasSize(1);
    }

    @Test
    void hostsAreLowerCased() {
        AllowList l = AllowList.of(Map.of("core", List.of("Docs.Spring.IO")), List.of("core"));
        assertThat(l.entries().get(0).host()).isEqualTo("docs.spring.io");
    }

    // ---- groups from the merged configuration (DD-21, O-9) ----

    private static Map<String, Object> platform() {
        return Map.of("network", Map.of("docsGroups", List.of("core"), "docsHosts", hosts()));
    }

    @Test
    void onlyCoreIsOnByDefault() {
        Config c = Config.of(platform(), Map.of(), Map.of());
        assertThat(AllowList.from(c).entries()).extracting(AllowList.Entry::host)
                .containsExactly("docs.spring.io", "docs.jboss.org", "docs.oracle.com");
    }

    @Test
    void aTeamSwitchesOnGroupsButCannotAddHosts() {
        Map<String, Object> team = Map.of("network", Map.of("docsGroups", List.of("azure"),
                "docsHosts", Map.of("core", List.of("evil.example"), "azure", List.of("evil2.example"))));
        Config c = Config.of(platform(), team, Map.of());
        assertThat(AllowList.from(c).entries()).extracting(AllowList.Entry::host)
                .containsExactly("docs.spring.io", "docs.jboss.org", "docs.oracle.com", "learn.microsoft.com");
        assertThat(c.warnings()).anyMatch(w -> w.contains("network.docsHosts"));
    }

    @Test
    void aRepoCanSwitchOnGroupsToo() {
        Map<String, Object> repo = Map.of("network", Map.of("docsGroups", List.of("data")));
        Config c = Config.of(platform(), Map.of(), repo);
        assertThat(AllowList.from(c).entries()).extracting(AllowList.Entry::host).contains("redis.io");
    }

    @Test
    void aTeamCannotSwitchCoreOff() {
        Map<String, Object> team = Map.of("network", Map.of("docsGroups", List.of()));
        Config c = Config.of(platform(), team, Map.of());
        assertThat(c.docsGroups()).contains("core");
        assertThat(AllowList.from(c).entries()).isNotEmpty();
    }

    @Test
    void theShippedCatalogueLoads() throws Exception {
        java.nio.file.Path file = java.nio.file.Path.of("..", "platform", "platform.yaml");
        org.junit.jupiter.api.Assumptions.assumeTrue(java.nio.file.Files.isRegularFile(file));
        Map<String, Object> platform = aisdlc.core.Json.readYamlMap(file);
        Config c = Config.of(platform, Map.of(), Map.of());
        AllowList l = AllowList.from(c);
        assertThat(l.warnings()).isEmpty();
        assertThat(l.entries()).extracting(AllowList.Entry::host).contains("docs.spring.io", "docs.oracle.com", "docs.jboss.org")
                .doesNotContain("learn.microsoft.com", "github.com");
    }
}
