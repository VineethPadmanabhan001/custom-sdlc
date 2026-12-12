package aisdlc.watch;

import static aisdlc.watch.Events.map;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SessionLogTest {

    @TempDir
    Path tmp;

    private void append(Path f, String text) throws Exception {
        Files.write(f, text.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    @Test
    void readsOnlyAppendedLinesAndKeepsAPartialLineUntilItsNewline() throws Exception {
        Path f = tmp.resolve("events.jsonl");
        String line = new Events().tool(1, "t", "view", map("path", "été.md"), null).lines().get(0);
        SessionLog log = new SessionLog(f);
        assertThat(log.poll().events()).isEmpty();

        append(f, new Events().start(0, "s").text());
        assertThat(log.poll().events()).hasSize(1);

        byte[] bytes = (line + "\n").getBytes(StandardCharsets.UTF_8);
        int cut = line.indexOf("é") + 1; // inside the two bytes of the first accented letter
        Files.write(f, java.util.Arrays.copyOfRange(bytes, 0, cut), StandardOpenOption.APPEND);
        SessionLog.Chunk first = log.poll();
        assertThat(first.events()).isEmpty();
        assertThat(first.restarted()).isFalse();
        Files.write(f, java.util.Arrays.copyOfRange(bytes, cut, bytes.length), StandardOpenOption.APPEND);
        SessionLog.Chunk second = log.poll();
        assertThat(second.events()).hasSize(1);
        assertThat(second.events().get(0).at("/data/arguments/path").asText()).isEqualTo("été.md");
        assertThat(log.poll().events()).isEmpty();
        assertThat(log.offset()).isEqualTo(Files.size(f));
    }

    @Test
    void aShrinkingFileIsReadAgainFromTheStart() throws Exception {
        Path f = tmp.resolve("events.jsonl");
        append(f, new Events().start(0, "a").user(1, "one").user(2, "two").text());
        SessionLog log = new SessionLog(f);
        assertThat(log.poll().events()).hasSize(3);
        Files.writeString(f, new Events().start(0, "b").text());
        SessionLog.Chunk c = log.poll();
        assertThat(c.restarted()).isTrue();
        assertThat(c.events()).hasSize(1);
        assertThat(c.events().get(0).at("/data/sessionId").asText()).isEqualTo("b");
    }

    @Test
    void malformedLinesAndCarriageReturnsAreHandled() throws Exception {
        Path f = tmp.resolve("events.jsonl");
        append(f, "{broken\r\n" + "[1,2]\n" + new Events().user(1, "ok").lines().get(0) + "\r\n\n");
        assertThat(new SessionLog(f).poll().events()).hasSize(1);
    }

    @Test
    void readAllTakesALastLineWithoutNewlineWhenItParses() throws Exception {
        Path f = tmp.resolve("events.jsonl");
        Events e = new Events().user(1, "a").user(2, "b");
        Files.writeString(f, e.lines().get(0) + "\n" + e.lines().get(1));
        assertThat(SessionLog.readAll(f)).hasSize(2);
        Files.writeString(f, e.lines().get(0) + "\n{\"type\":\"user.mes");
        assertThat(SessionLog.readAll(f)).hasSize(1);
        assertThat(SessionLog.readAll(tmp.resolve("missing.jsonl"))).isEmpty();
    }

    @Test
    void aFileThatDisappearsStartsAgain() throws Exception {
        Path f = tmp.resolve("events.jsonl");
        append(f, new Events().user(1, "a").text());
        SessionLog log = new SessionLog(f);
        log.poll();
        Files.delete(f);
        assertThat(log.poll().restarted()).isTrue();
        append(f, new Events().user(1, "b").text());
        assertThat(log.poll().events()).hasSize(1);
    }

    @Test
    void followPollsAndSleepsUntilTheSinkStops() throws Exception {
        Path f = tmp.resolve("events.jsonl");
        SessionLog log = new SessionLog(f);
        List<Long> sleeps = new ArrayList<>();
        List<Integer> sizes = new ArrayList<>();
        int[] round = {0};
        Sleeper sleeper = ms -> {
            sleeps.add(ms);
            try {
                append(f, new Events().user(round[0], "line " + round[0]).text());
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        };
        log.follow(sleeper, 500, chunk -> {
            sizes.add(chunk.events().size());
            return ++round[0] < 3;
        });
        assertThat(sizes).containsExactly(0, 1, 1);
        assertThat(sleeps).containsExactly(500L, 500L);

        Sleeper stop = ms -> {
            throw new InterruptedException("stop");
        };
        assertThatThrownBy(() -> log.follow(stop, 500, c -> true)).isInstanceOf(InterruptedException.class);
    }
}
