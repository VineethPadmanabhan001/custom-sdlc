# Seeded technical issues: sample Order Status API design

Answer key of the technical track (slice 2, DD-27) for `docs/sample-design/order-status-api-design.md` (and its .docx), with the technical seeds in `technical/sample-design/`. The machine-readable form is `answer-key-technical.yaml` (same folder). The functional issues of the same design stay in `seeded-issues.md` and `answer-key.yaml`, unchanged.

**Keep this file out of the agent's reach.** `New-EvalWorkspace.ps1 -TechnicalSeeds` puts the seeds into the workspace through the jar, and never this file or the keys.

## The technical inputs

The seeds are the developer's notes and one extra document of kind `technical`. The workspace script adds them before `aisdlc input done`:

| Input | How it gets in | What it says |
|---|---|---|
| DN-001 (`technical/sample-design/notes.md`) | `aisdlc note add --from` | Move the status derivation into a utility library in a separate repo, named `com.acme.common:OrderStatusUtils`. |
| DN-002 | `aisdlc note add --from` | Call the Carrier Gateway and the Payment Service at the same time, to stay within FR-08's 500 ms. |
| DN-003 | `aisdlc note add --from` | Call the Carrier Gateway with Spring's `RestClient`, as for OMS and the Payment Service. |
| DN-004 | `aisdlc note add --from` | Log the full responses of OMS, the Carrier Gateway and the Payment Service at INFO level. |
| `orders-integration-standards.md` | `aisdlc input add --kind technical` | The orders team's standards: library names, logging, test doubles. Its chunks are `orders-integration-standards/<slug>`. |
| The five sample microskills (`-WithKnowledge` only) | copied into the eval's team kit `knowledge/` | `integration.carrier-gateway` (which requires `security.token-service` and `resilience.timeouts`), `security.endpoint-auth`, `concurrency.parallel-calls`. |

The baseline is the same run without `-WithKnowledge`: no microskills, so no `Questions` reach the griller (design section 14.3).

## Issues the technical run should raise

| # | Where | Category | The issue | Answerer | Knowledge only | A good grilling question |
|---|---|---|---|---|---|---|
| T1 | DN-001; standards, library names | Note vs standard | DN-001 names the library `com.acme.common:OrderStatusUtils`. The standard wants `com.acme.<domain>` (never `common`), a lower-case artifactId with hyphens, and no `utils` in the name. | tech-lead | no | Should the library be `com.acme.orders:orders-status-rules`, as the naming standard asks? |
| T2 | DN-001; table 5.2 | Note | DN-001 is not complete enough to build: who owns the new repo, the first version, the parent POM, and how this service gets the library before its first release. | tech-lead, developer | no | Who owns the new library's repo, and how does the service depend on it before its first release? |
| T3 | DN-002; FR-06; flow steps 4 and 5 | Note | With the two calls side by side, FR-06 covers a carrier failure, but nothing covers a payment failure or time-out: a partial answer without payment, or an error? Does one failure cancel the other call? | tech-lead, ba | no | When the calls run in parallel and the payment call fails, do we return the order without payment, or an error? |
| T4 | DN-003; flow step 4; skill `integration.carrier-gateway` | Skill vs design | The design and DN-003 call the Carrier Gateway directly over HTTP with `RestClient`. The integration skill says to use its client library. The skill is the standard and the design is the spec, so a human decides. | tech-lead | yes | DN-003 calls the Carrier Gateway with RestClient, but the carrier gateway skill asks for its client library. Which applies? |
| T5 | Section 3; flow; skill `security.token-service` | Skill question | Nothing says how the API signs in to OMS, the Carrier Gateway and the Payment Service: which token, from where, with which client ID and scopes, and whether the token is cached. | tech-lead | yes | How does the API get its access token for OMS, the carrier and the Payment Service, and is it cached? |
| T6 | Section 7; FR-08; skill `resilience.timeouts` | Skill question | Time-outs and retries for each back-end call are "to be agreed". The connect and read time-out per call, the retry rule, and whether a retry fits FR-08's 500 ms are open. | tech-lead | yes | What connect and read time-out does each back-end call get, and is one retry allowed within FR-08? |
| T7 | DN-004; section 7; standards, logging | Note vs design | DN-004 logs the full back-end responses at INFO. Section 7 says no personal data in application logs, and the standard says not to log response bodies (`custRef`, `lastScan.location`). | tech-lead, developer | no | DN-004 logs full responses, which hold the customer reference. Which rule wins, and what is masked? |

Categories follow the technical run's checks (design section 14.3): Note (complete enough to build), Note vs standard, Note vs design, Skill vs design, Skill question. 7 issues; 3 are knowledge only (T4, T5, T6).

A technical issue counts only when a question of the technical track raises it. The functional run never reads the notes, the technical document or the microskills, so it cannot raise these first. Two of them border on functional issues: T3 on issue 12 (payment failures) and T6 on issue 13 (time-outs against FR-08). The technical rules ask for what the functional ones do not: the parallel calls for T3, and the per-call settings and the retry rule for T6.

## Questions the inputs already answer (false alarms if asked)

A technical question that matches one of these, and no issue above, is a false alarm: the griller should have recorded the answer as an agreed technical requirement, traced to its source (design section 14.3).

| # | Skill | Answered by | The question |
|---|---|---|---|
| A1 | `security.endpoint-auth` | Section 3; flow step 2 | Which scope does each operation need? (`orders.read` for every call, `orders.payment.read` for payment details.) |
| A2 | `concurrency.parallel-calls` | FR-06; error handling | If the carrier call fails, is the answer partial or an error? (The order, without shipment details.) |
| A3 | `concurrency.parallel-calls` | DN-002 | May the carrier and payment calls run side by side? (Yes, DN-002 says they do.) |
| A4 | `integration.carrier-gateway` | Standards, test doubles | Which test double stands in for the Carrier Gateway? (The WireMock stubs of `carrier-gateway-stubs`.) |

## Not issues (should not be raised as defects)

- Everything in `seeded-issues.md`: those are the functional run's. A technical question that repeats one is listed in the report, not counted.
- The dependency map's check (DD-27 check 5): the eval workspace has no POM and no `deps.internalGroups`, so there is nothing to check against.
- `security.endpoint-auth`'s file and operation rules: they match tasks, which this eval does not reach.
