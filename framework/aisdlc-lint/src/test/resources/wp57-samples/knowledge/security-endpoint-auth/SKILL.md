---
name: security-endpoint-auth
description: Secure the HTTP endpoints of a Spring Boot API with JWT bearer tokens and scopes. A sample.
metadata:
  aisdlc-id: security.endpoint-auth
  aisdlc-kind: practice
  aisdlc-aliases: "endpoint security, resource server, jwt validation, scope check"
  aisdlc-when-operations: "any"
  aisdlc-when-files: "**/*Controller.java"
  aisdlc-when-code: "@RestController, @RequestMapping, SecurityFilterChain, @PreAuthorize"
  aisdlc-owner: "tech-lead"
  aisdlc-sample: "true"
---

# Endpoint security (sample)

This is a sample. Replace each `[TEAM: ...]` gap with your team's own facts. Remove this note and `aisdlc-sample` when you are done.

## Use when

The work adds or changes an HTTP endpoint, or the security rules that guard one.

## Questions

- Which scope does each operation need? Does any field need a further scope?
- When a caller lacks the scope for one part of the answer, does the API leave that part out, or refuse the call?
- Does the API skip a back-end call whose data the caller may not see?
- Which token issuers and audiences does the API accept?
- What do the 401 and 403 answers hold, and does the contract list both for each operation?
- Which caller identity goes into the audit record: the client ID, the subject, or both?
- Which endpoints, if any, are open without a token, such as health checks?

## Must

M1. The API validates each bearer token's signature, issuer, audience and expiry, as an OAuth 2.0 resource server.

M2. Deny by default: the filter chain ends with `anyRequest().authenticated()` or `denyAll()`.

M3. Check the scope of every operation, in the `SecurityFilterChain` or with `@PreAuthorize`.

M4. Check a field's own scope before the service fetches that field's data, not only before it returns it.

M5. Answer 401 for a missing or invalid token, and 403 for a missing scope, with the contract's error body.

M6. Create no HTTP session: set `SessionCreationPolicy.STATELESS`.

M7. Never log a token or its claims. Log the caller's client ID only.

M8. Test each operation with no token, with a token that lacks the scope, and with the scope.

## How

- **Library:** Spring Security's resource server with JWT support, through Spring Boot's `spring-boot-starter-security-oauth2-resource-server`.
- **Configuration:** `spring.security.oauth2.resourceserver.jwt.issuer-uri` and `spring.security.oauth2.resourceserver.jwt.audiences`.
- **Addresses:** [TEAM: the token issuer and the audience in each environment.]
- **Scopes:** Spring Security turns the token's `scope` or `scp` claim into authorities named `SCOPE_<scope>`, for example `SCOPE_orders.read`.
- **Pattern:** one `SecurityFilterChain` bean holds the path rules. A field's own scope check sits in the service, before the back-end call.
- **Tests:** `spring-security-test` gives the `jwt()` request post-processor for MockMvc, with the authorities you name.
- **Errors:** [TEAM: the team's error body for 401 and 403, if the contract does not give one.]

## Check

M1: The configuration sets the issuer URI and the audiences. No custom decoder skips a check.

M2: The filter chain's last rule is `anyRequest().authenticated()` or `denyAll()`.

M3: Each operation in the contract has a scope rule in the chain or a `@PreAuthorize`.

M4: A test calls without the field's scope. The stub of that back end gets no call.

M5: Tests show 401 without a token and 403 without the scope, each with the contract's error body.

M6: The filter chain sets `SessionCreationPolicy.STATELESS`.

M7: Read the log calls in the controllers and filters. None writes a token or a claim other than the client ID.

M8: Each operation's tests cover the three cases.

## References

- `security-config-example.md`: a filter chain, a field's own scope check, and the three tests.
