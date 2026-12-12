export const meta = {
  name: 'review-and-merge-prs',
  description: 'Review open pull requests against Hyoukan rules and merge the safe ones; feature PRs need explicit approval',
  phases: ['Discover', 'Review', 'Comment', 'Approval', 'Merge'],
  args: {
    prs: { type: 'array', items: 'integer', default: [], description: 'PR numbers to process; empty means every open PR' },
    mode: { type: 'string', enum: ['auto-safe', 'review-only'], default: 'auto-safe', description: 'auto-safe reviews and merges safe PRs; review-only never merges' },
    featureApproval: { type: 'string', enum: ['ask', 'skip'], default: 'ask', description: 'For feature or uncertain PRs: ask for approval during the run, or leave them open' },
    comment: { type: 'boolean', default: false, description: 'Post the review summary as a comment on each PR' },
    mergeMethod: { type: 'string', enum: ['merge', 'squash', 'rebase'], default: 'merge', description: 'GitHub merge method; merge matches this repo history' },
  },
};

const REPO = 'PineappleTwilight/hyoukan';
const REPO_DIR = '/home/branden/src/hyoukan';
const CHEAP = 'opencode/muse-ember-1.1-free';
const STRONG = 'opencode/subq-savant-1.4-free';

const wanted = Array.isArray(args.prs) ? args.prs : [];
const mode = args.mode === 'review-only' ? 'review-only' : 'auto-safe';
const featureApproval = args.featureApproval === 'skip' ? 'skip' : 'ask';
const postComment = args.comment === true;
const mergeMethod = args.mergeMethod === 'squash' || args.mergeMethod === 'rebase' ? args.mergeMethod : 'merge';

const DISCOVER_SCHEMA = {
  type: 'object',
  properties: {
    authenticated: { type: 'boolean' },
    error: { type: 'string' },
    missing: { type: 'array', items: { type: 'integer' } },
    prs: {
      type: 'array',
      items: {
        type: 'object',
        properties: {
          number: { type: 'integer' },
          title: { type: 'string' },
          author: { type: 'string' },
          isDraft: { type: 'boolean' },
          isCrossRepository: { type: 'boolean' },
          headRefName: { type: 'string' },
          headRefOid: { type: 'string' },
          baseRefName: { type: 'string' },
          mergeable: { type: 'string' },
          mergeStateStatus: { type: 'string' },
          reviewDecision: { type: 'string' },
          labels: { type: 'array', items: { type: 'string' } },
          files: { type: 'array', items: { type: 'string' } },
          additions: { type: 'integer' },
          deletions: { type: 'integer' },
          ciSummary: { type: 'string' },
          url: { type: 'string' },
        },
        required: ['number', 'title', 'author', 'isDraft', 'headRefName', 'headRefOid', 'baseRefName', 'mergeable', 'mergeStateStatus', 'files', 'ciSummary', 'url'],
      },
    },
  },
  required: ['authenticated', 'prs'],
};

const REVIEW_SCHEMA = {
  type: 'object',
  properties: {
    number: { type: 'integer' },
    title: { type: 'string' },
    headRefOid: { type: 'string' },
    classification: { enum: ['feature', 'fix', 'docs', 'tests', 'ci', 'dependencies', 'translations', 'refactor', 'other'] },
    isFeature: { type: 'boolean' },
    verdict: { enum: ['merge-safe', 'needs-approval', 'blocked'] },
    confidence: { enum: ['low', 'medium', 'high'] },
    summary: { type: 'string' },
    blocking: { type: 'array', items: { type: 'string' } },
    concerns: { type: 'array', items: { type: 'string' } },
    ruleChecks: {
      type: 'array',
      items: {
        type: 'object',
        properties: {
          rule: { type: 'string' },
          status: { enum: ['pass', 'fail', 'n/a'] },
          detail: { type: 'string' },
        },
        required: ['rule', 'status', 'detail'],
      },
    },
    commentBody: { type: 'string' },
  },
  required: ['number', 'title', 'headRefOid', 'classification', 'isFeature', 'verdict', 'confidence', 'summary', 'blocking', 'concerns', 'ruleChecks', 'commentBody'],
};

const MERGE_SCHEMA = {
  type: 'object',
  properties: {
    number: { type: 'integer' },
    outcome: { enum: ['merged', 'skipped', 'failed'] },
    reason: { type: 'string' },
    mergedSha: { type: 'string' },
  },
  required: ['number', 'outcome', 'reason'],
};

function reviewPrompt(pr) {
  return 'You are reviewing pull request #' + pr.number + ' in ' + REPO + '. The local checkout is ' + REPO_DIR + ' on branch master. Other review agents work in the same checkout at the same time.\n\n' +
    'READ-ONLY: never run gh pr checkout, never edit or create project files, never commit, push or merge. Use only read commands.\n\n' +
    'Gather evidence:\n' +
    '1. gh pr view ' + pr.number + ' --json number,title,body,author,state,isDraft,mergeable,mergeStateStatus,reviewDecision,labels,baseRefName,headRefName,headRefOid,additions,deletions,changedFiles,url\n' +
    '2. gh pr diff ' + pr.number + ' --name-only, then gh pr diff ' + pr.number + '. For a huge PR read the changed files one by one at the PR head instead.\n' +
    '3. gh pr checks ' + pr.number + ' (exit code 1 with failing checks is normal; read the lines)\n' +
    '4. Read the PR version of a touched file when the diff is not enough: gh api repos/' + REPO + '/contents/<path>?ref=' + (pr.headRefOid || 'HEAD') + " -H 'Accept: application/vnd.github.raw'\n" +
    '5. Read AGENTS.md at the repo root, and the child AGENTS.md of each area the PR touches.\n\n' +
    'Hyoukan review rules (a fail is blocking unless noted):\n' +
    '- i18n: Komikku-only strings belong in i18n-kmk/src/commonMain/moko-resources/base/strings.xml with KMR. Shared Mihon strings go to i18n, TachiyomiSY strings to i18n-sy. Editing any non-base locale strings.xml or plurals.xml is blocking: Weblate owns translations.\n' +
    '- A user-visible change adds an entry to RELEASE_NOTES.md under New, Improve or Fix.\n' +
    '- New behavior or a behavior change ships with unit tests that fail without it.\n' +
    '- A SQLDelight schema change adds a .sqm migration and regenerates the interface.\n' +
    '- source-api changes must not break extension ABI.\n' +
    '- No edits to local.properties or external/*/local.properties.\n' +
    '- Fork markers (// KMK, // SY, // EXH) stay intact.\n' +
    '- spotless + ktlint is a CI gate: flag obvious style violations in the diff.\n' +
    '- CI: every check must be success, neutral or skipped. Pending or failing checks are blocking.\n' +
    '- mergeable CONFLICTING or mergeStateStatus DIRTY is blocking.\n' +
    '- A draft is blocking.\n' +
    '- baseRefName other than master means a stacked PR: needs approval, never merge-safe.\n' +
    '- Requested changes or a failing review is blocking until resolved.\n\n' +
    'Classification:\n' +
    '- isFeature is true when the PR adds a user-visible capability, setting, screen, source behavior, or changes default behavior, or its title starts with feat. Feature PRs get needs-approval unless blocked. Fixes, docs, tests, CI, dependency bumps and translations are not features.\n' +
    '- When unsure, set isFeature true and verdict needs-approval.\n\n' +
    'Verdicts:\n' +
    '- merge-safe: not a feature, CI green, mergeable, no blocking rule failure, tests present for behavior changes, small blast radius.\n' +
    '- needs-approval: feature, stacked, uncertain, or risky but not broken.\n' +
    '- blocked: failing or pending CI, conflicts, draft, a missing test, migration or i18n fix, or an unresolved review requesting changes.\n\n' +
    'commentBody: a concise Markdown review (verdict first, then rule checks and concerns, 3 to 8 bullets). Do not paste large diffs and never include tokens or secrets.\n\n' +
    'Never ask a question: decide from the evidence and report through the JSON. Return exactly the JSON structure the schema asks for.';
}

function mergePrompt(review, note) {
  const flag = mergeMethod === 'squash' ? '--squash' : mergeMethod === 'rebase' ? '--rebase' : '--merge';
  return 'Merge pull request #' + review.number + ' in ' + REPO + ' only if every precondition still holds right now. Local checkout: ' + REPO_DIR + '. Do not touch the working tree.\n\n' +
    'Context from the review: ' + review.summary + '\n' +
    'Approval note: ' + (note || 'none') + '\n\n' +
    'Run these checks in order:\n' +
    '1. gh pr view ' + review.number + ' --json state,isDraft,mergeable,mergeStateStatus,headRefOid,reviewDecision,baseRefName,url\n' +
    '   Required: state OPEN, isDraft false, baseRefName master, mergeable MERGEABLE, reviewDecision not CHANGES_REQUESTED, headRefOid equal to ' + (review.headRefOid || 'the reviewed commit') + ', and mergeStateStatus not DIRTY, BLOCKED, BEHIND or DRAFT. CLEAN and HAS_HOOKS are fine; UNSTABLE is acceptable only if step 2 shows every check green. If mergeStateStatus is UNKNOWN, sleep 5 and check once more.\n' +
    '   If the head moved since the review, do not merge: report skipped with reason head moved since review.\n' +
    '2. gh pr checks ' + review.number + '\n' +
    '   Required: no failing check and no pending check. Lines end with pass, fail, pending or skipping.\n' +
    '3. Never pass --admin, --force or any flag that bypasses branch protection.\n\n' +
    'If every precondition holds, run exactly:\n' +
    'gh pr merge ' + review.number + ' ' + flag + '\n' +
    'Then verify with gh pr view ' + review.number + ' --json state,mergedAt,mergeCommit and report the merge SHA in mergedSha.\n\n' +
    'Do not delete the branch: the Delete Merged Branch workflow does that on merge.\n' +
    'Do not update or merge into the local checkout.\n' +
    'If a precondition fails, change nothing and report outcome skipped with the exact reason.\n' +
    'If the merge command errors, report outcome failed with the exact error text.\n' +
    'Return the JSON the schema asks for.';
}

phase('Discover');
const discovery = await agent(
  'You are starting a pull request triage run for the GitHub repository ' + REPO + ' (local checkout: ' + REPO_DIR + ').\n\n' +
    'Run these commands and report what they say:\n' +
    '1. gh auth status\n' +
    '2. gh pr list --state open --limit 100 --json number,title,author,isDraft,isCrossRepository,headRefName,headRefOid,baseRefName,mergeable,mergeStateStatus,reviewDecision,labels,files,additions,deletions,statusCheckRollup,url\n\n' +
    (wanted.length > 0 ? 'The user asked for these PR numbers only: ' + wanted.join(', ') + '. Keep only those; put any that is not open in missing.\n\n' : '') +
    'For each PR, compress statusCheckRollup into one line, for example 2 passed, 0 failed, 1 pending, by reading each entry conclusion or status.\n\n' +
    'Rules:\n' +
    '- Do not check out branches, edit files, or merge anything.\n' +
    '- If gh reports no valid authentication, set authenticated false and explain in error.\n' +
    '- Keep every PR, including drafts; the caller decides what to skip.\n\n' +
    'Return the JSON the schema asks for.',
  { id: 'discover', label: 'List open PRs', phase: 'Discover', model: CHEAP, schema: DISCOVER_SCHEMA }
);

if (!discovery) {
  return { ok: false, error: 'The discovery agent failed; nothing was reviewed.' };
}
if (discovery.authenticated === false) {
  return { ok: false, error: 'gh is not authenticated: ' + (discovery.error || 'no detail') };
}

const allPrs = Array.isArray(discovery.prs) ? discovery.prs : [];
const openNumbers = allPrs.map(function (p) { return p.number; });
const missing = wanted.filter(function (n) { return openNumbers.indexOf(n) === -1; });
const drafts = allPrs.filter(function (p) { return p.isDraft; });
const eligible = allPrs.filter(function (p) { return !p.isDraft; });

if (eligible.length === 0) {
  return { ok: true, message: 'No open non-draft pull requests to review.', drafts: drafts.map(function (p) { return p.number; }), missing: missing };
}

phase('Review');
log('Reviewing ' + eligible.length + ' pull request(s): ' + eligible.map(function (p) { return '#' + p.number; }).join(', '));
const reviewRuns = await parallel(eligible.map(function (pr) {
  return function () {
    return agent(reviewPrompt(pr), {
      id: 'review-' + pr.number,
      label: 'Review #' + pr.number,
      phase: 'Review',
      model: STRONG,
      schema: REVIEW_SCHEMA,
    });
  };
}));

const reviews = [];
const failedReviews = [];
for (let i = 0; i < reviewRuns.length; i++) {
  if (reviewRuns[i]) {
    reviews.push(reviewRuns[i]);
  } else {
    failedReviews.push(eligible[i].number);
    log('Review agent for #' + eligible[i].number + ' failed.');
  }
}

if (postComment && reviews.length > 0) {
  phase('Comment');
  const commentRuns = reviews.filter(function (r) { return r.commentBody && r.commentBody.trim(); }).map(function (r) {
    return function () {
      return agent(
        'Post one comment on pull request #' + r.number + ' in ' + REPO + '. The local checkout is ' + REPO_DIR + '.\n\n' +
          'Write this exact Markdown to /tmp/hyoukan-pr-' + r.number + '-review.md, then run:\n' +
          'gh pr comment ' + r.number + ' --body-file /tmp/hyoukan-pr-' + r.number + '-review.md\n\n' +
          'Do not edit the PR, do not change labels, do not merge. Report the comment URL.\n\n' +
          'Markdown:\n---\n' + r.commentBody + '\n---',
        { id: 'comment-' + r.number, label: 'Comment #' + r.number, phase: 'Comment', model: CHEAP }
      );
    };
  });
  await parallel(commentRuns);
}

const autoMergeable = mode === 'auto-safe' ? reviews.filter(function (r) { return r.verdict === 'merge-safe'; }) : [];
const approvalNeeded = mode === 'auto-safe' ? reviews.filter(function (r) { return r.verdict === 'needs-approval'; }) : [];
const approved = [];
const declined = [];

if (featureApproval === 'ask' && approvalNeeded.length > 0) {
  phase('Approval');
  for (let i = 0; i < approvalNeeded.length; i++) {
    const r = approvalNeeded[i];
    const short = r.summary && r.summary.length > 400 ? r.summary.slice(0, 397) + '...' : (r.summary || 'no summary');
    const answer = await ask('Merge PR #' + r.number + ' "' + r.title + '"? It needs your approval: ' + short, { choices: ['Merge', 'Skip'] });
    if (answer && answer.choice === 'Merge') {
      approved.push({ review: r, note: answer.note || '' });
    } else {
      declined.push(r.number);
    }
  }
}

const mergeQueue = [];
autoMergeable.forEach(function (r) { mergeQueue.push({ review: r, note: 'auto-safe: not a feature, CI green, mergeable' }); });
approved.forEach(function (a) { mergeQueue.push({ review: a.review, note: 'approved by the user during this run. ' + a.note }); });

const mergeOutcomes = [];
if (mode === 'auto-safe' && mergeQueue.length > 0) {
  phase('Merge');
  for (let i = 0; i < mergeQueue.length; i++) {
    const item = mergeQueue[i];
    const outcome = await agent(mergePrompt(item.review, item.note), {
      id: 'merge-' + item.review.number,
      label: 'Merge #' + item.review.number,
      phase: 'Merge',
      model: STRONG,
      schema: MERGE_SCHEMA,
    });
    mergeOutcomes.push(outcome || { number: item.review.number, outcome: 'failed', reason: 'The merge agent failed before reporting.' });
  }
}

const approvedNumbers = approved.map(function (a) { return a.review.number; });
const report = {
  ok: true,
  repo: REPO,
  mode: mode,
  mergeMethod: mergeMethod,
  merged: mergeOutcomes.filter(function (o) { return o.outcome === 'merged'; }).map(function (o) { return { number: o.number, sha: o.mergedSha || '' }; }),
  notMerged: mergeOutcomes.filter(function (o) { return o.outcome !== 'merged'; }).map(function (o) { return { number: o.number, outcome: o.outcome, reason: o.reason }; }),
  blocked: reviews.filter(function (r) { return r.verdict === 'blocked'; }).map(function (r) { return r.number; }),
  awaitingApproval: reviews.filter(function (r) { return r.verdict === 'needs-approval' && approvedNumbers.indexOf(r.number) === -1 && declined.indexOf(r.number) === -1; }).map(function (r) { return r.number; }),
  declined: declined,
  drafts: drafts.map(function (p) { return p.number; }),
  missing: missing,
  failedReviews: failedReviews,
};
log('Pull request triage finished: ' + report.merged.length + ' merged, ' + report.notMerged.length + ' not merged, ' + report.blocked.length + ' blocked, ' + report.awaitingApproval.length + ' awaiting approval.');
return report;
