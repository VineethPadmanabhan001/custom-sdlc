package aisdlc.ui.security;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.Ids;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.core.spi.FilterReply;
import org.junit.jupiter.api.Test;

/** Section 1: a launch token or a cookie value never reaches a log line. */
class SecretLogFilterTest {

    private final LoggerContext context = new LoggerContext();
    private final Logger logger = context.getLogger("org.springframework.web.servlet.DispatcherServlet");
    private final SecretLogFilter filter = new SecretLogFilter();

    private FilterReply decide(String format, Object... params) {
        return filter.decide(null, logger, Level.INFO, format, params, null);
    }

    @Test
    void aLineWithTheLaunchQueryOrTheCookieIsDropped() {
        logger.setLevel(Level.DEBUG);
        String token = Ids.randomHex(32);
        assertThat(decide("GET \"/launch?t={}\", parameters={masked}", token)).isEqualTo(FilterReply.DENY);
        assertThat(decide("Cookie: aisdlc_ui=" + token)).isEqualTo(FilterReply.DENY);
        assertThat(filter.decide(null, logger, Level.WARN, "failed", null,
                new IllegalStateException("bad request /launch?t=" + token))).isEqualTo(FilterReply.DENY);
    }

    @Test
    void anIssuedValueIsDroppedWhereverItStands() {
        logger.setLevel(Level.DEBUG);
        String value = Ids.randomHex(32);
        assertThat(decide("value {}", value)).isEqualTo(FilterReply.NEUTRAL);
        Secrets.remember(Ids.sha256(value));
        assertThat(decide("value {}", value)).isEqualTo(FilterReply.DENY);
    }

    @Test
    void otherLinesPass() {
        logger.setLevel(Level.DEBUG);
        assertThat(decide("GET \"/health\", parameters={}")).isEqualTo(FilterReply.NEUTRAL);
        // a hash that is no secret of this process, such as a file's SHA-256
        assertThat(decide("sha256 {}", Ids.sha256("some file"))).isEqualTo(FilterReply.NEUTRAL);
        assertThat(decide("set=0123456789abcdef0123")).isEqualTo(FilterReply.NEUTRAL);
    }

    @Test
    void aLineBelowTheLevelIsNotFormatted() {
        logger.setLevel(Level.INFO);
        Object loud = new Object() {
            @Override
            public String toString() {
                throw new AssertionError("formatted a line that is not written");
            }
        };
        assertThat(filter.decide(null, logger, Level.DEBUG, "x {}", new Object[] {loud}, null))
                .isEqualTo(FilterReply.NEUTRAL);
    }
}
