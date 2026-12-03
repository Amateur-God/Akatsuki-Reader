#!/usr/bin/env python3
"""Decide whether the commits since the last beta carry app code.

Every push to master builds a preview APK and, before this gate existed, also
published it as a beta release in houri-beta and pinged the beta testers. A
commit that only touched documentation, translations or repository metadata
produced an APK identical to the one testers already had, yet still consumed a
release slot and an announcement.

The gate classifies the paths changed between the commit the previous beta was
built from and the current HEAD, and reports whether any of them is code that
ends up in the app. Code counts in every language the project ships, not only
Kotlin: native C++, AIDL interfaces, SQLDelight schemas, ProGuard rules and
submodule pointers all change the artifact.

The policy is deliberately biased towards publishing: when the baseline is
unknown or the diff cannot be computed, the gate reports a code change and the
release goes out.
"""

from __future__ import annotations

import argparse
import subprocess
import sys
from dataclasses import dataclass
from typing import Sequence

# A submodule entry in the tree. Moving the pointer swaps the native code that
# is compiled into the app, so it counts as a code change.
GITLINK_MODE = "160000"

# Source code, build scripts and schemas, in every language this project ships.
CODE_EXTENSIONS = frozenset(
    {
        # JVM / Android
        ".kt",
        ".kts",
        ".java",
        ".aidl",
        # native
        ".c",
        ".cc",
        ".cpp",
        ".cxx",
        ".h",
        ".hpp",
        ".hh",
        ".hxx",
        ".m",
        ".mm",
        ".cu",
        ".cuh",
        # other runtimes and tools
        ".rs",
        ".swift",
        ".go",
        ".scala",
        ".dart",
        ".py",
        ".sh",
        ".bash",
        ".zsh",
        ".ps1",
        ".bat",
        ".rb",
        ".pl",
        ".lua",
        ".js",
        ".ts",
        ".jsx",
        ".tsx",
        # build, packaging and shrinker rules
        ".gradle",
        ".pro",
        ".cmake",
        ".mk",
        ".ninja",
        ".gn",
        ".gni",
        # schemas and data
        ".sq",
        ".sqm",
        ".sql",
        ".proto",
        ".idl",
    }
)

# Files that steer the build without carrying a code extension.
CODE_FILENAMES = frozenset(
    {
        "AndroidManifest.xml",
        "CMakeLists.txt",
        "meson.build",
        "Android.mk",
        "Makefile",
        "makefile",
        "gradle.properties",
    }
)

# Build configuration that changes the artifact without a code extension: the
# version catalogs and the Gradle wrapper.
CODE_PATH_PREFIXES = ("gradle/",)

# Whole trees that never ship in the app.
NON_SHIPPED_PREFIXES = ("docs/", "scripts/", ".github/", "macrobenchmark/")

# Test sources are code, but they never change the shipped APK.
TEST_MARKERS = (
    "/src/test/",
    "/src/androidTest/",
    "/src/testFixtures/",
    "/src/commonTest/",
    "/src/jvmTest/",
    "/src/androidUnitTest/",
    "/src/androidInstrumentedTest/",
    "/src/integrationTest/",
)


@dataclass(frozen=True)
class ChangedFile:
    """One entry of a `git diff --raw` listing."""

    path: str
    old_mode: str
    new_mode: str
    status: str
    # The previous name of a renamed or copied file. A rename from a code file
    # to a non-code name still removes code, so both names are classified.
    old_path: str = ""

    @property
    def is_gitlink(self) -> bool:
        return GITLINK_MODE in (self.old_mode, self.new_mode)

    @property
    def paths(self) -> tuple[str, ...]:
        if self.old_path and self.old_path != self.path:
            return (self.path, self.old_path)
        return (self.path,)


def normalize_path(path: str) -> str:
    """Turn a repository path into the repo-relative, slash-separated form."""
    normalized = path.replace("\\", "/")
    while normalized.startswith("./"):
        normalized = normalized[2:]
    return normalized.lstrip("/")


def is_code_path(path: str, *, is_gitlink: bool = False) -> bool:
    """Whether a changed path holds code that ends up in the app."""
    normalized = normalize_path(path)

    if is_gitlink:
        # A submodule pointer change swaps compiled-in native code.
        return True

    if normalized.startswith(NON_SHIPPED_PREFIXES):
        return False

    if any(marker in f"/{normalized}" for marker in TEST_MARKERS):
        return False

    if normalized.startswith(CODE_PATH_PREFIXES):
        return True

    name = normalized.rsplit("/", 1)[-1]
    if name in CODE_FILENAMES:
        return True

    _, dot, extension = name.rpartition(".")
    return bool(dot) and f".{extension}" in CODE_EXTENSIONS


def parse_raw_diff(raw: str) -> list[ChangedFile]:
    """Parse the output of `git diff --raw -z`."""
    tokens = raw.split("\0")
    entries: list[ChangedFile] = []
    index = 0

    while index < len(tokens):
        header = tokens[index]
        index += 1
        if not header.startswith(":"):
            continue

        fields = header[1:].split()
        if len(fields) < 5:
            continue

        old_mode, new_mode, status = fields[0], fields[1], fields[4]
        old_path = ""
        if status.startswith(("R", "C")):
            # Renames and copies carry the old and the new path.
            if index >= len(tokens):
                break
            old_path = tokens[index]
            index += 1
            if index >= len(tokens):
                break
            path = tokens[index]
            index += 1
        else:
            if index >= len(tokens):
                break
            path = tokens[index]
            index += 1

        entries.append(
            ChangedFile(
                path=path,
                old_mode=old_mode,
                new_mode=new_mode,
                status=status,
                old_path=old_path,
            ),
        )

    return entries


def git_changed_files(base: str, head: str, *, cwd: str | None = None) -> list[ChangedFile]:
    """List the files that differ between two commits."""
    completed = subprocess.run(
        ["git", "diff", "--raw", "-z", f"{base}..{head}"],
        capture_output=True,
        text=True,
        check=False,
        cwd=cwd,
    )
    if completed.returncode != 0:
        raise RuntimeError(completed.stderr.strip() or "git diff failed")
    return parse_raw_diff(completed.stdout)


@dataclass
class Decision:
    """The outcome of the gate."""

    has_code_changes: bool
    reason: str
    code_files: list[str]
    other_files: list[str]


def decide(base: str, head: str = "HEAD", *, cwd: str | None = None) -> Decision:
    """Classify the changes between `base` and `head`."""
    base = base.strip()

    if not base:
        return Decision(
            has_code_changes=True,
            reason="no previous beta to compare against; publishing",
            code_files=[],
            other_files=[],
        )

    try:
        changed = git_changed_files(base, head, cwd=cwd)
    except (RuntimeError, OSError) as error:
        return Decision(
            has_code_changes=True,
            reason=f"could not diff {base}..{head} ({error}); publishing to stay safe",
            code_files=[],
            other_files=[],
        )

    code_files: list[str] = []
    other_files: list[str] = []
    for entry in changed:
        # A rename counts when either name is code: renaming Foo.kt to Foo.txt
        # removes code just as surely as deleting it.
        if any(is_code_path(candidate, is_gitlink=entry.is_gitlink) for candidate in entry.paths):
            code_files.append(entry.path)
        else:
            other_files.append(entry.path)

    code_files.sort()
    other_files.sort()

    if code_files:
        reason = f"{len(code_files)} code file(s) changed since {base[:9]}"
    else:
        reason = f"no code changed since {base[:9]} ({len(other_files)} other file(s))"

    return Decision(
        has_code_changes=bool(code_files),
        reason=reason,
        code_files=code_files,
        other_files=other_files,
    )


def write_github_output(path: str, decision: Decision) -> None:
    """Append the decision to a GitHub Actions output file."""
    with open(path, "a", encoding="utf-8") as handle:
        handle.write(f"HAS_CODE_CHANGES={'true' if decision.has_code_changes else 'false'}\n")
        handle.write(f"CODE_CHANGE_COUNT={len(decision.code_files)}\n")
        handle.write("CODE_CHANGES<<beta_code_changes_delimiter\n")
        for path_entry in decision.code_files:
            handle.write(f"{path_entry}\n")
        handle.write("beta_code_changes_delimiter\n")


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--base",
        default="",
        help="Commit the previous beta was built from. Empty means 'no baseline'.",
    )
    parser.add_argument("--head", default="HEAD", help="Commit to compare against.")
    parser.add_argument(
        "--github-output",
        default="",
        help="Append the decision to this GitHub Actions output file.",
    )
    parser.add_argument("--cwd", default="", help="Repository to inspect.")
    args = parser.parse_args(argv)

    decision = decide(args.base, args.head, cwd=args.cwd or None)

    print(f"Beta change gate: {decision.reason}")
    for code_file in decision.code_files:
        print(f"  code: {code_file}")
    for other_file in decision.other_files:
        print(f"  ignored: {other_file}")

    if args.github_output:
        write_github_output(args.github_output, decision)

    return 0


if __name__ == "__main__":
    sys.exit(main())
