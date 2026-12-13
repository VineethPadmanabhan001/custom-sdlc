package aisdlc.ui.security;

import aisdlc.ui.UiContext;
import java.net.InetAddress;
import java.net.UnknownHostException;
import org.springframework.boot.web.server.ConfigurableWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

/**
 * The shell's security wiring (section 8): the two filters, first in the chain, on every path and every dispatch; and the
 * server bound to 127.0.0.1 on the launcher's port, set last so no property can change it (8.2: "fixed in code, not
 * configurable"). No Spring Security (section 1).
 *
 * <p>A {@code @WebMvcTest} slice does not load this class, so a screen's slice test sees its controller alone; the one
 * {@code @SpringBootTest} of the filters covers every route (13.2).
 */
@Configuration(proxyBeanMethods = false)
public class SecurityConfig {

    @Bean
    FilterRegistrationBean<SecurityHeadersFilter> securityHeadersFilter() {
        FilterRegistrationBean<SecurityHeadersFilter> r = new FilterRegistrationBean<>(new SecurityHeadersFilter());
        r.setName("aisdlcSecurityHeaders");
        r.addUrlPatterns("/*");
        r.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return r;
    }

    @Bean
    FilterRegistrationBean<AccessFilter> accessFilter(ServerPort port, SessionCookies cookies) {
        FilterRegistrationBean<AccessFilter> r = new FilterRegistrationBean<>(new AccessFilter(port, cookies));
        r.setName("aisdlcAccess");
        r.addUrlPatterns("/*");
        r.setOrder(Ordered.HIGHEST_PRECEDENCE + 1);
        return r;
    }

    @Bean
    LoopbackOnly loopbackOnly(UiContext context) {
        return new LoopbackOnly(context.port());
    }

    /** Binds the server to 127.0.0.1 and the launcher's port. Runs after every other customizer. */
    public static final class LoopbackOnly implements WebServerFactoryCustomizer<ConfigurableWebServerFactory>, Ordered {

        private final int port;

        LoopbackOnly(int port) {
            this.port = port;
        }

        @Override
        public void customize(ConfigurableWebServerFactory factory) {
            factory.setAddress(loopback());
            factory.setPort(port);
        }

        @Override
        public int getOrder() {
            return Ordered.LOWEST_PRECEDENCE;
        }

        static InetAddress loopback() {
            try {
                return InetAddress.getByAddress(new byte[] {127, 0, 0, 1});
            } catch (UnknownHostException e) {
                throw new IllegalStateException(e);
            }
        }
    }
}
