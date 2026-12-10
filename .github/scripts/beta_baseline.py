#!/usr/bin/env python3
"""Find the commit the previous beta release was built from.

The beta repository (PineappleTwilight/houri-beta) holds releases from two
eras:

  * the legacy `2.0.0-alphaN` releases, whose names carry a short commit hash
    and no usable marker, and
  * the `Hyoukan beta r<commit count> (<sha>)` releases this workflow creates,
    including older `Houri beta` names, whose names carry the master's commit
    count and the full sha of the commit the APK was built from.

The releases list is ordered by the commit the tag points at, not by when the
release was published, so the legacy alpha releases - whose tags point at old
seeded commits - are listed first. Reading `?per_page=1` and taking the first
release therefore returns an alpha release, whose name does not parse, and the
baseline comes back empty. Every beta then looked like it had no predecessor.

The baseline is instead the release with the highest `r<commit count>` whose
name carries a full sha. The count is master's commit count, so it only grows:
the highest one is the newest beta. `/releases/latest` is tried first, because
the workflow marks every beta as latest, and the list scan is the fallback for
when something else was marked latest instead.

Usage:
  beta_baseline.py --github-output "$GITHUB_OUTPUT"
"""

from __future__ import annotations

import argparse
import json
import os
import re
import sys
import urllib.error
import urllib.request
from typing import Any, Callable, Sequence

BETA_REPO = "PineappleTwilight/houri-beta"
API_ROOT = "https://api.github.com"

# "Hyoukan beta r12071 (ba05f4f468bfb278571612ad4289fd0279cbfaf5)".
# Keep accepting the old "Houri beta" prefix for releases already published.
RELEASE_NAME_RE = re.compile(r"^(?:Hyoukan|Houri) beta r(\d+) \(([0-9a-f]{40})\)$")

# A baseline of "no beta yet" is reported as an empty sha with count 0.
NO_BASELINE = (0, "")

Fetch = Callable[[str, str], Any]


def parse_release_name(name: str) -> tuple[int, str] | None:
    """The (commit count, sha) a beta release name carries, if any."""
    match = RELEASE_NAME_RE.match(name.strip())
    if not match:
        return None
    return int(match.group(1)), match.group(2)


def select_baseline(releases: Sequence[Any]) -> tuple[int, str] | None:
    """The newest beta release's (count, sha) from a releases listing.

    Releases whose name does not carry a count and a full sha - the legacy
    alpha releases - are ignored. Among the rest the highest count wins, since
    the count is master's commit count and only grows.
    """
    best: tuple[int, str] | None = None
    for release in releases:
        if not isinstance(release, dict):
            continue
        parsed = parse_release_name(str(release.get("name", "")))
        if parsed is None:
            continue
        if best is None or parsed[0] > best[0]:
            best = parsed
    return best


def fetch_json(url: str, token: str = "") -> Any:
    """GET a GitHub API endpoint and decode the JSON body."""
    request = urllib.request.Request(url)  # noqa: S310 - fixed https api.github.com base
    request.add_header("Accept", "application/vnd.github+json")
    request.add_header("User-Agent", "houri-beta-baseline")
    if token:
        request.add_header("Authorization", f"Bearer {token}")
    with urllib.request.urlopen(request, timeout=30) as response:  # noqa: S310
        return json.loads(response.read().decode("utf-8"))


def find_baseline(
    token: str = "",
    repo: str = BETA_REPO,
    api_root: str = API_ROOT,
    fetch: Fetch = fetch_json,
) -> tuple[int, str]:
    """The (count, sha) of the previous beta release.

    An empty sha means "no previous beta could be found", which the caller
    treats as "publish": a beta with no predecessor carries everything since
    the beginning.
    """
    try:
        latest = fetch(f"{api_root}/repos/{repo}/releases/latest", token)
        if isinstance(latest, dict):
            parsed = parse_release_name(str(latest.get("name", "")))
            if parsed is not None:
                return parsed
    except (urllib.error.URLError, OSError, ValueError, TypeError):
        pass

    try:
        releases = fetch(f"{api_root}/repos/{repo}/releases?per_page=100", token)
    except (urllib.error.URLError, OSError, ValueError, TypeError):
        return NO_BASELINE

    if not isinstance(releases, list):
        return NO_BASELINE

    return select_baseline(releases) or NO_BASELINE


def main(argv: Sequence[str] | None = None, fetch: Fetch = fetch_json) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--token",
        default=os.environ.get("BETA_TOKEN", ""),
        help="Token with read access to the beta repository.",
    )
    parser.add_argument("--repo", default=BETA_REPO, help="Beta repository.")
    parser.add_argument("--api-root", default=API_ROOT, help="GitHub API base URL.")
    parser.add_argument(
        "--github-output",
        default="",
        help="Append the baseline to this GitHub Actions output file.",
    )
    args = parser.parse_args(argv)

    count, sha = find_baseline(args.token, args.repo, args.api_root, fetch)

    if sha:
        print(f"Previous beta: r{count} built from {sha}")
    else:
        print("Previous beta: none found (a beta has no predecessor to compare against)")

    if args.github_output:
        with open(args.github_output, "a", encoding="utf-8") as handle:
            handle.write(f"PREV_COUNT={count}\n")
            handle.write(f"PREV_SHA={sha}\n")

    return 0


if __name__ == "__main__":
    sys.exit(main())
