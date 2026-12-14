package aisdlc.install;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.AisdlcException;
import aisdlc.core.Config;
import aisdlc.core.Git;
import aisdlc.core.Json;
import aisdlc.core.Locations;
import aisdlc.install.DoctorCheck.Status;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * WP56: knowledge sources at setup and update, the catalogue, doctor's list, and the open features a changed skill
 * touches (slice 2 spec section 8.5). Every source is a local git repo with release tags: no network.
 */
class KnowledgeInstallTest {

    private static final Path SAMPLES = Sandbox.PLATFORM.resolve("samples").resolve("team-kit").resolve("knowledge");

    /** A knowledge-only repo with release tags, on a local path, as a source's real repo would be on ADO. */
    private static final class Src {
        final Git git;

        Src(Path dir) {
            this.git = Git.init(dir);
        }

        Path root() {
            return git.root();
        }

        String url() {
            return root().toString().replace('\\', '/');
        }

        Src sample(String folder) {
            Sandbox.copy(SAMPLES.resolve(folder), root().resolve("knowledge").resolve(folder));
            return this;
        }

        Src file(String rel, String text) {
            FakeRunner.touch(root().resolve(rel), text);
            return this;
        }

        /** Commits everything and tags it; returns the commit. */
        String release(String tag) {
            git.run("add", "-A");
            String commit = git.commit("release " + tag);
            git.run("tag", "-a", tag, "-m", tag);
            return commit;
        }
    }

    private static String sources(String... nameThenUrl) {
        StringBuilder sb = new StringBuilder("knowledge:\n  sources:\n");
        for (int i = 0; i < nameThenUrl.length; i += 2) {
            sb.append("    - name: ").append(nameThenUrl[i]).append('\n')
                    .append("      url: \"").append(nameThenUrl[i + 1]).append("\"\n");
        }
        return sb.toString();
    }

    /** A team kit at v1.0.0 whose team.yaml lists the sources, with these samples in its own knowledge folder. */
    private static Sandbox.Kit kit(Sandbox sb, String sourcesYaml, String... teamSamples) {
        Sandbox.Kit kit = sb.kit();
        for (String f : teamSamples) {
            Sandbox.copy(SAMPLES.resolve(f), kit.work.root().resolve("knowledge").resolve(f));
        }
        kit.commit("team.yaml", "branches:\n  prefix: team\n" + sourcesYaml, "knowledge sources");
        kit.release("v1.0.0", "RELEASE.txt", "v1.0.0");
        return kit;
    }

    private static int setup(Sandbox sb, Sandbox.Kit kit) {
        return new SetupService(sb.env()).run(new SetupService.Options("x", kit.url(), sb.dist("9.9.9"), false));
    }

    private static int update(Sandbox sb) {
        return new UpdateService(sb.env()).run(new UpdateService.Options(null, sb.dist("9.9.10")));
    }

    private static Path clone(Sandbox sb, String name) {
        return sb.userHome().knowledgeSourceDir(name);
    }

    private static JsonNode catalogue(Sandbox sb) {
        return Json.readTree(sb.userHome().catalogueFile());
    }

    private static List<String> ids(JsonNode catalogue) {
        List<String> out = new ArrayList<>();
        catalogue.path("skills").forEach(s -> out.add(s.path("id").asText() + "@" + s.path("source").asText()));
        return out;
    }

    private static Path teamDir(Sandbox sb) {
        return sb.profile.resolve(".aisdlc").resolve("teams").resolve("x");
    }

    // ---- setup ---------------------------------------------------------------------------------------------------

    @Test
    void aSourceIsClonedAtItsHighestReleaseTagAndTheCatalogueRecordsEachSourcesCommit(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        Src shared = new Src(tmp.resolve("shared"));
        shared.sample("resilience-timeouts").file("RELEASE.txt", "v1.0.0").release("v1.0.0");
        String v12 = shared.file("RELEASE.txt", "v1.2.0").release("v1.2.0");
        shared.file("RELEASE.txt", "rc").release("v1.10.0-rc1");
        shared.file("RELEASE.txt", "tip").git.run("add", "-A");
        shared.git.commit("tip of main");
        Sandbox.Kit kit = kit(sb, sources("shared", shared.url()), "security-token-service");

        int exit = setup(sb, kit);

        assertThat(exit).as(sb.said()).isEqualTo(0);
        // a local path is allowed (no network traffic); the clone holds the highest release, not an rc or the tip
        assertThat(clone(sb, "shared").resolve("RELEASE.txt")).hasContent("v1.2.0");
        assertThat(clone(sb, "shared").resolve("knowledge/resilience-timeouts/SKILL.md")).isRegularFile();
        assertThat(sb.said()).contains("OK    knowledge source 'shared' cloned at v1.2.0 (" + v12.substring(0, 8) + "); lint-kit passed");
        // the catalogue: the sources in their order, then the team kit, each with its commit
        JsonNode c = catalogue(sb);
        assertThat(c.at("/sources/0/name").asText()).isEqualTo("shared");
        assertThat(c.at("/sources/0/commit").asText()).isEqualTo(v12);
        assertThat(c.at("/sources/1/name").asText()).isEqualTo("team");
        assertThat(c.at("/sources/1/commit").asText()).isEqualTo(new Git(teamDir(sb)).headCommit());
        assertThat(ids(c)).containsExactly("resilience.timeouts@shared", "security.token-service@team");
        assertThat(c.at("/skills/0/sha256").asText()).hasSize(64);
        assertThat(sb.said()).contains("OK    knowledge catalogue: 2 skill(s) from 2 source(s) (shared at v1.2.0, team); written to "
                + sb.userHome().catalogueFile());
        // doctor, at the end of setup, lists both
        assertThat(sb.said()).contains("knowledge-shared").contains("knowledge-team");
    }

    @Test
    void withNoSourceAnEmptyCatalogueIsWrittenAndDoctorSaysSo(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        Sandbox.Kit kit = sb.kit("v1.0.0");

        int exit = setup(sb, kit);

        assertThat(exit).as(sb.said()).isEqualTo(0);
        assertThat(catalogue(sb).path("skills")).isEmpty();
        assertThat(sb.said()).contains("OK    knowledge: no source").contains("an empty catalogue written to");
        assertThat(sb.said()).contains("OK    knowledge          The knowledge catalogue is built and current");
        try (var files = Files.list(sb.userHome().knowledgeDir())) {
            assertThat(files.map(f -> f.getFileName().toString())).containsExactly("catalogue.json");
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    @Test
    void aUrlThatIsNotAzureDevOpsIsRefusedAndTheOtherSourcesGoOn(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        Src shared = new Src(tmp.resolve("shared"));
        shared.sample("resilience-timeouts").release("v1.0.0");
        Sandbox.Kit kit = kit(sb, sources("outside", "https://github.com/someone/knowledge.git", "shared", shared.url()));

        int exit = setup(sb, kit);

        assertThat(exit).as(sb.said()).isEqualTo(0);
        assertThat(sb.said()).contains("WARN  knowledge source 'outside' refused: its url is neither an Azure DevOps url")
                .contains("It is left out; the other sources go on.");
        assertThat(clone(sb, "outside")).doesNotExist();
        assertThat(ids(catalogue(sb))).containsExactly("resilience.timeouts@shared");
        assertThat(sb.said()).contains("WARN  knowledge-outside").contains("refused:");
    }

    @Test
    void anAzureDevOpsUrlOfAnotherOrganisationIsRefusedWithoutAnyGitCall(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        Config config = Config.of(Map.of(), Map.of("knowledge", Map.of("sources", List.of(
                Map.of("name", "fabrikam", "url", "https://dev.azure.com/fabrikam/shared/_git/knowledge"),
                Map.of("name", "ssh-other", "url", "git@ssh.dev.azure.com:v3/fabrikam/shared/knowledge")))), Map.of());

        KnowledgeInstall.Result r = new KnowledgeInstall(sb.env()).run(config, null,
                "https://dev.azure.com/contoso/platform/_git/team-kit", null);

        assertThat(r.outcomes()).extracting(KnowledgeInstall.Outcome::state)
                .containsExactly(KnowledgeInstall.State.REFUSED, KnowledgeInstall.State.REFUSED);
        assertThat(sb.said()).contains("knowledge source 'fabrikam' refused: its url is on Azure DevOps organisation"
                + " 'fabrikam', not the team kit's 'contoso'");
        assertThat(clone(sb, "fabrikam")).doesNotExist();
        assertThat(clone(sb, "ssh-other")).doesNotExist();
        assertThat(r.catalogue().skills()).isEmpty();
    }

    @Test
    void aSourceThatCannotBeClonedIsLeftOutWithAWarning(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        Src shared = new Src(tmp.resolve("shared"));
        shared.sample("resilience-timeouts").release("v1.0.0");
        String nowhere = tmp.resolve("nowhere.git").toString().replace('\\', '/');
        Sandbox.Kit kit = kit(sb, sources("gone", nowhere, "shared", shared.url()));

        int exit = setup(sb, kit);

        assertThat(exit).as(sb.said()).isEqualTo(0);
        assertThat(sb.said()).contains("WARN  knowledge source 'gone' left out: git clone failed (")
                .contains("Check the address and your git sign-in.");
        assertThat(clone(sb, "gone")).doesNotExist();
        assertThat(ids(catalogue(sb))).containsExactly("resilience.timeouts@shared");
        // doctor keeps showing it
        assertThat(sb.said()).contains("WARN  knowledge-gone").contains("not on this machine");
    }

    @Test
    void aSourceWithNoReleaseTagIsLeftOut(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        Src shared = new Src(tmp.resolve("shared"));
        shared.sample("resilience-timeouts").release("v2.0.0-rc1");
        Sandbox.Kit kit = kit(sb, sources("shared", shared.url()));

        int exit = setup(sb, kit);

        assertThat(exit).as(sb.said()).isEqualTo(0);
        assertThat(sb.said()).contains("WARN  knowledge source 'shared' left out: knowledge source 'shared' has no release tag");
        assertThat(clone(sb, "shared")).doesNotExist();
    }

    @Test
    void aSourceWhoseReleaseBreaksASafetyRuleIsLeftOutWholeAtSetup(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        Src shared = new Src(tmp.resolve("shared"));
        shared.sample("resilience-timeouts").sample("security-token-service")
                .file("knowledge/resilience-timeouts/fix.ps1", "Write-Host 'hello'\n").release("v1.0.0");
        Sandbox.Kit kit = kit(sb, sources("shared", shared.url()), "concurrency-parallel-calls");

        int exit = setup(sb, kit);

        assertThat(exit).as(sb.said()).isEqualTo(0);
        assertThat(sb.said()).contains("WARN  knowledge source 'shared' left out: its release v1.0.0 breaks a safety rule of"
                + " lint-kit:").contains("FAIL knowledge-script  knowledge/resilience-timeouts/fix.ps1");
        // left out whole: the clone is removed, and none of its skills is in the catalogue
        assertThat(clone(sb, "shared")).doesNotExist();
        JsonNode c = catalogue(sb);
        assertThat(c.at("/sources/0/name").asText()).isEqualTo("team");
        assertThat(ids(c)).isEmpty();
        // the team kit's skill requires resilience.timeouts, which is now nowhere: the catalogue leaves it out and says why
        assertThat(c.at("/leftOut/0/id").asText()).isEqualTo("concurrency.parallel-calls");
        assertThat(sb.said()).contains("WARN  knowledge: knowledge-requires: concurrency.parallel-calls");
    }

    @Test
    void aStructureFailureOnlyWarnsAndTheCatalogueLeavesThatSkillOut(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        Src shared = new Src(tmp.resolve("shared"));
        shared.sample("resilience-timeouts")
                .file("knowledge/broken-skill/SKILL.md", "---\nname: broken-skill\ndescription: A skill with no Must and no"
                        + " Check section.\nmetadata:\n  aisdlc-id: broken.skill\n  aisdlc-kind: practice\n---\n\n# Broken\n\n"
                        + "## Use when\n\nThe work changes a client.\n")
                .release("v1.0.0");
        Sandbox.Kit kit = kit(sb, sources("shared", shared.url()));

        int exit = setup(sb, kit);

        assertThat(exit).as(sb.said()).isEqualTo(0);
        assertThat(sb.said()).contains("OK    knowledge source 'shared' cloned at v1.0.0");
        JsonNode c = catalogue(sb);
        assertThat(ids(c)).containsExactly("resilience.timeouts@shared");
        assertThat(c.at("/leftOut/0/id").asText()).isEqualTo("broken.skill");
        assertThat(c.at("/leftOut/0/reason").asText()).isEqualTo("structure");
        assertThat(sb.said()).contains("WARN  knowledge: broken.skill in 'shared'").contains("is left out: ")
                .contains("knowledge-section");
        // said once, by the catalogue: lint's own structure finding in that SKILL.md is not printed again
        assertThat(sb.said()).doesNotContain("WARN  knowledge shared: knowledge-section");
    }

    @Test
    void aTeamKitWhoseOwnKnowledgeBreaksASafetyRuleStopsSetup(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        Sandbox.Kit kit = sb.kit();
        Sandbox.copy(SAMPLES.resolve("resilience-timeouts"), kit.work.root().resolve("knowledge/resilience-timeouts"));
        kit.commit("knowledge/resilience-timeouts/hooks.json", "{ \"hooks\": {} }\n", "a hook in the knowledge folder");
        kit.release("v1.0.0", "RELEASE.txt", "v1.0.0");

        assertThatThrownBy(() -> setup(sb, kit)).isInstanceOfSatisfying(AisdlcException.class, e -> {
            assertThat(e.exitCode()).isEqualTo(1);
            assertThat(e.getMessage()).contains("fails lint-kit").contains("knowledge-script")
                    .contains("knowledge/resilience-timeouts/hooks.json");
        });
        // nothing on the machine changed, as for the kit's other safety rules (N-16)
        assertThat(sb.userEnv.writes()).isEmpty();
        assertThat(sb.userHomeDir.resolve("install.json")).doesNotExist();
        assertThat(sb.userHome().catalogueFile()).doesNotExist();
        assertThat(teamDir(sb)).doesNotExist();
    }

    // ---- update --------------------------------------------------------------------------------------------------

    @Test
    void updateMovesEachSourceToItsNewestTagAndBuildsTheCatalogueAgain(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        Src shared = new Src(tmp.resolve("shared"));
        shared.sample("resilience-timeouts").file("RELEASE.txt", "v1.0.0").release("v1.0.0");
        Sandbox.Kit kit = kit(sb, sources("shared", shared.url()));
        assertThat(setup(sb, kit)).as(sb.said()).isEqualTo(0);
        String v11 = shared.sample("security-token-service").file("RELEASE.txt", "v1.1.0").release("v1.1.0");

        int exit = update(sb);

        assertThat(exit).as(sb.said()).isEqualTo(0);
        assertThat(clone(sb, "shared").resolve("RELEASE.txt")).hasContent("v1.1.0");
        assertThat(sb.said()).contains("OK    knowledge source 'shared' moved from v1.0.0 to v1.1.0 (" + v11.substring(0, 8) + ")");
        JsonNode c = catalogue(sb);
        assertThat(c.at("/sources/0/commit").asText()).isEqualTo(v11);
        assertThat(ids(c)).containsExactly("resilience.timeouts@shared", "security.token-service@shared");
    }

    @Test
    void aSourceWhoseNewReleaseBreaksASafetyRuleStaysOnItsOldTagAtUpdate(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        Src shared = new Src(tmp.resolve("shared"));
        String v10 = shared.sample("resilience-timeouts").file("RELEASE.txt", "v1.0.0").release("v1.0.0");
        Sandbox.Kit kit = kit(sb, sources("shared", shared.url()));
        assertThat(setup(sb, kit)).as(sb.said()).isEqualTo(0);
        shared.file("knowledge/resilience-timeouts/run.cmd", "echo hi\n").file("RELEASE.txt", "v1.1.0").release("v1.1.0");

        int exit = update(sb);

        assertThat(exit).as(sb.said()).isEqualTo(0);
        assertThat(sb.said()).contains("WARN  knowledge source 'shared' stays on v1.0.0: its release v1.1.0 breaks a safety rule")
                .contains("knowledge-script  knowledge/resilience-timeouts/run.cmd");
        assertThat(clone(sb, "shared").resolve("RELEASE.txt")).hasContent("v1.0.0");
        assertThat(clone(sb, "shared").resolve("knowledge/resilience-timeouts/run.cmd")).doesNotExist();
        JsonNode c = catalogue(sb);
        assertThat(c.at("/sources/0/commit").asText()).isEqualTo(v10);
        assertThat(ids(c)).containsExactly("resilience.timeouts@shared");
    }

    @Test
    void aSourceWhoseOwnReleaseNowBreaksASafetyRuleIsLeftOutAtUpdate(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        Src shared = new Src(tmp.resolve("shared"));
        shared.sample("resilience-timeouts").release("v1.0.0");
        Sandbox.Kit kit = kit(sb, sources("shared", shared.url()));
        assertThat(setup(sb, kit)).as(sb.said()).isEqualTo(0);
        // the owner moves the release tag onto a commit with a script: there is no older release to fall back to
        shared.file("knowledge/resilience-timeouts/tool.exe", "MZ").git.run("add", "-A");
        shared.git.commit("a program");
        shared.git.run("tag", "-f", "-a", "v1.0.0", "-m", "v1.0.0 again");

        int exit = update(sb);

        assertThat(exit).as(sb.said()).isEqualTo(0);
        assertThat(sb.said()).contains("WARN  knowledge source 'shared' left out: its release v1.0.0 breaks a safety rule");
        assertThat(clone(sb, "shared")).doesNotExist();
        assertThat(ids(catalogue(sb))).isEmpty();
    }

    @Test
    void aSourceThatCannotBeFetchedStaysOnItsTagAtUpdate(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        Src shared = new Src(tmp.resolve("shared"));
        shared.sample("resilience-timeouts").release("v1.0.0");
        Sandbox.Kit kit = kit(sb, sources("shared", shared.url()));
        assertThat(setup(sb, kit)).as(sb.said()).isEqualTo(0);
        Dirs.deleteRecursively(shared.root());

        int exit = update(sb);

        assertThat(exit).as(sb.said()).isEqualTo(0);
        assertThat(sb.said()).contains("WARN  knowledge source 'shared' stays on v1.0.0: could not fetch its tags (");
        assertThat(ids(catalogue(sb))).containsExactly("resilience.timeouts@shared");
    }

    @Test
    void updateNamesTheOpenFeaturesWhoseAppliedSkillChanged(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        Src shared = new Src(tmp.resolve("shared"));
        shared.sample("resilience-timeouts").sample("security-token-service").release("v1.0.0");
        Sandbox.Kit kit = kit(sb, sources("shared", shared.url()));
        assertThat(setup(sb, kit)).as(sb.said()).isEqualTo(0);
        String oldSha = null;
        String tokenSha = null;
        for (JsonNode s : catalogue(sb).path("skills")) {
            if (s.path("id").asText().equals("resilience.timeouts")) {
                oldSha = s.path("sha256").asText();
            } else {
                tokenSha = s.path("sha256").asText();
            }
        }
        // a repo with four features: open with a changed skill, an unchanged one and one that is gone; complete; none
        Path repo = tmp.resolve("repo");
        String applied = "\"knowledge\": { \"applied\": ["
                + "{ \"id\": \"resilience.timeouts\", \"source\": \"shared\", \"sha256\": \"" + oldSha + "\", \"matchedBy\": \"rule\" },"
                + "{ \"id\": \"security.token-service\", \"source\": \"shared\", \"sha256\": \"" + tokenSha + "\" },"
                + "{ \"id\": \"errors.retired\", \"source\": \"shared\", \"sha256\": \"" + "0".repeat(64) + "\" } ] }";
        state(repo, "order-status", "\"mode\": \"full\", \"stage\": 8, " + applied);
        state(repo, "done-feature", "\"mode\": \"full\", \"stage\": 12, \"completedAt\": \"2026-12-10T10:00:00Z\", " + applied);
        state(repo, "plain-feature", "\"mode\": \"full\", \"stage\": 8");
        Json.write(sb.userHomeDir.resolve("repos.json"), Map.of("repos", List.of(Map.of("path", repo.toString()))));
        shared.file("knowledge/resilience-timeouts/SKILL.md", readSample("resilience-timeouts") + "\nOne more line.\n")
                .release("v1.1.0");

        int exit = update(sb);

        assertThat(exit).as(sb.said()).isEqualTo(0);
        assertThat(sb.said()).contains("WARN  " + repo + " order-status: resilience.timeouts changed (its next briefs carry"
                + " the new text)");
        assertThat(sb.said()).contains("WARN  " + repo + " order-status: errors.retired is no longer in the catalogue");
        // the knowledge lines name only the open feature; update also migrates the states to schema 3 (slice 2, O-114)
        assertThat(sb.said()).doesNotContain("security.token-service changed").doesNotContain(repo + " done-feature:")
                .doesNotContain(repo + " plain-feature:");
        com.fasterxml.jackson.databind.JsonNode done = Json.readTree(repo.resolve(".aisdlc/local/done-feature.json"));
        assertThat(done.path("schema").asInt()).isEqualTo(3);
        assertThat(done.path("stage").asInt()).as("complete at 12 on schema 2 is complete at 13 on schema 3").isEqualTo(13);
        assertThat(done.path("knowledge").path("applied").size()).as("the knowledge is kept").isEqualTo(3);
    }

    @Test
    void withNoChangedSkillUpdateSaysSo(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        Sandbox.Kit kit = sb.kit("v1.0.0");
        assertThat(setup(sb, kit)).as(sb.said()).isEqualTo(0);

        int exit = update(sb);

        assertThat(exit).as(sb.said()).isEqualTo(0);
        assertThat(sb.said()).contains("OK    no open feature on this machine uses a skill that changed");
    }

    private static void state(Path repo, String feature, String fields) {
        FakeRunner.touch(repo.resolve(".aisdlc").resolve("local").resolve(feature + ".json"), "{ \"schema\": 2, \"feature\": \""
                + feature + "\", \"revision\": 3, \"createdAt\": \"2026-12-01T09:00:00Z\", \"updatedAt\": \"2026-12-02T10:00:00Z\", "
                + fields + " }\n");
    }

    private static String readSample(String folder) {
        try {
            return Files.readString(SAMPLES.resolve(folder).resolve("SKILL.md"));
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    @Test
    void theCompleteRuleFollowsTheEngine() {
        assertThat(KnowledgeInstall.complete(Json.parse("{ \"mode\": \"full\", \"stage\": 11 }"))).isFalse();
        assertThat(KnowledgeInstall.complete(Json.parse("{ \"mode\": \"full\", \"stage\": 12 }"))).isTrue();
        assertThat(KnowledgeInstall.complete(Json.parse("{ \"schema\": 3, \"mode\": \"full\", \"stage\": 12 }"))).isFalse();
        assertThat(KnowledgeInstall.complete(Json.parse("{ \"schema\": 3, \"mode\": \"full\", \"stage\": 13 }"))).isTrue();
        assertThat(KnowledgeInstall.complete(Json.parse("{ \"mode\": \"understand\", \"stage\": 5 }"))).isFalse();
        assertThat(KnowledgeInstall.complete(Json.parse("{ \"mode\": \"understand\", \"stage\": 6 }"))).isTrue();
        assertThat(KnowledgeInstall.complete(Json.parse("{ \"mode\": \"quick\", \"stage\": 4, \"completedAt\": null }"))).isFalse();
        assertThat(KnowledgeInstall.complete(Json.parse("{ \"mode\": \"quick\", \"stage\": 4, \"completedAt\": \"x\" }"))).isTrue();
    }

    // ---- doctor --------------------------------------------------------------------------------------------------

    @Test
    void doctorListsEachSourceWithItsTagCommitSkillCountAndTheSkillsLeftOut(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        Src shared = new Src(tmp.resolve("shared"));
        String v10 = shared.sample("resilience-timeouts")
                .file("knowledge/broken-skill/SKILL.md", "---\nname: broken-skill\ndescription: No sections.\nmetadata:\n"
                        + "  aisdlc-id: broken.skill\n  aisdlc-kind: practice\n---\n\n# Broken\n")
                .release("v1.0.0");
        Sandbox.Kit kit = kit(sb, sources("shared", shared.url(), "outside", "https://github.com/someone/k.git"),
                "security-token-service");
        assertThat(setup(sb, kit)).as(sb.said()).isEqualTo(0);
        Path home = sb.userHomeDir.resolve("9.9.9");

        DoctorReport r = new Doctor(sb.env(), new Locations(home, teamDir(sb), sb.userHomeDir)).run();

        assertThat(r.check("knowledge").status()).as(r.text()).isEqualTo(Status.OK);
        assertThat(r.check("knowledge").detail()).contains("2 skill(s) from 2 source(s), 1 left out");
        DoctorCheck s = r.check("knowledge-shared");
        assertThat(s.status()).isEqualTo(Status.WARN);
        assertThat(s.detail()).startsWith("v1.0.0 (" + v10.substring(0, 8) + "), 1 skill(s); left out: broken.skill (structure: ");
        DoctorCheck team = r.check("knowledge-team");
        assertThat(team.status()).isEqualTo(Status.OK);
        assertThat(team.detail()).isEqualTo("v1.0.0 (" + new Git(teamDir(sb)).headCommit().substring(0, 8) + "), 1 skill(s)");
        assertThat(r.check("knowledge-outside").status()).isEqualTo(Status.WARN);
        assertThat(r.check("knowledge-outside").detail()).startsWith("refused: ");
        // knowledge only warns: doctor does not fail for it
        assertThat(r.checks()).filteredOn(c -> c.id().startsWith("knowledge")).noneMatch(c -> c.status() == Status.FAIL);

        // with no AISDLC_TEAM_DIR, doctor reads the team kit's knowledge.sources from install.json's kit
        sb.envMap.put("AISDLC_HOME", home.toString());
        DoctorReport plain = new Doctor(sb.env()).run();
        assertThat(plain.check("knowledge").status()).as(plain.text()).isEqualTo(Status.OK);
        assertThat(plain.check("knowledge-shared").detail()).startsWith("v1.0.0 (");
    }

    @Test
    void theTeamKitsOwnKnowledgeWarningsArePrintedAndSetupGoesOn(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        Sandbox.Kit kit = sb.kit();
        Path skill = kit.work.root().resolve("knowledge/security-token-service");
        Sandbox.copy(SAMPLES.resolve("security-token-service"), skill);
        // an alias that is one everyday word: a quality finding, which only warns
        kit.commit("knowledge/security-token-service/SKILL.md", readSample("security-token-service")
                .replace("aisdlc-aliases: \"token service,", "aisdlc-aliases: \"cache, token service,"), "an everyday alias");
        kit.release("v1.0.0", "RELEASE.txt", "v1.0.0");

        int exit = setup(sb, kit);

        assertThat(exit).as(sb.said()).isEqualTo(0);
        assertThat(sb.said()).contains("WARN  knowledge team: knowledge-alias  knowledge/security-token-service/SKILL.md: ");
        assertThat(ids(catalogue(sb))).containsExactly("security.token-service@team");
    }

    @Test
    void doctorWarnsOfAMissingOrStaleCatalogueAndSaysWhatToRun(@TempDir Path tmp) throws Exception {
        Sandbox sb = new Sandbox(tmp);
        Src shared = new Src(tmp.resolve("shared"));
        shared.sample("resilience-timeouts").release("v1.0.0");
        Sandbox.Kit kit = kit(sb, sources("shared", shared.url()));
        assertThat(setup(sb, kit)).as(sb.said()).isEqualTo(0);
        Locations at = new Locations(sb.userHomeDir.resolve("9.9.9"), teamDir(sb), sb.userHomeDir);

        // stale: the clone is moved by hand to a commit the catalogue was not built at
        shared.sample("security-token-service").release("v1.1.0");
        Git cloneGit = new Git(clone(sb, "shared"));
        cloneGit.run("fetch", "-q", "--tags", "origin");
        cloneGit.run("-c", "advice.detachedHead=false", "checkout", "-q", "refs/tags/v1.1.0");
        DoctorCheck stale = new Doctor(sb.env(), at).run().check("knowledge");
        assertThat(stale.status()).isEqualTo(Status.WARN);
        assertThat(stale.detail()).contains("the catalogue is stale (source shared is at").contains("run: aisdlc setup --team x");

        // missing
        Files.delete(sb.userHome().catalogueFile());
        DoctorReport r = new Doctor(sb.env(), at).run();
        assertThat(r.check("knowledge").status()).isEqualTo(Status.WARN);
        assertThat(r.check("knowledge").detail()).contains("catalogue.json is missing").contains("run: aisdlc setup --team x");
        assertThat(r.check("knowledge-shared").detail()).contains("v1.1.0").contains("no catalogue to count its skills");
    }
}
