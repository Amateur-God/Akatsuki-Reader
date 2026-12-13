import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import test from "node:test";

const workflowUrl = new URL("./fix-open-github-issues.js", import.meta.url);
const workflowSource = (await readFile(workflowUrl, "utf8")).replace(
  "export const meta",
  "const meta",
);
const AsyncFunction = Object.getPrototypeOf(async function () {}).constructor;
const issue = {
  number: 175,
  title: "EPUB unread position",
  url: "https://example.invalid/issues/175",
  summary: "Mocked issue",
  webgpu: false,
};

function verification(overall = "offline-only") {
  const failed = overall === "failed";
  return {
    overall,
    build: overall === "verified" ? "green" : "not-run",
    device: overall === "verified" ? "exercised" : "unavailable",
    summary: failed ? "Verification remains broken" : "Offline checks passed",
    issues: [
      {
        number: issue.number,
        status: overall === "verified" ? "fixed" : failed ? "unresolved" : "offline-only",
        note: "Mocked verification result",
      },
    ],
    filesChanged: [],
    remainingRisks: failed ? "Unresolved failure" : "Device verification remains",
  };
}

async function runWorkflow(verify) {
  const calls = [];
  const agent = async (prompt, options = {}) => {
    calls.push({ prompt, options });
    if (calls.length === 1) {
      return {
        clean: true,
        status: "",
        error: "",
        issues: [issue],
        skipped: [],
      };
    }
    // Match the observed implementation failure, which proceeds to verification.
    if (calls.length === 2) return null;
    return verify(calls.length - 2);
  };
  const execute = new AsyncFunction("agent", "phase", "log", "args", workflowSource);
  const result = await execute(agent, () => {}, () => {}, {
    maxIssues: 1,
    runBuild: false,
    publish: false,
  });
  return { calls, result };
}

test("failed verification agents are bounded to three attempts", async () => {
  let verificationCalls = 0;
  const { calls, result } = await runWorkflow(() => {
    verificationCalls += 1;
    assert.ok(
      verificationCalls <= 3,
      `verification entered retry ${verificationCalls}; the retry storm is still possible`,
    );
    return null;
  });

  assert.equal(verificationCalls, 3);
  assert.equal(calls.length, 5, "one triage, one implementation, and three verification calls");
  assert.equal(result.verification, null);
  assert.equal(result.verificationAttempts.length, 3);
  assert.equal(result.publish, null);
  assert.equal(result.closed, null);
});

test("a transient failed verification call is retried only until success", async () => {
  let verificationCalls = 0;
  const { result } = await runWorkflow(() => {
    verificationCalls += 1;
    return verificationCalls === 1 ? null : verification();
  });

  assert.equal(verificationCalls, 2);
  assert.equal(result.verification.overall, "offline-only");
  assert.equal(result.verificationAttempts.length, 2);
  assert.equal(result.publish, null);
});

test("successful verification is not retried", async () => {
  let verificationCalls = 0;
  const { result } = await runWorkflow(() => {
    verificationCalls += 1;
    return verification("verified");
  });

  assert.equal(verificationCalls, 1);
  assert.equal(result.verification.overall, "verified");
  assert.equal(result.publish, null, "publishing was disabled in the fixture");
});
