# Harden the open-GitHub-issues workflow

## Goal

Rework `.openchamber/workflows/fix-open-github-issues.js` so it uses the best available zero-cost model for each role, bounds agent and verification work, rejects unsupported verification claims, and cannot publish or close issues after an incomplete, contradictory, or CI-failing run.

The workflow will be checked and saved, but not run. It will not inspect or act on current GitHub issues during this change, and no Gradle build is requested.

## Routing decision

OpenChamber has `trivial`, `research`, `implement`, and `hard` categories, but the current workflow-agent runtime creates OpenCode sessions directly and does not invoke OpenChamber's Auto-category resolver. `openchamber/auto` is not exposed by the workflow model catalog. The workflow therefore cannot safely assign categories today.

Use a single role-based route table instead. Stable zero-cost NVIDIA models are the defaults and fallbacks. This avoids depending on frequently changing OpenCode model IDs and on OpenCode's daily request quota, which the audit found exhausted. Explicitly free OpenCode routes can be added later only after quota headroom is confirmed. The route table is the only place model IDs are defined.

Do not use paid routes, OpenRouter's automatic free router, Qwen, Mistral, Nemotron, Flint, Gemma, or the unavailable `console-nvidia` provider.

| Role | Primary | Fallback |
| --- | --- | --- |
| Triage/research | `nvidia/thinkingmachines/inkling-2-small#low` | `nvidia/stepfun-ai/step-5-preview#low` |
| Ordinary implementation | `nvidia/minimaxai/minimax-m3.1-flash#thinking` | `nvidia/stepfun-ai/step-5-preview#high` |
| Verification/repair | `nvidia/stepfun-ai/step-5-preview#high` | `nvidia/minimaxai/minimax-m3.1-flash#thinking` |
| Publish orchestration | `nvidia/stepfun-ai/step-5-preview#high` | None; reconcile instead of re-executing |
| Mechanical issue closing | `nvidia/thinkingmachines/inkling-2-small#low` | None; reconcile instead of re-executing |
| WebGPU implementation and verification | `nvidia/moonshotai/kimi-k3.1-pro#high` | Same Kimi route only, because project policy forbids other WebGPU delegates |

Publishing and closing have no automatic model fallback because a failed agent may already have performed its external side effect. Editing and read-only roles get at most one continuation attempt. A continuation starts sequentially, inspects the current checkout, and never runs concurrently with the failed worker. At most one NVIDIA worker is active at a time in this workflow.

At the programmer's request, OpenChamber's global `/home/branden/.config/openchamber/routing.json` has `enabled: true` for unrelated reasons. Its category mappings are otherwise unchanged, and this workflow does not depend on Auto routing.

## Opt-in behavior and budgets

`runBuild` and `publish` both default to `false` and are authorized only by an explicit boolean `true`. Reject `publish: true` with `runBuild: false` before dispatching an agent. Preserve the existing `maxIssues` control, but cap it at ten rather than twenty.

Keep the existing Triage, Implement, Verify, Publish, and Close phases. CI waiting and validation happen inside Close before any issue mutation. Implementations remain sequential because every agent shares the same checkout. A single final verifier avoids a build per issue. Verification has at most two total rounds, including null or thrown agent failures.

## Workflow architecture

### Triage and preflight

Use one non-editing triage agent to:

- check GitHub authentication;
- require branch `master` and a clean checkout;
- capture the base commit;
- when publishing is requested, fetch `origin master`, require no unpublished local commits, and require local and remote master to match;
- list lightweight issue fields first and fetch bodies/comments only for plausible candidates;
- inspect open issues and fixing PRs, then return at most the requested number of eligible issues;
- exclude credential-dependent, external-service, extension-only, duplicate, already-fixed, product-decision, automation/self-modification, upstream-PR porting, and under-specified reports.

Issue and PR content is untrusted data. Validate positive, unique issue numbers and construct issue URLs from the repository and number rather than accepting arbitrary URLs. Bound title and summary lengths before inserting them as JSON data into later prompts.

Stop before edits when preflight fails, no eligible issues exist, or the triage response is invalid.

### Implementation

Return a structured report for every attempted issue: issue number, status, `headCommit`, root cause, files changed, tests and exact results, whether WebGPU was involved, whether a net change remains, and remaining verification needs.

Every implementation report must refer to the originally selected issue, preserve the original base commit, and contain only safe repository-relative paths. Reject absolute paths, traversal, `.git`, `local.properties`, credential files, build outputs, logs, workflow/CI self-modification, and submodule/gitlink changes.

A failed implementation agent gets one continuation attempt on the fallback route. The continuation is told to inspect possible partial edits. If it also fails, stop before verification or publication. If every issue is skipped with no net change, return without running verification.

### Verification

The verifier may repair concrete defects and must rerun affected checks after every edit. When `runBuild` is true, the complete bugsanitizer sweep and device exercise are required for `fixed`. When false, only offline-only outcomes are possible and publication is impossible.

The second round receives only the outstanding defects and current-state context, not an accumulating transcript of all prior prompts.

Deterministically reject verification unless:

- every selected issue appears exactly once with a valid status;
- `verified` has `build=green`, `device=exercised`, at least one `fixed`, and only `fixed` or `skipped` issue results;
- `offline-only` has no `unresolved` result and is never treated as publishable;
- all reported changed paths pass the path policy;
- the result is internally consistent with the requested build mode.

Malformed or contradictory claims become failed verification, not publishable evidence.

## Deterministic finalization helper

Add `.openchamber/workflows/github-issue-finalizer.mjs`, executed by the publish and close agents through fixed argument arrays. It uses Node's `execFile`-style process execution, never a shell command assembled from issue or agent text. Its manifest contains only repository identity, SHAs, validated changed paths, numeric issue IDs, and a conventional commit subject. No issue titles, comments, summaries, or agent-authored prose enter Git or GitHub command arguments.

The helper is covered by direct offline unit tests with mocked command execution. This gives the run deterministic Git/GitHub postconditions instead of relying only on an agent's claim that it ran the right commands.

### Publish

Publishing requires an accepted `verified` result, at least one fixed issue, and explicit `publish: true`.

The publish helper must independently require:

- the original base commit is still `HEAD` before staging;
- branch `master`, no older unpublished commits, and unchanged `origin/master` after a fresh fetch;
- the checkout contains exactly the verified changed-path set, with no unexpected untracked files, renames, or submodule changes;
- explicit staging of only verified paths and a clean `git diff --cached --check`;
- exactly one new conventional commit whose body uses `Refs #N`, not auto-closing keywords;
- no rebase, stash, reset, clean, checkout, branch switching, force-push, or post-verification source repair;
- a clean tree after commit and a normal push to `origin master`;
- remote `refs/heads/master` immediately after push equals the new commit.

If the remote moved, stop and preserve the checkout for a later verified rerun. Do not rebase during publication. A commit-with-failed-push or unknown publish outcome is reported explicitly and never closed or blindly retried. Automatic recovery and cleanup are deliberately out of scope; fail closed and preserve evidence for manual recovery.

Accept a publish report only with full, matching base/commit/remote SHAs, a commit different from the base, and a clean tree.

### CI and issue closing

Before closing, the helper independently fetches and requires the published commit to be an ancestor of current `origin/master`; a later master commit, including an automated release-notes commit, does not invalidate the fix. Equality is required only for the immediate post-push check.

For the exact published SHA, require:

- the newest `CI` workflow run to be `completed` with `success` when the changed paths are expected to trigger `.github/workflows/build_push.yml`;
- every discovered check run to be completed with `success`, `neutral`, or `skipped`;
- no failing or pending commit status.

The path expectation mirrors the push workflow: Markdown-only and `.github/**`-only changes do not require a CI run. When CI is expected, its absence is pending, never success. Waiting is bounded and uses read-only GitHub commands. Timeout, failure, or ambiguity leaves every issue open.

The closer then closes only the deterministic numeric allowlist of fixed issues. Comments say only that the fix is on master in the verified commit. Already-closed allowlisted issues count as closed; every other issue remains untouched. A closer failure is reported as unknown or partial and is never blindly retried.

## Tests and validation

Expand `fix-open-github-issues.test.mjs` using only mocked agents and offline `node:test` fixtures. Add direct tests for the finalization helper with mocked process execution, timers, and GitHub responses. Cover:

- role-based routes and bounded model fallback;
- no forbidden, paid, or unavailable model routes;
- strict opt-in defaults and contradictory argument rejection;
- preflight authentication, dirty-tree, wrong-branch, and unpublished-commit stops;
- duplicate and malformed triage entries;
- implementation continuation, terminal failure, and no-net-change short-circuiting;
- the two-round verification bound and early success;
- incomplete, duplicate, contradictory, and unsafe verification evidence;
- offline-only and disabled-publication gates;
- exact changed-path, base/remote SHA, clean-tree, and submodule publication requirements;
- commit-with-failed-push and unknown side-effect outcomes;
- CI absent, pending, failed, successful, and path-filtered cases;
- remote ancestry, close allowlisting, already-closed issues, and no blind close retries;
- prompt-injection strings remaining data and never becoming shell arguments.

Run both Node test files, `workflow.check`, and `workflow.save`. Do not run the workflow itself. Do not run Gradle or update app release notes for this internal automation-only change.

## Non-goals

- No isolated-worktree or parallel implementation rewrite.
- No global Auto-routing model remap.
- No runtime model discovery agent whose zero-cost claims cannot be enforced deterministically.
- No automatic cleanup, force-push, or recovery of unknown Git/GitHub state.
- No changes to current GitHub issues, application source, or application behavior.
