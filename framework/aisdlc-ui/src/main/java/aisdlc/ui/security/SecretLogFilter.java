package aisdlc.ui.security;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.turbo.TurboFilter;
import ch.qos.logback.core.spi.FilterReply;
import org.slf4j.Marker;
import org.slf4j.helpers.MessageFormatter;

/**
 * Drops every log line that would carry a launch token or a cookie value (section 1: these never go into a log). Spring's
 * request logging at DEBUG writes the query string, so {@code /launch?t=...} would otherwise reach the UI log when
 * someone raises a level. The line is dropped whole: half a secret is still too much. {@code logback-spring.xml}
 * installs it, so it is in place before the first request.
 */
public final class SecretLogFilter extends TurboFilter {

    private static final int MAX_CAUSES = 20;

    @Override
    public FilterReply decide(Marker marker, Logger logger, Level level, String format, Object[] params, Throwable t) {
        if (level == null || logger == null || !level.isGreaterOrEqual(logger.getEffectiveLevel())) {
            return FilterReply.NEUTRAL; // not written anyway; not worth formatting
        }
        if (format != null && Secrets.in(MessageFormatter.basicArrayFormat(format, params))) {
            return FilterReply.DENY;
        }
        Throwable cause = t;
        for (int i = 0; cause != null && i < MAX_CAUSES; i++, cause = cause.getCause()) {
            if (Secrets.in(cause.getMessage())) {
                return FilterReply.DENY;
            }
        }
        return FilterReply.NEUTRAL;
    }
}
