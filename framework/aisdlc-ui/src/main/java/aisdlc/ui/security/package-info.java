/**
 * The UI's security (slice 1c, section 8; WP33), without Spring Security: the launch token and the {@code aisdlc_ui}
 * cookie ({@link aisdlc.ui.security.LaunchController}, {@link aisdlc.ui.security.SessionCookies}); the Host, Origin and
 * cookie checks on every request ({@link aisdlc.ui.security.AccessFilter}); the headers on every answer
 * ({@link aisdlc.ui.security.SecurityHeadersFilter}); the server bound to 127.0.0.1
 * ({@link aisdlc.ui.security.SecurityConfig}); and no secret in a log line ({@link aisdlc.ui.security.SecretLogFilter}).
 */
package aisdlc.ui.security;
