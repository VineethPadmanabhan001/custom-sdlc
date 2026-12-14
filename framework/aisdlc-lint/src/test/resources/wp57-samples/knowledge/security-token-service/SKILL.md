---
name: security-token-service
description: Get, cache and send the access tokens a service needs to call its back ends, from the token service. A sample.
metadata:
  aisdlc-id: security.token-service
  aisdlc-kind: integration
  aisdlc-aliases: "token service, service token, client credentials grant, token endpoint"
  aisdlc-artifacts: "org.springframework.boot:spring-boot-starter-security-oauth2-client, org.springframework.security:spring-security-oauth2-client"
  aisdlc-owner: "tech-lead"
  aisdlc-sample: "true"
---

# Token service (sample)

This is a sample. It assumes a token service that grants OAuth 2.0 client credentials tokens. Replace each `[TEAM: ...]` gap with your team's own facts. Remove this note and `aisdlc-sample` when you are done.

## Use when

The service calls a back end that wants an access token, and gets that token from the token service.

## Questions

- How does the service sign in to each back end: a token from the token service, a key, mutual TLS, or nothing?
- Does the service send its own token to a back end, or the caller's token?
- Which scopes or audience does each back-end call need?
- Must a back end know the original caller, for example for its audit? If so, how does it learn it?
- What happens when the token service is down: does the request fail, or does the service keep a token until it expires?
- Where are the client ID and the secret kept, and who rotates them?

## Must

M1. Get tokens through one component only: Spring Security's authorized client manager, or [TEAM: the approved token client].

M2. Reuse each token until shortly before it expires. Never fetch a token for each request.

M3. Keep the client secret out of the code and out of the repo. Read it from [TEAM: the secret store].

M4. Never log a token, a client secret or an `Authorization` header.

M5. Ask for the narrowest scopes that each back-end call needs.

M6. Never send the caller's token on to a back end, unless the design says so.

M7. After a 401 from a back end, the client fetches one new token and calls once more. It does not loop.

M8. Test the token flow against a stub token endpoint: a good token, an expired one, and an outage.

## How

- **Library:** Spring Security's OAuth 2.0 client, through Spring Boot's `spring-boot-starter-security-oauth2-client`. [TEAM: or the approved token client and its version.]
- **Configuration:** a client registration under `spring.security.oauth2.client.registration.<id>`, with `authorization-grant-type: client_credentials`. Its provider names the `token-uri`.
- **Addresses:** [TEAM: the token endpoint in each environment, and the name of each registration.]
- **Manager:** use `AuthorizedClientServiceOAuth2AuthorizedClientManager`. It works outside a web request too, for example on another thread.
- **Calls:** an `OAuth2ClientHttpRequestInterceptor` adds the bearer token to each `RestClient` call. The manager keeps the token until it is about to expire.
- **Secrets:** [TEAM: where the secret comes from, for example a vault, or a variable that the platform sets.]

## Check

M1: Search for the token endpoint's address and for `client_credentials`. Only the configuration holds them.

M2: A test makes two calls. The stub token endpoint sees one token request.

M3: The secret's property reads from the secret store. A search of the repo finds no secret value.

M4: Read the log calls near the token code. None writes a token, a secret or a header.

M5: Each registration lists its own scopes. None asks for more than its calls use.

M6: No client copies the incoming `Authorization` header to an outgoing call.

M7: A test answers 401 once. The client fetches one new token and calls once more.

M8: The token tests cover the three cases.

## References

- `client-credentials-example.md`: a client registration, the manager, and the interceptor on a `RestClient`.
