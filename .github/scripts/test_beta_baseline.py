#!/usr/bin/env python3
"""Unit tests for the beta baseline lookup.

Run them with:

    python3 -m unittest discover --start-directory .github/scripts --pattern 'test_*.py'
"""

from __future__ import annotations

import unittest

import beta_baseline as baseline


def release(name: str) -> dict:
    return {"name": name, "tag_name": "tag"}


class ReleaseNameTest(unittest.TestCase):
    """Parsing the name of a beta release."""

    def test_current_beta_name_is_parsed(self):
        parsed = baseline.parse_release_name(
            "Hyoukan beta r12071 (ba05f4f468bfb278571612ad4289fd0279cbfaf5)",
        )
        self.assertEqual(parsed, (12071, "ba05f4f468bfb278571612ad4289fd0279cbfaf5"))

    def test_legacy_houri_beta_name_is_parsed(self):
        parsed = baseline.parse_release_name(
            "Houri beta r12071 (ba05f4f468bfb278571612ad4289fd0279cbfaf5)",
        )
        self.assertEqual(parsed, (12071, "ba05f4f468bfb278571612ad4289fd0279cbfaf5"))

    def test_legacy_alpha_name_is_not_parsed(self):
        self.assertIsNone(
            baseline.parse_release_name(
                "Commit 5f69958b2e2ddd9bb8786071e93ed450cf9c32a7 (Rebase)",
            ),
        )

    def test_short_hash_name_is_not_parsed(self):
        self.assertIsNone(baseline.parse_release_name("Commit ff640f356"))

    def test_name_without_sha_is_not_parsed(self):
        self.assertIsNone(baseline.parse_release_name("Houri beta r12071"))

    def test_name_with_a_short_sha_is_not_parsed(self):
        self.assertIsNone(baseline.parse_release_name("Houri beta r12071 (ba05f4f4)"))

    def test_surrounding_whitespace_is_tolerated(self):
        parsed = baseline.parse_release_name(
            "  Houri beta r12071 (ba05f4f468bfb278571612ad4289fd0279cbfaf5)  ",
        )
        self.assertIsNotNone(parsed)


class SelectBaselineTest(unittest.TestCase):
    """Picking the newest beta out of a releases listing."""

    def test_highest_commit_count_wins(self):
        releases = [
            release("Houri beta r12071 (ba05f4f468bfb278571612ad4289fd0279cbfaf5)"),
            release("Houri beta r12068 (0d1a5391acac460bbab43df6cc3fe5799fd8063d)"),
            release("Houri beta r12060 (583258253c405dee4d9b74782020dc0f1d5489ca)"),
        ]
        self.assertEqual(
            baseline.select_baseline(releases),
            (12071, "ba05f4f468bfb278571612ad4289fd0279cbfaf5"),
        )

    def test_legacy_releases_are_ignored(self):
        # The real listing starts with the alpha releases, whose tags point at
        # old seeded commits.
        releases = [
            release("Commit 5f69958b2e2ddd9bb8786071e93ed450cf9c32a7 (Rebase)"),
            release("Commit 81e86196884370169bbfd8ec3dd790e3ff664ee1"),
            release("Houri beta r12071 (ba05f4f468bfb278571612ad4289fd0279cbfaf5)"),
        ]
        self.assertEqual(
            baseline.select_baseline(releases),
            (12071, "ba05f4f468bfb278571612ad4289fd0279cbfaf5"),
        )

    def test_a_release_with_a_higher_count_but_no_sha_is_ignored(self):
        releases = [
            release("Houri beta r12071 (ba05f4f468bfb278571612ad4289fd0279cbfaf5)"),
            release("Houri beta r99999"),
        ]
        self.assertEqual(
            baseline.select_baseline(releases),
            (12071, "ba05f4f468bfb278571612ad4289fd0279cbfaf5"),
        )

    def test_empty_listing_has_no_baseline(self):
        self.assertIsNone(baseline.select_baseline([]))

    def test_listing_without_betas_has_no_baseline(self):
        releases = [release("Commit ff640f356"), release("Commit d24e1a764")]
        self.assertIsNone(baseline.select_baseline(releases))

    def test_malformed_entries_are_skipped(self):
        releases = [None, "not a release", {"no_name": True}]
        self.assertIsNone(baseline.select_baseline(releases))


class FindBaselineTest(unittest.TestCase):
    """The lookup against a stubbed API."""

    def test_latest_release_is_used_when_it_is_a_beta(self):
        calls = []

        def fetch(url: str, token: str = "") -> object:
            calls.append(url)
            return release("Houri beta r12071 (ba05f4f468bfb278571612ad4289fd0279cbfaf5)")

        self.assertEqual(
            baseline.find_baseline(fetch=fetch),
            (12071, "ba05f4f468bfb278571612ad4289fd0279cbfaf5"),
        )
        self.assertEqual(len(calls), 1)
        self.assertIn("/releases/latest", calls[0])

    def test_legacy_latest_falls_back_to_the_listing(self):
        def fetch(url: str, token: str = "") -> object:
            if url.endswith("/releases/latest"):
                return release("Commit 5f69958b2e2ddd9bb8786071e93ed450cf9c32a7 (Rebase)")
            return [
                release("Commit 5f69958b2e2ddd9bb8786071e93ed450cf9c32a7 (Rebase)"),
                release("Houri beta r12071 (ba05f4f468bfb278571612ad4289fd0279cbfaf5)"),
            ]

        self.assertEqual(
            baseline.find_baseline(fetch=fetch),
            (12071, "ba05f4f468bfb278571612ad4289fd0279cbfaf5"),
        )

    def test_failing_latest_falls_back_to_the_listing(self):
        def fetch(url: str, token: str = "") -> object:
            if url.endswith("/releases/latest"):
                raise OSError("connection reset")
            return [
                release("Houri beta r12068 (0d1a5391acac460bbab43df6cc3fe5799fd8063d)"),
            ]

        self.assertEqual(
            baseline.find_baseline(fetch=fetch),
            (12068, "0d1a5391acac460bbab43df6cc3fe5799fd8063d"),
        )

    def test_no_beta_at_all_reports_no_baseline(self):
        def fetch(url: str, token: str = "") -> object:
            if url.endswith("/releases/latest"):
                raise OSError("not found")
            return [release("Commit ff640f356")]

        self.assertEqual(baseline.find_baseline(fetch=fetch), baseline.NO_BASELINE)

    def test_both_endpoints_failing_reports_no_baseline(self):
        def fetch(url: str, token: str = "") -> object:
            raise OSError("network down")

        self.assertEqual(baseline.find_baseline(fetch=fetch), baseline.NO_BASELINE)

    def test_a_non_list_response_reports_no_baseline(self):
        def fetch(url: str, token: str = "") -> object:
            if url.endswith("/releases/latest"):
                raise OSError("not found")
            return {"message": "Not Found"}

        self.assertEqual(baseline.find_baseline(fetch=fetch), baseline.NO_BASELINE)

    def test_the_token_is_passed_to_the_api(self):
        seen = []

        def fetch(url: str, token: str = "") -> object:
            seen.append(token)
            return release("Houri beta r12071 (ba05f4f468bfb278571612ad4289fd0279cbfaf5)")

        baseline.find_baseline(token="secret-token", fetch=fetch)
        self.assertEqual(seen, ["secret-token"])


class CommandLineTest(unittest.TestCase):
    """The command line entry point."""

    def test_github_output_reports_the_baseline(self):
        import tempfile

        def fetch(url: str, token: str = "") -> object:
            return release("Houri beta r12071 (ba05f4f468bfb278571612ad4289fd0279cbfaf5)")

        with tempfile.TemporaryDirectory() as tempdir:
            output_path = f"{tempdir}/output"
            exit_code = baseline.main(["--github-output", output_path], fetch=fetch)
            with open(output_path, encoding="utf-8") as handle:
                output = handle.read()

        self.assertEqual(exit_code, 0)
        self.assertIn("PREV_COUNT=12071", output)
        self.assertIn("PREV_SHA=ba05f4f468bfb278571612ad4289fd0279cbfaf5", output)

    def test_github_output_reports_no_baseline(self):
        import tempfile

        def fetch(url: str, token: str = "") -> object:
            raise OSError("network down")

        with tempfile.TemporaryDirectory() as tempdir:
            output_path = f"{tempdir}/output"
            baseline.main(["--github-output", output_path], fetch=fetch)
            with open(output_path, encoding="utf-8") as handle:
                output = handle.read()

        self.assertIn("PREV_COUNT=0", output)
        self.assertIn("PREV_SHA=\n", output)


if __name__ == "__main__":
    unittest.main()
