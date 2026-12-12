# Sample design: stand-in for a Confluence export

There is no real design document to work with yet (2026-12-12), so this folder holds a fictional one. It has the same four parts the team's real design docs have:

1. High-level functional requirements.
2. The flow of the API.
3. A mapping table for each integration.
4. The final API mapping, in a table.

The first slice (ingest, grilling, clarifications record, plan, tasks, TDD) uses it as input until a real export is available.

## Files

| File | What it is |
|---|---|
| `order-status-api-design.md` | The source. Edit this one. |
| `order-status-api-design.docx` | Generated from the source. This is the Word file the ingest step reads, as it would read a Confluence export. |
| `order-status-flow.png` | The flow diagram embedded in the .docx. It is drawn by the generator if missing. |
| `contract/orders-api.yaml` | Stands in for the OpenAPI file in the API contracts repository (a separate ADO project). Read-only for the workflow (D-024). |

## It has gaps on purpose

The design and the contract contain realistic problems: tables that disagree, rules with no owner, missing error cases, and differences from the contract. The review and grilling step should find them. Then each problem should be resolved with the user, or recorded in the clarifications record.

The answer key is `evals/sample-design/seeded-issues.md`. Keep it out of the agent's workspace when a run is used to measure the grilling step; otherwise the run proves nothing.

## Regenerate the .docx

```powershell
powershell -NoProfile -File scripts\New-SampleDesignDocx.ps1
```

This works in Windows PowerShell 5.1 and PowerShell 7, with no other tools. Delete `order-status-flow.png` first if you want the diagram redrawn. The output was checked on 2026-12-12: well-formed OOXML, and Word opens it with 7 tables, 8 top-level headings, 5 lists and 1 image.

## Limits

This is a clean OOXML .docx. A real Confluence export may differ: it may be HTML saved with a .doc extension, carry Confluence macros, or reference attachments. Check a real export when one is available (decisions.md, Q-024).
