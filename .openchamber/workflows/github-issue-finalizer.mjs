import { execFile as nodeExecFile } from "node:child_process";
import { readFile as nodeReadFile } from "node:fs/promises";
import { pathToFileURL } from "node:url";

export const DEFAULT_POLL_INTERVAL_MS = 30_000;
export const DEFAULT_POLL_TIMEOUT_MS = 130 * 60_000;
export const COMMIT_SUBJECT_MAX_LENGTH = 72;

// Each manifest field is described by its canonical name plus the aliases the
// orchestration prompts are allowed to write (issues, subject). Exactly one
// spelling of each field may appear, and no other key is accepted.
const PUBLISH_MANIFEST_FIELDS = [
  { canonical: "repo" },
  { canonical: "baseCommit" },
  { canonical: "changedPaths" },
  { canonical: "fixedIssueNumbers", aliases: ["issues"] },
  { canonical: "commitSubject", aliases: ["subject"] },
];
const CLOSE_MANIFEST_FIELDS = [
  { canonical: "repo" },
  { canonical: "commit" },
  { canonical: "changedPaths" },
  { canonical: "fixedIssueNumbers", aliases: ["issues"] },
];
const FORBIDDEN_FILE_NAMES = new Set([
  ".env",
  ".npmrc",
  ".pypirc",
  ".gitmodules",
  "client_secrets.json",
  "credentials.json",
  "google-services.json",
  "keystore.properties",
  "local.properties",
  "secrets.properties",
]);
const FORBIDDEN_COMPONENTS = new Set([
  ".cxx",
  ".git",
  ".gradle",
  "build",
  "logs",
  "node_modules",
  "out",
  "target",
]);
const FORBIDDEN_FILE_PATTERNS = [
  /\.env(?:\..*)?$/i,
  /\.(?:jks|key|keystore|p12|pem|pfx)$/i,
  /\.log$/i,
  /^service-account.*\.json$/i,
];

export class FinalizerError extends Error {
  constructor(message, code = "FINALIZER_ERROR", details = {}) {
    super(message);
    this.name = "FinalizerError";
    this.code = code;
    this.details = details;
  }
}

function isPlainObject(value) {
  return value !== null && typeof value === "object" && !Array.isArray(value);
}

function resolveManifestFields(manifest, fields, label) {
  if (!isPlainObject(manifest)) {
    throw new FinalizerError(`${label} must be a JSON object.`, "INVALID_MANIFEST");
  }

  const known = new Set();
  for (const field of fields) {
    known.add(field.canonical);
    for (const alias of field.aliases ?? []) known.add(alias);
  }
  const unknown = Object.keys(manifest).filter((key) => !known.has(key));
  if (unknown.length) {
    throw new FinalizerError(`${label} has unknown fields: ${unknown.join(", ")}.`, "INVALID_MANIFEST");
  }

  const normalized = {};
  for (const field of fields) {
    const names = [field.canonical, ...(field.aliases ?? [])];
    const present = names.filter((name) => name in manifest);
    if (present.length === 0) {
      throw new FinalizerError(`${label} is missing the ${field.canonical} field.`, "INVALID_MANIFEST");
    }
    if (present.length > 1) {
      throw new FinalizerError(
        `${label} provides both ${present[0]} and ${present[1]}; only one spelling is allowed.`,
        "INVALID_MANIFEST",
      );
    }
    normalized[field.canonical] = manifest[present[0]];
  }
  return normalized;
}

export function validateFullSha(value, fieldName = "SHA") {
  if (typeof value !== "string" || !/^[0-9a-f]{40}$/i.test(value)) {
    throw new FinalizerError(`${fieldName} must be a full 40-character hexadecimal SHA.`, "INVALID_SHA");
  }
  return value.toLowerCase();
}

export function validateRepository(value) {
  if (
    typeof value !== "string" ||
    !/^[A-Za-z0-9_.-]+\/[A-Za-z0-9_.-]+$/.test(value) ||
    value.includes("..")
  ) {
    throw new FinalizerError("repo must have the form owner/name.", "INVALID_REPOSITORY");
  }
  return value;
}

export function isForbiddenPath(path) {
  const parts = path.split("/");
  const basename = parts.at(-1);
  if (FORBIDDEN_COMPONENTS.has(path) || parts.some((part) => FORBIDDEN_COMPONENTS.has(part))) {
    return true;
  }
  if (FORBIDDEN_FILE_NAMES.has(basename)) return true;
  if (FORBIDDEN_FILE_PATTERNS.some((pattern) => pattern.test(basename))) return true;
  if (path.startsWith(".github/workflows/")) return true;
  if (path.startsWith(".github/actions/")) return true;
  if (path.startsWith(".github/scripts/")) return true;
  if (path.startsWith(".openchamber/workflows/")) return true;
  return false;
}

export function validateChangedPaths(value) {
  if (!Array.isArray(value) || value.length === 0) {
    throw new FinalizerError("changedPaths must be a non-empty array.", "INVALID_PATHS");
  }

  const seen = new Set();
  return value.map((path) => {
    if (
      typeof path !== "string" ||
      path.length === 0 ||
      path.length > 1024 ||
      path.startsWith("/") ||
      path.includes("\\") ||
      /[\u0000-\u001f\u007f]/.test(path)
    ) {
      throw new FinalizerError(`Unsafe repository-relative path: ${String(path)}.`, "UNSAFE_PATH");
    }

    const parts = path.split("/");
    if (parts.some((part) => !part || part === "." || part === "..")) {
      throw new FinalizerError(`Unsafe repository-relative path: ${path}.`, "UNSAFE_PATH");
    }
    if (isForbiddenPath(path)) {
      throw new FinalizerError(`Forbidden repository path: ${path}.`, "FORBIDDEN_PATH");
    }
    if (seen.has(path)) {
      throw new FinalizerError(`Duplicate changed path: ${path}.`, "INVALID_PATHS");
    }
    seen.add(path);
    return path;
  });
}

export function validateFixedIssueNumbers(value) {
  if (!Array.isArray(value) || value.length === 0) {
    throw new FinalizerError("fixedIssueNumbers must be a non-empty numeric array.", "INVALID_ISSUES");
  }

  const seen = new Set();
  return value.map((number) => {
    if (!Number.isSafeInteger(number) || number <= 0) {
      throw new FinalizerError("fixedIssueNumbers must contain positive integer issue numbers.", "INVALID_ISSUES");
    }
    if (seen.has(number)) {
      throw new FinalizerError(`Duplicate issue number: ${number}.`, "INVALID_ISSUES");
    }
    seen.add(number);
    return number;
  });
}

export function validateConventionalCommitSubject(value) {
  if (
    typeof value !== "string" ||
    value.length === 0 ||
    value.length > COMMIT_SUBJECT_MAX_LENGTH ||
    /[\u0000-\u001f\u007f]/.test(value) ||
    !/^(?:fix|feat)(?:\([a-z0-9][a-z0-9._/-]*\))?: \S.*$/.test(value) ||
    /\bRefs?\s+#\d+/i.test(value) ||
    /\b(?:close[sd]?|fix(?:e[sd])?|resolve[sd]?)\s+#\d+/i.test(value)
  ) {
    throw new FinalizerError(
      "commitSubject must be a conventional fix: or feat: subject of at most 72 characters without issue references.",
      "INVALID_COMMIT_SUBJECT",
    );
  }
  return value;
}

export function validatePublishManifest(manifest) {
  const resolved = resolveManifestFields(manifest, PUBLISH_MANIFEST_FIELDS, "publish manifest");
  return {
    repo: validateRepository(resolved.repo),
    baseCommit: validateFullSha(resolved.baseCommit, "baseCommit"),
    changedPaths: validateChangedPaths(resolved.changedPaths),
    fixedIssueNumbers: validateFixedIssueNumbers(resolved.fixedIssueNumbers),
    commitSubject: validateConventionalCommitSubject(resolved.commitSubject),
  };
}

export function validateCloseManifest(manifest) {
  const resolved = resolveManifestFields(manifest, CLOSE_MANIFEST_FIELDS, "close manifest");
  return {
    repo: validateRepository(resolved.repo),
    commit: validateFullSha(resolved.commit, "commit"),
    changedPaths: validateChangedPaths(resolved.changedPaths),
    fixedIssueNumbers: validateFixedIssueNumbers(resolved.fixedIssueNumbers),
  };
}

export function expectsCiRun(changedPaths) {
  const paths = validateChangedPaths(changedPaths);
  return paths.some((path) => {
    if (path.endsWith(".md")) return false;
    if (path === ".github" || path.startsWith(".github/")) return false;
    return true;
  });
}

export function parseGitHubRepository(remote) {
  if (typeof remote !== "string") return null;
  const value = remote.trim().replace(/\/$/, "");
  const patterns = [
    /^[^@\s]+@github\.com:([^/]+)\/([^/]+?)(?:\.git)?$/i,
    /^ssh:\/\/(?:[^@\s]+@)?github\.com\/([^/]+)\/([^/]+?)(?:\.git)?$/i,
    /^https?:\/\/(?:[^@\s]+@)?github\.com\/([^/]+)\/([^/]+?)(?:\.git)?$/i,
  ];
  for (const pattern of patterns) {
    const match = value.match(pattern);
    if (match) return `${match[1]}/${match[2]}`.toLowerCase();
  }
  return null;
}

export function buildCommitMessage(subject, issueNumbers) {
  const validatedSubject = validateConventionalCommitSubject(subject);
  const issues = validateFixedIssueNumbers(issueNumbers);
  const body = [...issues]
    .sort((left, right) => left - right)
    .map((number) => `Refs #${number}`)
    .join("\n");
  return {
    subject: validatedSubject,
    body,
    message: `${validatedSubject}\n\n${body}\n`,
  };
}

function splitNullValues(output) {
  if (!output) return [];
  const values = output.split("\0");
  if (values.at(-1) === "") values.pop();
  return values;
}

export function parsePorcelainStatus(output) {
  const tokens = splitNullValues(output);
  const entries = [];
  for (let index = 0; index < tokens.length; index += 1) {
    const token = tokens[index];
    if (token.length < 4) {
      throw new FinalizerError("Git returned malformed porcelain status output.", "MALFORMED_GIT_OUTPUT");
    }
    const code = token.slice(0, 2);
    const path = token.slice(3);
    const renameOrCopy = code.includes("R") || code.includes("C");
    const originalPath = renameOrCopy ? tokens[index + 1] : null;
    if (renameOrCopy) index += 1;
    entries.push({ code, path, originalPath, renameOrCopy });
  }
  return entries;
}

export function parseRawDiff(output) {
  const tokens = splitNullValues(output);
  const entries = [];
  let index = 0;
  while (index < tokens.length) {
    const metadata = tokens[index];
    index += 1;
    if (!metadata.startsWith(":")) {
      throw new FinalizerError("Git returned malformed raw diff output.", "MALFORMED_GIT_OUTPUT");
    }
    const fields = metadata.split(/\s+/);
    if (fields.length < 5) {
      throw new FinalizerError("Git returned malformed raw diff metadata.", "MALFORMED_GIT_OUTPUT");
    }
    const oldMode = fields[0].slice(1);
    const newMode = fields[1];
    const status = fields[4];
    const renameOrCopy = status.startsWith("R") || status.startsWith("C");
    const firstPath = tokens[index];
    index += 1;
    const secondPath = renameOrCopy ? tokens[index] : null;
    if (renameOrCopy) index += 1;
    entries.push({
      oldMode,
      newMode,
      status,
      firstPath,
      secondPath,
      renameOrCopy,
      submodule: oldMode === "160000" || newMode === "160000",
    });
  }
  return entries;
}

function sortedUnique(values) {
  return [...new Set(values)].sort();
}

function sameStringSet(left, right) {
  const normalizedLeft = sortedUnique(left);
  const normalizedRight = sortedUnique(right);
  return (
    normalizedLeft.length === normalizedRight.length &&
    normalizedLeft.every((value, index) => value === normalizedRight[index])
  );
}

function commandExitCode(error) {
  if (typeof error?.code === "number") return error.code;
  if (typeof error?.status === "number") return error.status;
  return null;
}

function formatCommandError(error) {
  const stderr = typeof error?.stderr === "string" ? error.stderr.trim() : "";
  const stdout = typeof error?.stdout === "string" ? error.stdout.trim() : "";
  const detail = stderr || stdout || error?.message || String(error);
  return detail.replace(/\s+/g, " ").slice(0, 1000);
}

export function createCommandRunner(execFileImpl = nodeExecFile) {
  return function runCommand(file, args, options = {}) {
    return new Promise((resolve, reject) => {
      execFileImpl(
        file,
        args,
        {
          encoding: "utf8",
          maxBuffer: 16 * 1024 * 1024,
          ...options,
        },
        (error, stdout, stderr) => {
          if (error) {
            error.stdout = stdout;
            error.stderr = stderr;
            reject(error);
            return;
          }
          resolve({ stdout: String(stdout ?? ""), stderr: String(stderr ?? "") });
        },
      );
    });
  };
}

async function runChecked(runner, file, args, label, code = "COMMAND_FAILED") {
  try {
    return await runner(file, args);
  } catch (error) {
    throw new FinalizerError(`${label} failed: ${formatCommandError(error)}`, code, {
      exitCode: commandExitCode(error),
    });
  }
}

function policyError(code, message) {
  return new FinalizerError(message, code);
}

function git(args) {
  return ["git", args];
}

function gh(args) {
  return ["gh", args];
}

async function readGitOutput(runner, args, label, code = "COMMAND_FAILED") {
  const result = await runChecked(runner, "git", args, label, code);
  return result.stdout.trim();
}

async function readGitRawOutput(runner, args, label, code = "COMMAND_FAILED") {
  const result = await runChecked(runner, "git", args, label, code);
  return result.stdout;
}

async function verifyRemoteRepository(runner, repo) {
  const remote = await readGitOutput(runner, ["remote", "get-url", "origin"], "Reading origin URL");
  const parsed = parseGitHubRepository(remote);
  if (!parsed || parsed !== repo.toLowerCase()) {
    throw policyError(
      "REPOSITORY_MISMATCH",
      `origin does not match the manifest repository ${repo}.`,
    );
  }
}

async function fetchOriginMaster(runner) {
  await runChecked(
    runner,
    "git",
    ["fetch", "origin", "master:refs/remotes/origin/master"],
    "Fetching origin/master",
  );
}

// Every field is always present and JSON-schema friendly: the orchestration's
// publish result schema requires strings and a boolean, never null.
function publishResult(state, summary, error, evidence = {}) {
  return {
    state,
    summary,
    error: error ?? "",
    baseCommit: evidence.baseCommit ?? "",
    commit: evidence.commit ?? "",
    remoteCommit: evidence.remoteCommit ?? "",
    treeClean: evidence.treeClean ?? false,
  };
}

const BLOCKED_PUBLISH_CODES = new Set([
  "BASE_HEAD_MISMATCH",
  "CACHED_DIFF_CHECK_FAILED",
  "FORBIDDEN_PATH",
  "INVALID_COMMIT_SUBJECT",
  "INVALID_ISSUES",
  "INVALID_MANIFEST",
  "INVALID_PATHS",
  "INVALID_REPOSITORY",
  "INVALID_SHA",
  "PATH_SET_MISMATCH",
  "REPOSITORY_MISMATCH",
  "REMOTE_CHANGED",
  "RENAME_DETECTED",
  "SUBMODULE_DETECTED",
  "UNPUBLISHED_COMMITS",
  "UNSAFE_PATH",
  "WRONG_BRANCH",
]);

export async function publishVerifiedChanges(manifest, options = {}) {
  const runner = options.runCommand ?? createCommandRunner(options.execFile);
  let baseCommit = null;
  let commit = null;
  let remoteCommit = null;
  let treeClean = null;

  try {
    const validated = validatePublishManifest(manifest);
    baseCommit = validated.baseCommit;

    const branch = await readGitOutput(runner, ["branch", "--show-current"], "Reading branch");
    if (branch !== "master") {
      throw policyError("WRONG_BRANCH", `Branch must be master, not ${branch || "(detached)"}.`);
    }

    const head = await readGitOutput(runner, ["rev-parse", "HEAD"], "Reading HEAD");
    if (head.toLowerCase() !== baseCommit) {
      throw policyError("BASE_HEAD_MISMATCH", "HEAD is not the manifest base commit.");
    }

    await verifyRemoteRepository(runner, validated.repo);
    await fetchOriginMaster(runner);

    const remote = await readGitOutput(
      runner,
      ["rev-parse", "refs/remotes/origin/master"],
      "Reading origin/master",
    );
    if (!/^[0-9a-f]{40}$/i.test(remote)) {
      throw policyError("REMOTE_CHANGED", "origin/master did not resolve to a full SHA.");
    }
    if (remote.toLowerCase() !== baseCommit) {
      throw policyError("REMOTE_CHANGED", "origin/master changed after the base commit was captured.");
    }

    const headAfterFetch = await readGitOutput(runner, ["rev-parse", "HEAD"], "Re-reading HEAD");
    if (headAfterFetch.toLowerCase() !== baseCommit) {
      throw policyError("BASE_HEAD_MISMATCH", "HEAD changed while origin/master was fetched.");
    }

    const unpublished = await readGitOutput(
      runner,
      ["rev-list", "--count", "origin/master..HEAD"],
      "Counting unpublished commits",
    );
    if (unpublished !== "0") {
      throw policyError(
        "UNPUBLISHED_COMMITS",
        `The checkout contains ${unpublished} unpublished commit(s) before the verified change.`,
      );
    }

    const statusOutput = await readGitRawOutput(
      runner,
      ["status", "--porcelain=v1", "-z", "--untracked-files=all"],
      "Reading checkout status",
    );
    const statusEntries = parsePorcelainStatus(statusOutput);
    if (statusEntries.some((entry) => entry.renameOrCopy)) {
      throw policyError("RENAME_DETECTED", "The checkout contains a rename or copy.");
    }

    const rawDiffOutput = await readGitRawOutput(
      runner,
      ["diff", "--raw", "-z", "--find-renames", baseCommit, "--"],
      "Reading raw diff",
    );
    const rawDiff = parseRawDiff(rawDiffOutput);
    if (rawDiff.some((entry) => entry.renameOrCopy)) {
      throw policyError("RENAME_DETECTED", "The verified diff contains a rename or copy.");
    }
    if (rawDiff.some((entry) => entry.submodule)) {
      throw policyError("SUBMODULE_DETECTED", "The verified diff contains a submodule change.");
    }

    const changedOutput = await readGitRawOutput(
      runner,
      ["diff", "--name-only", "-z", "--find-renames", baseCommit, "--"],
      "Reading changed paths",
    );
    const untrackedOutput = await readGitRawOutput(
      runner,
      ["ls-files", "--others", "--exclude-standard", "-z"],
      "Reading untracked paths",
    );
    const changedPaths = splitNullValues(changedOutput);
    const untrackedPaths = splitNullValues(untrackedOutput);
    const actualPaths = [...changedPaths, ...untrackedPaths];
    const statusPaths = statusEntries.map((entry) => entry.path);

    if (
      !sameStringSet(actualPaths, validated.changedPaths) ||
      !sameStringSet(statusPaths, validated.changedPaths)
    ) {
      throw policyError(
        "PATH_SET_MISMATCH",
        "The checkout path set does not exactly match the verified changed-path set.",
      );
    }

    for (const path of [...validated.changedPaths].sort()) {
      await runChecked(
        runner,
        "git",
        ["--literal-pathspecs", "add", "--", path],
        `Staging ${path}`,
      );
    }

    const cachedPathsOutput = await readGitRawOutput(
      runner,
      ["diff", "--cached", "--name-only", "-z", "--"],
      "Reading staged paths",
    );
    if (!sameStringSet(splitNullValues(cachedPathsOutput), validated.changedPaths)) {
      throw policyError("PATH_SET_MISMATCH", "The staged path set does not exactly match the verified paths.");
    }

    const cachedRawOutput = await readGitRawOutput(
      runner,
      ["diff", "--cached", "--raw", "-z", "--find-renames", "--"],
      "Reading staged raw diff",
    );
    const cachedRaw = parseRawDiff(cachedRawOutput);
    if (cachedRaw.some((entry) => entry.renameOrCopy)) {
      throw policyError("RENAME_DETECTED", "The staged diff contains a rename or copy.");
    }
    if (cachedRaw.some((entry) => entry.submodule)) {
      throw policyError("SUBMODULE_DETECTED", "The staged diff contains a submodule change.");
    }

    const stagedStatusOutput = await readGitRawOutput(
      runner,
      ["status", "--porcelain=v1", "-z", "--untracked-files=all"],
      "Reading staged checkout status",
    );
    const stagedStatus = parsePorcelainStatus(stagedStatusOutput);
    if (
      stagedStatus.some((entry) => entry.code[1] !== " ") ||
      !sameStringSet(
        stagedStatus.map((entry) => entry.path),
        validated.changedPaths,
      )
    ) {
      throw policyError("PATH_SET_MISMATCH", "The checkout changed while verified paths were being staged.");
    }

    const unstagedOutput = await readGitRawOutput(
      runner,
      ["diff", "--name-only", "-z", "--"],
      "Checking for unstaged changes",
    );
    if (splitNullValues(unstagedOutput).length !== 0) {
      throw policyError("PATH_SET_MISMATCH", "Unstaged changes remain after staging the verified paths.");
    }

    try {
      await runChecked(runner, "git", ["diff", "--cached", "--check"], "Checking staged diff");
    } catch {
      throw policyError("CACHED_DIFF_CHECK_FAILED", "git diff --cached --check rejected the staged diff.");
    }

    const commitMessage = buildCommitMessage(validated.commitSubject, validated.fixedIssueNumbers);
    await runChecked(
      runner,
      "git",
      ["commit", "-m", commitMessage.subject, "-m", commitMessage.body],
      "Creating verified commit",
    );

    commit = (
      await readGitOutput(runner, ["rev-parse", "HEAD"], "Reading new commit")
    ).toLowerCase();
    if (!/^[0-9a-f]{40}$/.test(commit) || commit === baseCommit) {
      throw policyError("COMMIT_MISMATCH", "The new commit SHA is invalid or equals the base commit.");
    }

    const commitCount = await readGitOutput(
      runner,
      ["rev-list", "--count", `${baseCommit}..HEAD`],
      "Counting new commits",
    );
    if (commitCount !== "1") {
      throw policyError("COMMIT_COUNT_MISMATCH", "Publishing must create exactly one commit.");
    }

    const committedMessage = (
      await readGitOutput(runner, ["log", "-1", "--format=%B", "HEAD"], "Reading commit message")
    ).replace(/\r\n/g, "\n").trim();
    if (committedMessage !== `${commitMessage.subject}\n\n${commitMessage.body}`) {
      throw policyError("COMMIT_MESSAGE_MISMATCH", "The commit message does not contain exactly the required Refs entries.");
    }

    const postCommitStatus = await readGitOutput(
      runner,
      ["status", "--porcelain=v1", "-z", "--untracked-files=all"],
      "Checking post-commit tree",
    );
    treeClean = postCommitStatus.length === 0;
    if (!treeClean) {
      throw policyError("TREE_NOT_CLEAN", "The working tree is not clean after the verified commit.");
    }

    let pushError = null;
    try {
      await runChecked(runner, "git", ["push", "origin", "master"], "Pushing master");
    } catch (error) {
      pushError = error;
    }

    let remoteLookupError = null;
    try {
      const remoteOutput = await readGitOutput(
        runner,
        ["ls-remote", "--refs", "origin", "refs/heads/master"],
        "Reading pushed remote master",
      );
      const remoteSha = remoteOutput.split(/\s+/)[0]?.toLowerCase() ?? "";
      if (/^[0-9a-f]{40}$/.test(remoteSha)) remoteCommit = remoteSha;
    } catch (error) {
      remoteLookupError = error;
    }

    if (pushError) {
      const detail = formatCommandError(pushError);
      throw new FinalizerError(
        `The verified commit was created, but push failed and was not retried: ${detail}`,
        "PUSH_FAILED",
        { remoteCommit },
      );
    }
    if (remoteLookupError) {
      throw new FinalizerError(
        `The push completed, but the immediate remote SHA could not be verified: ${formatCommandError(remoteLookupError)}`,
        "REMOTE_UNVERIFIED",
        { remoteCommit },
      );
    }
    if (remoteCommit !== commit) {
      throw new FinalizerError(
        "The immediate remote master SHA did not equal the new commit.",
        "REMOTE_MISMATCH",
        { remoteCommit },
      );
    }

    return publishResult(
      "pushed",
      `Pushed verified commit ${commit} to ${validated.repo}/master.`,
      null,
      { baseCommit, commit, remoteCommit, treeClean },
    );
  } catch (error) {
    const finalizerError =
      error instanceof FinalizerError
        ? error
        : new FinalizerError(formatCommandError(error), "FINALIZER_ERROR");
    if (typeof finalizerError.details?.remoteCommit === "string") {
      remoteCommit = finalizerError.details.remoteCommit;
    }
    const state = commit
      ? "committed"
      : BLOCKED_PUBLISH_CODES.has(finalizerError.code)
        ? "blocked"
        : "failed";
    const evidence = { baseCommit, commit, remoteCommit, treeClean };
    if (state === "committed") {
      return publishResult(
        state,
        `Created commit ${commit}; publication was not confirmed. The checkout was preserved for manual review.`,
        finalizerError.message,
        evidence,
      );
    }
    return publishResult(
      state,
      state === "blocked" ? "Publication was blocked by a failed safety precondition." : "Publication failed.",
      finalizerError.message,
      evidence,
    );
  }
}

function parseJsonOutput(output, label) {
  try {
    return JSON.parse(output);
  } catch {
    throw new FinalizerError(`${label} returned malformed JSON.`, "MALFORMED_GITHUB_RESPONSE");
  }
}

async function fetchNewestCiRun(runner, repo, commit) {
  const result = await runChecked(
    runner,
    "gh",
    [
      "run",
      "list",
      "--repo",
      repo,
      "--workflow",
      "build_push.yml",
      "--commit",
      commit,
      "--limit",
      "1",
      "--json",
      "databaseId,status,conclusion,headSha,workflowName,createdAt",
    ],
    "Reading newest CI run",
  );
  const parsed = parseJsonOutput(result.stdout, "gh run list");
  if (!Array.isArray(parsed)) {
    throw new FinalizerError("gh run list did not return an array.", "MALFORMED_GITHUB_RESPONSE");
  }
  const run = parsed[0];
  if (!run || run.headSha?.toLowerCase() !== commit || run.workflowName !== "CI") return null;
  return {
    id: run.databaseId ?? null,
    status: typeof run.status === "string" ? run.status.toLowerCase() : "",
    conclusion: typeof run.conclusion === "string" ? run.conclusion.toLowerCase() : null,
    headSha: run.headSha.toLowerCase(),
    workflowName: run.workflowName,
    createdAt: run.createdAt ?? null,
  };
}

async function fetchCheckRuns(runner, repo, commit) {
  const all = [];
  for (let page = 1; page <= 20; page += 1) {
    const endpoint = `repos/${repo}/commits/${commit}/check-runs?per_page=100&page=${page}`;
    const result = await runChecked(
      runner,
      "gh",
      ["api", "-H", "Accept: application/vnd.github+json", endpoint],
      "Reading commit check runs",
    );
    const parsed = parseJsonOutput(result.stdout, "gh api check-runs");
    if (!isPlainObject(parsed) || !Array.isArray(parsed.check_runs)) {
      throw new FinalizerError("GitHub returned malformed check-run data.", "MALFORMED_GITHUB_RESPONSE");
    }
    all.push(...parsed.check_runs);
    if (parsed.check_runs.length === 0 || all.length >= Number(parsed.total_count ?? all.length)) {
      return all;
    }
  }
  throw new FinalizerError("The commit has too many check runs to verify safely.", "INCOMPLETE_GITHUB_RESPONSE");
}

async function fetchCommitStatuses(runner, repo, commit) {
  const endpoint = `repos/${repo}/commits/${commit}/status`;
  const result = await runChecked(
    runner,
    "gh",
    ["api", "-H", "Accept: application/vnd.github+json", endpoint],
    "Reading commit statuses",
  );
  const parsed = parseJsonOutput(result.stdout, "gh api status");
  if (!isPlainObject(parsed) || !Array.isArray(parsed.statuses)) {
    throw new FinalizerError("GitHub returned malformed commit-status data.", "MALFORMED_GITHUB_RESPONSE");
  }
  if (Number(parsed.total_count ?? parsed.statuses.length) > parsed.statuses.length) {
    throw new FinalizerError("The commit status response was incomplete.", "INCOMPLETE_GITHUB_RESPONSE");
  }
  return parsed.statuses;
}

function classifyCheckRuns(checkRuns, commit) {
  const normalized = checkRuns.map((run) => ({
    id: run.id ?? null,
    name: typeof run.name === "string" ? run.name : "",
    status: typeof run.status === "string" ? run.status.toLowerCase() : "",
    conclusion: typeof run.conclusion === "string" ? run.conclusion.toLowerCase() : null,
    headSha: typeof run.head_sha === "string" ? run.head_sha.toLowerCase() : null,
  }));
  if (normalized.some((run) => run.headSha && run.headSha !== commit)) {
    return { state: "failed", reason: "A check run belongs to a different commit.", runs: normalized };
  }
  if (normalized.some((run) => run.status !== "completed")) {
    return { state: "pending", reason: "A check run is not completed.", runs: normalized };
  }
  if (
    normalized.some(
      (run) => !["success", "neutral", "skipped"].includes(run.conclusion ?? ""),
    )
  ) {
    return { state: "failed", reason: "A check run did not succeed.", runs: normalized };
  }
  return { state: "success", reason: "All check runs are green.", runs: normalized };
}

function classifyStatuses(statuses) {
  const normalized = statuses.map((status) => ({
    context: typeof status.context === "string" ? status.context : "",
    state: typeof status.state === "string" ? status.state.toLowerCase() : "",
  }));
  if (normalized.some((status) => status.state === "pending")) {
    return { state: "pending", reason: "A commit status is pending.", statuses: normalized };
  }
  if (normalized.some((status) => status.state !== "success")) {
    return { state: "failed", reason: "A commit status is not successful.", statuses: normalized };
  }
  return { state: "success", reason: "All commit statuses are green.", statuses: normalized };
}

async function readCiSnapshot(runner, repo, commit, ciExpected) {
  const run = ciExpected ? await fetchNewestCiRun(runner, repo, commit) : null;
  const checks = classifyCheckRuns(await fetchCheckRuns(runner, repo, commit), commit);
  const statuses = classifyStatuses(await fetchCommitStatuses(runner, repo, commit));

  let runState = { state: "success", reason: "CI is not required for these paths." };
  if (ciExpected) {
    if (!run) {
      runState = { state: "pending", reason: "No CI run exists for the commit yet." };
    } else if (run.status !== "completed") {
      runState = { state: "pending", reason: "The CI run is not completed." };
    } else if (run.conclusion !== "success") {
      runState = { state: "failed", reason: "The newest CI run did not succeed." };
    } else {
      runState = { state: "success", reason: "The newest CI run succeeded." };
    }
  }

  const states = [runState.state, checks.state, statuses.state];
  const state = states.includes("failed")
    ? "failed"
    : states.includes("pending")
      ? "pending"
      : "success";
  const reason = states.includes("failed")
    ? [runState, checks, statuses].find((item) => item.state === "failed")?.reason
    : states.includes("pending")
      ? [runState, checks, statuses].find((item) => item.state === "pending")?.reason
      : "CI and all commit checks are green.";

  return {
    state,
    reason,
    expected: ciExpected,
    run,
    checkRuns: checks.runs,
    statuses: statuses.statuses,
  };
}

function defaultWait(milliseconds) {
  return new Promise((resolve) => setTimeout(resolve, milliseconds));
}

export async function waitForCiGreen(context, options = {}) {
  const runner = options.runCommand ?? createCommandRunner(options.execFile);
  const wait = options.wait ?? defaultWait;
  const now = options.now ?? Date.now;
  const timeoutMs = options.timeoutMs ?? DEFAULT_POLL_TIMEOUT_MS;
  const pollIntervalMs = options.pollIntervalMs ?? DEFAULT_POLL_INTERVAL_MS;
  const startedAt = now();
  let attempts = 0;
  let detail = null;

  while (true) {
    attempts += 1;
    detail = await readCiSnapshot(
      runner,
      context.repo,
      context.commit,
      context.ciExpected,
    );
    if (detail.state === "success") {
      return { green: true, state: "success", reason: detail.reason, attempts, detail };
    }
    if (detail.state === "failed") {
      return { green: false, state: "failed", reason: detail.reason, attempts, detail };
    }
    if (now() - startedAt >= timeoutMs) {
      return {
        green: false,
        state: "timeout",
        reason: `Timed out after ${timeoutMs}ms while waiting for CI.`,
        attempts,
        detail,
      };
    }
    await wait(pollIntervalMs);
  }
}

const BLOCKED_CLOSE_CODES = new Set([
  "COMMAND_FAILED",
  "COMMIT_NOT_ANCESTOR",
  "FORBIDDEN_PATH",
  "INCOMPLETE_GITHUB_RESPONSE",
  "INVALID_ISSUES",
  "INVALID_MANIFEST",
  "INVALID_PATHS",
  "INVALID_REPOSITORY",
  "INVALID_SHA",
  "MALFORMED_GIT_OUTPUT",
  "MALFORMED_GITHUB_RESPONSE",
  "REPOSITORY_MISMATCH",
  "UNSAFE_PATH",
]);

function closeResult(state, summary, error, evidence = {}) {
  return {
    state,
    summary,
    error: error ?? "",
    closed: evidence.closed ?? [],
    failed: evidence.failed ?? [],
    ci: evidence.ci ?? {
      expected: false,
      green: false,
      reason: "",
      run: null,
      checkRuns: [],
      statuses: [],
      attempts: 0,
    },
  };
}

export async function closeFixedIssues(manifest, options = {}) {
  const runner = options.runCommand ?? createCommandRunner(options.execFile);
  const closed = [];
  const failed = [];
  let ci = null;

  try {
    const validated = validateCloseManifest(manifest);
    const ciExpected = expectsCiRun(validated.changedPaths);

    await verifyRemoteRepository(runner, validated.repo);
    await fetchOriginMaster(runner);

    let ancestor = false;
    try {
      await runner("git", ["merge-base", "--is-ancestor", validated.commit, "origin/master"]);
      ancestor = true;
    } catch (error) {
      const exitCode = commandExitCode(error);
      if (exitCode === 1) ancestor = false;
      else {
        throw new FinalizerError(
          `Checking commit ancestry failed: ${formatCommandError(error)}`,
          "COMMAND_FAILED",
          { exitCode },
        );
      }
    }
    if (!ancestor) {
      throw policyError("COMMIT_NOT_ANCESTOR", "The verified commit is not an ancestor of origin/master.");
    }

    const ciResult = await waitForCiGreen(
      {
        repo: validated.repo,
        commit: validated.commit,
        ciExpected,
      },
      options,
    );
    ci = {
      expected: ciExpected,
      green: ciResult.green,
      reason: ciResult.reason,
      attempts: ciResult.attempts,
      run: ciResult.detail?.run ?? null,
      checkRuns: ciResult.detail?.checkRuns ?? [],
      statuses: ciResult.detail?.statuses ?? [],
    };
    if (!ciResult.green) {
      return closeResult(
        "blocked",
        "Issues were left open because CI did not become green.",
        ciResult.reason,
        { closed, failed, ci },
      );
    }

    const shortCommit = validated.commit.slice(0, 12);
    const comment = `Verified fix is on master in commit ${shortCommit}.`;
    for (const number of validated.fixedIssueNumbers) {
      let issue;
      try {
        const result = await runChecked(
          runner,
          "gh",
          ["issue", "view", String(number), "--repo", validated.repo, "--json", "number,state"],
          `Reading issue #${number}`,
        );
        issue = parseJsonOutput(result.stdout, `gh issue view #${number}`);
      } catch (error) {
        failed.push({
          number,
          error: `Issue state is unknown; no close was attempted or retried: ${formatCommandError(error)}`,
        });
        continue;
      }

      if (
        !isPlainObject(issue) ||
        issue.number !== number ||
        typeof issue.state !== "string"
      ) {
        failed.push({
          number,
          error: "Issue state is unknown; no close was attempted or retried.",
        });
        continue;
      }

      const state = issue.state.toLowerCase();
      if (state === "closed") {
        closed.push(number);
        continue;
      }
      if (state !== "open") {
        failed.push({
          number,
          error: `Issue state ${issue.state} is not closeable by this helper.`,
        });
        continue;
      }

      try {
        await runChecked(
          runner,
          "gh",
          [
            "issue",
            "close",
            String(number),
            "--repo",
            validated.repo,
            "--comment",
            comment,
          ],
          `Closing issue #${number}`,
        );
        closed.push(number);
      } catch (error) {
        failed.push({
          number,
          error: `Close outcome is unknown; the mutation was not retried: ${formatCommandError(error)}`,
        });
      }
    }

    if (failed.length) {
      const state = closed.length ? "partial" : "failed";
      return closeResult(
        state,
        closed.length
          ? `Closed ${closed.length} issue(s); ${failed.length} issue(s) have an unknown or failed outcome.`
          : `No issue was confirmed closed; ${failed.length} close outcome(s) are unknown or failed.`,
        "One or more issue close operations failed; no mutation was retried.",
        { closed, failed, ci },
      );
    }

    return closeResult(
      "closed",
      `Closed or confirmed closed ${closed.length} issue(s).`,
      null,
      { closed, failed, ci },
    );
  } catch (error) {
    const finalizerError =
      error instanceof FinalizerError
        ? error
        : new FinalizerError(formatCommandError(error), "FINALIZER_ERROR");
    const state = closed.length
      ? "partial"
      : BLOCKED_CLOSE_CODES.has(finalizerError.code)
        ? "blocked"
        : "failed";
    return closeResult(
      state,
      state === "partial"
        ? "Some issues were closed, but the close phase failed; no mutation was retried."
        : state === "blocked"
          ? "Issues were left open because a close precondition failed."
          : "The close phase failed before any issue was touched.",
      finalizerError.message,
      { closed, failed, ci },
    );
  }
}

function cliErrorResult(command, error) {
  if (command === "publish") {
    return publishResult("failed", "Invalid publish invocation.", error);
  }
  if (command === "close") {
    return closeResult("failed", "Invalid close invocation.", error);
  }
  return {
    state: "failed",
    summary: "Invalid finalizer invocation.",
    error,
  };
}

export async function runFinalizerCli(argv, options = {}) {
  const command = argv[0];
  const readFile = options.readFile ?? nodeReadFile;
  if (
    !["publish", "close"].includes(command) ||
    argv.length !== 3 ||
    argv[1] !== "--manifest" ||
    typeof argv[2] !== "string" ||
    argv[2].length === 0
  ) {
    return cliErrorResult(
      command,
      "Usage: node .openchamber/workflows/github-issue-finalizer.mjs <publish|close> --manifest <path>",
    );
  }

  let manifest;
  try {
    const contents = await readFile(argv[2], "utf8");
    manifest = JSON.parse(String(contents));
  } catch (error) {
    return cliErrorResult(command, `Could not read the manifest: ${formatCommandError(error)}`);
  }

  if (command === "publish") {
    return publishVerifiedChanges(manifest, options);
  }
  return closeFixedIssues(manifest, options);
}

function isMainModule() {
  if (!process.argv[1]) return false;
  return import.meta.url === pathToFileURL(process.argv[1]).href;
}

if (isMainModule()) {
  const result = await runFinalizerCli(process.argv.slice(2));
  process.stdout.write(`${JSON.stringify(result)}\n`);
  process.exitCode = ["pushed", "closed"].includes(result.state) ? 0 : 1;
}
