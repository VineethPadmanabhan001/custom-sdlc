package aisdlc.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ConfigTest {

    @TempDir
    Path tmp;

    private Path write(Path file, String text) throws Exception {
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
        return file;
    }

    private Locations locations(String platformYaml, String teamYaml) throws Exception {
        Path home = tmp.resolve("home");
        Path team = tmp.resolve("team");
        Files.createDirectories(home);
        Files.createDirectories(team);
        if (platformYaml != null) {
            write(home.resolve("platform.yaml"), platformYaml);
        }
        if (teamYaml != null) {
            write(team.resolve("team.yaml"), teamYaml);
        }
        return Locations.of(home, team);
    }

    @Test
    void builtInDefaultsApplyWithoutAnyFile() {
        Config c = Config.load(tmp.resolve("repo"), Locations.of(null, null));
        assertThat(c.getString("branches.prefix")).isEqualTo("aisdlc");
        assertThat(c.getInt("steps.leaseMinutes", 0)).isEqualTo(240);
        assertThat(c.getBool("checks.start.blocking", true)).isFalse();
        assertThat(c.getString("contract.tests")).isEqualTo("on");
        assertThat(c.warnings()).isEmpty();
    }

    @Test
    void domainOverTeamOverPlatformKeyByKey() throws Exception {
        Locations loc = locations("branches: { prefix: plat, base: main }\nsteps: { leaseMinutes: 100 }\ngrill: { maxRounds: 5 }\n",
                "branches: { prefix: team }\nsteps: { leaseMinutes: 200 }\n");
        write(tmp.resolve("repo/.aisdlc/config.yaml"), "steps:\n  leaseMinutes: 300\n");
        Config c = Config.load(tmp.resolve("repo"), loc);
        assertThat(c.getInt("steps.leaseMinutes")).isEqualTo(300);
        assertThat(c.getString("branches.prefix")).isEqualTo("team");
        assertThat(c.getString("branches.base")).isEqualTo("main");
        assertThat(c.getInt("grill.maxRounds")).isEqualTo(5);
        assertThat(c.warnings()).isEmpty();
    }

    @Test
    void mapsMergeRecursivelyListsAndScalarsReplace() throws Exception {
        Locations loc = locations("agents: { grill: a, clarify: b }\nlist: [1, 2, 3]\n", null);
        write(tmp.resolve("repo/.aisdlc/config.yaml"), "agents: { grill: z }\nlist: [9]\n");
        Config c = Config.load(tmp.resolve("repo"), loc);
        assertThat(c.getString("agents.grill")).isEqualTo("z");
        assertThat(c.getString("agents.clarify")).isEqualTo("b");
        assertThat(c.getList("list")).containsExactly(9);
    }

    @Test
    void emptyValueInUpperLevelDoesNotWipeLowerLevel() throws Exception {
        Locations loc = locations("branches: { prefix: plat }\n", null);
        write(tmp.resolve("repo/.aisdlc/config.yaml"), "branches:\n");
        assertThat(Config.load(tmp.resolve("repo"), loc).getString("branches.prefix")).isEqualTo("plat");
    }

    @Test
    void platformOnlyKeysInTeamAndDomainAreIgnoredWithWarnings() throws Exception {
        Locations loc = locations("contract: { tests: \"on\" }\nguards: { form: powershell }\nnetwork: { docsGroups: [core] }\n"
                + "ui: { runtime: { source: cli } }\n",
                "contract: { tests: off }\nnetwork: { docsGroups: [core, azure], docsHosts: { x: [y] } }\nbranches: { prefix: team }\n");
        write(tmp.resolve("repo/.aisdlc/config.yaml"),
                "guards: { form: java, fixed: { a: 1 }, webTools: [only] }\nui: { runtime: { cliPath: x, mode: spawned } }\n");
        Config c = Config.load(tmp.resolve("repo"), loc);
        assertThat(c.getString("contract.tests")).isEqualTo("on");
        assertThat(c.getStringList("network.docsGroups")).containsExactly("core");
        assertThat(c.getString("guards.form")).isEqualTo("powershell");
        assertThat(c.get("guards.fixed")).isNull();
        assertThat(c.getString("ui.runtime.source")).isEqualTo("cli");
        assertThat(c.get("ui.runtime.cliPath")).isNull();
        // other keys of the same parents are still allowed
        assertThat(c.getStringList("guards.webTools")).containsExactly("only");
        assertThat(c.getString("branches.prefix")).isEqualTo("team");
        assertThat(c.warnings()).containsExactlyInAnyOrder(
                "team.yaml: 'contract.tests' can only be set in platform.yaml; ignored",
                "team.yaml: 'network.docsGroups' can only be set in platform.yaml; ignored",
                "team.yaml: 'network.docsHosts' can only be set in platform.yaml; ignored",
                ".aisdlc/config.yaml: 'guards.form' can only be set in platform.yaml; ignored",
                ".aisdlc/config.yaml: 'guards.fixed.a' can only be set in platform.yaml; ignored",
                ".aisdlc/config.yaml: 'ui.runtime.cliPath' can only be set in platform.yaml; ignored",
                ".aisdlc/config.yaml: 'ui.runtime.mode' can only be set in platform.yaml; ignored");
    }

    @Test
    void contractTestsBooleanFromYamlBecomesOnOrOff() throws Exception {
        Config on = Config.load(tmp.resolve("r1"), locations("contract:\n  tests: true\n", null));
        assertThat(on.getString("contract.tests")).isEqualTo("on");
        Config off = Config.of(Map.of("contract", Map.of("tests", false)), Map.of(), Map.of());
        assertThat(off.getString("contract.tests")).isEqualTo("off");
    }

    @Test
    void contractTestsBareOnAndQuotedValuesAreStrings() throws Exception {
        assertThat(Config.load(tmp.resolve("r1"), locations("contract:\n  tests: on\n", null)).getString("contract.tests"))
                .isEqualTo("on");
        assertThat(Config.load(tmp.resolve("r2"), locations("contract:\n  tests: report\n", null)).getString("contract.tests"))
                .isEqualTo("report");
        assertThat(Config.load(tmp.resolve("r3"), locations("contract:\n  tests: \"off\"\n", null)).getString("contract.tests"))
                .isEqualTo("off");
    }

    @Test
    void loadsTheRealPlatformYamlWhenAisdlcHomePointsAtFrameworkPlatform() {
        Path platform = Path.of("..", "platform").toAbsolutePath().normalize();
        assertThat(platform.resolve("platform.yaml")).exists();
        Locations loc = Locations.from(name -> Locations.ENV_HOME.equals(name) ? platform.toString() : null);
        assertThat(loc.platformHome()).isEqualTo(platform);
        assertThat(loc.teamDir()).isNull();
        Config c = Config.load(tmp.resolve("repo"), loc);
        assertThat(c.warnings()).isEmpty();
        assertThat(c.getString("branches.prefix")).isEqualTo("aisdlc");
        assertThat(c.getString("branches.base")).isEqualTo("main");
        assertThat(c.getInt("steps.leaseMinutes")).isEqualTo(240);
        assertThat(c.getInt("grill.maxRounds")).isEqualTo(3);
        assertThat(c.getString("agents.grill")).isEqualTo("aisdlc:griller");
        assertThat(c.getBool("clarifications.scenarios", true)).isFalse();
        assertThat(c.getString("contract.tests")).isEqualTo("on");
        assertThat(c.getString("guards.form")).isEqualTo("java");
        assertThat(new ModelResolver(c).configured("aisdlc:griller")).contains("claude-sonnet-5.5");
        assertThat(c.getStringList("guards.webTools")).contains("web_fetch");
        assertThat(c.getStringList("network.docsGroups")).containsExactly("core");
        // proof that the file was read, not only the built-in defaults: the catalogue is in platform.yaml
        assertThat(c.getMap("network.docsHosts")).containsKey("core");
        assertThat(c.getStringList("network.docsHosts.core")).contains("docs.oracle.com");
    }

    @Test
    void tolerantTypedGetters() throws Exception {
        Locations loc = locations("a: { n: \"12\", b: yes, c: off, s: text, l: [x, y], m: { k: v } }\n", null);
        Config c = Config.load(tmp.resolve("repo"), loc);
        assertThat(c.getInt("a.n")).isEqualTo(12);
        assertThat(c.getBool("a.b")).isTrue();
        assertThat(c.getBool("a.c")).isFalse();
        assertThat(c.getString("a.s")).isEqualTo("text");
        assertThat(c.getString("a.l")).isNull();
        assertThat(c.getStringList("a.l")).containsExactly("x", "y");
        assertThat(c.getMap("a.m")).containsEntry("k", "v");
        assertThat(c.getString("a.none", "dflt")).isEqualTo("dflt");
        assertThat(c.getInt("a.none", 7)).isEqualTo(7);
        assertThat(c.getList("a.none")).isEmpty();
        assertThat(c.getMap("a.none")).isEmpty();
        assertThat(c.has("a.s")).isTrue();
        assertThat(c.has("a.zzz")).isFalse();
        assertThatThrownBy(() -> c.getInt("a.s")).isInstanceOf(AisdlcException.class);
        assertThatThrownBy(() -> c.getBool("a.s")).isInstanceOf(AisdlcException.class);
        assertThatThrownBy(() -> c.getMap("a.s")).isInstanceOf(AisdlcException.class);
    }

    @Test
    void brokenYamlGivesUsageErrorNamingTheFile() throws Exception {
        write(tmp.resolve("repo/.aisdlc/config.yaml"), "a: [unclosed\n");
        assertThatThrownBy(() -> Config.load(tmp.resolve("repo"), Locations.of(null, null)))
                .isInstanceOfSatisfying(AisdlcException.class, e -> {
                    assertThat(e.exitCode()).isEqualTo(2);
                    assertThat(e.getMessage()).contains("config.yaml");
                });
    }

    @Test
    void returnedMapsAreCopies() {
        Config c = Config.load(tmp.resolve("repo"), Locations.of(null, null));
        c.getMap("branches").put("prefix", "changed");
        c.toMap().clear();
        assertThat(c.getString("branches.prefix")).isEqualTo("aisdlc");
    }
}
