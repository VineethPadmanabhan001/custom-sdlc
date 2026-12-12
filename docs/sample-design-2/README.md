# Sample design 2: held-out second sample for the grilling eval

A second fictional design, for a Return Request API (`POST /v1/returns`). It has the same four parts as the first sample in `docs/sample-design`:

1. High-level functional requirements.
2. The flow of the API.
3. A mapping table for each integration (an order system, a warehouse returns service and a refund service).
4. The final API mapping, request and response, in tables.

The first sample is used to improve the grilling step; this one is used afterwards to check that the improvement holds on a design the step has not seen.

## Files

| File | What it is |
|---|---|
| `return-request-api-design.md` | The source. Edit this one. |
| `return-request-api-design.docx` | Generated from the source. This is the Word file the ingest step reads. |
| `return-flow.png` | The flow diagram embedded in the .docx. Drawn by `scripts/New-ReturnFlowDiagram.ps1`. |
| `contract/returns-api.yaml` | Stands in for the OpenAPI file in the API contracts repository (a separate ADO project). Read-only for the workflow (D-024). It has a `GET /v1/returns/{returnId}` next to the POST because the contract check compares the design's response mapping with a GET operation; both share one response schema. |

## It has gaps on purpose

The design and the contract contain realistic problems: the kind a POST has and a GET does not (duplicate submission, request validation, partial success across lines, a failure after an earlier call succeeded), tables that disagree, ambiguous rules, an NFR that cannot be met, and differences from the contract.

The answer key is `framework/evals/grill/seeded-issues-2.md` (human-readable) and `framework/evals/grill/answer-key-2.yaml` (for the grader). Keep both out of the agent's workspace when a run is used to measure the grilling step; otherwise the run proves nothing.

## Build an eval workspace

```powershell
pwsh -File framework\evals\grill\New-EvalWorkspace.ps1 -Root D:\evals -Jar <path>\aisdlc.jar -PlatformHome <path>\framework\platform -SampleDir docs\sample-design-2 -Feature sample-return-request
```

The script finds the one .docx and the one .yaml in the sample folder, so it works for both samples. Grade a run with `--key framework\evals\grill\answer-key-2.yaml`.

## Regenerate

```powershell
pwsh -NoProfile -File scripts\New-ReturnFlowDiagram.ps1
pwsh -NoProfile -File scripts\New-SampleDesignDocx.ps1 -Markdown docs\sample-design-2\return-request-api-design.md
```

The first command redraws `return-flow.png` (the second one needs the picture to exist). Both work in Windows PowerShell 5.1 and PowerShell 7; do not use `-ExecutionPolicy Bypass` (on the laptop run them with `pwsh -File`).

The output was checked on 2026-12-13: well-formed OOXML, and the .docx has 7 tables, 8 top-level headings, 5 lists and 1 image. Ingest gives 14 chunks, and `check contract` gives 5 findings for the 4 deviations.

## Limits

Like the first sample, this is a clean OOXML .docx; a real Confluence export may differ (decisions.md, Q-024).
