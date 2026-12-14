package aisdlc.evals.sdk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.copilot.PermissionAsk;
import aisdlc.core.AisdlcException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The CLI eval's --allow-tool list as the SDK route's permission rules (12.1, O-82). */
class AllowListTest {

    @TempDir
    Path ws;

    private static PermissionAsk shell(String command) {
        return PermissionAsk.of("r1", "s1", "t1", "shell", com.fasterxml.jackson.databind.node.JsonNodeFactory.instance
                .objectNode().put("fullCommandText", command));
    }

    private static PermissionAsk of(String kind, Map<String, String> fields) {
        var node = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode();
        fields.forEach(node::put);
        return PermissionAsk.of("r1", "s1", "t1", kind, node);
    }

    private AllowList.Decision decide(AllowList list, PermissionAsk ask) {
        return list.decide(ask, ws, List.of());
    }

    @Test
    void theDefaultListIsTheCliEvalsDefault() {
        assertThat(AllowList.DEFAULT).containsExactly("shell(aisdlc:*)", "write");
        assertThat(AllowList.parse(AllowList.DEFAULT).patterns()).containsExactly("shell(aisdlc:*)", "write");
    }

    @Test
    void aShellPrefixAllowsThatCommandWithAnyArguments() {
        AllowList list = AllowList.parse(List.of("shell(aisdlc:*)"));
        AllowList.Decision d = decide(list, shell("aisdlc questions add --from new-questions.json"));
        assertThat(d.allowed()).isTrue();
        assertThat(d.rule()).isEqualTo("shell(aisdlc:*)");
        assertThat(decide(list, shell("aisdlc")).allowed()).isTrue();
        assertThat(decide(list, shell("  aisdlc   status  ")).allowed()).as("whitespace is folded").isTrue();
        assertThat(decide(list, shell("aisdlc.cmd status")).allowed()).as("the shim is the same program").isTrue();
        assertThat(decide(list, shell("AISDLC.CMD status")).allowed()).isTrue();
        AllowList.Decision other = decide(list, shell("aisdlc2 status"));
        assertThat(other.allowed()).as("a prefix is whole words").isFalse();
        assertThat(other.reason()).contains("aisdlc2 status");
        assertThat(decide(list, shell("git status")).allowed()).isFalse();
        assertThat(decide(list, shell("java -jar aisdlc.jar status")).allowed()).isFalse();
    }

    @Test
    void anExactShellPatternAllowsExactlyThatCommand() {
        AllowList list = AllowList.parse(List.of("shell(git status)", "shell(git diff:*)"));
        assertThat(decide(list, shell("git status")).allowed()).isTrue();
        assertThat(decide(list, shell("git   status")).allowed()).isTrue();
        assertThat(decide(list, shell("git status -s")).allowed()).isFalse();
        assertThat(decide(list, shell("git push")).allowed()).isFalse();
        assertThat(decide(list, shell("git diff HEAD~1")).allowed()).isTrue();
        assertThat(decide(list, shell("git diff")).rule()).isEqualTo("shell(git diff:*)");
    }

    @Test
    void aBareShellPatternAllowsEveryCommand() {
        AllowList list = AllowList.parse(List.of("shell"));
        assertThat(decide(list, shell("anything at all")).allowed()).isTrue();
    }

    @Test
    void aCommandMadeOfSeveralCommandsNeedsEveryPartAllowed() {
        AllowList list = AllowList.parse(List.of("shell(aisdlc:*)", "shell(git status)"));
        assertThat(decide(list, shell("aisdlc status; git status")).allowed()).isTrue();
        assertThat(decide(list, shell("aisdlc status && aisdlc test")).allowed()).isTrue();
        assertThat(decide(list, shell("aisdlc status | aisdlc test")).allowed()).isTrue();
        AllowList.Decision d = decide(list, shell("aisdlc status; git push origin main"));
        assertThat(d.allowed()).isFalse();
        assertThat(d.reason()).contains("git push origin main");
        assertThat(decide(list, shell("aisdlc status\ngit push")).allowed()).isFalse();
    }

    @Test
    void aSeparatorInsideQuotesDoesNotSplitTheCommand() {
        AllowList list = AllowList.parse(List.of("shell(aisdlc:*)"));
        assertThat(decide(list, shell("aisdlc questions add --why \"a; b && c\" --question 'x | y'")).allowed()).isTrue();
    }

    @Test
    void aSubstitutionOrARedirectionTheListCannotJudgeIsRefused() {
        AllowList list = AllowList.parse(List.of("shell(aisdlc:*)"));
        for (String c : new String[] {"aisdlc status $(git push)", "aisdlc status `git push`", "aisdlc status > out.txt",
                "aisdlc status < in.txt", "aisdlc status \"$(whoami)\""}) {
            AllowList.Decision d = decide(list, shell(c));
            assertThat(d.allowed()).as(c).isFalse();
            assertThat(d.reason()).as(c).contains("substitution or a redirection");
        }
        assertThat(decide(list, shell("aisdlc status '$(not a substitution)'")).allowed()).as("single quotes are literal").isTrue();
    }

    /** M5: what the reviewer's AllowProbe got approved, and more shapes of the same hole. */
    @Test
    void groupsScriptBlocksAndArraysOutsideSingleQuotesAreRefused() {
        AllowList list = AllowList.parse(AllowList.DEFAULT);
        for (String c : new String[] {"aisdlc status (Remove-Item -Recurse -Force C:\\x)", "aisdlc status @(java -version)",
                "aisdlc status -x { Remove-Item x }", "aisdlc status (git push)", "aisdlc status ) ; ( x",
                "aisdlc status @{a=1}", "aisdlc status } x"}) {
            AllowList.Decision d = decide(list, shell(c));
            assertThat(d.allowed()).as(c).isFalse();
            assertThat(d.reason()).as(c).contains("substitution or a redirection");
        }
        assertThat(decide(list, shell("aisdlc questions add --why '(a) {b} @(c)'")).allowed()).as("single quotes are literal").isTrue();
        assertThat(decide(list, shell("aisdlc questions add --why \"(a) {b} @(c)\"")).allowed()).as("double quotes hold brackets").isTrue();
    }

    @Test
    void aBacktickInsideDoubleQuotesIsAnEscapeSoItIsRefused() {
        AllowList list = AllowList.parse(AllowList.DEFAULT);
        // PowerShell reads the backtick-quote as a literal quote, so the string runs on and the ';' is not a separator
        // in our reading but is a command in the shell's: the list must not guess
        AllowList.Decision d = decide(list, shell("aisdlc status \"a`\"\" ; Remove-Item x ; \"\""));
        assertThat(d.allowed()).isFalse();
        assertThat(decide(list, shell("aisdlc status \"a`nb\"")).allowed()).isFalse();
        assertThat(decide(list, shell("aisdlc status 'a`b'")).allowed()).as("single quotes are literal").isTrue();
    }

    @Test
    void aDollarExpansionInsideDoubleQuotesIsRefusedButSingleQuotesAndPlainDollarsAreNot() {
        AllowList list = AllowList.parse(AllowList.DEFAULT);
        for (String c : new String[] {"aisdlc status \"$env:GH_TOKEN\"", "aisdlc status \"a ${env:X} b\"", "aisdlc status \"$x\"",
                "aisdlc status \"x $(whoami)\"", "aisdlc status \"$_\""}) {
            assertThat(decide(list, shell(c)).allowed()).as(c).isFalse();
        }
        assertThat(decide(list, shell("aisdlc status '$env:GH_TOKEN'")).allowed()).isTrue();
        assertThat(decide(list, shell("aisdlc status \"costs 5$\"")).allowed()).as("a dollar that expands nothing").isTrue();
        assertThat(decide(list, shell("aisdlc status \"a $ b\"")).allowed()).isTrue();
    }

    @Test
    void typographicQuotesAreRefusedBecauseTheShellMayReadThemAsQuotes() {
        AllowList list = AllowList.parse(AllowList.DEFAULT);
        for (String c : new String[] {"aisdlc status \"a\u201D ; Remove-Item x ; \"b\u201D", "aisdlc status \u2018a ; Remove-Item x ; b\u2019",
                "aisdlc status 'a\u2019 ; Remove-Item x ; 'b'", "aisdlc status \u201Ca\u201D"}) {
            AllowList.Decision d = decide(list, shell(c));
            assertThat(d.allowed()).as(c).isFalse();
            assertThat(d.reason()).as(c).contains("substitution or a redirection");
        }
    }

    @Test
    void theAllowProbesLegitimateCommandsStillPass() {
        AllowList list = AllowList.parse(AllowList.DEFAULT);
        for (String c : new String[] {"aisdlc status", "aisdlc.ps1 status", "aisdlc.cmd status",
                "aisdlc status $env:GH_TOKEN"}) {
            assertThat(decide(list, shell(c)).allowed()).as(c).isTrue();
        }
        assertThat(decide(list, shell("aisdlc status ; Remove-Item x")).allowed()).isFalse();
    }

    @Test
    void aShellRequestWithNoCommandTextIsRefused() {
        AllowList list = AllowList.parse(List.of("shell"));
        AllowList.Decision d = decide(list, of("shell", Map.of("intention", "run something")));
        assertThat(d.allowed()).isFalse();
        assertThat(d.reason()).contains("no command text");
    }

    @Test
    void writeIsAllowedOnlyWithAWritePattern() {
        PermissionAsk write = of("write", Map.of("fileName", "docs/aisdlc/x/new-questions.json"));
        assertThat(decide(AllowList.parse(List.of("shell(aisdlc:*)", "write")), write)).isEqualTo(
                new AllowList.Decision(true, "write", null));
        AllowList.Decision d = decide(AllowList.parse(List.of("shell(aisdlc:*)")), write);
        assertThat(d.allowed()).isFalse();
        assertThat(d.reason()).contains("write");
    }

    @Test
    void readsInsideTheWorkspaceNeedNoPatternAndOthersAreRefused() {
        AllowList list = AllowList.parse(List.of("shell(aisdlc:*)", "write"));
        AllowList.Decision inside = decide(list, of("read", Map.of("path", ws.resolve("docs/aisdlc/x/design/manifest.json").toString())));
        assertThat(inside.allowed()).isTrue();
        assertThat(inside.rule()).isEqualTo(AllowList.READ_INSIDE);
        assertThat(decide(list, of("read", Map.of("path", "docs/aisdlc/x/findings.json"))).allowed()).as("relative").isTrue();
        assertThat(decide(list, of("read", Map.of("path", ws.toString()))).allowed()).as("the folder itself").isTrue();
        AllowList.Decision outside = decide(list, of("read", Map.of("path", ws.getParent().resolve("secret.txt").toString())));
        assertThat(outside.allowed()).isFalse();
        assertThat(outside.reason()).contains("outside the workspace");
        assertThat(decide(list, of("read", Map.of("path", ws.toString() + "-other/x"))).allowed())
                .as("a sibling folder with the same prefix").isFalse();
        assertThat(decide(list, of("read", Map.of("path", "../escape.txt"))).allowed()).isFalse();
        assertThat(decide(list, of("read", Map.of("intention", "read a file"))).allowed()).as("no path").isFalse();
    }

    @Test
    void readsInAnAddedFolderAreAllowedAndAReadPatternAllowsEveryRead(@TempDir Path plugin) {
        AllowList list = AllowList.parse(List.of("shell(aisdlc:*)"));
        PermissionAsk r = of("read", Map.of("path", plugin.resolve("agents/griller.agent.md").toString()));
        assertThat(list.decide(r, ws, List.of()).allowed()).isFalse();
        assertThat(list.decide(r, ws, List.of(plugin)).allowed()).isTrue();
        assertThat(decide(AllowList.parse(List.of("read")), r).allowed()).isTrue();
    }

    @Test
    void webAndMcpRequestsAreRefusedUnlessAPatternAllowsThem() {
        AllowList list = AllowList.parse(List.of("shell(aisdlc:*)", "write"));
        assertThat(decide(list, of("url", Map.of("url", "https://example.com/x"))).allowed()).isFalse();
        assertThat(decide(list, of("mcp", Map.of("toolName", "github-search"))).allowed()).isFalse();
        assertThat(decide(list, of("custom-tool", Map.of())).reason()).contains("custom-tool");
        AllowList open = AllowList.parse(List.of("url(example.com)", "github(search)"));
        assertThat(decide(open, of("url", Map.of("url", "https://Example.com:8443/x"))).allowed()).isTrue();
        assertThat(decide(open, of("url", Map.of("url", "https://evil.example.org/x"))).allowed()).isFalse();
        assertThat(decide(open, of("mcp", Map.of("toolName", "github-search"))).allowed()).isTrue();
        assertThat(decide(open, of("mcp", Map.of("toolName", "github-delete"))).allowed()).isFalse();
    }

    @Test
    void aPatternItDoesNotUnderstandIsAUsageError() {
        for (String bad : new String[] {"", "shell(", "(aisdlc:*)", "write(src/**)", "read(x)", "shell(:*)", "shell()"}) {
            assertThatThrownBy(() -> AllowList.parse(List.of(bad))).as("'" + bad + "'").isInstanceOf(AisdlcException.class)
                    .hasMessageContaining("--allow pattern");
        }
    }
}
