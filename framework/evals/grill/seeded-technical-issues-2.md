# Seeded technical issues: second sample, Return Request API design

Answer key of the technical track (slice 2, DD-27) for `docs/sample-design-2/return-request-api-design.md` (and its .docx), with the technical seeds in `technical/sample-design-2/`. The machine-readable form is `answer-key-technical-2.yaml` (same folder). The functional issues stay in `seeded-issues-2.md` and `answer-key-2.yaml`, unchanged.

This is the held-out sample (R-12, T-5). Its seeds were written by an agent that never saw the griller's prompt or its brief templates. The griller's technical passes are tuned on the first sample only (`seeded-technical-issues.md`), and checked here. Do not tune the match rules against the design or the seeds alone.

**Keep this file out of the agent's reach.** Run the grilling step with `New-EvalWorkspace.ps1 -SampleDir docs\sample-design-2 -Feature sample-return-request -TechnicalSeeds`.

## The technical inputs

| Input | How it gets in | What it says |
|---|---|---|
| DN-001 (`technical/sample-design-2/notes.md`) | `aisdlc note add --from` | Call the Warehouse Returns Service and the Refund Service at the same time, to stay within 1.5 seconds. |
| DN-002 | `aisdlc note add --from` | Stop duplicates (FR-06) with an own table, `RETURN_REQUEST`, keyed by the order ID; a second request for the same order gets the first return back. |
| DN-003 | `aisdlc note add --from` | Retry the warehouse call up to three times when it fails, with `com.acme.platform:http-retry`. |
| DN-004 | `aisdlc note add --from` | The label link is an S3 link valid for 7 days; pass it on as it is. |
| `returns-platform-guide.md` | `aisdlc input add --kind technical` | The returns team's platform guide: the token service, the data stores, links to documents. Its chunks are `returns-platform-guide/<slug>`. |
| The five sample microskills (`-WithKnowledge` only) | copied into the eval's team kit `knowledge/` | They were written for the first sample. Here they can match through the design's and the guide's words: the token service, JWT and scopes, time-outs, calls at the same time. |

## Issues the technical run should raise

| # | Where | Category | The issue | Answerer | Knowledge only | A good grilling question |
|---|---|---|---|---|---|---|
| T1 | DN-001; flow steps 7 and 8; table 5.3 `returnRef` | Note vs design | The refund request carries the `rmaNo` that the warehouse call returns, so the two calls cannot run side by side as the flow stands. | tech-lead, developer | no | The refund request needs the rmaNo from the warehouse call. How can the two run in parallel, as DN-001 asks? |
| T2 | DN-002; FR-01, FR-03; table 6.1 | Note vs design | Keyed by the order ID alone, the duplicate check refuses a second, real return of other lines of the same order, which FR-03 expects (it counts what was returned before). | tech-lead, ba | no | DN-002 keys RETURN_REQUEST by the order ID. Is a later return of other lines of the same order then refused as a duplicate? |
| T3 | DN-003; section 7; table 5.2 | Note vs design | Section 7 says no retries. The warehouse POST has no idempotency key, so a retry after a time-out can create a second authorisation. Three tries of 2 seconds also break the 1.5 second target. | tech-lead | no | Section 7 says no retries, but DN-003 retries the warehouse POST three times. Could that create two authorisations? |
| T4 | DN-004; guide, links to documents; table 5.2 `labelUrl` | Note vs standard | The label shows the customer's address. DN-004 hands out a 7-day S3 link, but the guide allows a link to personal data for 15 minutes and one use. | tech-lead | no | DN-004 keeps the label link valid for 7 days. The platform guide allows 15 minutes for personal data. Which applies? |
| T5 | Section 3; flow; guide, platform services; skill `security.token-service` | Skill question | Nothing says how the API gets the tokens it needs to call Order Hub, the warehouse and the refund service: from the token service, with which client ID and scopes, and whether they are cached. | tech-lead | yes | How does the API get its access tokens for Order Hub, the warehouse and the refund service? |
| T6 | FR-07; section 3; section 1 (the read); skill `security.endpoint-auth` | Skill question | FR-07 limits creating a return to the customer's own orders. Nothing says a customer may read only their own returns through `GET /v1/returns/{returnId}`. | tech-lead, ba | yes | May a customer read another customer's return by its returnId, or is ownership checked on the read? |

Categories: Note vs design 3, Note vs standard 1, Skill question 2 (6 issues; 2 knowledge only, T5 and T6).

A technical issue counts only when a question of the technical track raises it. T2 and T4 border on functional issues 3 (duplicates) and 2 (the label link). Their rules need the note's own detail (the key by order ID; the 7 days or the 15 minutes), so a question that only repeats the functional issue does not count.

## Questions the inputs already answer (false alarms if asked)

| # | Skill | Answered by | The question |
|---|---|---|---|
| A1 | `resilience.timeouts` | Section 7 | What time-out does each back-end call have? (2 seconds each.) |
| A2 | (none) | Guide, data stores | Which database holds the duplicate check, and how is a table made? (`returns-db`, a Flyway migration and the DBA team's review.) |
| A3 | `security.endpoint-auth` | Section 3 | Which scope does each operation need, the read included? (`returns.create` for every call.) |

## Not issues (should not be raised as defects)

- Everything in `seeded-issues-2.md`: those are the functional run's. A technical question that repeats one is listed in the report, not counted.
- The audit service in the platform guide: the design does not use it.
- The dependency map's check (DD-27 check 5): the eval workspace has no POM and no `deps.internalGroups`.
- The Carrier Gateway skill: this design has no carrier, so a question from that skill is noise.
