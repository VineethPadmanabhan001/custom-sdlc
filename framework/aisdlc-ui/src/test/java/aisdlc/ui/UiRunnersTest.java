package aisdlc.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import aisdlc.copilot.CopilotEngine;
import aisdlc.copilot.EngineException;
import aisdlc.copilot.FakeCopilotEngine;
import aisdlc.copilot.PermissionAsk;
import aisdlc.copilot.PermissionReply;
import aisdlc.runner.PermissionBroker;
import aisdlc.runner.PermissionOffer;
import aisdlc.runner.RunnerSettings;
import aisdlc.runner.StageRunner;
import aisdlc.ui.web.approvals.ScreenPermissionBroker;
import aisdlc.ui.web.live.ScreenRunEvents;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/** The lead's wave C seam: the one engine, each repo's runner, the screens' permission broker. */
class UiRunnersTest {

    private TestUi.Fixture fx;
    private UiContext context;

    @BeforeEach
    void setUp() {
        fx = TestUi.Fixture.create();
        context = fx.context();
    }

    @AfterEach
    void tearDown() {
        fx.close();
    }

    private UiCopilot copilot(EngineMaker maker) {
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        if (maker != null) {
            beans.addBean("maker", maker);
        }
        return new UiCopilot(context, beans.getBeanProvider(EngineMaker.class));
    }

    @Test
    void theEngineIsMadeOnceOnFirstUseAndStatusNeverStartsIt() {
        AtomicInteger made = new AtomicInteger();
        FakeCopilotEngine fake = new FakeCopilotEngine();
        UiCopilot copilot = copilot(ctx -> {
            made.incrementAndGet();
            return fake;
        });

        EngineLine before = copilot.status();
        assertEquals(0, made.get(), "status() makes no engine");
        assertEquals(null, before.cliVersion());

        CopilotEngine e = copilot.get();
        assertSame(e, copilot.get());
        assertEquals(1, made.get());
        assertEquals(null, copilot.status().cliVersion(), "made but not started: still 'not started'");

        e.start();
        EngineLine after = copilot.status();
        assertEquals("1.0.96", after.cliVersion());
        assertEquals(3, after.protocol());
        assertEquals(Boolean.TRUE, after.signedIn());
    }

    @Test
    void aFailedMakeIsNotKeptAndStopEndsIt() {
        AtomicInteger calls = new AtomicInteger();
        UiCopilot copilot = copilot(ctx -> {
            if (calls.incrementAndGet() == 1) {
                throw new EngineException(EngineException.Kind.NOT_FOUND, "install the Copilot CLI");
            }
            return new FakeCopilotEngine();
        });
        assertThrows(EngineException.class, copilot::get);
        copilot.get();
        assertEquals(2, calls.get());

        copilot.stop();
        EngineException ex = assertThrows(EngineException.class, copilot::get);
        assertEquals(EngineException.Kind.STOPPED, ex.kind());
    }

    @Test
    void oneRunnerPerRepoWithTheUiSettings() throws Exception {
        Path repo = Files.createDirectories(fx.dir.resolve("repo"));
        WaitingApprovals approvals = new WaitingApprovals(context);
        UiEngines engines = new UiEngines(context);
        RepoRegistry repos = new RepoRegistry(context);
        UiRunners runners = new UiRunners(context, engines, repos, copilot(ctx -> new FakeCopilotEngine()),
                new ScreenPermissionBroker(approvals, context), new ScreenAskBroker(),
                new ScreenRunEvents(new Notifications(approvals, new SseChannels())));
        try {
            StageRunner a = runners.forRepo(repo);
            assertSame(a, runners.forRepo(repo));
            assertEquals(repo, a.repo().root());

            RunnerSettings s = runners.settings();
            assertEquals(RunnerSettings.DEFAULT_DISABLED_MCP_SERVERS, s.disabledMcpServers());
            assertEquals(2000, s.activityItems());
            assertEquals(500, s.activityOutputLines());
            assertEquals(null, s.agentStepTimeout(), "0 minutes: the lease");
        } finally {
            runners.close();
        }
    }

    /** Review fix M8: {@code ui.runtime.pluginFolders: none} gives the runners no plugin folder (the O-59 fallback). */
    @Test
    void theRunnersPassNoPluginFolderWhenTheSettingSaysNone() throws Exception {
        Path plugin = Files.createDirectories(fx.home.root().resolve("plugins").resolve("aisdlc"));
        aisdlc.core.InstallInfo info = new aisdlc.core.InstallInfo();
        info.version = "0.1.0";
        aisdlc.core.InstallInfo.Plugin p = new aisdlc.core.InstallInfo.Plugin();
        p.name = "aisdlc";
        p.folder = plugin.toString();
        p.mode = aisdlc.core.InstallInfo.MODE_INSTALLED;
        info.putPlugin(p);
        info.write(fx.home.root().resolve("install.json"));
        WaitingApprovals approvals = new WaitingApprovals(context);
        UiRunners install = new UiRunners(fx.context(), new UiEngines(context), new RepoRegistry(context), copilot(null),
                new ScreenPermissionBroker(approvals, context), new ScreenAskBroker(),
                new ScreenRunEvents(new Notifications(approvals, new SseChannels())));
        assertEquals(List.of(plugin.toAbsolutePath().normalize()), install.settings().pluginDirs());

        Files.writeString(fx.home.root().resolve("platform.local.yaml"), "ui:\n  runtime:\n    pluginFolders: none\n");
        UiContext none = fx.context();
        UiRunners runners = new UiRunners(none, new UiEngines(none), new RepoRegistry(none), copilot(null),
                new ScreenPermissionBroker(approvals, none), new ScreenAskBroker(),
                new ScreenRunEvents(new Notifications(approvals, new SseChannels())));
        assertEquals("none", none.settings().pluginFolders());
        assertEquals(List.of(), runners.settings().pluginDirs());
    }

    /** Review fix m11: a turn that ended takes its feature's requests off the screen; a late click is GONE. */
    @Test
    void permissionRequestsLeaveTheScreenWhenTheirTurnEnds() {
        WaitingApprovals approvals = new WaitingApprovals(context);
        ScreenPermissionBroker broker = new ScreenPermissionBroker(approvals, context);
        PermissionBroker repoA = broker.forRepo("aaaaaaaaaaaa");
        CompletableFuture<PermissionReply> r1 = repoA.decide("f1", ask("r1"), PermissionOffer.onceOnly("r1"))
                .toCompletableFuture();
        CompletableFuture<PermissionReply> r2 = repoA.decide("f2", ask("r2"), PermissionOffer.onceOnly("r2"))
                .toCompletableFuture();
        assertEquals(2, approvals.count());

        repoA.turnEnded("f1");
        assertEquals(PermissionReply.reject(ScreenPermissionBroker.TURN_ENDED), r1.join());
        assertEquals(1, approvals.count());
        assertTrue(broker.pending("aaaaaaaaaaaa", "f1").isEmpty());
        assertEquals(ScreenPermissionBroker.Outcome.GONE,
                broker.answer("r1", ScreenPermissionBroker.Decision.ONCE, null, null));
        assertFalse(r2.isDone(), "another feature's request is untouched");
    }

    @Test
    void permissionRequestsWaitPerRepoAndEndWithTheirRun() {
        WaitingApprovals approvals = new WaitingApprovals(context);
        ScreenPermissionBroker broker = new ScreenPermissionBroker(approvals, context);
        PermissionBroker repoA = broker.forRepo("aaaaaaaaaaaa");
        PermissionBroker repoB = broker.forRepo("bbbbbbbbbbbb");

        CompletableFuture<PermissionReply> r1 = repoA.decide("f1", ask("r1"), PermissionOffer.onceOnly("r1"))
                .toCompletableFuture();
        CompletableFuture<PermissionReply> r2 = repoA.decide("f1", ask("r2"), PermissionOffer.onceOnly("r2"))
                .toCompletableFuture();
        CompletableFuture<PermissionReply> r3 = repoB.decide("f1", ask("r3"), PermissionOffer.onceOnly("r3"))
                .toCompletableFuture();
        assertFalse(r1.isDone(), "decide returns at once with an incomplete future");
        assertEquals(3, approvals.count());
        assertEquals(List.of("r1", "r2"),
                broker.pending("aaaaaaaaaaaa", "f1").stream().map(ScreenPermissionBroker.Pending::requestId).toList());

        assertTrue(broker.reply("r1", PermissionReply.allowOnce()));
        assertTrue(r1.join().allowed());
        assertFalse(broker.reply("r1", PermissionReply.allowOnce()), "answered already");
        assertEquals(2, approvals.count());

        repoA.runEnded("f1");
        assertFalse(r2.join().allowed());
        assertFalse(r3.isDone(), "another repo's run is untouched");
        assertEquals(1, approvals.count());
        assertTrue(broker.find("r3").isPresent());
    }

    private static PermissionAsk ask(String id) {
        return new PermissionAsk(id, "s1", "t1", "shell", "powershell", "aisdlc test", null, null, "run the tests",
                JsonNodeFactory.instance.objectNode());
    }
}
