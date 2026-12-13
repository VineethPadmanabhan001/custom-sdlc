package aisdlc.copilot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.Json;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import org.junit.jupiter.api.Test;

/**
 * The contract itself is tested: a toy adapter that does what section 5 asks passes every check, and a toy with one
 * defect at a time fails the check meant for it. The toy maps the spec straight to the views; it stands for an SDK only
 * in shape. Its "SDK" is the made-up package {@code toy.sdk}, in a module folder written to a temp folder.
 */
class CopilotEngineContractTest extends CopilotEngineContract {

    /** One way an adapter can get section 5 wrong. */
    enum Defect {
        PARTIAL_ENVIRONMENT, TELEMETRY_UNSET, USER_INPUT_HANDLER, ALLOW_ON_NO_DECISION, GATE_FAILURE_ALLOWS,
        APPROVES_AT_ONCE, KEEPS_DELTAS, DROPS_PARENT_TOOL_CALL, NO_CONTINUE_ON_RESUME, AUTO_RESTART, STARTS_IN_OPEN
    }

    private final Set<Defect> defects = EnumSet.noneOf(Defect.class);
    private Path module;

    private CopilotEngineContractTest with(Defect d) {
        defects.add(d);
        return this;
    }

    // ---- the toy adapter ----

    /** The toy engine: it starts nothing; before start, everything but close is STOPPED. */
    public static final class ToyEngine implements CopilotEngine {
        private final boolean opensWithoutStart;

        ToyEngine(boolean opensWithoutStart) {
            this.opensWithoutStart = opensWithoutStart;
        }

        @Override
        public EngineStatus start() {
            throw new EngineException(EngineException.Kind.START_FAILED, "the toy never starts");
        }

        @Override
        public EngineStatus status() {
            throw new EngineException(EngineException.Kind.STOPPED, "not started");
        }

        @Override
        public List<String> models() {
            throw new EngineException(EngineException.Kind.STOPPED, "not started");
        }

        @Override
        public AgentSession open(SessionSpec spec, EngineListener listener) {
            if (opensWithoutStart) {
                return null;
            }
            throw new EngineException(EngineException.Kind.STOPPED, "not started");
        }

        @Override
        public AgentSession resume(String id, SessionSpec spec, EngineListener listener, boolean continuePendingWork) {
            throw new EngineException(EngineException.Kind.STOPPED, "not started");
        }

        @Override
        public void close() {
        }
    }

    /** The toy's provider, found through a services file in a temp folder (never in the test-jar, O-90). */
    public static final class ToyProvider implements CopilotEngineProvider {
        static volatile boolean opensWithoutStart;

        @Override
        public String sdk() {
            return "toy";
        }

        @Override
        public CopilotEngine create(EngineConnection connection) {
            return new ToyEngine(opensWithoutStart);
        }
    }

    @Override
    protected String sdk() {
        return "toy";
    }

    @Override
    protected Class<? extends CopilotEngine> engineType() {
        return ToyEngine.class;
    }

    @Override
    protected String expectedClientMode() {
        return "TOY_CLI";
    }

    @Override
    protected ClassLoader providerLoader() {
        ToyProvider.opensWithoutStart = defects.contains(Defect.STARTS_IN_OPEN);
        try {
            Path dir = moduleDir().resolve("services");
            Path file = dir.resolve("META-INF/services/" + CopilotEngineProvider.class.getName());
            Files.createDirectories(file.getParent());
            Files.writeString(file, ToyProvider.class.getName() + "\n", StandardCharsets.UTF_8);
            return new URLClassLoader(new URL[] {dir.toUri().toURL()}, getClass().getClassLoader());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    protected ClientOptions clientOptions(EngineConnection connection) {
        if (connection.isMirror()) {
            throw new EngineException(EngineException.Kind.MIRROR_NEEDS_CURRENT, "toy: no mirror");
        }
        ClientOptions o = new ClientOptions();
        o.connection = ClientOptions.Connection.STDIO_WITH_PATH;
        o.cliPath = connection.cliPath().toString();
        o.clientMode = "TOY_CLI";
        o.environment = defects.contains(Defect.PARTIAL_ENVIRONMENT)
                ? Map.of(ChildEnvironment.TELEMETRY_DISABLED, "true", ChildEnvironment.AUTO_UPDATE, "false")
                : connection.environment();
        o.autoRestart = defects.contains(Defect.AUTO_RESTART);
        return o;
    }

    @Override
    protected SessionOptions sessionOptions(SessionSpec spec, EngineListener listener) {
        SessionOptions o = new SessionOptions();
        o.workingDirectory = spec.workingDirectory().toString();
        o.agent = spec.agent();
        o.model = spec.model();
        o.pluginDirs = unsetIfEmpty(strings(spec.pluginDirs()));
        o.skillDirs = unsetIfEmpty(strings(spec.skillDirs()));
        o.agentDirs = unsetIfEmpty(strings(spec.agentDirs()));
        o.instructionDirs = unsetIfEmpty(strings(spec.instructionDirs()));
        o.hookDirs = unsetIfEmpty(strings(spec.hookDirs()));
        o.excludedTools = unsetIfEmpty(spec.excludedTools());
        o.disabledMcpServers = unsetIfEmpty(spec.disabledMcpServers());
        o.clientName = spec.clientName();
        o.sessionTelemetry = defects.contains(Defect.TELEMETRY_UNSET) ? null : Boolean.FALSE;
        o.streaming = Boolean.TRUE;
        o.includeSubAgentStreamingEvents = Boolean.TRUE;
        o.preToolUseHook = true;
        o.permissionHandler = true;
        o.eventHandler = true;
        o.userInputHandler = defects.contains(Defect.USER_INPUT_HANDLER);
        return o;
    }

    @Override
    protected SessionOptions resumeOptions(String sessionId, SessionSpec spec, EngineListener listener,
                                           boolean continuePendingWork) {
        SessionOptions o = sessionOptions(spec, listener);
        o.continuePendingWork = defects.contains(Defect.NO_CONTINUE_ON_RESUME) ? null : continuePendingWork;
        return o;
    }

    @Override
    protected HookOutput preToolUse(SessionSpec spec, ToolCall call) {
        ToolDecision d;
        try {
            d = spec.toolGate().decide(new ToolCall(call.sessionId(), call.agentId(), call.toolName(), call.toolArgs(),
                    call.cwd()));
        } catch (RuntimeException e) {
            return defects.contains(Defect.GATE_FAILURE_ALLOWS) ? null
                    : new HookOutput("deny", "the aisdlc guard failed: " + e.getMessage());
        }
        if (d == null) {
            return defects.contains(Defect.GATE_FAILURE_ALLOWS) ? null
                    : new HookOutput("deny", "the aisdlc guard failed: no decision");
        }
        if (d.denied()) {
            return new HookOutput("deny", d.reason());
        }
        return defects.contains(Defect.ALLOW_ON_NO_DECISION) ? new HookOutput("allow", null) : null;
    }

    @Override
    protected CompletableFuture<PermissionResult> permission(SessionSpec spec, String sessionId, String kind,
                                                             String toolCallId, Map<String, Object> fields) {
        if (defects.contains(Defect.APPROVES_AT_ONCE)) {
            return CompletableFuture.completedFuture(new PermissionResult(PermissionResult.Kind.APPROVED_ONCE, null));
        }
        PermissionAsk ask = PermissionAsk.of(null, sessionId, toolCallId, kind, Json.mapper().valueToTree(fields));
        CompletionStage<PermissionReply> stage;
        try {
            stage = spec.permissionGate().ask(ask);
        } catch (RuntimeException e) {
            stage = null;
        }
        if (stage == null) {
            return CompletableFuture.completedFuture(new PermissionResult(PermissionResult.Kind.REJECTED, "failed"));
        }
        return stage.toCompletableFuture().handle((reply, error) -> {
            if (error != null || reply == null) {
                return new PermissionResult(PermissionResult.Kind.REJECTED, "the aisdlc permission check failed");
            }
            return switch (reply.kind()) {
                case ALLOW_ONCE -> new PermissionResult(PermissionResult.Kind.APPROVED_ONCE, null);
                case REJECT -> new PermissionResult(PermissionResult.Kind.REJECTED, reply.feedback());
                case USER_NOT_AVAILABLE -> new PermissionResult(PermissionResult.Kind.USER_NOT_AVAILABLE, null);
            };
        });
    }

    @Override
    protected JsonNode convertEvent(String wireJson) {
        JsonNode n = Json.parse(wireJson);
        if (EngineEvents.dropped(EngineEvents.type(n)) && !defects.contains(Defect.KEEPS_DELTAS)) {
            return null;
        }
        if (defects.contains(Defect.DROPS_PARENT_TOOL_CALL) && n.path("data").isObject()) {
            ((com.fasterxml.jackson.databind.node.ObjectNode) n.get("data")).remove("parentToolCallId");
        }
        return n;
    }

    @Override
    protected Path moduleDir() {
        if (module == null) {
            try {
                module = Files.createTempDirectory("toy-adapter");
                Path src = module.resolve("src/main/java/toy/adapter");
                Files.createDirectories(src);
                Files.writeString(src.resolve("ToyEngine.java"), "package toy.adapter;\n\nimport toy.sdk.Client;\n\n"
                        + "final class ToyEngine {\n    // the only file that uses toy.sdk.Client\n}\n");
                Files.writeString(src.resolve("ToyProvider.java"), "package toy.adapter;\n\n"
                        + "/** Makes a ToyEngine; uses no toy.sdk.Client itself. */\nfinal class ToyProvider {\n}\n");
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return module;
    }

    @Override
    protected String sdkPackage() {
        return "toy.sdk";
    }

    @Override
    protected String adapterSourceFile() {
        return "ToyEngine.java";
    }

    private static List<String> unsetIfEmpty(List<String> l) {
        return l.isEmpty() ? null : l;
    }

    private static List<String> strings(List<Path> paths) {
        return paths.stream().map(Path::toString).toList();
    }

    // ---- each defect is caught ----

    private static void caught(Defect defect, ContractCheck check) {
        CopilotEngineContractTest broken = new CopilotEngineContractTest().with(defect);
        assertThatThrownBy(() -> check.run(broken)).as(defect.toString()).isInstanceOf(AssertionError.class);
    }

    @FunctionalInterface
    private interface ContractCheck {
        void run(CopilotEngineContractTest c) throws Throwable;
    }

    @Test
    void aPartialEnvironmentIsCaught() {
        caught(Defect.PARTIAL_ENVIRONMENT, CopilotEngineContract::theClientStartsTheInstalledCliOnStdioWithTheWholeEnvironment);
    }

    @Test
    void autoRestartIsCaught() {
        caught(Defect.AUTO_RESTART, CopilotEngineContract::theClientStartsTheInstalledCliOnStdioWithTheWholeEnvironment);
    }

    @Test
    void telemetryLeftUnsetIsCaught() {
        caught(Defect.TELEMETRY_UNSET, CopilotEngineContract::aSessionCarriesEveryFieldOfTheSpec);
        caught(Defect.TELEMETRY_UNSET, CopilotEngineContract::aResumeSuppliesEveryOptionAgainAndAsksToContinue);
    }

    @Test
    void aUserInputHandlerIsCaught() {
        caught(Defect.USER_INPUT_HANDLER, CopilotEngineContract::aSessionCarriesEveryFieldOfTheSpec);
    }

    @Test
    void aResumeWithoutContinueIsCaught() {
        caught(Defect.NO_CONTINUE_ON_RESUME, CopilotEngineContract::aResumeSuppliesEveryOptionAgainAndAsksToContinue);
    }

    @Test
    void allowForNoDecisionIsCaught() {
        caught(Defect.ALLOW_ON_NO_DECISION, CopilotEngineContract::noDecisionIsNoOutputNeverAllow);
    }

    @Test
    void aGateFailureThatAllowsIsCaught() {
        caught(Defect.GATE_FAILURE_ALLOWS, CopilotEngineContract::aGateThatFailsDenies);
    }

    @Test
    void approvingBeforeTheClickIsCaught() {
        caught(Defect.APPROVES_AT_ONCE, CopilotEngineContract::theHandlerReturnsAtOnceAndWaitsForTheDevelopersClick);
        caught(Defect.APPROVES_AT_ONCE, CopilotEngineContract::aGateThatFailsRejects);
    }

    @Test
    void keptDeltasAndLostFieldsAreCaught() {
        caught(Defect.KEEPS_DELTAS, CopilotEngineContract::messageDeltasAreDropped);
        caught(Defect.DROPS_PARENT_TOOL_CALL, CopilotEngineContract::eventsKeepTheSessionLogShape);
    }

    @Test
    void anEngineThatOpensBeforeStartIsCaught() {
        caught(Defect.STARTS_IN_OPEN, CopilotEngineContract::anEngineStartsNothingUntilStartAndClosesMoreThanOnce);
    }

    @Test
    void theScansCatchASecondFileOnTheSdkAndTheApproveAllHandler() throws IOException {
        CopilotEngineContractTest c = new CopilotEngineContractTest();
        Path src = c.moduleDir().resolve("src/main/java/toy/adapter");
        // prose may name what code must not use
        Files.writeString(src.resolve("Notes.java"), "package toy.adapter;\n\n/** Never toy.sdk.Client, never APPROVE"
                + "_ALL. */\nfinal class Notes {\n    // nor com.github" + ".copilot.CopilotClient\n}\n");
        c.onlyTheAdapterFileUsesTheSdk();
        c.approveAllIsNeverUsed();
        c.theOtherSdkIsNotUsed();

        Files.writeString(src.resolve("Leak.java"), "package toy.adapter;\n\nfinal class Leak {\n"
                + "    Object c = new toy.sdk.Client();\n}\n");
        assertThatThrownBy(c::onlyTheAdapterFileUsesTheSdk).isInstanceOf(AssertionError.class);
        Files.delete(src.resolve("Leak.java"));

        Files.writeString(src.resolve("Lazy.java"), "package toy.adapter;\n\nfinal class Lazy {\n"
                + "    Object h = Handler.APPROVE" + "_ALL;\n}\n");
        assertThatThrownBy(c::approveAllIsNeverUsed).isInstanceOf(AssertionError.class);
        Files.delete(src.resolve("Lazy.java"));

        Files.writeString(src.resolve("Other.java"), "package toy.adapter;\n\nimport com.microsoft" + ".copilot.Client;\n\n"
                + "final class Other {\n}\n");
        assertThatThrownBy(c::theOtherSdkIsNotUsed).isInstanceOf(AssertionError.class);
    }

    @Test
    void theFixturesHaveTheSessionLogShape() {
        for (String wire : EVENT_FIXTURES) {
            JsonNode n = Json.parse(wire);
            assertThat(n.fieldNames()).toIterable().containsExactly("type", "id", "timestamp", "parentId", "data");
            assertThat(java.util.UUID.fromString(n.get("id").asText())).isNotNull();
        }
    }
}
