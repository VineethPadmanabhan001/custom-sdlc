# Example: a secured endpoint

A sketch for Spring Boot 4, Spring Security 7 and Java 25. The paths and scopes come from the sample Order Status API. Replace each `[TEAM: ...]` gap with your team's facts.

## Configuration

```yaml
spring:
  security:
    oauth2:
      resourceserver:
        jwt:
          issuer-uri: "[TEAM: the token issuer in this environment]"
          audiences: "[TEAM: the audience this API accepts]"
```

## The filter chain

```java
@Configuration
@EnableMethodSecurity
class SecurityConfig {

    @Bean
    SecurityFilterChain api(HttpSecurity http) throws Exception {
        http.authorizeHttpRequests(rules -> rules
                        .requestMatchers(HttpMethod.GET, "/v1/orders/*/status").hasAuthority("SCOPE_orders.read") // M3
                        .anyRequest().denyAll())                                                                  // M2
                .oauth2ResourceServer(server -> server.jwt(Customizer.withDefaults()))                              // M1
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))                  // M6
                .csrf(csrf -> csrf.disable()); // no cookies and no session: a bearer token API
        return http.build();
    }
}
```

## A field's own scope

Check the field's scope before the call that fetches its data (M4). Then a caller without the scope causes no back-end call.

```java
boolean mayReadPayment(Authentication caller) {
    return caller.getAuthorities().stream()
            .anyMatch(a -> a.getAuthority().equals("SCOPE_orders.payment.read"));
}
```

## The three tests

```java
@WebMvcTest(OrderStatusController.class)
@Import(SecurityConfig.class)
class OrderStatusSecurityTest {

    @Autowired MockMvc mvc;

    @Test
    void noTokenGets401() throws Exception {
        mvc.perform(get("/v1/orders/A1/status")).andExpect(status().isUnauthorized());
    }

    @Test
    void aTokenWithoutTheScopeGets403() throws Exception {
        mvc.perform(get("/v1/orders/A1/status").with(jwt())).andExpect(status().isForbidden());
    }

    @Test
    void aTokenWithTheScopeGets200() throws Exception {
        mvc.perform(get("/v1/orders/A1/status")
                .with(jwt().authorities(new SimpleGrantedAuthority("SCOPE_orders.read"))))
                .andExpect(status().isOk());
    }
}
```

The third test needs stubs for the service's back ends. Add a test for the contract's error body too (M5).
