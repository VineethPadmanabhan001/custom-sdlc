# Example: client credentials tokens on a RestClient

A sketch for Spring Boot 4, Spring Security 7 and Java 25. The registration name `carrier` is an example. Replace each `[TEAM: ...]` gap with your team's facts.

## Configuration

```yaml
spring:
  security:
    oauth2:
      client:
        registration:
          carrier:
            provider: token-service
            client-id: "[TEAM: the service's client ID]"
            client-secret: "${CARRIER_CLIENT_SECRET}"   # M3: [TEAM: from the secret store]
            authorization-grant-type: client_credentials
            scope: "[TEAM: the scopes the carrier calls need]"   # M5
        provider:
          token-service:
            token-uri: "[TEAM: the token endpoint in this environment]"
```

## The manager and the interceptor

The manager gets a token, keeps it, and asks for a new one shortly before it expires (M2). It needs no web request, so it also works on another thread.

```java
@Bean
OAuth2AuthorizedClientManager authorizedClientManager(ClientRegistrationRepository registrations,
        OAuth2AuthorizedClientService clients) {
    var manager = new AuthorizedClientServiceOAuth2AuthorizedClientManager(registrations, clients);
    manager.setAuthorizedClientProvider(OAuth2AuthorizedClientProviderBuilder.builder()
            .clientCredentials()
            .build());
    return manager;
}

@Bean
ClientHttpRequestInterceptor carrierTokens(OAuth2AuthorizedClientManager manager) {
    var interceptor = new OAuth2ClientHttpRequestInterceptor(manager);
    interceptor.setClientRegistrationIdResolver(request -> "carrier");
    return interceptor;
}
```

A client adds the interceptor to its `RestClient` with `requestInterceptor(carrierTokens)`. No other code builds an `Authorization` header (M1).

## After a 401

Spring Security can remove the stored token when a back end answers 401. Set an authorization failure handler on the interceptor for that. The client then calls once more, and the manager fetches a new token (M7). Keep it to one more call.

## Tests

Run the token flow against a stub token endpoint (M8). Cover a good token, an expired token, and a token service that does not answer. Count the token requests: two calls inside the token's lifetime make one token request (M2).
