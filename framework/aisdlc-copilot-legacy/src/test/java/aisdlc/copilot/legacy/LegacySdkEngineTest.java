package aisdlc.copilot.legacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.copilot.ChildEnvironment;
import aisdlc.copilot.CopilotEngine;
import aisdlc.copilot.CopilotEngineProvider;
import aisdlc.copilot.EngineConnection;
import aisdlc.copilot.EngineException;
import aisdlc.copilot.EngineFactory;
import aisdlc.copilot.EngineListener;
import aisdlc.copilot.PermissionAsk;
import aisdlc.copilot.PermissionReply;
import aisdlc.copilot.SessionSpec;
import aisdlc.copilot.ToolCall;
import aisdlc.copilot.ToolDecision;
import aisdlc.copilot.ToolGate;
import aisdlc.core.Json;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.TextNode;
import com.github.copilot.rpc.AgentInfo;
import com.github.copilot.rpc.CopilotClientOptions;
import com.github.copilot.rpc.HookInvocation;
import com.github.copilot.rpc.PermissionInvocation;
import com.github.copilot.rpc.PermissionRequest;
import com.github.copilot.rpc.PermissionRequestResult;
import com.github.copilot.rpc.PreMcpToolCallHookInput;
import com.github.copilot.rpc.PreMcpToolCallHookOutput;
import com.github.copilot.rpc.PreToolUseHookInput;
import com.github.copilot.rpc.ResumeSessionConfig;
import com.github.copilot.rpc.SessionConfig;
import com.github.copilot.rpc.SessionHooks;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * What the shared contract does not cover for {@link LegacySdkEngine}: the provider and its services file, the client
 * options this adapter adds, the start and session error mappings, the {@code preMcpToolCall} hook (B-5), tolerant
 * reading of permission requests, and source scans of what the adapter must never set. All offline: the one start
 * below runs a CLI path that does not exist.
 */
class LegacySdkEngineTest {

    private static final Path CLI = Path.of("C:\\tools\\copilot\\copilot.exe");
    private static final Path REPO = Path.of("C:\\work\\order-service");

    /** The module's folder: surefire's {@code basedir}, else the working folder. */
    static Path moduleDir() {
        String basedir = System.getProperty("basedir");
        return Path.of(basedir != null && !basedir.isBlank() ? basedir : System.getProperty("user.dir"))
                .toAbsolutePath();
    }

    private static EngineConnection connection(Map<String, String> env) {
        return EngineConnection.cli(CLI, env);
    }

    private static SessionSpec spec(ToolGate gate) {
        return new SessionSpec(REPO, "aisdlc:griller", "model-tier-1", List.of(), List.of(), List.of(), List.of(),
                List.of(), List.of("web_fetch"), List.of("github-mcp-server"), SessionSpec.CLIENT_NAME, gate,
                ask -> new CompletableFuture<>());
    }

    // ---- the provider (section 5.1) ----

    @Test
    void anAgentFromPluginFoldersIsSelectedAfterTheSessionOpensNotInItsOptions() {
        // B-18: CLI 1.0.96 looks up an agent named in the options before it loads the session's plugin folders
        SessionSpec withPlugins = new SessionSpec(REPO, "aisdlc:griller", "model-tier-1", List.of(REPO.resolve("plugin")),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), SessionSpec.CLIENT_NAME,
                call -> ToolDecision.noDecision(), ask -> new CompletableFuture<>());
        assertThat(LegacySdkEngine.selectsAfterOpen(withPlugins)).isTrue();
        assertThat(LegacySdkEngine.toSessionConfig(withPlugins, (EngineListener) null).getAgent()).isNull();
        assertThat(LegacySdkEngine.toResumeConfig(withPlugins, (EngineListener) null, false).getAgent()).isNull();
        assertThat(LegacySdkEngine.toSessionConfig(withPlugins, (EngineListener) null).getPluginDirectories())
                .containsExactly(REPO.resolve("plugin").toString());
        // with no plugin folder the agent comes from an installed plugin and is named in the options
        SessionSpec installed = spec(call -> ToolDecision.noDecision());
        assertThat(LegacySdkEngine.selectsAfterOpen(installed)).isFalse();
        assertThat(LegacySdkEngine.toSessionConfig(installed, (EngineListener) null).getAgent()).isEqualTo("aisdlc:griller");
        assertThat(LegacySdkEngine.toResumeConfig(installed, (EngineListener) null, true).getAgent()).isEqualTo("aisdlc:griller");
    }

    @Test
    void theProviderAnswersToLegacyAndIsInTheServicesFile() throws IOException {
        LegacySdkEngineProvider p = new LegacySdkEngineProvider();
        assertThat(p.sdk()).isEqualTo(CopilotEngineProvider.LEGACY).isEqualTo(LegacySdkEngine.SDK);
        try (InputStream in = getClass().getClassLoader()
                .getResourceAsStream("META-INF/services/" + CopilotEngineProvider.class.getName())) {
            assertThat(in).isNotNull();
            assertThat(new String(in.readAllBytes(), StandardCharsets.UTF_8).strip())
                    .isEqualTo(LegacySdkEngineProvider.class.getName());
        }
        assertThat(EngineFactory.available(getClass().getClassLoader())).contains("legacy");
        CopilotEngine engine = p.create(connection(ChildEnvironment.of(Map.of("PATH", "C:\\Windows"))));
        assertThat(engine).isInstanceOf(LegacySdkEngine.class);
        engine.close();
        assertThatThrownBy(() -> p.create(null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aMirrorConnectionIsRefusedWithTheFix() {
        EngineConnection mirror = EngineConnection.mirror(EngineConnection.MODE_SPAWNED, Map.of("PATH", "x"));
        assertThatThrownBy(() -> new LegacySdkEngineProvider().create(mirror))
                .isInstanceOfSatisfying(EngineException.class, e -> {
                    assertThat(e.kind()).isEqualTo(EngineException.Kind.MIRROR_NEEDS_CURRENT);
                    assertThat(e.getMessage()).contains("ui.sdk: current").contains("aisdlc doctor --probe");
                });
    }

    // ---- client options (section 5.3) ----

    @Test
    void theClientAddsNoArgumentAndStartsTheCliOnlyWhenAsked() {
        CopilotClientOptions o = LegacySdkEngine.toClientOptions(connection(ChildEnvironment.of(Map.of("PATH", "x"))));
        assertThat(o.isAutoStart()).as("no silent start: a crash shows on screen (5.3)").isFalse();
        assertThat(o.isAutoRestart()).isFalse();
        assertThat(o.getCliArgs()).isNull();
        assertThat(o.getCwd()).as("by default the CLI child runs in the UI process's folder").isNull();
        assertThat(o.getCliUrl()).isNull();
        assertThat(o.getPort()).isZero();
        assertThat(o.getUseLoggedInUser()).as("the CLI's own sign-in (laptop check 1d)").isEmpty();
        assertThat(o.getOnGitHubTelemetry()).isNull();
    }

    @Test
    void theCliChildRunsInTheFolderGiven(@TempDir Path dir) {
        CopilotClientOptions o = LegacySdkEngine.toClientOptions(connection(ChildEnvironment.of(Map.of("PATH", "x"))),
                dir);
        assertThat(o.getCwd()).isEqualTo(dir.toString());
    }

    @Test
    void anEnvironmentWithoutTheTwoVariablesGetsThem() {
        Map<String, String> raw = new LinkedHashMap<>();
        raw.put("PATH", "C:\\Windows");
        raw.put("copilot_auto_update", "true");
        raw.put("COPILOT_TELEMETRY_DISABLED", "false");
        Map<String, String> env = LegacySdkEngine.toClientOptions(connection(raw)).getEnvironment();
        assertThat(env).containsEntry("PATH", "C:\\Windows")
                .containsEntry(ChildEnvironment.TELEMETRY_DISABLED, "true")
                .containsEntry(ChildEnvironment.AUTO_UPDATE, "false")
                .doesNotContainKey("copilot_auto_update")
                .hasSize(3);
    }

    @Test
    void anEmptyEnvironmentIsNeverGivenToTheChild() {
        Map<String, String> env = LegacySdkEngine.toClientOptions(connection(Map.of())).getEnvironment();
        assertThat(env).as("a full copy of this process's environment, as section 5.3 needs")
                .containsExactlyInAnyOrderEntriesOf(ChildEnvironment.current());
    }

    // ---- the life cycle, offline ----

    @Test
    void nothingRunsBeforeStartAndNothingAfterClose() {
        LegacySdkEngine engine = new LegacySdkEngine(connection(ChildEnvironment.of(Map.of("PATH", "x"))));
        assertThatThrownBy(engine::status).isInstanceOfSatisfying(EngineException.class,
                e -> assertThat(e.getMessage()).contains("not started"));
        assertThatThrownBy(() -> engine.resume("", spec(call -> ToolDecision.noDecision()), null, true))
                .isInstanceOfSatisfying(EngineException.class,
                        e -> assertThat(e.kind()).isEqualTo(EngineException.Kind.STOPPED));
        engine.close();
        assertThatThrownBy(engine::start).isInstanceOfSatisfying(EngineException.class, e -> {
            assertThat(e.kind()).isEqualTo(EngineException.Kind.STOPPED);
            assertThat(e.getMessage()).contains("closed");
        });
    }

    @Test
    @Timeout(60)
    void aCliThatIsNotThereIsNotFoundAndTheEngineStaysStopped(@TempDir Path dir) {
        Path missing = dir.resolve("absent").resolve("copilot.exe");
        LegacySdkEngine engine = new LegacySdkEngine(EngineConnection.cli(missing, ChildEnvironment.current()), dir);
        try {
            assertThatThrownBy(engine::start).isInstanceOfSatisfying(EngineException.class, e -> {
                assertThat(e.kind()).isEqualTo(EngineException.Kind.NOT_FOUND);
                assertThat(e.getMessage()).contains(missing.toString()).contains("ui.runtime.cliPath");
            });
            assertThatThrownBy(engine::status).isInstanceOfSatisfying(EngineException.class,
                    e -> assertThat(e.kind()).isEqualTo(EngineException.Kind.STOPPED));
            assertThatThrownBy(engine::models).isInstanceOfSatisfying(EngineException.class,
                    e -> assertThat(e.kind()).isEqualTo(EngineException.Kind.STOPPED));
        } finally {
            engine.close();
        }
    }

    // ---- start-up failures (section 5.3) ----

    @Test
    void theSdksProtocolRefusalBecomesProtocolWithTheFix() {
        RuntimeException sdk = new RuntimeException("SDK protocol version mismatch: SDK supports versions 2-3, but "
                + "server reports version 4. Please update your SDK or server to ensure compatibility.");
        EngineException e = LegacySdkEngine.startFailure(new CompletionException(sdk), CLI, Duration.ofSeconds(60));
        assertThat(e.kind()).isEqualTo(EngineException.Kind.PROTOCOL);
        assertThat(e.getMessage()).isEqualTo("this UI uses the legacy SDK (com.github:copilot-sdk-java), which accepts "
                + "protocols 2 to 3; the CLI reports 4. Run `aisdlc doctor --probe`.");

        RuntimeException none = new RuntimeException("SDK protocol version mismatch: SDK supports versions 2-3, but "
                + "server does not report a protocol version. Please update your server to ensure compatibility.");
        EngineException n = LegacySdkEngine.startFailure(none, CLI, Duration.ofSeconds(60));
        assertThat(n.kind()).isEqualTo(EngineException.Kind.PROTOCOL);
        assertThat(n.getMessage()).contains("accepts protocols 2 to 3; the CLI reports no protocol version");
    }

    @Test
    void otherStartFailuresNameTheFix(@TempDir Path dir) throws IOException {
        Path cli = Files.createFile(dir.resolve("copilot.exe"));
        EngineException timeout = LegacySdkEngine.startFailure(
                new LegacySdkEngine.Failed("no answer", new TimeoutException()), cli, Duration.ofSeconds(60));
        assertThat(timeout.kind()).isEqualTo(EngineException.Kind.START_FAILED);
        assertThat(timeout.getMessage()).contains("did not answer within 60 seconds").contains("aisdlc doctor --probe");

        EngineException gone = LegacySdkEngine.startFailure(new CompletionException(new IOException(
                "Cannot run program \"" + cli + "\": CreateProcess error=2, The system cannot find the file specified")),
                cli, Duration.ofSeconds(60));
        assertThat(gone.kind()).isEqualTo(EngineException.Kind.NOT_FOUND);

        EngineException bad = LegacySdkEngine.startFailure(new CompletionException(new IOException(
                "Cannot run program \"" + cli + "\": CreateProcess error=193, %1 is not a valid Win32 application")),
                cli, Duration.ofSeconds(60));
        assertThat(bad.kind()).isEqualTo(EngineException.Kind.START_FAILED);

        EngineException other = LegacySdkEngine.startFailure(new IllegalStateException("CLI exited\nstack line"), cli,
                Duration.ofSeconds(60));
        assertThat(other.kind()).isEqualTo(EngineException.Kind.START_FAILED);
        assertThat(other.getMessage()).isEqualTo("the Copilot CLI could not be started: CLI exited. Run "
                + "`aisdlc doctor --probe`.");
    }

    @Test
    void aSessionTheEngineRefusesIsMappedToWhatTheRunnerShows() {
        EngineException agent = LegacySdkEngine.sessionFailure(
                new CompletionException(new RuntimeException("Agent 'aisdlc:griller' not found")), "aisdlc:griller", null,
                null);
        assertThat(agent.kind()).isEqualTo(EngineException.Kind.AGENT_NOT_FOUND);
        assertThat(agent.getMessage()).contains("`aisdlc:griller`").contains("aisdlc setup").contains("agents.<stage>");

        EngineException resume = LegacySdkEngine.sessionFailure(new RuntimeException("Session not found: s-9"),
                "aisdlc:griller", "s-9", null);
        assertThat(resume.kind()).isEqualTo(EngineException.Kind.START_FAILED);
        assertThat(resume.getMessage()).contains("the session s-9 could not be resumed").contains("Session not found");

        EngineException stopped = LegacySdkEngine.sessionFailure(new RuntimeException("closed"), "aisdlc:griller", null,
                LegacySdkEngine.EXITED);
        assertThat(stopped.kind()).isEqualTo(EngineException.Kind.STOPPED);

        EngineException other = LegacySdkEngine.sessionFailure(new RuntimeException("bad request"), "aisdlc:griller",
                null, null);
        assertThat(other.kind()).isEqualTo(EngineException.Kind.START_FAILED);
        assertThat(LegacySdkEngine.unknownAgent("Unknown agent: griller")).isTrue();
        assertThat(LegacySdkEngine.unknownAgent("model not found")).isFalse();
    }

    // ---- the guards as hooks (section 7.1, B-5) ----

    @Test
    void everySessionHasBothGuardHooksAndNoOtherHook() {
        ToolGate gate = call -> ToolDecision.noDecision();
        SessionHooks created = LegacySdkEngine.toSessionConfig(spec(gate), (EngineListener) null).getHooks();
        SessionHooks resumed = LegacySdkEngine.toResumeConfig(spec(gate), (EngineListener) null, true).getHooks();
        for (SessionHooks h : List.of(created, resumed)) {
            assertThat(h.getOnPreToolUse()).isNotNull();
            assertThat(h.getOnPreMcpToolCall()).as("MCP tool calls go through the guard too (B-5)").isNotNull();
            assertThat(h.getOnPostToolUse()).isNull();
            assertThat(h.getOnPostToolUseFailure()).isNull();
            assertThat(h.getOnUserPromptSubmitted()).isNull();
            assertThat(h.getOnUserPromptTransformed()).isNull();
            assertThat(h.getOnSessionStart()).isNull();
            assertThat(h.getOnSessionEnd()).isNull();
            assertThat(h.getOnAgentStop()).isNull();
            assertThat(h.getOnSubagentStart()).isNull();
            assertThat(h.getOnSubagentStop()).isNull();
        }
    }

    @Test
    void noSessionHandlerLetsTheAgentReachTheDeveloperOrSignIn() {
        SessionConfig c = LegacySdkEngine.toSessionConfig(spec(call -> ToolDecision.noDecision()), (EngineListener) null);
        ResumeSessionConfig r = LegacySdkEngine.toResumeConfig(spec(call -> ToolDecision.noDecision()),
                (EngineListener) null, false);
        assertThat(c.getOnShellAuthenticationRequest()).isNull();
        assertThat(c.getOnMcpAuthRequest()).isNull();
        assertThat(c.getGitHubToken()).isNull();
        assertThat(c.getGitHubTokenProvider()).isNull();
        assertThat(c.getTools()).as("no tool of our own").isNull();
        assertThat(r.getOnShellAuthenticationRequest()).isNull();
        assertThat(r.getOnMcpAuthRequest()).isNull();
        assertThat(r.getGitHubToken()).isNull();
        assertThat(r.getContinuePendingWork()).isEmpty();
    }

    @Test
    void thePreToolUseHookPassesTheAgentAndTheInvocationsSession() throws Exception {
        AtomicReference<ToolCall> seen = new AtomicReference<>();
        SessionConfig c = LegacySdkEngine.toSessionConfig(spec(call -> {
            seen.set(call);
            return ToolDecision.noDecision();
        }), (EngineListener) null);
        PreToolUseHookInput input = new PreToolUseHookInput().setAgentId("sub-1").setToolName("powershell")
                .setToolArgs(TextNode.valueOf("{\"command\":\"git status\"}")).setCwd(REPO.toString());
        assertThat(c.getHooks().getOnPreToolUse().handle(input, new HookInvocation().setSessionId("s-2"))
                .get(5, TimeUnit.SECONDS)).isNull();
        assertThat(seen.get().sessionId()).isEqualTo("s-2");
        assertThat(seen.get().agentId()).isEqualTo("sub-1");
        assertThat(seen.get().toolArgs().asText()).as("the arguments as the engine gave them; the guard reads both "
                + "forms").isEqualTo("{\"command\":\"git status\"}");
    }

    @Test
    void eachMcpToolCallGoesThroughTheSameGate() throws Exception {
        AtomicReference<ToolCall> seen = new AtomicReference<>();
        AtomicReference<ToolDecision> decision = new AtomicReference<>(ToolDecision.noDecision());
        SessionConfig c = LegacySdkEngine.toSessionConfig(spec(call -> {
            seen.set(call);
            return decision.get();
        }), (EngineListener) null);
        PreMcpToolCallHookInput input = new PreMcpToolCallHookInput().setSessionId("s-1").setAgentId("a-1")
                .setServerName("github-mcp-server").setToolName("get_file_contents")
                .setArguments(Json.parse("{\"path\":\"README.md\"}")).setCwd(REPO.toString()).setToolCallId("call-4");
        HookInvocation invocation = new HookInvocation().setSessionId("s-1");

        PreMcpToolCallHookOutput none = c.getHooks().getOnPreMcpToolCall().handle(input, invocation)
                .get(5, TimeUnit.SECONDS);
        assertThat(none).as("no decision: no output, the call's _meta is left as it is").isNull();
        assertThat(seen.get()).isEqualTo(new ToolCall("s-1", "a-1", "github-mcp-server-get_file_contents",
                Json.parse("{\"path\":\"README.md\"}"), REPO.toString()));

        decision.set(ToolDecision.deny("aisdlc guard: web tools are not allowed during an aisdlc run"));
        CompletableFuture<PreMcpToolCallHookOutput> denied = c.getHooks().getOnPreMcpToolCall().handle(input, invocation);
        assertThatThrownBy(() -> denied.get(5, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class)
                .cause().hasMessage("aisdlc guard: web tools are not allowed during an aisdlc run");

        SessionConfig failing = LegacySdkEngine.toSessionConfig(spec(call -> {
            throw new IllegalStateException("broken rules");
        }), (EngineListener) null);
        CompletableFuture<PreMcpToolCallHookOutput> failed = failing.getHooks().getOnPreMcpToolCall()
                .handle(input, invocation);
        assertThatThrownBy(() -> failed.get(5, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class)
                .cause().hasMessageStartingWith(LegacySdkEngine.GUARD_FAILED);

        SessionConfig silent = LegacySdkEngine.toSessionConfig(spec(call -> null), (EngineListener) null);
        CompletableFuture<PreMcpToolCallHookOutput> nothing = silent.getHooks().getOnPreMcpToolCall()
                .handle(input, invocation);
        assertThatThrownBy(() -> nothing.get(5, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class)
                .cause().hasMessageStartingWith(LegacySdkEngine.GUARD_FAILED);
    }

    @Test
    void mcpToolsAreNamedAsTheCliNamesThem() {
        assertThat(LegacySdkEngine.mcpToolName("github-mcp-server", "get_me")).isEqualTo("github-mcp-server-get_me");
        assertThat(LegacySdkEngine.mcpToolName("github-mcp-server", "github-mcp-server-get_me"))
                .isEqualTo("github-mcp-server-get_me");
        assertThat(LegacySdkEngine.mcpToolName(null, "get_me")).isEqualTo("get_me");
        assertThat(LegacySdkEngine.mcpToolName("srv", null)).isEqualTo("srv");
    }

    // ---- the permission handler (section 7.2) ----

    @Test
    void aFieldMissingFromTheRequestIsReadFromThePromptRequest() {
        Map<String, Object> bare = new LinkedHashMap<>();
        bare.put("kind", "shell");
        bare.put("toolCallId", "call-1");
        Map<String, Object> worded = new LinkedHashMap<>(bare);
        worded.put("fullCommandText", "git push origin main");
        worded.put("intention", "Push the branch");
        PermissionInvocation invocation = new PermissionInvocation().setSessionId("s-1")
                .setPromptRequest(PermissionRequest.fromJsonValue(worded));
        PermissionAsk ask = LegacySdkEngine.toPermissionAsk(PermissionRequest.fromJsonValue(bare), invocation);
        assertThat(ask.kind()).isEqualTo("shell");
        assertThat(ask.toolCallId()).isEqualTo("call-1");
        assertThat(ask.sessionId()).isEqualTo("s-1");
        assertThat(ask.command()).isEqualTo("git push origin main");
        assertThat(ask.intention()).isEqualTo("Push the branch");

        Map<String, Object> own = new LinkedHashMap<>(bare);
        own.put("fullCommandText", "aisdlc test");
        PermissionAsk first = LegacySdkEngine.toPermissionAsk(PermissionRequest.fromJsonValue(own), invocation);
        assertThat(first.command()).as("the request's own field comes first").isEqualTo("aisdlc test");
    }

    @Test
    void anMcpRequestKeepsItsToolNameAndNestedFields() {
        Map<String, Object> wire = new LinkedHashMap<>();
        wire.put("kind", "mcp");
        wire.put("toolCallId", "call-5");
        wire.put("serverName", "github-mcp-server");
        wire.put("toolName", "get_me");
        wire.put("args", Map.of("owner", "x"));
        PermissionAsk ask = LegacySdkEngine.toPermissionAsk(PermissionRequest.fromJsonValue(wire),
                new PermissionInvocation().setSessionId("s-1"));
        assertThat(ask.kind()).isEqualTo("mcp");
        assertThat(ask.toolName()).isEqualTo("get_me");
        assertThat(ask.raw().path("args").path("owner").asText()).isEqualTo("x");
        assertThat(ask.raw().path("serverName").asText()).isEqualTo("github-mcp-server");
    }

    @Test
    void eachReplyBecomesItsSdkResultAndNeverApprovalForTheSession() {
        assertThat(LegacySdkEngine.toPermissionResult(PermissionReply.allowOnce(), null).getKind())
                .isEqualTo("approve-once");
        PermissionRequestResult rejected = LegacySdkEngine.toPermissionResult(PermissionReply.reject("use the button"),
                null);
        assertThat(rejected.getKind()).isEqualTo("reject");
        assertThat(rejected.getFeedback()).isEqualTo("use the button");
        assertThat(LegacySdkEngine.toPermissionResult(PermissionReply.userNotAvailable(), null).getKind())
                .isEqualTo("user-not-available");
        PermissionRequestResult failed = LegacySdkEngine.toPermissionResult(null, new IllegalStateException("x"));
        assertThat(failed.getKind()).isEqualTo("reject");
        assertThat(failed.getFeedback()).isEqualTo(LegacySdkEngine.PERMISSION_FAILED);
        for (PermissionReply.Kind k : PermissionReply.Kind.values()) {
            PermissionRequestResult r = LegacySdkEngine.toPermissionResult(new PermissionReply(k, null), null);
            assertThat(r.getKind()).isNotEqualTo("approve-read-only-for-session");
            assertThat(r.getDirectories()).isNull();
            assertThat(r.getRules()).isNull();
        }
    }

    // ---- events (section 5.5) ----

    @Test
    void anEventTypeTheSdkDoesNotKnowIsPassedOnWithItsData() {
        JsonNode out = LegacySdkEngine.toEventJson(LegacySdkEngine.parseEvent("{\"type\":\"session.made_up\","
                + "\"id\":\"00000000-0000-4000-8000-000000000042\",\"timestamp\":\"2026-12-13T10:00:00.000Z\","
                + "\"parentId\":null,\"data\":{\"x\":1}}"));
        assertThat(out.path("type").asText()).isEqualTo("session.made_up");
        assertThat(out.path("data").path("x").asInt()).isEqualTo(1);
        assertThat(LegacySdkEngine.toEventJson(null)).isNull();
    }

    @Test
    void agentsAreNamedWithTheirPlugin() {
        assertThat(LegacySdkEngine.agentName(new AgentInfo().setPluginId("aisdlc").setName("griller")))
                .isEqualTo("aisdlc:griller");
        assertThat(LegacySdkEngine.agentName(new AgentInfo().setPluginId("aisdlc").setName("aisdlc:griller")))
                .isEqualTo("aisdlc:griller");
        assertThat(LegacySdkEngine.agentName(new AgentInfo().setName("explore"))).isEqualTo("explore");
        assertThat(LegacySdkEngine.agentName(new AgentInfo())).isNull();
    }

    @Test
    void aSessionWhoseEngineSelectedAnotherAgentIsRefused() {
        assertThat(LegacySdkEngine.agentCheck("aisdlc:griller",
                new AgentInfo().setPluginId("aisdlc").setName("griller"))).isNull();
        assertThat(LegacySdkEngine.agentCheck("aisdlc:griller", new AgentInfo().setName("aisdlc:griller"))).isNull();
        assertThat(LegacySdkEngine.agentCheck("aisdlc:griller", new AgentInfo().setName("Griller")))
                .as("the plain name, as an engine without plugin IDs reports it").isNull();

        EngineException other = LegacySdkEngine.agentCheck("aisdlc:griller", new AgentInfo().setName("explore"));
        assertThat(other).isNotNull();
        assertThat(other.kind()).isEqualTo(EngineException.Kind.AGENT_NOT_FOUND);
        assertThat(other.getMessage()).contains("`aisdlc:griller`").contains("selected explore")
                .contains("aisdlc setup");
        EngineException none = LegacySdkEngine.agentCheck("aisdlc:griller", null);
        assertThat(none.kind()).isEqualTo(EngineException.Kind.AGENT_NOT_FOUND);
        assertThat(none.getMessage()).contains("selected none");
        assertThat(LegacySdkEngine.agentCheck("aisdlc:griller", new AgentInfo())).isNotNull();
    }

    /** Review fix m14: a griller from another plugin is not aisdlc:griller; an engine that cannot say is refused. */
    @Test
    void anAgentOfAnotherPluginOrOneTheEngineCannotNameIsNotFound() {
        EngineException other = LegacySdkEngine.agentCheck("aisdlc:griller",
                new AgentInfo().setPluginId("team-kit").setName("griller"));
        assertThat(other).isNotNull();
        assertThat(other.kind()).isEqualTo(EngineException.Kind.AGENT_NOT_FOUND);
        assertThat(other.getMessage()).contains("selected team-kit:griller");
        assertThat(LegacySdkEngine.agentCheck("aisdlc:griller", new AgentInfo().setName("team-kit:griller")))
                .isNotNull();
        assertThat(LegacySdkEngine.sameAgent("aisdlc:griller", new AgentInfo().setPluginId("AISDLC").setName("Griller")))
                .as("the same plugin and name, in another case").isTrue();

        EngineException unreadable = LegacySdkEngine.currentAgentCheck("aisdlc:griller", () -> {
            throw new IllegalStateException("getCurrentAgent is not supported");
        });
        assertThat(unreadable).isNotNull();
        assertThat(unreadable.kind()).isEqualTo(EngineException.Kind.AGENT_NOT_FOUND);
        assertThat(unreadable.getMessage()).contains("could not say").contains("getCurrentAgent is not supported");
        assertThat(LegacySdkEngine.currentAgentCheck("aisdlc:griller", () -> null).kind())
                .isEqualTo(EngineException.Kind.AGENT_NOT_FOUND);
        assertThat(LegacySdkEngine.currentAgentCheck("aisdlc:griller",
                () -> new AgentInfo().setPluginId("aisdlc").setName("griller"))).isNull();
    }

    @Test
    void messagesKeepTheFirstLineOfTheMostSpecificCause() {
        Throwable chain = new ExecutionException(new CompletionException(new IllegalStateException(
                "the real reason\nat some.Frame")));
        assertThat(LegacySdkEngine.firstLine(chain)).isEqualTo("the real reason");
        assertThat(LegacySdkEngine.firstLine(new IllegalStateException())).isEqualTo("IllegalStateException");
        assertThat(LegacySdkEngine.firstLine(new RuntimeException("x".repeat(400)))).hasSize(303).endsWith("...");
    }

    // ---- source scans (sections 1, 5.3, 5.4, O-60, O-67) ----

    /** Calls the adapter must never make: they would approve, ask the developer, or change what the CLI is given. */
    private static final List<String> NEVER = List.of(
            "PreToolUseHookOutput.allow(", "PreToolUseHookOutput.ask(", "approveReadOnlyForSession(",
            "PermissionRequestResult.noResult(", "setOnUserInputRequest(", "setOnElicitationRequest(",
            "setOnExitPlanMode(", "setOnAutoModeSwitch(", "setPermissionMode(", "setCustomAgents(", "setMcpServers(",
            "setCopilotHome(", "setTelemetry(", "setGitHubToken(", "setGithubToken(", "setCliArgs(", "setArgs(",
            "setOnShellAuthenticationRequest(", "setOnMcpAuthRequest(", "setGitHubTokenProvider(", "setUseLoggedInUser(",
            "setAutoRestart(true", "setEnableSessionTelemetry(true");

    @Test
    void theAdapterNeverApprovesAsksOrAddsWhatTheSpecLeavesOut() throws IOException {
        Path source = moduleDir().resolve("src/main/java/aisdlc/copilot/legacy/LegacySdkEngine.java");
        String code = code(source);
        List<String> found = new ArrayList<>();
        for (String call : NEVER) {
            if (code.contains(call)) {
                found.add(call);
            }
        }
        assertThat(found).as("calls " + source.getFileName() + " must not make").isEmpty();
        assertThat(code).contains("setEnableSessionTelemetry(false)").contains("setAutoRestart(false)")
                .contains("CopilotClientMode.COPILOT_CLI").contains("RuntimeConnection.forStdio(");
    }

    @Test
    void theProviderUsesNoSdkClass() throws IOException {
        Path source = moduleDir().resolve("src/main/java/aisdlc/copilot/legacy/LegacySdkEngineProvider.java");
        assertThat(Pattern.compile("com\\.github\\.copilot\\.[A-Za-z*]").matcher(code(source)).find()).isFalse();
    }

    private static String code(Path file) throws IOException {
        String text = Files.readString(file, StandardCharsets.UTF_8);
        text = text.replaceAll("(?s)/\\*.*?\\*/", " ");
        return text.replaceAll("(?m)//.*$", "");
    }
}
