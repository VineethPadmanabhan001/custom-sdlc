# design.md review: the one list of open findings

Last updated: 2026-12-12, against `design.md` draft v3.

**This is the only file to read.** The three earlier review files are history.

## Verdict

**Approve.** The five points left from the last check (N-19 to N-23) are all handled, and I checked each against the design's text. Nothing that needs a decision or a design change is open.

One text slip is left, listed below. It does not need a review round.

What approval does not settle: the 17 spike checks in section 9. Those are the real unknowns now, and each has a fallback written down.

**How I checked.** I read every changed line in the commit since the last review, and confirmed the section 11 order and the new command in place. Nothing was run. Estimates and the timeline are left out, as you asked.

## How the IDs work

- An ID never changes and is never reused. R-numbers come from the first review; N-numbers were added later. Section 13 of the design uses the same IDs.
- **Closed:** every R-number (R-9 was withdrawn: estimates) and N-1 to N-23.

## Open findings

### N-24. `--adopt` is missing from the command table (text only)
**Where:** section 4.5, the "State" row; DD-5's list of human-only commands.
**Problem.** DD-19 now defines `aisdlc step --abandon --adopt`. The command table still shows only `[--abandon]`, and DD-5 does not say that `--adopt` is human-only like `--abandon`.
**Suggestion.** Add `[--adopt]` to the State row, and name it in DD-5.
