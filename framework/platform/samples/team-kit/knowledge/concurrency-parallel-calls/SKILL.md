---
name: concurrency-parallel-calls
description: Run independent back-end calls side by side, with one deadline and a stated outcome when one of them fails. A sample.
metadata:
  aisdlc-id: concurrency.parallel-calls
  aisdlc-kind: practice
  aisdlc-aliases: "parallel calls, concurrent calls, fan-out calls, scatter-gather"
  aisdlc-requires: "resilience.timeouts"
  aisdlc-owner: "tech-lead"
  aisdlc-sample: "true"
---

# Parallel calls (sample)

This is a sample. Replace each `[TEAM: ...]` gap with your team's own facts. Remove this note and `aisdlc-sample` when you are done.

No rule of the jar matches this skill, because no fact in a design or a diff shows that calls run side by side. The planner adds it to a task's `Uses` by judgement.

## Use when

The work runs two or more back-end calls at the same time to answer one request.

## Questions

- Which calls may run side by side, and which must wait for another call's result?
- If one call fails, is the answer partial, or an error? Which parts may be missing?
- Does a source state the outcome of each call's failure? Which calls have no stated outcome?
- How does the response tell the client that a part is missing?
- What is the deadline for the whole request? What happens to calls still running when it passes?
- Must the caller's identity, the trace ID or the log context reach each call?
- How many calls may be in flight to each back end at once?

## Must

M1. Run calls side by side only when neither needs the other's result.

M2. Run them on virtual threads, or on [TEAM: the approved executor]. Never use the common fork-join pool.

M3. Give the whole group one deadline. When it passes, answer without the late calls; their own timeouts end them.

M4. Give each call a stated outcome when it fails: the partial answer the design allows, or an error.

M5. Mark a partial answer, as the contract defines, so the client can tell it from complete data.

M6. Carry the security context, the trace ID and the log context to each call's thread.

M7. Limit the calls in flight to each back end, for example with `@ConcurrencyLimit`.

M8. Test each failure: each call failing alone, all calls failing, and a call that passes the deadline.

## How

- **Threads:** Java 25's virtual threads, through `Executors.newVirtualThreadPerTaskExecutor()`. With `spring.threads.virtual.enabled=true`, Spring Boot's own task executor uses them too.
- **Pattern:** `CompletableFuture.supplyAsync` with an executor for each call, `orTimeout` for the deadline, and `exceptionally` for each stated outcome.
- **Structured concurrency:** `StructuredTaskScope` is still a preview API in Java 25. Use it only if [TEAM: the team allows preview features].
- **Context:** Spring Security's `DelegatingSecurityContextExecutorService` carries the security context. On a Spring task executor, `ContextPropagatingTaskDecorator` carries the trace and log context.
- **Limits:** Spring Framework 7's `@ConcurrencyLimit` caps the calls in flight to one method. [TEAM: the limit for each back end.]

## Check

M1: No call in the group reads another call's result.

M2: Search for `supplyAsync` and `runAsync` without an executor, and for `commonPool`. There are none.

M3: A test makes one call slow. The answer comes back by the deadline, without that call's part.

M4: Each call has a failure test, and each test shows the stated outcome.

M5: A partial-answer test shows the marker that the contract defines.

M6: A test reads the caller's identity and the trace ID inside a parallel call.

M7: Each back end's limit comes from one place in the configuration.

M8: The tests cover the three failure cases.

## References

- `parallel-example.md`: two calls side by side, one deadline, and one stated outcome for each failure.
