package aisdlc.install;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

/** WP24: the raw protocol ping, from canned streams (no Copilot CLI is started). */
class ProtocolPingTest {

    private static byte[] frame(String body) {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        byte[] head = ("Content-Length: " + b.length + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII);
        byte[] all = new byte[head.length + b.length];
        System.arraycopy(head, 0, all, 0, head.length);
        System.arraycopy(b, 0, all, head.length, b.length);
        return all;
    }

    private static byte[] frames(String... bodies) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (String b : bodies) {
            o.writeBytes(frame(b));
        }
        return o.toByteArray();
    }

    private static ProtocolPing.Result parse(String... bodies) {
        return ProtocolPing.parse(new ByteArrayInputStream(frames(bodies)));
    }

    @Test
    void theProtocolVersionIsReadFromTheAnswer() {
        ProtocolPing.Result r = parse("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"message\":\"pong\",\"timestamp\":1,\"protocolVersion\":3}}");

        assertThat(r.ok()).isTrue();
        assertThat(r.protocolVersion()).isEqualTo(3);
    }

    @Test
    void notificationsAndOtherMessagesBeforeTheAnswerAreSkipped() {
        ProtocolPing.Result r = parse(
                "{\"jsonrpc\":\"2.0\",\"method\":\"session.event\",\"params\":{}}",
                "{\"jsonrpc\":\"2.0\",\"id\":9,\"result\":{\"protocolVersion\":99}}",
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"serverRequest\",\"params\":{}}",
                "not json at all",
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"protocolVersion\":4}}");

        assertThat(r.protocolVersion()).isEqualTo(4);
    }

    @Test
    void headersAreReadWhateverTheirCaseAndOrder() {
        String body = "{\"id\":1,\"result\":{\"protocolVersion\":3}}";
        String raw = "content-type: application/json\r\ncontent-length: " + body.length() + "\r\n\r\n" + body;

        assertThat(ProtocolPing.parse(new ByteArrayInputStream(raw.getBytes(StandardCharsets.UTF_8))).protocolVersion()).isEqualTo(3);
    }

    @Test
    void anErrorAnswerIsAFailure() {
        ProtocolPing.Result r = parse("{\"jsonrpc\":\"2.0\",\"id\":1,\"error\":{\"code\":-32601,\"message\":\"Method not found\"}}");

        assertThat(r.ok()).isFalse();
        assertThat(r.message()).contains("Method not found");
    }

    @Test
    void anAnswerWithoutAProtocolVersionIsAFailure() {
        ProtocolPing.Result r = parse("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"message\":\"pong\"}}");

        assertThat(r.ok()).isFalse();
        assertThat(r.protocolVersion()).isNull();
        assertThat(r.message()).contains("no protocolVersion");
    }

    @Test
    void aStreamThatEndsFirstIsAFailure() {
        assertThat(parse().message()).contains("closed the stream");
        byte[] cut = frame("{\"id\":1,\"result\":{\"protocolVersion\":3}}");
        byte[] half = java.util.Arrays.copyOf(cut, cut.length - 5);
        assertThat(ProtocolPing.parse(new ByteArrayInputStream(half)).ok()).isFalse();
    }

    @Test
    void aBadHeaderIsAFailureNotACrash() {
        ProtocolPing.Result r = ProtocolPing.parse(new ByteArrayInputStream("Content-Length: abc\r\n\r\n{}".getBytes(StandardCharsets.UTF_8)));

        assertThat(r.ok()).isFalse();
        assertThat(r.message()).contains("cannot read the answer");
    }

    @Test
    void theRequestIsAJsonRpcPingWithContentLengthFraming() {
        ByteArrayOutputStream sent = new ByteArrayOutputStream();
        ProtocolPing.Result r = ProtocolPing.exchange(new ByteArrayInputStream(
                frames("{\"id\":1,\"result\":{\"protocolVersion\":3}}")), sent);

        assertThat(r.protocolVersion()).isEqualTo(3);
        String text = sent.toString(StandardCharsets.UTF_8);
        String body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\",\"params\":{}}";
        assertThat(text).isEqualTo("Content-Length: " + body.length() + "\r\n\r\n" + body);
    }

    @Test
    void theRealStdioExchangeWorksAgainstAStandInServerProcess() {
        String javaExe = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        String classes = codeSource(FakePingServer.class) + java.io.File.pathSeparator + codeSource(ProtocolPing.class);
        // the stand-in ignores the arguments the real launch adds: --server --no-auto-update --stdio
        ProtocolPing.Result r = ProtocolPing.system().ping(List.of(javaExe, "-cp", classes, "aisdlc.install.FakePingServer"));

        assertThat(r.ok()).as(r.message()).isTrue();
        assertThat(r.protocolVersion()).isEqualTo(3);
    }

    private static String codeSource(Class<?> c) {
        return Path.of(c.getProtectionDomain().getCodeSource().getLocation().getPath().replaceFirst("^/(?=[A-Za-z]:)", "")).toString();
    }

    @Test
    void aCliThatCannotBeStartedIsAFailure() {
        ProtocolPing.Result r = ProtocolPing.system().ping(List.of("no-such-program-for-aisdlc"));

        assertThat(r.ok()).isFalse();
        assertThat(r.message()).contains("cannot start");
    }
}
