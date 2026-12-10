#!/usr/bin/env python3
"""Unit tests for Hyoukan's user-facing Discord branding."""

from __future__ import annotations

import io
import json
import os
import unittest
from contextlib import redirect_stdout
from unittest import mock

import beta_discord_notify as beta
import release_discord_notify as release
import todo_discord_notify as todo


class DiscordBrandingTest(unittest.TestCase):
    def environment(self, **overrides: str):
        values = {
            "GITHUB_REPOSITORY": "PineappleTwilight/hyoukan",
            "GITHUB_SERVER_URL": "https://github.com",
            "GITHUB_SHA": "ba05f4f468bfb278571612ad4289fd0279cbfaf5",
            "BETA_REPO": "PineappleTwilight/houri-beta",
            "BETA_TAG": "r123",
            "BETA_CHANGES": "- A test change",
            "BETA_CHANGE_COUNT": "1",
            "VERSION_TAG": "v1.2.3",
            "RELEASE_URL": "https://github.com/PineappleTwilight/hyoukan/releases/tag/v1.2.3",
            "RELEASE_NOTES": "- A test change",
            "TODO_COMPLETED": "",
            "TODO_OPEN": "",
        }
        values.update(overrides)
        return mock.patch.dict(os.environ, values, clear=True)

    def test_beta_payload_uses_hyoukan_names_artwork_and_apk_links(self):
        with self.environment():
            payload = beta.build_payload()

        embed = payload["embeds"][0]
        self.assertEqual(payload["username"], "Hyoukan Betas")
        self.assertEqual(embed["author"]["name"], "Hyoukan Beta")
        self.assertEqual(embed["title"], "❄️ Beta r123 is ready")
        self.assertEqual(embed["color"], 0x72DDF7)
        self.assertEqual(
            payload["avatar_url"],
            "https://raw.githubusercontent.com/PineappleTwilight/hyoukan/master/"
            ".github/readme-images/app-icon.png",
        )
        downloads = embed["fields"][0]["value"]
        self.assertIn("/Hyoukan-arm64-v8a-r123.apk", downloads)
        self.assertIn("/Hyoukan-nomtl-arm64-v8a-r123.apk", downloads)
        self.assertNotIn("Houri", json.dumps(payload))
        self.assertNotIn("🍍", json.dumps(payload))

    def test_release_payload_uses_hyoukan_names_artwork_and_color(self):
        with self.environment():
            payload = release.build_payload()

        embed = payload["embeds"][0]
        self.assertEqual(payload["username"], "Hyoukan Releases")
        self.assertEqual(embed["title"], "❄️ Hyoukan 1.2.3 is out!")
        self.assertEqual(embed["color"], 0x72DDF7)
        self.assertEqual(
            payload["avatar_url"],
            "https://raw.githubusercontent.com/PineappleTwilight/hyoukan/master/"
            ".github/readme-images/app-icon.png",
        )
        self.assertIn("Hyoukan-Release-Notifier", release.USER_AGENT)
        self.assertIn("PineappleTwilight/hyoukan", release.USER_AGENT)
        self.assertNotIn("Houri", json.dumps(payload))
        self.assertNotIn("🍍", json.dumps(payload))

    def test_todo_payload_uses_hyoukan_name_and_current_icon_url(self):
        with self.environment():
            output = io.StringIO()
            with redirect_stdout(output):
                todo.send({"title": "Test"})

        payload = json.loads(output.getvalue().split("\n", 1)[1])
        self.assertEqual(payload["username"], "Hyoukan TODO")
        self.assertEqual(
            payload["avatar_url"],
            "https://raw.githubusercontent.com/PineappleTwilight/hyoukan/master/"
            ".github/readme-images/app-icon.png",
        )
        self.assertIn("Hyoukan-TODO-Notifier", todo.USER_AGENT)
        self.assertIn("PineappleTwilight/hyoukan", todo.USER_AGENT)


if __name__ == "__main__":
    unittest.main()
