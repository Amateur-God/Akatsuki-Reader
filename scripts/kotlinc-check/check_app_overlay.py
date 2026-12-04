#!/usr/bin/env python3
"""Strict project-local import and dependency-closure check for the WebGPU app overlay.

Unlike check.sh, this never suppresses an unresolved project import. Unlike check_imports.py,
which asks whether a used project type was imported, this asks whether every project-local import
actually names a declaration/package in the current source tree. Imported project files are then
scanned recursively, so a missing helper several layers below the viewer is still a hard failure.

This is deliberately not an Android compiler: it does not resolve unimported same-package names,
member signatures, overloads, visibility, external artifacts, or generated declarations beyond the
explicit generated-symbol allowlist below. A real Gradle build remains authoritative.

It does resolve one generated namespace all the way down, because that one is cheap to get wrong and
expensive to discover: every `MR.strings.<name>` reference is checked against the declarations in the
shared `i18n/.../base/strings.xml`. moko-resources reaches a dotted declaration through an
underscored property, so both sides are compared under that rule. `KMR`/`SYMR` are fork-only
namespaces with no upstream pin and are deliberately not checked here.

Usage: scripts/kotlinc-check/check_app_overlay.py [--self-test]
"""
from __future__ import annotations

import json
import re
import sys
from collections import defaultdict
from dataclasses import dataclass, field
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
MANIFEST = ROOT / "scripts/webgpu-upstream/manifest.json"
I18N_BASE = ROOT / "i18n/src/commonMain/moko-resources/base/strings.xml"
APP = ROOT / "app/src/main/java"

SOURCE_ROOTS = (
    "app/src",
    "core",
    "core-metadata",
    "data",
    "domain",
    "flagkit",
    "llamatik-native/src",
    "mtl-spine/src",
    "presentation-core",
    "presentation-widget",
    "source-api",
    "source-local",
    "telemetry",
    "upscale/src",
    "yakuyomi-engine/src",
    "yakuyomi-stub/src",
    "external/webgpuviewer-houri/library/src",
    "external/yakuyomi-engine/engine/src",
)

PROJECT_PREFIXES = (
    "ca.mpreg.webgpuviewer.",
    "com.llamatik.",
    "eu.kanade.",
    "exh.",
    "li.joye.yakuyomi.",
    "mihon.",
    "mtl.",
    "tachiyomi.",
    "upscale.",
)

# These are produced by Android, moko-resources, SQLDelight or Metro during a real build. Keep this
# list narrow: an absent ordinary source import must never be hidden behind a package-wide waiver.
GENERATED_PREFIXES = (
    "ca.mpreg.webgpuviewer.BuildConfig",
    "eu.kanade.tachiyomi.BuildConfig",
    "eu.kanade.tachiyomi.R",
    "eu.kanade.tachiyomi.databinding.",
    "mihon.app.di.MetroAppGraph",
    "tachiyomi.data.Chapter",
    "tachiyomi.data.Database",
    "tachiyomi.i18n.MR",
    "tachiyomi.i18n.kmk.KMR",
    "tachiyomi.i18n.sy.SYMR",
)

INTEGRATION_SEEDS = (
    "eu/kanade/presentation/reader/settings/ReadingModePage.kt",
    "eu/kanade/tachiyomi/data/cache/ChapterCache.kt",
    "eu/kanade/tachiyomi/data/cache/ChapterCacheRetention.kt",
    "eu/kanade/tachiyomi/data/download/DownloadManager.kt",
    "eu/kanade/tachiyomi/ui/reader/ReaderActivity.kt",
    "eu/kanade/tachiyomi/ui/reader/ReaderViewModel.kt",
    "eu/kanade/tachiyomi/ui/reader/loader/HttpPageLoader.kt",
    "eu/kanade/tachiyomi/ui/reader/loader/PageLoader.kt",
    "eu/kanade/tachiyomi/ui/reader/loader/SourceRequeryPolicy.kt",
    "eu/kanade/tachiyomi/ui/reader/model/DownloadStream.kt",
    "eu/kanade/tachiyomi/ui/reader/model/ReaderChapter.kt",
    "eu/kanade/tachiyomi/ui/reader/model/ReaderPage.kt",
    "eu/kanade/tachiyomi/ui/reader/setting/ReaderPreferences.kt",
    "eu/kanade/tachiyomi/ui/reader/setting/ReaderSettingsViewModel.kt",
    "eu/kanade/tachiyomi/ui/reader/viewer/Viewer.kt",
    "eu/kanade/tachiyomi/ui/reader/viewer/ViewerRegistry.kt",
    "eu/kanade/tachiyomi/util/system/ContextExtensions.kt",
)

IMPORT_RE = re.compile(r"^\s*import\s+([A-Za-z_][\w.]*(?:\.\*)?)(?:\s+as\s+\w+)?\s*$")
PACKAGE_RE = re.compile(r"^\s*package\s+([A-Za-z_][\w.]*)", re.MULTILINE)
STRING_NAME_RE = re.compile(r'<string\s+name="([^"]+)"')
MR_REF_RE = re.compile(r"(?<![A-Za-z0-9_])MR\.strings\.([A-Za-z_]\w*)")
TYPE_RE = re.compile(
    r"\b(?:class|interface|object|typealias)\s+`?([A-Za-z_]\w*)`?",
)
PROPERTY_RE = re.compile(r"\b(?:val|var)\s+(?:<[^>]*>\s*)?([^:=\s]+)")


@dataclass(frozen=True)
class ImportRef:
    path: Path
    line: int
    name: str


def find_mr_refs(text: str) -> list[tuple[int, str]]:
    """Every `MR.strings.<name>` reference in a source file, as (line, name) pairs."""
    return [
        (number, match.group(1))
        for number, line in enumerate(text.splitlines(), 1)
        for match in MR_REF_RE.finditer(line)
    ]


@dataclass
class SourceIndex:
    packages: dict[str, set[Path]]
    declarations: dict[str, set[Path]]
    imports: dict[Path, list[ImportRef]]
    # Collected during build() so the i18n check reuses the read it already pays for.
    mr_refs: dict[Path, list[tuple[int, str]]] = field(default_factory=dict)

    @classmethod
    def build(cls, roots: tuple[str, ...] = SOURCE_ROOTS) -> "SourceIndex":
        packages: dict[str, set[Path]] = defaultdict(set)
        declarations: dict[str, set[Path]] = defaultdict(set)
        imports: dict[Path, list[ImportRef]] = {}
        mr_refs: dict[Path, list[tuple[int, str]]] = {}
        for source_root in roots:
            base = ROOT / source_root
            if not base.is_dir():
                continue
            for path in base.rglob("*"):
                if path.suffix not in (".kt", ".java") or "build" in path.parts:
                    continue
                if any(part in ("test", "androidTest", "benchmark") for part in path.parts):
                    continue
                try:
                    text = path.read_text(encoding="utf-8")
                except (OSError, UnicodeDecodeError):
                    continue
                if "MR.strings." in text:
                    mr_refs[path] = find_mr_refs(text)
                package_match = PACKAGE_RE.search(text)
                if not package_match:
                    continue
                package = package_match.group(1)
                packages[package].add(path)
                parse_imports(path, text, imports)
                if path.suffix == ".kt":
                    for name in top_level_declarations(text):
                        declarations[f"{package}.{name}"].add(path)
                else:
                    for match in re.finditer(
                        r"\b(?:class|interface|enum)\s+([A-Za-z_]\w*)", code_only(text),
                    ):
                        declarations[f"{package}.{match.group(1)}"].add(path)
        return cls(dict(packages), dict(declarations), imports, mr_refs)

    def generated(self, name: str) -> bool:
        if any(
            name == prefix or name.startswith(prefix if prefix.endswith(".") else prefix + ".")
            for prefix in GENERATED_PREFIXES
        ):
            return True
        # SQLDelight generates one *Queries type per .sq file, plus generated table row types.
        return name.startswith("tachiyomi.data.") and name.rsplit(".", 1)[-1].endswith("Queries")

    def resolve(self, name: str) -> set[Path] | None:
        """Return owner sources, an empty set for a package-only match, or None when unresolved."""
        if name in self.declarations:
            return self.declarations[name]
        if name.endswith(".*"):
            package = name[:-2]
            if package in self.packages:
                return self.packages[package]
            owners = {
                owner
                for declaration, sources in self.declarations.items()
                if declaration == package or declaration.startswith(package + ".")
                for owner in sources
            }
            return owners or None
        if name in self.packages:
            return set()
        # Nested classes and imported members resolve through their declared top-level owner. This
        # intentionally checks owner existence, not the member signature (see module docstring).
        parts = name.split(".")
        for end in range(len(parts) - 1, 1, -1):
            owner = ".".join(parts[:end])
            if owner in self.declarations:
                return self.declarations[owner]
        return None


def code_only(text: str) -> str:
    """Blank Kotlin comments/literals without mistaking URL strings or nested KDoc for code."""
    out: list[str] = []
    index = 0
    length = len(text)
    state = "code"
    block_depth = 0
    escaped = False
    while index < length:
        char = text[index]
        pair = text[index:index + 2]
        triple = text[index:index + 3]
        if state == "line":
            if char == "\n":
                out.append(char)
                state = "code"
            index += 1
            continue
        if state == "block":
            if pair == "/*":
                block_depth += 1
                index += 2
            elif pair == "*/":
                block_depth -= 1
                index += 2
                if block_depth == 0:
                    state = "code"
            else:
                if char == "\n":
                    out.append(char)
                index += 1
            continue
        if state in ("string", "char"):
            quote = '"' if state == "string" else "'"
            if char == "\n":
                out.append(char)
            if escaped:
                escaped = False
            elif char == "\\":
                escaped = True
            elif char == quote:
                out.append(quote)
                state = "code"
            index += 1
            continue
        if state == "triple":
            if triple == '\"\"\"':
                out.append('\"\"\"')
                index += 3
                state = "code"
            else:
                if char == "\n":
                    out.append(char)
                index += 1
            continue

        if pair == "//":
            state = "line"
            index += 2
        elif pair == "/*":
            state = "block"
            block_depth = 1
            index += 2
        elif triple == '\"\"\"':
            out.append('\"\"\"')
            state = "triple"
            escaped = False
            index += 3
        elif char == '"':
            out.append(char)
            state = "string"
            escaped = False
            index += 1
        elif char == "'":
            out.append(char)
            state = "char"
            escaped = False
            index += 1
        else:
            out.append(char)
            index += 1
    return "".join(out)


def parse_imports(path: Path, text: str, output: dict[Path, list[ImportRef]]) -> None:
    refs = []
    for number, line in enumerate(text.splitlines(), 1):
        match = IMPORT_RE.match(line)
        if match:
            refs.append(ImportRef(path, number, match.group(1)))
    output[path] = refs


def function_declaration_name(line: str) -> str | None:
    match = re.search(r"\bfun\b", line)
    if not match or "(" not in line[match.end():]:
        return None
    # The final token before '(' is the receiver-qualified function name. Taking it from the right
    # handles nested generic bounds and receivers such as <reified T : Enum<T>> and Animatable<Dp, *>.
    token = line[match.end():].split("(", 1)[0].strip().split()[-1]
    name = token.rsplit(".", 1)[-1].strip("`")
    return name if re.fullmatch(r"[A-Za-z_]\w*", name) else None


def top_level_declarations(text: str) -> set[str]:
    names: set[str] = set()
    depth = 0
    for line in code_only(text).splitlines():
        if depth == 0:
            type_match = TYPE_RE.search(line)
            if type_match:
                names.add(type_match.group(1))
            function_name = function_declaration_name(line)
            if function_name:
                names.add(function_name)
            property_match = PROPERTY_RE.search(line)
            if property_match:
                names.add(property_match.group(1).split(".")[-1].strip("`"))
        depth = max(0, depth + line.count("{") - line.count("}"))
    return names


def project_import(name: str) -> bool:
    return any(name.startswith(prefix) for prefix in PROJECT_PREFIXES)


def seeds() -> set[Path]:
    result = set((APP / "eu/kanade/tachiyomi/ui/reader/viewer/webgpu").rglob("*.kt"))
    result.update(APP / relative for relative in INTEGRATION_SEEDS)
    data = json.loads(MANIFEST.read_text(encoding="utf-8"))
    result.update(ROOT / relative for relative in data["mihon"]["supportFiles"])
    return result


def mr_name_index(declared: list[str]) -> tuple[dict[str, str], list[str]]:
    """Map generated property names to declarations, plus the names declared more than once.

    moko-resources turns a dotted `<string name="migrationConfigScreen.title">` into the property
    `migrationConfigScreen_title`, so a reference resolves under `name.replace(".", "_")` on both
    sides. Two different declarations that collapse onto one property are duplicates too: only one
    of them can exist.
    """
    counts: dict[str, int] = defaultdict(int)
    groups: dict[str, set[str]] = defaultdict(set)
    for name in declared:
        counts[name] += 1
        groups[name.replace(".", "_")].add(name)
    duplicates = {name for name, count in counts.items() if count > 1}
    duplicates.update(name for group in groups.values() if len(group) > 1 for name in group)
    resolved = {key: sorted(group)[0] for key, group in groups.items()}
    return resolved, sorted(duplicates)


def read_mr_string_names() -> tuple[dict[str, str], list[str]]:
    """Declared `MR.strings` names from the shared base, or empty when it is missing."""
    if not I18N_BASE.is_file():
        return {}, []
    return mr_name_index(STRING_NAME_RE.findall(I18N_BASE.read_text(encoding="utf-8")))


def check_mr_string_refs(index: SourceIndex, failures: list[str]) -> int:
    """Fail on any `MR.strings.<name>` reference the shared i18n base cannot resolve.

    `KMR`/`SYMR` are deliberately out of scope: they are fork-only namespaces with no upstream
    pin, and their KDoc examples name strings the compiler never sees.
    """
    if not I18N_BASE.is_file():
        failures.append(f"shared i18n base not found: {I18N_BASE.relative_to(ROOT)}")
        return 0
    resolved, duplicates = read_mr_string_names()
    for name in duplicates:
        failures.append(f"shared i18n base declares {name!r} more than once")
    if not resolved:
        failures.append(f"shared i18n base declares no strings: {I18N_BASE.relative_to(ROOT)}")
        return 0
    checked = 0
    for path, refs in sorted(index.mr_refs.items(), key=lambda item: str(item[0])):
        for line, name in refs:
            checked += 1
            if name not in resolved:
                failures.append(
                    f"{path.relative_to(ROOT)}:{line}: unresolved MR.strings.{name} "
                    "(add it to i18n/src/commonMain/moko-resources/base/strings.xml)"
                )
    return checked


def self_test() -> None:
    index = SourceIndex(
        packages={"eu.kanade.present": {Path("present.kt")}},
        declarations={
            "eu.kanade.present.ReaderError": {Path("ReaderError.kt")},
            "eu.kanade.util.launchOrToast": {Path("ContextExtensions.kt")},
            "eu.kanade.webgpu.WebGpuViewer": {Path("WebGpuViewer.kt")},
        },
        imports={},
    )
    valid = (
        "eu.kanade.present.ReaderError",
        "eu.kanade.util.launchOrToast",
        "eu.kanade.webgpu.WebGpuViewer.isDualPageMode",
        "eu.kanade.present.*",
    )
    invalid = (
        "eu.kanade.presentation.reader.ReaderError",
        "eu.kanade.tachiyomi.util.system.launchOrToast",
        "mihon.icons.materialsymbols.rounded.Add",
        "eu.kanade.tachiyomi.ui.reader.viewer.webgpu.isDualPageMode",
    )
    assert all(index.resolve(name) is not None for name in valid)
    assert all(index.resolve(name) is None for name in invalid)
    # The i18n half: a dotted declaration is reached through an underscore, a name nobody
    # declared does not resolve, and two declarations that collapse onto one property clash.
    resolved, duplicates = mr_name_index(["alpha", "migrationConfigScreen.title"])
    assert "alpha" in resolved
    assert "migrationConfigScreen_title" in resolved
    assert "migrationConfigScreen.title" not in resolved
    assert mr_name_index(["alpha", "alpha"]) == ({"alpha": "alpha"}, ["alpha"])
    assert mr_name_index(["a.b", "a_b"])[1] == ["a.b", "a_b"]
    assert not mr_name_index(["alpha"])[1]
    print(
        "OK — app-overlay resolver self-test rejects all four audited failure classes "
        "and resolves the shared i18n names"
    )


def main(self_test_only: bool = False) -> int:
    self_test()
    if self_test_only:
        return 0
    index = SourceIndex.build()
    pending = set(seeds())
    missing_seeds = sorted(str(path.relative_to(ROOT)) for path in pending if not path.is_file())
    if missing_seeds:
        print("FAIL — app-overlay seed files are missing:")
        print("\n".join(missing_seeds))
        return 1

    scanned: set[Path] = set()
    failures: list[str] = []
    external_project_imports = 0
    while pending:
        path = pending.pop()
        if path in scanned:
            continue
        scanned.add(path)
        for ref in index.imports.get(path, []):
            if not project_import(ref.name):
                continue
            if index.generated(ref.name):
                continue
            owners = index.resolve(ref.name)
            if owners is None:
                failures.append(f"{path.relative_to(ROOT)}:{ref.line}: unresolved project import {ref.name}")
                continue
            for owner in owners:
                if owner not in scanned:
                    pending.add(owner)
            if not owners:
                external_project_imports += 1

    mr_refs_checked = check_mr_string_refs(index, failures)

    if failures:
        print("\n".join(sorted(set(failures))))
        print(
            f"FAIL — {len(set(failures))} unresolved project import(s) or MR.strings name(s) "
            f"across {len(scanned)} scanned file(s)"
        )
        return 1
    print(
        "OK — app-overlay project imports and dependency closure resolve "
        f"({len(seeds())} seeds, {len(scanned)} files, {len(index.declarations)} declarations; "
        f"{external_project_imports} package-only imports; "
        f"{mr_refs_checked} MR.strings reference(s))"
    )
    print("Scope: project-local imports only; not a substitute for an Android/Compose Gradle build")
    return 0


if __name__ == "__main__":
    if len(sys.argv) > 2 or (len(sys.argv) == 2 and sys.argv[1] != "--self-test"):
        print(__doc__, file=sys.stderr)
        sys.exit(2)
    sys.exit(main(self_test_only=len(sys.argv) == 2))
