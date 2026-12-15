package aisdlc.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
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
        // docsGroups is the one network key a team may set: the effective list is core plus the groups named
        assertThat(c.getStringList("network.docsGroups")).containsExactly("core", "azure");
        assertThat(c.getString("guards.form")).isEqualTo("powershell");
        assertThat(c.get("guards.fixed")).isNull();
        assertThat(c.getString("ui.runtime.source")).isEqualTo("cli");
        // the repo's value is dropped; the built-in default (slice 1c section 4: empty) applies
        assertThat(c.getString("ui.runtime.cliPath")).isEmpty();
        // other keys of the same parents are still allowed
        assertThat(c.getStringList("guards.webTools")).containsExactly("only");
        assertThat(c.getString("branches.prefix")).isEqualTo("team");
        assertThat(c.warnings()).containsExactlyInAnyOrder(
                "team.yaml: 'contract.tests' can only be set in platform.yaml; ignored",
                "team.yaml: 'network.docsHosts' can only be set in platform.yaml; ignored",
                ".aisdlc/config.yaml: 'guards.form' can only be set in platform.yaml; ignored",
                ".aisdlc/config.yaml: 'guards.fixed.a' can only be set in platform.yaml; ignored",
                ".aisdlc/config.yaml: 'ui.runtime.cliPath' can only be set in platform.yaml; ignored",
                ".aisdlc/config.yaml: 'ui.runtime.mode' can only be set in platform.yaml; ignored");
    }

    @Test
    void everyUiKeyIsPlatformOnlyAndATeamOrRepoValueIsDroppedWithAWarning() throws Exception {
        // slice 1c, O-74: the ui keys describe the machine, so only platform.yaml (and the probe layer) set them
        Locations loc = locations("ui: { port: 4000, sdk: legacy }\n",
                "ui: { port: 8080, openBrowser: false, sdk: current, disabledMcpServers: [], activity: { items: 5 } }\n"
                        + "branches: { prefix: team }\n");
        write(tmp.resolve("repo/.aisdlc/config.yaml"),
                "ui:\n  agentStep: { timeoutMinutes: 9 }\n  runtime: { source: mirror, cliPath: x }\n  newKey: 1\n");
        Config c = Config.load(tmp.resolve("repo"), loc);
        assertThat(c.getInt("ui.port")).isEqualTo(4000);
        assertThat(c.getBool("ui.openBrowser")).isTrue();
        assertThat(c.getString("ui.sdk")).isEqualTo("legacy");
        assertThat(c.getStringList("ui.disabledMcpServers")).containsExactly("github-mcp-server", "githubiq");
        assertThat(c.getInt("ui.activity.items")).isEqualTo(2000);
        assertThat(c.getInt("ui.agentStep.timeoutMinutes")).isZero();
        assertThat(c.getString("ui.runtime.source")).isEqualTo("cli");
        assertThat(c.getString("ui.runtime.cliPath")).isEmpty();
        assertThat(c.get("ui.newKey")).isNull();
        // a key outside ui still merges
        assertThat(c.getString("branches.prefix")).isEqualTo("team");
        assertThat(c.warnings()).containsExactlyInAnyOrder(
                "team.yaml: 'ui.port' can only be set in platform.yaml; ignored",
                "team.yaml: 'ui.openBrowser' can only be set in platform.yaml; ignored",
                "team.yaml: 'ui.sdk' can only be set in platform.yaml; ignored",
                "team.yaml: 'ui.disabledMcpServers' can only be set in platform.yaml; ignored",
                "team.yaml: 'ui.activity' can only be set in platform.yaml; ignored",
                ".aisdlc/config.yaml: 'ui.agentStep' can only be set in platform.yaml; ignored",
                ".aisdlc/config.yaml: 'ui.runtime.source' can only be set in platform.yaml; ignored",
                ".aisdlc/config.yaml: 'ui.runtime.cliPath' can only be set in platform.yaml; ignored",
                ".aisdlc/config.yaml: 'ui.newKey' can only be set in platform.yaml; ignored");
    }

    @Test
    void theUiDefaultsAreSection4s() {
        // the built-in defaults, and the real platform.yaml, give the values of slice 1c section 4
        Path platform = Path.of("..", "platform").toAbsolutePath().normalize();
        Config builtIn = Config.load(tmp.resolve("r1"), Locations.of(null, null));
        Config real = Config.load(tmp.resolve("r2"), Locations.of(platform, null));
        for (Config c : new Config[] {builtIn, real}) {
            assertThat(c.getInt("ui.port")).isZero();
            assertThat(c.getBool("ui.openBrowser")).isTrue();
            assertThat(c.getString("ui.sdk")).isEqualTo("legacy");
            assertThat(c.getString("ui.runtime.source")).isEqualTo("cli");
            assertThat(c.getString("ui.runtime.cliPath")).isEmpty();
            assertThat(c.getString("ui.runtime.mode")).isEqualTo("in-process");
            assertThat(c.getInt("ui.agentStep.timeoutMinutes")).isZero();
            assertThat(c.getStringList("ui.disabledMcpServers")).containsExactly("github-mcp-server", "githubiq");
            assertThat(c.getInt("ui.activity.items")).isEqualTo(2000);
            assertThat(c.getInt("ui.activity.outputLines")).isEqualTo(500);
            assertThat(c.warnings()).isEmpty();
        }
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

    // ---- slice 1b ----

    @Test
    void theNewKeysHaveDefaultsAndGuardsFormDefaultsToJava() {
        Config c = Config.load(tmp.resolve("repo"), Locations.of(null, null));
        assertThat(c.getString("guards.form")).isEqualTo("java");
        assertThat(c.getString("agents.plan")).isEqualTo("aisdlc:planner");
        assertThat(c.getString("agents.build")).isEqualTo("aisdlc:builder");
        assertThat(c.getString("agents.build-escalation")).isEqualTo("aisdlc:builder-opus");
        assertThat(c.getString("agents.review")).isEqualTo("aisdlc:reviewer");
        assertThat(c.getString("agents.late-answer")).isEqualTo("aisdlc:griller");
        for (String stage : new String[] {"plan", "plan-pr", "build", "review", "phase-pr", "finish", "coverage"}) {
            assertThat(c.getBool("checks." + stage + ".blocking")).as(stage).isFalse();
        }
        assertThat(c.getInt("plan.attempts")).isEqualTo(2);
        assertThat(c.getInt("plan.phase.maxTasks")).isEqualTo(8);
        assertThat(c.getInt("build.attemptsPerAgent")).isEqualTo(2);
        assertThat(c.getString("build.javaHome")).isEmpty();
        assertThat(c.getStringList("precheck.command")).containsExactly("{mvnw}", "-B", "-ntp", "clean", "verify");
        assertThat(c.getInt("precheck.timeoutMinutes")).isEqualTo(30);
        assertThat(c.getBool("precheck.inStep")).isTrue();
        assertThat(c.getStringList("test.command")).containsExactly("{mvnw}", "-B", "-ntp", "test", "-Dtest={selector}",
                "-Dsurefire.failIfNoSpecifiedTests=false");
        assertThat(c.getInt("test.timeoutMinutes")).isEqualTo(15);
        assertThat(c.getInt("review.maxRounds")).isEqualTo(3);
        assertThat(c.getString("contract.validatorVersion")).isEqualTo("2.44.9");
        assertThat(c.getString("contract.testPackage")).isEmpty();
        assertThat(c.getString("branches.remote")).isEqualTo("origin");
        assertThat(c.getString("network.route")).isEqualTo("java");
        assertThat(c.getInt("network.docs.maxChars")).isEqualTo(60000);
        assertThat(c.getInt("network.docs.maxUrlLength")).isEqualTo(300);
        assertThat(c.getInt("network.docs.maxRedirects")).isEqualTo(5);
        assertThat(c.getInt("network.docs.timeoutSeconds")).isEqualTo(20);
        assertThat(c.getMap("teams")).isEmpty();
        assertThat(c.getInt("lint.maxLines.skill")).isEqualTo(60);
        assertThat(c.getInt("lint.maxLines.agent")).isEqualTo(250);
        assertThat(c.warnings()).isEmpty();
    }

    @Test
    void theRealPlatformYamlHoldsTheSameNewKeysAsTheDefaults() {
        Path platform = Path.of("..", "platform").toAbsolutePath().normalize();
        Config fromFile = Config.load(tmp.resolve("repo"), Locations.of(platform, null));
        Config defaults = Config.load(tmp.resolve("repo"), Locations.of(null, null));
        for (String key : new String[] {"agents.plan", "agents.build", "agents.build-escalation", "agents.review",
            "agents.late-answer", "checks.coverage.blocking", "plan.attempts", "plan.phase.maxTasks", "build.attemptsPerAgent",
            "build.javaHome", "precheck.timeoutMinutes", "precheck.inStep", "test.timeoutMinutes", "review.maxRounds",
            "contract.validatorVersion", "contract.testPackage", "branches.remote", "network.route", "network.docs.maxChars",
            "network.docs.maxUrlLength", "network.docs.maxRedirects", "network.docs.timeoutSeconds", "lint.maxLines.skill",
            "lint.maxLines.agent", "guards.form"}) {
            assertThat(fromFile.get(key)).as(key).isEqualTo(defaults.get(key));
        }
        assertThat(fromFile.getStringList("precheck.command")).isEqualTo(defaults.getStringList("precheck.command"));
        assertThat(fromFile.getStringList("test.command")).isEqualTo(defaults.getStringList("test.command"));
        assertThat(fromFile.getMap("teams")).isEmpty();
        assertThat(fromFile.warnings()).isEmpty();
    }

    @Test
    void aTeamsDocsGroupsAreMergedWithCoreAndTheReposToo() throws Exception {
        Locations loc = locations("network: { docsGroups: [core, data] }\n",
                "network: { docsGroups: [azure, data] }\n");
        write(tmp.resolve("repo/.aisdlc/config.yaml"), "network:\n  docsGroups: [messaging]\n");
        Config c = Config.load(tmp.resolve("repo"), loc);
        assertThat(c.docsGroups()).containsExactly("core", "data", "azure", "messaging");
        assertThat(c.getStringList("network.docsGroups")).containsExactly("core", "data", "azure", "messaging");
        assertThat(c.warnings()).isEmpty();
    }

    @Test
    void coreIsAlwaysOnEvenWhenNobodyNamesIt() throws Exception {
        assertThat(Config.load(tmp.resolve("r1"), locations("network: { docsGroups: [] }\n", null)).docsGroups())
                .containsExactly("core");
        assertThat(Config.load(tmp.resolve("r2"), locations(null, "network: { docsGroups: [aws] }\n")).docsGroups())
                .containsExactly("core", "aws");
        assertThat(Config.of(Map.of(), Map.of(), Map.of()).docsGroups()).containsExactly("core");
    }

    @Test
    void aTeamsDocsHostsAreDroppedWithAWarningButItsGroupsStay() throws Exception {
        Locations loc = locations("network: { docsGroups: [core], docsHosts: { core: [docs.oracle.com] } }\n",
                "network: { docsGroups: [azure], docsHosts: { azure: [evil.example.com], extra: [x.example.com] }, route: powershell }\n");
        Config c = Config.load(tmp.resolve("repo"), loc);
        assertThat(c.docsGroups()).containsExactly("core", "azure");
        assertThat(c.getStringList("network.docsHosts.core")).containsExactly("docs.oracle.com");
        assertThat(c.get("network.docsHosts.azure")).isNull();
        assertThat(c.get("network.docsHosts.extra")).isNull();
        assertThat(c.getString("network.route")).isEqualTo("java");
        assertThat(c.warnings()).containsExactlyInAnyOrder(
                "team.yaml: 'network.docsHosts' can only be set in platform.yaml; ignored",
                "team.yaml: 'network.route' can only be set in platform.yaml; ignored");
    }

    @Test
    void aBadDocsGroupsValueIsIgnoredWithAWarning() throws Exception {
        Locations loc = locations(null, "network: { docsGroups: { a: b } }\n");
        Config c = Config.load(tmp.resolve("repo"), loc);
        assertThat(c.docsGroups()).containsExactly("core");
        assertThat(c.warnings()).anyMatch(w -> w.contains("network.docsGroups") && w.contains("list"));
    }

    @Test
    void theNewPlatformOnlyKeysAreDroppedFromTeamAndRepo() throws Exception {
        Locations loc = locations("build: { javaHome: 'C:/jdk25' }\nteams: { alpha: { repo: 'https://example.invalid/a.git' } }\n",
                "build: { javaHome: other, attemptsPerAgent: 3 }\nteams: { beta: { repo: x } }\nlint: { maxLines: { skill: 999 } }\n");
        write(tmp.resolve("repo/.aisdlc/config.yaml"), "build:\n  javaHome: mine\nlint:\n  maxLines:\n    agent: 1\n");
        Config c = Config.load(tmp.resolve("repo"), loc);
        assertThat(c.getString("build.javaHome")).isEqualTo("C:/jdk25");
        assertThat(c.getInt("build.attemptsPerAgent")).isEqualTo(3);
        assertThat(c.getMap("teams")).containsOnlyKeys("alpha");
        assertThat(c.getInt("lint.maxLines.skill")).isEqualTo(60);
        assertThat(c.getInt("lint.maxLines.agent")).isEqualTo(250);
        assertThat(c.warnings()).containsExactlyInAnyOrder(
                "team.yaml: 'build.javaHome' can only be set in platform.yaml; ignored",
                "team.yaml: 'teams.beta' can only be set in platform.yaml; ignored",
                "team.yaml: 'lint.maxLines' can only be set in platform.yaml; ignored",
                ".aisdlc/config.yaml: 'build.javaHome' can only be set in platform.yaml; ignored",
                ".aisdlc/config.yaml: 'lint.maxLines' can only be set in platform.yaml; ignored");
    }

    @Test
    void theProbeLayerSitsRightAbovePlatformYamlAndBelowTeamAndRepo() throws Exception {
        Path user = tmp.resolve("user");
        write(user.resolve("platform.local.yaml"), String.join("\n",
                "guards: { form: powershell }",
                "network: { route: powershell }",
                "watch: { source: hooks }",
                "ui: { sdk: legacy, runtime: { source: cli, cliPath: copilot } }",
                "models: { tiers: { strong: claude-opus-5.5 } }",
                "precheck: { inStep: false }",
                ""));
        Locations base = locations("guards: { form: java }\nnetwork: { route: java }\nmodels: { tiers: { strong: s, standard: t } }\n",
                "branches: { prefix: team }\n");
        Locations loc = Locations.of(base.platformHome(), base.teamDir(), user);
        Config c = Config.load(tmp.resolve("repo"), loc);
        assertThat(c.getString("guards.form")).isEqualTo("powershell");
        assertThat(c.getString("network.route")).isEqualTo("powershell");
        assertThat(c.getString("watch.source")).isEqualTo("hooks");
        assertThat(c.getString("ui.sdk")).isEqualTo("legacy");
        assertThat(c.getString("ui.runtime.source")).isEqualTo("cli");
        assertThat(c.getString("ui.runtime.cliPath")).isEqualTo("copilot");
        assertThat(c.getString("models.tiers.strong")).isEqualTo("claude-opus-5.5");
        assertThat(c.getString("models.tiers.standard")).isEqualTo("t");
        assertThat(c.getString("branches.prefix")).isEqualTo("team");
        assertThat(c.getBool("precheck.inStep", true)).as("a probe key since A-23 (check 13)").isFalse();
        assertThat(c.warnings()).isEmpty();
        // it is still the platform level: a team cannot override what the probe wrote
        write(tmp.resolve("repo/.aisdlc/config.yaml"), "guards: { form: java }\n");
        Config again = Config.load(tmp.resolve("repo"), loc);
        assertThat(again.getString("guards.form")).isEqualTo("powershell");
        assertThat(again.warnings()).hasSize(1);
    }

    @Test
    void otherKeysInTheProbeLayerAreIgnoredWithWarnings() throws Exception {
        Path user = tmp.resolve("user");
        write(user.resolve("platform.local.yaml"), String.join("\n",
                "guards: { form: powershell, webTools: [x] }",
                "branches: { prefix: sneaky }",
                "contract: { tests: off }",
                "network: { route: powershell, docsGroups: [aws], docsHosts: { core: [evil.example.com] } }",
                "build: { javaHome: other }",
                "agents: { build: team-x:coder }",
                "ui: { sdk: current, runtime: { mode: spawned }, other: 1 }",
                "models: { agents: { builder: strong }, tiers: { standard: ok } }",
                ""));
        Locations loc = Locations.of(null, null, user);
        Config c = Config.load(tmp.resolve("repo"), loc);
        // the allowed keys apply
        assertThat(c.getString("guards.form")).isEqualTo("powershell");
        assertThat(c.getString("network.route")).isEqualTo("powershell");
        assertThat(c.getString("ui.sdk")).isEqualTo("current");
        assertThat(c.getString("ui.runtime.mode")).isEqualTo("spawned");
        assertThat(c.getString("models.tiers.standard")).isEqualTo("ok");
        // the others do not
        assertThat(c.getStringList("guards.webTools")).contains("web_fetch");
        assertThat(c.getString("branches.prefix")).isEqualTo("aisdlc");
        assertThat(c.getString("contract.tests")).isEqualTo("on");
        assertThat(c.docsGroups()).containsExactly("core");
        assertThat(c.getMap("network.docsHosts")).isEmpty();
        assertThat(c.getString("build.javaHome")).isEmpty();
        assertThat(c.getString("agents.build")).isEqualTo("aisdlc:builder");
        assertThat(c.get("ui.other")).isNull();
        assertThat(c.get("models.agents.builder")).isNull();
        assertThat(c.warnings()).containsExactlyInAnyOrder(
                "platform.local.yaml: 'guards.webTools' is not a setting the probe may write; ignored",
                "platform.local.yaml: 'branches.prefix' is not a setting the probe may write; ignored",
                "platform.local.yaml: 'contract.tests' is not a setting the probe may write; ignored",
                "platform.local.yaml: 'network.docsGroups' is not a setting the probe may write; ignored",
                "platform.local.yaml: 'network.docsHosts.core' is not a setting the probe may write; ignored",
                "platform.local.yaml: 'build.javaHome' is not a setting the probe may write; ignored",
                "platform.local.yaml: 'agents.build' is not a setting the probe may write; ignored",
                "platform.local.yaml: 'ui.other' is not a setting the probe may write; ignored",
                "platform.local.yaml: 'models.agents.builder' is not a setting the probe may write; ignored");
    }

    @Test
    void noProbeFileOrNoUserHomeMeansNoProbeLayer() throws Exception {
        assertThat(Config.load(tmp.resolve("r1"), Locations.of(null, null, tmp.resolve("empty-user"))).warnings()).isEmpty();
        assertThat(Locations.of(null, null).probeLayerFile()).isNull();
        assertThat(Locations.of(null, null, tmp.resolve("u")).probeLayerFile().getFileName().toString())
                .isEqualTo("platform.local.yaml");
    }

    /** D-082: a team or a repo can let every read ask and add files that always ask; it cannot loosen either. */
    @Test
    void approvalsCanOnlyBeMadeStricterBelowThePlatform() {
        Map<String, Object> platform = Map.of("approvals", Map.of("repoReads", "allow", "askFirst", List.of(".env", "*.pem")));
        Config stricter = Config.of(platform, Map.of("approvals", Map.of("askFirst", List.of("*.key"))),
                Map.of("approvals", Map.of("repoReads", "ask", "askFirst", List.of("secrets/**", ".env"))));
        assertThat(stricter.getString("approvals.repoReads")).isEqualTo("ask");
        assertThat(stricter.getStringList("approvals.askFirst")).containsExactly(".env", "*.pem", "*.key", "secrets/**");
        assertThat(stricter.warnings()).isEmpty();

        Config looser = Config.of(Map.of("approvals", Map.of("repoReads", "ask", "askFirst", List.of(".env"))), Map.of(),
                Map.of("approvals", Map.of("repoReads", "allow", "askFirst", List.of())));
        assertThat(looser.getString("approvals.repoReads")).isEqualTo("ask");
        assertThat(looser.getStringList("approvals.askFirst")).containsExactly(".env");
        assertThat(looser.warnings()).singleElement().asString().contains("approvals.repoReads").contains("can only be 'ask' here");
    }
}
