---
name: resilience-timeouts
description: Set timeouts and retries on each call a service makes to a back end, within the request's time budget. A sample.
metadata:
  aisdlc-id: resilience.timeouts
  aisdlc-kind: practice
  aisdlc-aliases: "read timeout, connect timeout, retry policy, time budget, exponential back-off"
  aisdlc-when-code: "RestClient, WebClient, HttpClient, @HttpExchange"
  aisdlc-owner: "tech-lead"
  aisdlc-sample: "true"
---

# Timeouts and retries (sample)

This is a sample. Replace each `[TEAM: ...]` gap with your team's own facts. Remove this note and `aisdlc-sample` when you are done.

## Use when

The work adds or changes a call to another system over HTTP, or the retries around such a call.

## Questions

- What is the time budget of the whole request, and how is it shared among the back-end calls?
- What connect and read timeout does each back end get, and who agreed them?
- Which calls may the service retry, how often, and with what back-off?
- Do the retries still fit inside the request's time budget?
- What does the API return when a back end times out: an error, or a partial answer?
- Does a back end publish its own limits, such as a rate limit or a maximum response time?
- Should repeated failures stop the calls to a back end for a while, as a circuit breaker does?

## Must

M1. Set an explicit connect timeout and read timeout on every outbound HTTP client. Never rely on the library's defaults.

M2. Keep each timeout in configuration, one property per back end, never as a literal in code.

M3. The timeouts of calls that run one after another, with their retries, fit inside the request's time budget.

M4. Retries cover only idempotent calls, such as GET, with at most [TEAM: the number] retries and exponential back-off with jitter.

M5. Never retry a 4xx answer, except 408 and 429.

M6. Turn every timeout into the outcome the design names: an error answer, or a partial answer. No raw `ResourceAccessException` reaches the caller.

M7. Log each timeout with the back end's name and the time spent.

M8. Test each timeout against a stub that answers late.

## How

- **Client:** Spring Framework's `RestClient` on a `JdkClientHttpRequestFactory`. Set the connect timeout on Java's `HttpClient` builder. Set the read timeout on the factory.
- **Retries:** Spring Framework 7 has `@Retryable`, turned on by `@EnableResilientMethods`, and `RetryTemplate`. [TEAM: the approved resilience library and its version, if the team uses another.]
- **Values:** [TEAM: the agreed connect and read timeout of each back end, and who agreed them.]
- **Configuration:** one property per back end, for example `carrier.read-timeout: 1s`. Spring Boot reads `1s` as a `Duration`.
- **Pattern:** the example shows a client with both timeouts, and a time budget split over three calls.

## Check

M1: Each client's builder or request factory sets both timeouts.

M2: The timeout values come from properties. A search of the client code finds no timeout literal.

M3: Add up the timeouts and retries of the calls that run in sequence. The sum stays below the budget.

M4: Each retry names its calls, its attempts and its back-off. None wraps a call that changes data.

M5: The retry rule leaves out 4xx answers other than 408 and 429.

M6: A test makes a back end time out. The API gives the outcome that the design names.

M7: The timeout test's log line names the back end and the time spent.

M8: Each client has a test with a late stub answer.

## References

- `timeouts-example.md`: a client with both timeouts, its properties, and a worked time budget.
