package aisdlc.runner.activity;

import static aisdlc.runner.activity.SessionEvents.map;
import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.ActivityFiles;
import aisdlc.core.Clock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TerminalFeedTest {

    @TempDir
    Path dir;

    private final Clock clock = Clock.fixed(SessionEvents.T0.plusSeconds(100));

    private static void append(Path file, String text) throws Exception {
        Files.createDirectories(file.getParent());
        Files.write(file, text.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    private static final class Collect implements RunActivity.Listener {
        final List<ItemView> items = new ArrayList<>();

        @Override
        public void item(ItemView item) {
            items.add(item);
        }
    }

    private static void await(BooleanSupplier condition) throws Exception {
        long end = System.currentTimeMillis() + 5000;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > end) {
                throw new AssertionError("timed out");
            }
            Thread.sleep(20);
        }
    }

    @Test
    void followsAGrowingFileAndKeepsAHalfWrittenLineUntilItIsComplete() throws Exception {
        Path events = dir.resolve("s1/events.jsonl");
        append(events, new SessionEvents().start(0, "s1").user(1, "go").text());
        ManualScheduler scheduler = new ManualScheduler();
        TerminalFeed feed = TerminalFeed.session("s1", events, null, 100, clock, scheduler);
        Collect c = new Collect();
        try (Subscription s = feed.subscribe(0, c)) {
            assertThat(feed.polling()).isTrue();
            assertThat(c.items).extracting(ItemView::kind).containsExactly("prompt"); // the history, at once
            append(events, new SessionEvents().tool(2, "t1", "view", map("path", "a.md"), null).text());
            scheduler.tick();
            assertThat(c.items).extracting(ItemView::kind).containsExactly("prompt", "tool");
            String line = new SessionEvents().says(3, "half", null).lines().get(0);
            append(events, line.substring(0, 20));
            scheduler.tick();
            assertThat(c.items).hasSize(2);
            append(events, line.substring(20) + "\n");
            scheduler.tick();
            assertThat(c.items).extracting(ItemView::summary).containsExactly("go", "a.md", "half");
        }
        assertThat(feed.source()).isEqualTo(TerminalFeed.Source.SESSION_LOG);
        assertThat(feed.note()).isNull();
        // the log has no partial output of its own, and the label stays main
        assertThat(feed.activity().agents()).extracting(AgentView::label).containsExactly("main");
    }

    @Test
    void stopsPollingWhenItHasNoSubscribers() throws Exception {
        Path events = dir.resolve("s1/events.jsonl");
        append(events, new SessionEvents().start(0, "s1").user(1, "go").text());
        ManualScheduler scheduler = new ManualScheduler();
        TerminalFeed feed = TerminalFeed.session("s1", events, null, 100, clock, scheduler);
        assertThat(feed.polling()).isFalse();
        assertThat(scheduler.scheduled()).isZero();
        Subscription a = feed.subscribe(0, new Collect());
        Subscription b = feed.subscribe(0, new Collect());
        assertThat(scheduler.started).isEqualTo(1);
        assertThat(feed.subscribers()).isEqualTo(2);
        a.close();
        a.close();
        assertThat(feed.polling()).isTrue();
        b.close();
        assertThat(feed.polling()).isFalse();
        assertThat(scheduler.scheduled()).isZero();
        assertThat(scheduler.cancelled).isEqualTo(1);
        // a new subscriber starts it again and catches up with what was written meanwhile
        append(events, new SessionEvents().says(2, "while away", null).text());
        Collect late = new Collect();
        try (Subscription c = feed.subscribe(0, late)) {
            assertThat(scheduler.started).isEqualTo(2);
            assertThat(late.items).extracting(ItemView::summary).containsExactly("go", "while away");
        }
        assertThat(feed.polling()).isFalse();
    }

    @Test
    void theRealSchedulerPollsOnlyWhileSubscribed() throws Exception {
        Path events = dir.resolve("s1/events.jsonl");
        append(events, new SessionEvents().start(0, "s1").user(1, "go").text());
        TerminalFeed feed = TerminalFeed.session("s1", events, null, 100, clock, PollScheduler.system());
        Collect c = new Collect();
        Subscription s = feed.subscribe(0, c);
        append(events, new SessionEvents().says(2, "one", null).text());
        await(() -> c.items.size() == 2);
        s.close();
        assertThat(feed.polling()).isFalse();
        long seq = feed.activity().lastSeq();
        append(events, new SessionEvents().says(3, "two", null).says(4, "three", null).text());
        Thread.sleep(TerminalFeed.POLL_MILLIS * 3);
        assertThat(feed.activity().lastSeq()).isEqualTo(seq);
        assertThat(c.items).hasSize(2);
        feed.close();
    }

    @Test
    void aTerminalSessionShowsItsSubagentsAndTokens() throws Exception {
        Path events = dir.resolve("s2/events.jsonl");
        append(events, new SessionEvents().start(0, "s2").user(1, "go")
                .tool(2, "c1", "task", map("agent_type", "aisdlc:griller", "description", "round 1"), null)
                .subStarted(3, "c1", "aisdlc:griller", "m", null)
                .usage(4, "m", 40, 5, "c1").text());
        TerminalFeed feed = TerminalFeed.session("s2", events, null, 100, clock, new ManualScheduler());
        try (Subscription s = feed.subscribe(0, new Collect())) {
            assertThat(feed.activity().agents()).extracting(AgentView::label).containsExactly("main", "griller");
            assertThat(feed.activity().agent("s2.c1").orElseThrow().inputTokens()).isEqualTo(40);
        }
    }

    @Test
    void theHookFeedIsTheFallbackAndSaysSo() throws Exception {
        Path repo = dir.resolve("repo");
        Files.createDirectories(repo);
        ActivityFiles.append(new ActivityFiles(repo).tools(),
                ActivityFiles.toolLine("2026-12-13T10:00:01Z", "main-id", "powershell", "Run the build", "allow"));
        ManualScheduler scheduler = new ManualScheduler();
        TerminalFeed feed = TerminalFeed.hooks(repo, "watch.source is hooks", 100, clock, scheduler);
        assertThat(feed.source()).isEqualTo(TerminalFeed.Source.HOOKS);
        assertThat(feed.note()).contains("hook feed").contains("watch.source is hooks");
        Collect c = new Collect();
        try (Subscription s = feed.subscribe(0, c)) {
            assertThat(c.items).extracting(ItemView::summary).containsExactly("Run the build");
            ActivityFiles.append(new ActivityFiles(repo).tools(),
                    ActivityFiles.toolLine("2026-12-13T10:00:02Z", "main-id", "view", "a.md", "allow"));
            scheduler.tick();
            assertThat(c.items).extracting(ItemView::summary).containsExactly("Run the build", "a.md");
            assertThat(feed.activity().agents()).extracting(AgentView::label).containsExactly("main");
        }
        assertThat(feed.polling()).isFalse();
    }

    @Test
    void aMissingLogGivesNothingAndNoFailure() {
        ManualScheduler scheduler = new ManualScheduler();
        TerminalFeed feed = TerminalFeed.session("s3", dir.resolve("none/events.jsonl"), null, 100, clock, scheduler);
        try (Subscription s = feed.subscribe(0, new Collect())) {
            scheduler.tick();
            assertThat(feed.activity().items(0)).isEmpty();
        }
    }
}
