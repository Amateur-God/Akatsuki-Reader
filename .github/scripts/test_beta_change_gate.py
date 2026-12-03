#!/usr/bin/env python3
"""Unit tests for the beta change gate.

Run them with:

    python3 -m unittest discover --start-directory .github/scripts --pattern 'test_*.py'
"""

from __future__ import annotations

import os
import subprocess
import tempfile
import unittest

import beta_change_gate as gate


class ClassificationTest(unittest.TestCase):
    """The policy table: which paths count as code."""

    def test_kotlin_source_is_code(self):
        self.assertTrue(gate.is_code_path("app/src/main/java/eu/kanade/Reader.kt"))

    def test_kotlin_script_is_code(self):
        self.assertTrue(gate.is_code_path("app/build.gradle.kts"))
        self.assertTrue(gate.is_code_path("buildSrc/src/main/kotlin/mihon/BuildConfig.kt"))

    def test_java_source_is_code(self):
        self.assertTrue(gate.is_code_path("app/src/main/java/eu/kanade/Legacy.java"))

    def test_native_sources_are_code(self):
        for path in (
            "upscale/src/main/cpp/upscale_jni.cpp",
            "external/native/engine.c",
            "external/native/engine.h",
            "external/native/engine.hpp",
            "external/native/engine.mm",
            "external/native/kernel.cu",
        ):
            with self.subTest(path=path):
                self.assertTrue(gate.is_code_path(path))

    def test_aidl_interface_is_code(self):
        self.assertTrue(
            gate.is_code_path("app/src/main/aidl/mihon/app/shizuku/IShellInterface.aidl"),
        )

    def test_sql_schema_is_code(self):
        self.assertTrue(gate.is_code_path("data/src/main/sqldelight/tachiyomi/mangas.sq"))
        self.assertTrue(gate.is_code_path("data/src/main/sqldelight/tachiyomi/migrate.sqm"))

    def test_proguard_rules_are_code(self):
        self.assertTrue(gate.is_code_path("app/proguard-rules.pro"))

    def test_gradle_version_catalog_is_code(self):
        self.assertTrue(gate.is_code_path("gradle/libs.versions.toml"))
        self.assertTrue(gate.is_code_path("gradle/wrapper/gradle-wrapper.properties"))

    def test_gradle_properties_is_code(self):
        self.assertTrue(gate.is_code_path("gradle.properties"))

    def test_android_manifest_is_code(self):
        self.assertTrue(gate.is_code_path("app/src/main/AndroidManifest.xml"))

    def test_native_build_descriptors_are_code(self):
        self.assertTrue(gate.is_code_path("upscale/src/main/cpp/CMakeLists.txt"))
        self.assertTrue(gate.is_code_path("external/native/meson.build"))
        self.assertTrue(gate.is_code_path("external/native/Makefile"))

    def test_script_languages_are_code(self):
        self.assertTrue(gate.is_code_path("llamatik-native/src/main/cpp/build-wsl.sh"))
        self.assertTrue(gate.is_code_path("tools/render.py"))

    def test_markdown_is_not_code(self):
        self.assertFalse(gate.is_code_path("README.md"))
        self.assertFalse(gate.is_code_path("RELEASE_NOTES.md"))
        self.assertFalse(gate.is_code_path("app/AGENTS.md"))

    def test_translation_update_is_not_code(self):
        self.assertFalse(
            gate.is_code_path("i18n/src/commonMain/moko-resources/de/strings.xml"),
        )
        self.assertFalse(
            gate.is_code_path("i18n-kmk/src/commonMain/moko-resources/base/plurals.xml"),
        )

    def test_android_resources_are_not_code(self):
        self.assertFalse(gate.is_code_path("app/src/main/res/layout/reader_page.xml"))
        self.assertFalse(gate.is_code_path("app/src/main/res/drawable/ic_houri.xml"))

    def test_images_are_not_code(self):
        self.assertFalse(gate.is_code_path("app/src/main/res/mipmap/houri.webp"))
        self.assertFalse(gate.is_code_path(".github/readme-images/app-icon.png"))

    def test_metadata_files_are_not_code(self):
        for path in (
            ".weblate",
            "basemind.toml",
            "renovate.json",
            ".openchamber/project.json",
            "app/src/main/assets/upscale_models.json",
        ):
            with self.subTest(path=path):
                self.assertFalse(gate.is_code_path(path))

    def test_documentation_tree_is_not_code(self):
        self.assertFalse(gate.is_code_path("docs/superpowers/specs/design.md"))
        self.assertFalse(gate.is_code_path("docs/notes.txt"))

    def test_tooling_tree_is_not_code(self):
        self.assertFalse(gate.is_code_path("scripts/kotlinc-check/harness/NovelProgressHarness.kt"))
        self.assertFalse(gate.is_code_path("scripts/bugsanitizer/run.sh"))

    def test_ci_tree_is_not_code(self):
        self.assertFalse(gate.is_code_path(".github/workflows/build_push.yml"))
        self.assertFalse(gate.is_code_path(".github/scripts/beta_discord_notify.py"))

    def test_test_sources_are_not_code(self):
        for path in (
            "app/src/test/java/eu/kanade/ReaderTest.kt",
            "domain/src/test/kotlin/eu/kanade/GetMangaTest.kt",
            "app/src/androidTest/java/eu/kanade/ReaderAndroidTest.kt",
            "core/common/src/commonTest/kotlin/Fixture.kt",
        ):
            with self.subTest(path=path):
                self.assertFalse(gate.is_code_path(path))

    def test_submodule_pointer_is_code(self):
        self.assertTrue(
            gate.is_code_path(
                "external/webgpuviewer-houri",
                is_gitlink=True,
            ),
        )

    def test_submodule_path_without_gitlink_is_not_code_by_itself(self):
        self.assertFalse(gate.is_code_path("external/webgpuviewer-houri"))

    def test_leading_dot_slash_is_normalized(self):
        self.assertTrue(gate.is_code_path("./app/src/main/java/eu/kanade/Reader.kt"))

    def test_windows_separators_are_normalized(self):
        self.assertTrue(gate.is_code_path("app\\src\\main\\java\\eu\\kanade\\Reader.kt"))

    def test_hidden_directories_are_not_stripped(self):
        # A naive lstrip("./") would turn ".github/workflows/x.yml" into
        # "github/workflows/x.yml"; the CI tree must stay excluded.
        self.assertFalse(gate.is_code_path(".github/workflows/build_push.yml"))


class RawDiffParsingTest(unittest.TestCase):
    """Parsing `git diff --raw -z`."""

    def test_modification_is_parsed(self):
        raw = ":100644 100644 bcd1234 0123456 M\0app/src/main/java/eu/kanade/Reader.kt\0"
        entries = gate.parse_raw_diff(raw)
        self.assertEqual(len(entries), 1)
        self.assertEqual(entries[0].path, "app/src/main/java/eu/kanade/Reader.kt")
        self.assertEqual(entries[0].status, "M")
        self.assertFalse(entries[0].is_gitlink)

    def test_added_and_deleted_files_are_parsed(self):
        raw = (
            ":000000 100644 0000000 0123456 A\0app/New.kt\0"
            ":100644 000000 bcd1234 0000000 D\0app/Old.kt\0"
        )
        entries = gate.parse_raw_diff(raw)
        self.assertEqual([entry.path for entry in entries], ["app/New.kt", "app/Old.kt"])
        self.assertEqual([entry.status for entry in entries], ["A", "D"])

    def test_rename_keeps_the_new_path(self):
        raw = ":100644 100644 bcd1234 0123456 R100\0app/Old.kt\0app/New.kt\0"
        entries = gate.parse_raw_diff(raw)
        self.assertEqual(len(entries), 1)
        self.assertEqual(entries[0].path, "app/New.kt")
        self.assertEqual(entries[0].old_path, "app/Old.kt")
        self.assertEqual(entries[0].status, "R100")

    def test_rename_out_of_code_counts(self):
        raw = ":100644 100644 bcd1234 0123456 R100\0app/Reader.kt\0app/Reader.txt\0"
        entries = gate.parse_raw_diff(raw)
        self.assertEqual(len(entries), 1)
        self.assertTrue(
            any(gate.is_code_path(candidate) for candidate in entries[0].paths),
        )

    def test_rename_into_code_counts(self):
        raw = ":100644 100644 bcd1234 0123456 R100\0app/Reader.txt\0app/Reader.kt\0"
        entries = gate.parse_raw_diff(raw)
        self.assertTrue(
            any(gate.is_code_path(candidate) for candidate in entries[0].paths),
        )

    def test_gitlink_is_detected(self):
        raw = ":160000 160000 af7c599 b057edf M\0external/webgpuviewer-houri\0"
        entries = gate.parse_raw_diff(raw)
        self.assertEqual(len(entries), 1)
        self.assertTrue(entries[0].is_gitlink)

    def test_empty_diff_yields_no_entries(self):
        self.assertEqual(gate.parse_raw_diff(""), [])


class GitIntegrationTest(unittest.TestCase):
    """The gate against a real repository."""

    def setUp(self):
        self._tempdir = tempfile.TemporaryDirectory()
        self.repo = self._tempdir.name
        self.run_git("init", "--quiet")
        self.run_git("config", "user.email", "agent@example.com")
        self.run_git("config", "user.name", "Agent")

    def tearDown(self):
        self._tempdir.cleanup()

    def run_git(self, *args: str) -> str:
        completed = subprocess.run(
            ["git", *args],
            cwd=self.repo,
            capture_output=True,
            text=True,
            check=True,
        )
        return completed.stdout.strip()

    def write(self, path: str, content: str) -> None:
        full_path = os.path.join(self.repo, path)
        os.makedirs(os.path.dirname(full_path), exist_ok=True)
        with open(full_path, "w", encoding="utf-8") as handle:
            handle.write(content)

    def commit(self, message: str) -> str:
        self.run_git("add", "-A")
        self.run_git("commit", "--quiet", "--allow-empty", "-m", message)
        return self.run_git("rev-parse", "HEAD")

    def test_code_change_is_detected(self):
        base = self.commit("base")
        self.write("app/src/main/java/eu/kanade/Reader.kt", "class Reader\n")
        self.commit("feature")

        decision = gate.decide(base, "HEAD", cwd=self.repo)
        self.assertTrue(decision.has_code_changes)
        self.assertEqual(decision.code_files, ["app/src/main/java/eu/kanade/Reader.kt"])

    def test_documentation_only_change_is_not_code(self):
        base = self.commit("base")
        self.write("README.md", "docs\n")
        self.write("docs/superpowers/specs/design.md", "design\n")
        self.commit("docs")

        decision = gate.decide(base, "HEAD", cwd=self.repo)
        self.assertFalse(decision.has_code_changes)
        self.assertEqual(decision.code_files, [])
        self.assertEqual(len(decision.other_files), 2)

    def test_translation_only_change_is_not_code(self):
        base = self.commit("base")
        self.write("i18n/src/commonMain/moko-resources/de/strings.xml", "<resources/>\n")
        self.commit("l10n")

        decision = gate.decide(base, "HEAD", cwd=self.repo)
        self.assertFalse(decision.has_code_changes)

    def test_mixed_change_reports_both_groups(self):
        base = self.commit("base")
        self.write("app/src/main/java/eu/kanade/Reader.kt", "class Reader\n")
        self.write("README.md", "docs\n")
        self.commit("mixed")

        decision = gate.decide(base, "HEAD", cwd=self.repo)
        self.assertTrue(decision.has_code_changes)
        self.assertEqual(decision.code_files, ["app/src/main/java/eu/kanade/Reader.kt"])
        self.assertEqual(decision.other_files, ["README.md"])

    def test_renaming_code_out_of_a_code_extension_counts(self):
        base = self.commit("base")
        self.write("app/Reader.kt", "class Reader\n")
        self.commit("add code")
        base = self.run_git("rev-parse", "HEAD")

        self.run_git("mv", "app/Reader.kt", "app/Reader.txt")
        self.commit("rename out")

        decision = gate.decide(base, "HEAD", cwd=self.repo)
        self.assertTrue(decision.has_code_changes)
        self.assertEqual(decision.code_files, ["app/Reader.txt"])

    def test_renaming_a_document_into_a_code_extension_counts(self):
        base = self.commit("base")
        self.write("app/Reader.txt", "notes\n")
        self.commit("add document")
        base = self.run_git("rev-parse", "HEAD")

        self.run_git("mv", "app/Reader.txt", "app/Reader.kt")
        self.commit("rename in")

        decision = gate.decide(base, "HEAD", cwd=self.repo)
        self.assertTrue(decision.has_code_changes)
        self.assertEqual(decision.code_files, ["app/Reader.kt"])

    def test_submodule_pointer_change_is_code(self):
        self.commit("base")

        # A local repository stands in for the native dependency, so the test
        # never needs the network.
        origin = os.path.join(self.repo, "origin")
        os.makedirs(origin)
        for args in (
            ["init", "--quiet"],
            ["config", "user.email", "agent@example.com"],
            ["config", "user.name", "Agent"],
        ):
            subprocess.run(["git", *args], cwd=origin, capture_output=True, check=True)
        with open(os.path.join(origin, "file.txt"), "w", encoding="utf-8") as handle:
            handle.write("content\n")
        subprocess.run(["git", "add", "-A"], cwd=origin, capture_output=True, check=True)
        subprocess.run(
            ["git", "-c", "user.email=agent@example.com", "-c", "user.name=Agent",
             "commit", "--quiet", "-m", "inner"],
            cwd=origin,
            capture_output=True,
            check=True,
        )

        self.run_git(
            "-c",
            "protocol.file.allow=always",
            "submodule",
            "--quiet",
            "add",
            origin,
            "external/sub",
        )
        self.commit("add submodule")
        base = self.run_git("rev-parse", "HEAD")

        # Move the pointer without touching the submodule's own history.
        inner = os.path.join(self.repo, "external", "sub")
        self.write("external/sub/file.txt", "content\nand more\n")
        subprocess.run(
            ["git", "add", "file.txt"],
            cwd=inner,
            capture_output=True,
            text=True,
            check=True,
        )
        subprocess.run(
            ["git", "-c", "user.email=agent@example.com", "-c", "user.name=Agent",
             "commit", "--quiet", "-m", "inner"],
            cwd=inner,
            capture_output=True,
            text=True,
            check=True,
        )
        self.run_git("add", "external/sub")
        self.run_git("commit", "--quiet", "-m", "bump submodule")

        decision = gate.decide(base, "HEAD", cwd=self.repo)
        self.assertTrue(decision.has_code_changes)
        self.assertEqual(decision.code_files, ["external/sub"])

    def test_missing_baseline_publishes(self):
        self.commit("base")
        decision = gate.decide("", "HEAD", cwd=self.repo)
        self.assertTrue(decision.has_code_changes)
        self.assertIn("no previous beta", decision.reason)

    def test_unknown_baseline_publishes(self):
        self.commit("base")
        decision = gate.decide("0" * 40, "HEAD", cwd=self.repo)
        self.assertTrue(decision.has_code_changes)
        self.assertIn("publishing to stay safe", decision.reason)


class CommandLineTest(unittest.TestCase):
    """The command line entry point."""

    def setUp(self):
        self._tempdir = tempfile.TemporaryDirectory()
        self.repo = self._tempdir.name
        for args in (
            ["init", "--quiet"],
            ["config", "user.email", "agent@example.com"],
            ["config", "user.name", "Agent"],
        ):
            subprocess.run(["git", *args], cwd=self.repo, capture_output=True, check=True)

    def tearDown(self):
        self._tempdir.cleanup()

    def run_git(self, *args: str) -> str:
        completed = subprocess.run(
            ["git", *args],
            cwd=self.repo,
            capture_output=True,
            text=True,
            check=True,
        )
        return completed.stdout.strip()

    def commit_file(self, path: str, content: str, message: str) -> str:
        full_path = os.path.join(self.repo, path)
        os.makedirs(os.path.dirname(full_path), exist_ok=True)
        with open(full_path, "w", encoding="utf-8") as handle:
            handle.write(content)
        self.run_git("add", "-A")
        self.run_git("commit", "--quiet", "-m", message)
        return self.run_git("rev-parse", "HEAD")

    def test_github_output_reports_code_changes(self):
        base = self.commit_file("app/Reader.kt", "class Reader\n", "base")
        self.commit_file("app/Reader.kt", "class Reader2\n", "feature")

        output_path = os.path.join(self.repo, "github_output")
        exit_code = gate.main(
            [
                "--base",
                base,
                "--head",
                "HEAD",
                "--cwd",
                self.repo,
                "--github-output",
                output_path,
            ],
        )

        self.assertEqual(exit_code, 0)
        with open(output_path, encoding="utf-8") as handle:
            output = handle.read()
        self.assertIn("HAS_CODE_CHANGES=true", output)
        self.assertIn("CODE_CHANGE_COUNT=1", output)
        self.assertIn("app/Reader.kt", output)

    def test_github_output_reports_no_code_changes(self):
        base = self.commit_file("README.md", "base\n", "base")
        self.commit_file("README.md", "more\n", "docs")

        output_path = os.path.join(self.repo, "github_output")
        gate.main(
            [
                "--base",
                base,
                "--head",
                "HEAD",
                "--cwd",
                self.repo,
                "--github-output",
                output_path,
            ],
        )

        with open(output_path, encoding="utf-8") as handle:
            output = handle.read()
        self.assertIn("HAS_CODE_CHANGES=false", output)
        self.assertIn("CODE_CHANGE_COUNT=0", output)

    def test_no_baseline_reports_code_changes(self):
        output_path = os.path.join(self.repo, "github_output")
        gate.main(["--base", "", "--cwd", self.repo, "--github-output", output_path])

        with open(output_path, encoding="utf-8") as handle:
            output = handle.read()
        self.assertIn("HAS_CODE_CHANGES=true", output)


if __name__ == "__main__":
    unittest.main()
