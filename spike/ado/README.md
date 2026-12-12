# Check 12: the hand PR steps in ADO

`design.md` DD-18: during the pilot the jar runs on the ADO stub. It pushes with git and prepares each PR step, and the developer opens, retargets and records PRs by hand. This check runs those hand steps once, against the real ADO, in a throwaway repo. No Copilot is used, and nothing here touches a real service.

## What you need
- A throwaway repo in ADO, in a project where you may create branches and PRs and complete them. Ask for a sandbox project if you have none.
- Git on the VDI, with your usual sign-in to ADO.
- Write down whether the repo has branch policies. The checks still work without any; with a "minimum reviewers" policy you may need a colleague to approve.

In the commands below, replace `<repo-url>` with the repo's clone URL, and `<base>` with its default branch (often `main`).

## 12a: push with the existing sign-in
1. Clone the repo into a scratch folder:
   ```powershell
   git clone <repo-url> ado-spike
   cd ado-spike
   ```
2. If the repo is empty, make a first commit on `<base>` and push it:
   ```powershell
   Set-Content -Path README.md -Value 'ado spike'
   git add README.md
   git commit -m "Start"
   git push -u origin <base>
   ```
3. Make the first phase branch and push it:
   ```powershell
   git checkout -b spike/feature/p1
   Add-Content -Path README.md -Value 'phase 1'
   git commit -am "Phase 1"
   git push -u origin spike/feature/p1
   ```

**Pass:** the push succeeds without asking for a password or a PAT. **Record** whether a sign-in window appeared.

## 12b: the prefilled "create pull request" link
1. After the push in 12a, git prints a line like "Create a pull request for 'spike/feature/p1' on Azure Repos by visiting: ...". Copy that link.
2. The jar will build links of this form (the format to test):
   ```text
   <repo web URL>/pullrequestcreate?sourceRef=spike/feature/p1&targetRef=<base>
   ```
   `<repo web URL>` is the repo's address in the browser, ending in `/_git/<repo>`.
3. Open the link git printed, then the one you built by hand.

**Pass:** the "New pull request" page opens with both branches already set. **Record:**
- whether git printed a link at all;
- whether the hand-built link set both branches;
- whether `targetRef` needs `refs/heads/` in front of the branch name.

Create the PR from that page. Title: `Spike phase 1`. In the description, paste these lines, which stand in for the jar's AI marker (section 4.5):
```text
Tasks: P1-T1
AI-Assisted: yes
AI-Tool: GitHub Copilot
AI-Framework: aisdlc 0.1.0
```
Do not complete it yet.

## 12d: stacked PRs and a deleted source branch
Do this before 12c, because 12c completes the first PR.
1. Stack a second phase on the first and push it:
   ```powershell
   git checkout -b spike/feature/p2
   Add-Content -Path README.md -Value 'phase 2'
   git commit -am "Phase 2"
   git push -u origin spike/feature/p2
   ```
2. Create a PR from `spike/feature/p2` into `spike/feature/p1` (not into `<base>`). Title: `Spike phase 2`.
3. Go on to 12c. After you complete PR 1 there with "Delete source branch" ticked, come back and open PR 2.

**Record** what ADO did to PR 2 once its target branch was deleted. For example:
- it moved PR 2 to target `<base>` by itself;
- it showed a warning and offered to retarget;
- it closed or abandoned PR 2;
- PR 2 shows changes that were already merged.

Then retarget PR 2 to `<base>` by hand, if ADO did not, and write down how many steps that took.

## 12c: ADO's default merge message
1. Complete PR 1 with the merge type **"Merge (no fast forward)"**. Leave the suggested merge message unchanged, and tick "Delete source branch".
2. Fetch, and look at the merge commit:
   ```powershell
   git fetch origin
   git log origin/<base> -1 --format=%B
   ```

**Pass:** the message starts `Merged PR <number>:`. The jar will use this to tell merged PRs apart. **Record** the first line exactly, with the PR number replaced by `<id>`. Also record whether the pilot repos' policies allow this merge type.

## 12e: squash merge keeps the description
1. Complete PR 2, now targeting `<base>`, with the merge type **"Squash commit"**. Leave the suggested message unchanged.
   - Before you complete it, look at that suggested message. Does it include the PR description?
2. Fetch, and look at the squash commit:
   ```powershell
   git fetch origin
   git log origin/<base> -1 --format=%B
   ```

**Pass:** the squash commit's message carries the description, with the `AI-Assisted: yes` line. Commit trailers from the branch are lost in a squash; the PR description is how the AI marker survives (section 4.5). **Record:**
- whether the suggested message included the description;
- whether the `AI-` lines survived, and as separate lines.

## If something fails
These are the fallbacks from `design.md` section 9, item 12:
- **The link does not set the branches:** the developer picks the branches in ADO's own form. The jar prints the two branch names to choose.
- **Merges cannot be recognised from the message:** the developer records each merge with `aisdlc pr merged`.
- **The squash drops the description:** record it. The measures then rely on `pr merged` and the PR itself, and the audit reports note it.

## Clean up
1. Delete the remaining `spike/feature/*` branches in ADO.
2. Delete the throwaway repo, or leave it for the pilot's dry runs.
3. Delete the local `ado-spike` folder.
