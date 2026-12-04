#!/usr/bin/env python3
"""Offline regression tests for sync.py; all repositories and files are temporary fixtures."""
from __future__ import annotations

import importlib.util
import io
import json
import subprocess
import tempfile
import unittest
from contextlib import redirect_stderr
from pathlib import Path
from unittest import mock

SPEC = importlib.util.spec_from_file_location("webgpu_sync", Path(__file__).with_name("sync.py"))
assert SPEC is not None and SPEC.loader is not None
sync = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(sync)


class SyncTest(unittest.TestCase):
    def setUp(self) -> None:
        self.temp = tempfile.TemporaryDirectory(prefix="webgpu-sync-test-")
        self.root = Path(self.temp.name)
        self.renderer = self.root / "renderer"
        self.renderer.mkdir()
        self.app_file = self.root / "app.kt"
        self.renderer_file = self.renderer / "renderer.kt"
        self.support_file = self.root / "support.kt"
        self.extension_file = self.renderer / "extension.kt"
        self.support_file.write_text("support\n")
        self.extension_file.write_text("extension\n")
        self.strings_file = self.root / "i18n" / "base" / "strings.xml"
        self.strings_file.parent.mkdir(parents=True, exist_ok=True)
        self.strings_file.write_text(
            '<resources>\n'
            '    <string name="shared">Shared</string>\n'
            '    <string name="local_only">Local only</string>\n'
            "</resources>\n",
            encoding="utf-8",
        )
        self.manifest = self.root / "manifest.json"
        self.old_root = sync.ROOT
        self.old_manifest = sync.MANIFEST
        sync.ROOT = self.root
        sync.MANIFEST = self.manifest

    def tearDown(self) -> None:
        sync.ROOT = self.old_root
        sync.MANIFEST = self.old_manifest
        self.temp.cleanup()

    def data(self, app: bytes, renderer: bytes) -> dict:
        app_base = b"upstream app\n"
        renderer_base = b"upstream renderer\n"
        self.app_file.write_bytes(app)
        self.renderer_file.write_bytes(renderer)
        return {
            "schemaVersion": 3,
            "mihon": {
                "revision": "old-app",
                "files": [{
                    "upstream": "upstream-app.kt",
                    "local": "app.kt",
                    "baseSha256": sync.sha256(app_base),
                    "overlaySha256": sync.sha256(app),
                }],
                "supportFiles": ["support.kt"],
            },
            "i18n": {
                "revision": "old-app",
                "upstreamFile": "i18n/base/strings.xml",
                "localFile": "i18n/base/strings.xml",
                "names": ["extra_upstream", "shared"],
                "absentFromFork": {"extra_upstream": "pruned feature"},
            },
            "renderer": {
                "directory": "renderer",
                "revision": "old-renderer",
                "tag": "60",
                "files": [{
                    "upstream": "upstream-renderer.kt",
                    "local": "renderer.kt",
                    "baseSha256": sync.sha256(renderer_base),
                    "overlaySha256": sync.sha256(renderer),
                }],
                "extensionFiles": ["extension.kt"],
            },
        }

    def i18n_failures(self, data: dict, mihon_repo: Path | None = None) -> list[str]:
        failures: list[str] = []
        sync.check_i18n(data, failures, mihon_repo)
        return failures

    def write_strings(self, *names: str) -> None:
        body = "\n".join(f'    <string name="{name}">{name}</string>' for name in names)
        self.strings_file.write_text(f"<resources>\n{body}\n</resources>\n", encoding="utf-8")

    def write_manifest(self, data: dict) -> None:
        self.manifest.write_text(json.dumps(data))

    def test_verify_accepts_reviewed_overlay_and_detects_drift(self) -> None:
        data = self.data(
            b"upstream app\n// hook\n",
            b"upstream renderer\n// KMK -->\n// hook\n// KMK <--\n",
        )

        def fake_git(repo: Path, *args: str) -> str:
            if args[:2] == ("rev-parse", "60^{commit}"):
                return "old-renderer"
            if args[:2] in (("diff", "--name-only"), ("ls-files", "--others")):
                return ""
            raise AssertionError(args)

        def fake_bytes(repo: Path, revision: str, path: str) -> bytes:
            if path == "upstream-renderer.kt":
                return b"upstream renderer\n"
            raise AssertionError((revision, path))

        with mock.patch.object(sync, "git", side_effect=fake_git), \
                mock.patch.object(sync, "git_bytes", side_effect=fake_bytes), \
                mock.patch.object(sync.subprocess, "run", return_value=subprocess.CompletedProcess([], 0)):
            self.assertEqual(sync.verify(data), 0)
            self.app_file.write_text("unreviewed\n")
            self.assertEqual(sync.verify(data), 1)
            self.app_file.write_text("upstream app\n<<<<<<< HEAD\n")
            self.assertEqual(sync.verify(data), 1)

    def test_verify_rejects_undeclared_renderer_delta_then_accepts_declaration(self) -> None:
        data = self.data(
            b"upstream app\n// hook\n",
            b"upstream renderer\n// KMK -->\n// hook\n// KMK <--\n",
        )

        def fake_git(repo: Path, *args: str) -> str:
            if args[:2] == ("rev-parse", "60^{commit}"):
                return "old-renderer"
            if args[:2] == ("diff", "--name-only"):
                return "renderer.kt\nextension.kt"
            if args[:2] == ("ls-files", "--others"):
                return "undeclared.kt"
            raise AssertionError(args)

        def fake_bytes(repo: Path, revision: str, path: str) -> bytes:
            if path == "upstream-renderer.kt":
                return b"upstream renderer\n"
            raise AssertionError((revision, path))

        with mock.patch.object(sync, "git", side_effect=fake_git), \
                mock.patch.object(sync, "git_bytes", side_effect=fake_bytes), \
                mock.patch.object(sync.subprocess, "run", return_value=subprocess.CompletedProcess([], 0)):
            errors = io.StringIO()
            with redirect_stderr(errors):
                self.assertEqual(sync.verify(data), 1)
            self.assertIn("undeclared renderer delta in renderer/undeclared.kt", errors.getvalue())
            self.assertIn("renderer.files", errors.getvalue())
            self.assertIn("renderer.extensionFiles", errors.getvalue())

            (self.renderer / "undeclared.kt").write_text("fork-only\n")
            data["renderer"]["extensionFiles"].append("undeclared.kt")
            self.assertEqual(sync.verify(data), 0)

    def test_hook_boundary_rejects_unmarked_additions_and_accepts_reviewed_hooks(self) -> None:
        canonical = b"first\nbase\nlast\n"
        reviewed = b"first\n// KMK --> decode hook\nhook()\n// KMK <--\nbase\nlast\n"
        failures: list[str] = []
        sync.check_hook_boundary(canonical, reviewed, "Viewer.kt", failures)
        self.assertEqual(failures, [])
        kdoc_canonical = b"first\n/**\n * documentation\n */\nbase\nlast\n"
        kdoc_open = b"first\n/**\n * documentation\n * KMK --> renderer hook\n */\nhook()\n// KMK <--\nbase\nlast\n"
        sync.check_hook_boundary(kdoc_canonical, kdoc_open, "Renderer.kt", failures)
        self.assertEqual(failures, [])
        unmarked = b"first\nhook()\nbase\nlast\n"
        sync.check_hook_boundary(canonical, unmarked, "Viewer.kt", failures)
        self.assertEqual(len(failures), 1)
        self.assertIn("non-island", failures[0])
        sync.check_hook_boundary(canonical, b"// KMK -->\nfirst\nbase\nlast\n", "Viewer.kt", failures)
        self.assertTrue(any("unbalanced" in failure for failure in failures))

    def test_i18n_accepts_a_recorded_boundary(self) -> None:
        data = self.data(b"upstream app\n", b"upstream renderer\n")
        failures: list[str] = []
        summary = sync.check_i18n(data, failures)
        self.assertEqual(failures, [])
        self.assertEqual(
            summary,
            "2 upstream shared strings (1 recorded boundary, 1 fork-only), 2 declared",
        )

    def test_i18n_fails_on_an_undeclared_upstream_string(self) -> None:
        data = self.data(b"upstream app\n", b"upstream renderer\n")
        self.write_strings("local_only")
        failures = self.i18n_failures(data)
        self.assertTrue(
            any("not declared by this fork: shared" in failure for failure in failures),
            failures,
        )

    def test_i18n_fails_on_a_stale_boundary(self) -> None:
        data = self.data(b"upstream app\n", b"upstream renderer\n")
        self.write_strings("shared", "local_only", "extra_upstream")
        failures = self.i18n_failures(data)
        self.assertTrue(
            any("stale i18n boundary" in failure and "extra_upstream" in failure for failure in failures),
            failures,
        )

    def test_i18n_fails_when_a_boundary_has_no_reason(self) -> None:
        data = self.data(b"upstream app\n", b"upstream renderer\n")
        del data["i18n"]["absentFromFork"]["extra_upstream"]
        failures = self.i18n_failures(data)
        self.assertTrue(
            any("not declared by this fork: extra_upstream" in failure for failure in failures),
            failures,
        )
        data["i18n"]["absentFromFork"]["extra_upstream"] = "   "
        failures = self.i18n_failures(data)
        self.assertTrue(any("has no reason" in failure for failure in failures), failures)

    def test_i18n_fails_on_a_boundary_naming_a_dropped_upstream_string(self) -> None:
        data = self.data(b"upstream app\n", b"upstream renderer\n")
        data["i18n"]["names"] = ["shared"]
        failures = self.i18n_failures(data)
        self.assertTrue(
            any("no longer exists" in failure and "extra_upstream" in failure for failure in failures),
            failures,
        )

    def test_i18n_fails_on_duplicate_and_colliding_declarations(self) -> None:
        data = self.data(b"upstream app\n", b"upstream renderer\n")
        self.strings_file.write_text(
            '<resources>\n'
            '    <string name="shared">Shared</string>\n'
            '    <string name="shared">Declared twice</string>\n'
            '    <string name="local_only">Local only</string>\n'
            "</resources>\n",
            encoding="utf-8",
        )
        failures = self.i18n_failures(data)
        self.assertTrue(any("more than once" in failure for failure in failures), failures)

        # A dotted name and its underscore form would generate one Kotlin property.
        self.write_strings("shared", "local_only", "chapter.hash", "chapter_hash")
        failures = self.i18n_failures(data)
        self.assertTrue(any("single property" in failure for failure in failures), failures)

    def test_i18n_fails_when_the_snapshot_revision_is_stale(self) -> None:
        data = self.data(b"upstream app\n", b"upstream renderer\n")
        data["i18n"]["revision"] = "older"
        failures = self.i18n_failures(data)
        self.assertTrue(any("i18n snapshot is for" in failure for failure in failures), failures)

    def test_i18n_fails_when_the_snapshot_drifts_from_the_pinned_file(self) -> None:
        data = self.data(b"upstream app\n", b"upstream renderer\n")

        def fake_bytes(repo: Path, revision: str, path: str) -> bytes:
            self.assertEqual((revision, path), ("old-app", "i18n/base/strings.xml"))
            return (
                b'<resources><string name="shared">S</string>'
                b'<string name="brand_new">B</string></resources>\n'
            )

        with mock.patch.object(sync, "git_bytes", side_effect=fake_bytes):
            failures = self.i18n_failures(data, mihon_repo=self.root)
        self.assertTrue(
            any("does not match the pinned Mihon file" in failure for failure in failures),
            failures,
        )

    def test_i18n_fails_without_an_i18n_layer(self) -> None:
        data = self.data(b"upstream app\n", b"upstream renderer\n")
        del data["i18n"]
        self.assertTrue(any('no "i18n" layer' in failure for failure in self.i18n_failures(data)))

    def test_i18n_snapshot_records_new_names_and_prunes_stale_reasons(self) -> None:
        data = self.data(b"upstream app\n", b"upstream renderer\n")

        def fake_bytes(repo: Path, revision: str, path: str) -> bytes:
            # upstream drops extra_upstream and adds brand_new, which this fork does not declare.
            return (
                b'<resources><string name="shared">S</string>'
                b'<string name="brand_new">B</string></resources>\n'
            )

        with mock.patch.object(sync, "git_bytes", side_effect=fake_bytes):
            status = sync.i18n_snapshot(data, self.root, write=True)
        self.assertEqual(status, 1)
        self.assertEqual(data["i18n"]["revision"], "old-app")
        self.assertEqual(data["i18n"]["names"], ["brand_new", "shared"])
        self.assertEqual(data["i18n"]["absentFromFork"], {})
        saved = json.loads(self.manifest.read_text())
        self.assertEqual(saved["i18n"]["names"], ["brand_new", "shared"])

    def test_i18n_snapshot_prunes_a_reason_the_fork_now_satisfies(self) -> None:
        data = self.data(b"upstream app\n", b"upstream renderer\n")
        self.write_strings("shared", "local_only", "extra_upstream")

        def fake_bytes(repo: Path, revision: str, path: str) -> bytes:
            return (
                b'<resources><string name="shared">S</string>'
                b'<string name="extra_upstream">E</string></resources>\n'
            )

        with mock.patch.object(sync, "git_bytes", side_effect=fake_bytes):
            status = sync.i18n_snapshot(data, self.root, write=True)
        self.assertEqual(status, 0)
        self.assertEqual(data["i18n"]["names"], ["extra_upstream", "shared"])
        self.assertEqual(data["i18n"]["absentFromFork"], {})

    def test_i18n_snapshot_dry_run_changes_nothing(self) -> None:
        data = self.data(b"upstream app\n", b"upstream renderer\n")
        before = json.dumps(data, sort_keys=True)
        with mock.patch.object(
            sync, "git_bytes", return_value=b'<resources><string name="shared">S</string></resources>\n',
        ):
            status = sync.i18n_snapshot(data, self.root, write=False)
        self.assertEqual(status, 1)
        self.assertEqual(json.dumps(data, sort_keys=True), before)
        self.assertFalse(self.manifest.exists())

    def test_verify_reports_i18n_failures(self) -> None:
        data = self.data(
            b"upstream app\n// hook\n",
            b"upstream renderer\n// KMK -->\n// hook\n// KMK <--\n",
        )

        def fake_git(repo: Path, *args: str) -> str:
            if args[:2] == ("rev-parse", "60^{commit}"):
                return "old-renderer"
            if args[:2] in (("diff", "--name-only"), ("ls-files", "--others")):
                return ""
            raise AssertionError(args)

        def fake_bytes(repo: Path, revision: str, path: str) -> bytes:
            if path == "upstream-renderer.kt":
                return b"upstream renderer\n"
            raise AssertionError((revision, path))

        patches = (
            mock.patch.object(sync, "git", side_effect=fake_git),
            mock.patch.object(sync, "git_bytes", side_effect=fake_bytes),
            mock.patch.object(sync.subprocess, "run", return_value=subprocess.CompletedProcess([], 0)),
        )
        with patches[0], patches[1], patches[2]:
            self.assertEqual(sync.verify(data), 0)
            # An upstream string the port dropped, with nothing recording why, fails verify.
            self.write_strings("local_only")
            self.assertEqual(sync.verify(data), 1)

    def test_refresh_dry_run_then_write_and_conflict_refusal(self) -> None:
        data = self.data(b"old\n", b"renderer\n")
        self.write_manifest(data)
        self.app_file.write_text("reviewed replacement\n")
        self.assertEqual(sync.refresh(data, write=False), 0)
        self.assertNotEqual(data["mihon"]["files"][0]["overlaySha256"], sync.sha256(self.app_file.read_bytes()))
        self.assertEqual(sync.refresh(data, write=True), 0)
        self.assertEqual(data["mihon"]["files"][0]["overlaySha256"], sync.sha256(self.app_file.read_bytes()))
        saved = json.loads(self.manifest.read_text())
        self.assertEqual(saved["mihon"]["files"][0]["overlaySha256"], data["mihon"]["files"][0]["overlaySha256"])
        self.app_file.write_text("<<<<<<< HEAD\nconflict\n")
        self.assertEqual(sync.refresh(data, write=True), 1)

    def section(self, local_root: Path, base: bytes, local: bytes) -> tuple[dict, Path]:
        local_root.mkdir(parents=True, exist_ok=True)
        path = local_root / "managed.kt"
        path.write_bytes(local)
        return {
            "revision": "old",
            "files": [{
                "upstream": "Managed.kt",
                "local": "managed.kt",
                "baseSha256": sync.sha256(base),
                "overlaySha256": sync.sha256(local),
            }],
        }, path

    def merge_inputs(self, base: bytes, new: bytes):
        def fake_bytes(repo: Path, revision: str, path: str) -> bytes:
            return {"old": base, "new": new}[revision]
        return mock.patch.object(sync, "git_bytes", side_effect=fake_bytes), \
            mock.patch.object(sync, "resolve_revision", return_value="new")

    def test_three_way_merge_preserves_hook_and_is_atomic(self) -> None:
        base = b"first\nbase\nlast\n"
        local = b"first\nbase\n// KMK hook\nlast\n"
        new = b"first upstream\nbase\nlast\n"
        local_root = self.root / "local"
        section, path = self.section(local_root, base, local)
        patches = self.merge_inputs(base, new)
        with patches[0], patches[1]:
            changed, conflicts, _ = sync.merge_entries("mihon", section, self.root, "new", local_root, write=False)
            self.assertEqual(changed, ["managed.kt"])
            self.assertEqual(conflicts, [])
            self.assertEqual(path.read_bytes(), local)
            sync.merge_entries("mihon", section, self.root, "new", local_root, write=True)
        merged = path.read_text()
        self.assertIn("upstream", merged)
        self.assertIn("// KMK hook", merged)
        self.assertEqual(section["revision"], "new")

        # A later unreviewed file prevents even an earlier valid merge from being written.
        first = dict(section["files"][0])
        first["local"] = "first.kt"
        first["upstream"] = "First.kt"
        second = dict(first)
        second["local"] = "second.kt"
        second["upstream"] = "Second.kt"
        atomic_root = self.root / "atomic"
        atomic_root.mkdir()
        (atomic_root / "first.kt").write_bytes(local)
        (atomic_root / "second.kt").write_bytes(b"unreviewed\n")
        atomic = {
            "revision": "old",
            "files": [first, second],
        }
        before = (atomic_root / "first.kt").read_bytes()
        with patches[0], patches[1]:
            with self.assertRaises(RuntimeError):
                sync.merge_entries("mihon", atomic, self.root, "new", atomic_root, write=True)
        self.assertEqual((atomic_root / "first.kt").read_bytes(), before)

    def test_conflicts_are_written_but_not_blessed(self) -> None:
        base = b"first\nbase\nlast\n"
        local = b"first\nlocal\nlast\n"
        new = b"first\nupstream\nlast\n"
        local_root = self.root / "conflict"
        section, path = self.section(local_root, base, local)
        patches = self.merge_inputs(base, new)
        with patches[0], patches[1]:
            _, conflicts, _ = sync.merge_entries("renderer", section, self.root, "new", local_root, write=True)
        self.assertEqual(len(conflicts), 1)
        self.assertTrue(sync.has_conflict_markers(path.read_bytes()))
        self.assertEqual(section["revision"], "old")
        self.assertEqual(section["files"][0]["baseSha256"], sync.sha256(base))

    def test_merge_updates_both_layers_and_renderer_tag_independently(self) -> None:
        data = self.data(b"upstream app\n", b"upstream renderer\n")
        # Replace the simple fixtures with mergeable, non-conflicting overlays.
        app_base = b"app first\napp base\napp last\n"
        app_local = b"app first\napp base\n// app hook\napp last\n"
        app_new = b"app upstream\napp base\napp last\n"
        renderer_base = b"renderer first\nrenderer base\nrenderer last\n"
        renderer_local = b"renderer first\nrenderer base\n// renderer hook\nrenderer last\n"
        renderer_new = b"renderer upstream\nrenderer base\nrenderer last\n"
        data = self.data(app_local, renderer_local)
        data["mihon"]["files"][0]["baseSha256"] = sync.sha256(app_base)
        data["renderer"]["files"][0]["baseSha256"] = sync.sha256(renderer_base)

        def fake_resolve(repo: Path, revision: str) -> str:
            return revision

        def fake_bytes(repo: Path, revision: str, path: str) -> bytes:
            if path == "upstream-app.kt":
                return {"old-app": app_base, "new-app": app_new}[revision]
            if path == "i18n/base/strings.xml":
                return b'<resources><string name="shared">Shared</string></resources>\n'
            return {"old-renderer": renderer_base, "new-renderer": renderer_new}[revision]

        self.write_manifest(data)
        with mock.patch.object(sync, "resolve_revision", side_effect=fake_resolve), \
                mock.patch.object(sync, "git_bytes", side_effect=fake_bytes):
            result = sync.merge(
                data, self.root, "new-app", self.root, "new-renderer", "61", write=True,
            )
        self.assertEqual(result, 0)
        self.assertEqual(data["mihon"]["revision"], "new-app")
        self.assertEqual(data["renderer"]["revision"], "new-renderer")
        self.assertEqual(data["renderer"]["tag"], "61")
        self.assertIn("// app hook", self.app_file.read_text())
        self.assertIn("// renderer hook", self.renderer_file.read_text())
        # The shared i18n snapshot moves with the Mihon pin instead of being left stale.
        self.assertEqual(data["i18n"]["revision"], "new-app")
        self.assertEqual(data["i18n"]["names"], ["shared"])
        self.assertEqual(data["i18n"]["absentFromFork"], {})
        saved = json.loads(self.manifest.read_text())
        self.assertEqual(saved["renderer"]["tag"], "61")
        self.assertEqual(saved["i18n"]["revision"], "new-app")


if __name__ == "__main__":
    unittest.main(verbosity=2)
