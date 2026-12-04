#!/usr/bin/env python3
"""Verify and update the pinned Mihon/v60 WebGPU layers without flattening hooks.

Read-only verification uses the hashes recorded in manifest.json; no second upstream checkout is needed.
The renderer checkout also supplies its pinned git objects for a complete tracked/untracked delta
scan: any changed path not declared as an overlay or extension fails verification.
  python3 scripts/webgpu-upstream/sync.py verify

After an intentional, reviewed hook edit, record its new reviewed overlay hash:
  python3 scripts/webgpu-upstream/sync.py refresh --write

Three-way updates are explicit and may target either or both canonical layers:
  python3 scripts/webgpu-upstream/sync.py merge \
      --mihon-dir /path/to/mihon --revision <new-mihon-revision> \
      --renderer-dir /path/to/webgpuviewer --renderer-revision <new-renderer-revision> \
      --renderer-tag <new-tag> --write

Without --write, merge prints the files/conflicts it would produce and changes nothing. With --write,
it also advances the manifest pins and canonical/reviewed hashes for the updated layer(s).

The shared i18n base is pinned the same way, as a layer over i18n/.../base/strings.xml: the
manifest's i18n.names lists every MR.strings name the pinned Mihon revision declares, and
i18n.absentFromFork records a reason for each one this fork deliberately does not declare. verify
compares the fork's base file against that snapshot with no checkout on hand, so an upstream string
the port dropped (an unported no_app_found) or a reason that went stale fails it; --mihon-dir
additionally re-reads the pinned file itself. A conflict-free mihon merge re-records the names, and
what it cannot decide is reported there and then:
  python3 scripts/webgpu-upstream/sync.py i18n-snapshot [--mihon-dir /path/to/mihon] [--write]
"""
from __future__ import annotations

import argparse
import difflib
import hashlib
import json
import re
import subprocess
import sys
import tempfile
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
MANIFEST = ROOT / "scripts/webgpu-upstream/manifest.json"
I18N_STRINGS_REL = "i18n/src/commonMain/moko-resources/base/strings.xml"
STRING_NAME_RE = re.compile(r'<string\s+name="([^"]+)"')


def load_manifest() -> dict:
    data = json.loads(MANIFEST.read_text())
    if data.get("schemaVersion") != 3:
        raise ValueError("unsupported manifest schema; expected 3")
    return data


def save_manifest(data: dict) -> None:
    MANIFEST.write_text(json.dumps(data, indent=2) + "\n")


def sha256(content: bytes) -> str:
    return hashlib.sha256(content).hexdigest()


def git(repo: Path, *args: str) -> str:
    return subprocess.check_output(["git", "-C", str(repo), *args], text=True).strip()


def git_bytes(repo: Path, revision: str, path: str) -> bytes:
    return subprocess.check_output(["git", "-C", str(repo), "show", f"{revision}:{path}"])


def resolve_revision(repo: Path, revision: str) -> str:
    return git(repo, "rev-parse", f"{revision}^{{commit}}")


def mihon_repo(explicit: Path | None) -> Path:
    """A Mihon checkout to read canonical objects from (default: the sibling clone)."""
    return (explicit if explicit is not None else ROOT.parent / "Mihon").resolve()


def has_conflict_markers(content: bytes) -> bool:
    return any(
        line.startswith((b"<<<<<<< ", b"=======", b">>>>>>> "))
        for line in content.splitlines()
    )


def check_hook_boundary(canonical: bytes, overlay: bytes, label: str, failures: list[str]) -> None:
    """Added/replaced lines must be in balanced KMK islands.

    Both accepted open forms are covered by the substring checks: line comments (`// KMK -->`) and
    KDoc lines (` * KMK -->`). Either form may close with `// KMK <--`, matching existing overlays.
    """
    base_lines = canonical.decode("utf-8").splitlines()
    local_lines = overlay.decode("utf-8").splitlines()
    marked: set[int] = set()
    inside = False
    balance = 0
    for index, line in enumerate(local_lines):
        if "KMK -->" in line:
            inside = True
            balance += 1
            marked.add(index)
            continue
        if "KMK <--" in line:
            inside = False
            balance -= 1
            marked.add(index)
            continue
        if inside:
            marked.add(index)
    if balance != 0:
        failures.append(f"{label}: unbalanced KMK hook markers ({balance})")
    matcher = difflib.SequenceMatcher(a=base_lines, b=local_lines, autojunk=False)
    unmarked: list[int] = []
    for tag, _i1, _i2, j1, j2 in matcher.get_opcodes():
        if tag not in ("insert", "replace"):
            continue
        unmarked.extend(
            index + 1 for index in range(j1, j2)
            if index not in marked and local_lines[index].strip()
        )
    if unmarked:
        failures.append(f"{label}: non-island added/replacement lines {unmarked}")


def check_base_hash(repo: Path, revision: str, upstream: str, expected: str, label: str, failures: list[str]) -> None:
    try:
        actual = sha256(git_bytes(repo, revision, upstream))
    except subprocess.CalledProcessError:
        failures.append(f"{label}: cannot read {revision}:{upstream}")
        return
    if actual != expected:
        failures.append(f"{label}: canonical base hash {actual} != recorded {expected}")


def renderer_changed_paths(repo: Path, revision: str) -> set[str]:
    """Every tracked or untracked worktree path that differs from the pinned renderer tree."""
    changed = set(filter(None, git(repo, "diff", "--name-only", revision, "--").splitlines()))
    changed.update(filter(None, git(repo, "ls-files", "--others", "--exclude-standard").splitlines()))
    return changed


def check_undeclared_renderer_deltas(renderer: dict, renderer_dir: Path, failures: list[str]) -> None:
    """A changed renderer file must be either a managed overlay or a declared extension."""
    declared = {entry["local"] for entry in renderer["files"]}
    declared.update(renderer["extensionFiles"])
    try:
        changed = renderer_changed_paths(renderer_dir, renderer["revision"])
    except subprocess.CalledProcessError:
        failures.append("cannot scan renderer for undeclared deltas against its pinned base")
        return
    for relative in sorted(changed - declared):
        label = f"{renderer['directory']}/{relative}"
        failures.append(
            f"undeclared renderer delta in {label}: revert it, or declare an edited upstream file "
            f"under renderer.files with upstream/local {relative!r} and run sync.py refresh --write; "
            "declare renderer.extensionFiles only for a new fork-only file"
        )


def read_string_names(text: str) -> list[str]:
    """Declared `<string name="...">` names, in file order."""
    return STRING_NAME_RE.findall(text)


def i18n_section(data: dict) -> dict | None:
    section = data.get("i18n")
    return section if isinstance(section, dict) else None


def fork_names(data: dict, local_root: Path | None = None) -> set[str]:
    """Names this fork's shared base declares, or an empty set when it cannot be read."""
    section = i18n_section(data)
    if section is None:
        return set()
    root = ROOT if local_root is None else local_root
    path = root / section.get("localFile", I18N_STRINGS_REL)
    if not path.is_file():
        return set()
    return set(read_string_names(path.read_text(encoding="utf-8")))


def check_i18n(
    data: dict,
    failures: list[str],
    mihon_repo: Path | None = None,
    local_root: Path | None = None,
) -> str:
    """Compare this fork's shared base/strings.xml against the pinned Mihon snapshot.

    The manifest's i18n layer records every MR.strings name the pinned Mihon revision declares,
    plus a reason for each one this fork deliberately does not declare, so a plain
    `sync.py verify` runs offline and still fails when an upstream name is missing from the fork's
    base file with no recorded reason, when a recorded reason went stale, when the fork declares
    the same name twice, or when the snapshot no longer matches the pinned revision. Supplying an
    upstream checkout additionally re-reads the pinned file and fails when the recorded snapshot
    itself has drifted from it.

    KMR/SYMR are deliberately out of scope: they are fork-only namespaces with no Mihon pin, and
    their KDoc examples name strings the compiler never sees.

    Returns a short summary for the OK line.
    """
    root = ROOT if local_root is None else local_root
    section = i18n_section(data)
    if section is None:
        failures.append('manifest has no "i18n" layer')
        return ""

    local_rel = section.get("localFile", I18N_STRINGS_REL)
    local = root / local_rel
    if not local.is_file():
        failures.append(f"shared i18n base not found: {local_rel}")
        return ""
    declared = read_string_names(local.read_text(encoding="utf-8"))
    if not declared:
        failures.append(f"shared i18n base declares no strings: {local_rel}")
        return ""

    for name in sorted(name for name, count in Counter(declared).items() if count > 1):
        failures.append(f"shared i18n base declares {name!r} more than once")
    # A dotted declaration reaches Kotlin through an underscore, so two names differing only in a
    # dot would generate the same property and only one of them can exist.
    collapsed: dict[str, set[str]] = {}
    for name in declared:
        collapsed.setdefault(name.replace(".", "_"), set()).add(name)
    for group in sorted(collapsed.values()):
        if len(group) > 1:
            failures.append(
                "shared i18n base declares "
                + " and ".join(repr(name) for name in sorted(group))
                + ", which moko-resources generates as a single property"
            )

    names = section.get("names")
    if not isinstance(names, list) or not names:
        failures.append("i18n snapshot has no names")
        return ""
    if names != sorted(set(names)):
        failures.append("i18n snapshot names must be sorted and unique")

    absent = section.get("absentFromFork")
    if not isinstance(absent, dict):
        failures.append('i18n layer needs an "absentFromFork" reason map')
        return ""
    for name, reason in sorted(absent.items()):
        if not isinstance(reason, str) or not reason.strip():
            failures.append(f"i18n boundary {name!r} has no reason")

    revision = data.get("mihon", {}).get("revision")
    if section.get("revision") != revision:
        failures.append(
            f"i18n snapshot is for {section.get('revision')!r} but the manifest pins {revision!r}"
        )

    upstream = set(names)
    fork = set(declared)
    for name in sorted(upstream - fork):
        if name not in absent:
            failures.append(
                "upstream MR string is not declared by this fork: "
                f"{name} — add it to {local_rel} or record why under i18n.absentFromFork"
            )
    for name in sorted(absent):
        if name not in upstream:
            failures.append(f"i18n boundary names an upstream string that no longer exists: {name}")
        elif name in fork:
            failures.append(f"stale i18n boundary: this fork now declares {name}")

    if mihon_repo is not None and revision:
        upstream_rel = section.get("upstreamFile", I18N_STRINGS_REL)
        try:
            actual = set(read_string_names(git_bytes(mihon_repo, revision, upstream_rel).decode("utf-8")))
        except (subprocess.CalledProcessError, UnicodeDecodeError):
            failures.append(f"cannot read {revision}:{upstream_rel} from the Mihon checkout")
        else:
            if actual != upstream:
                added = sorted(actual - upstream)
                dropped = sorted(upstream - actual)
                detail = "; ".join(
                    filter(
                        None,
                        (
                            f"{len(added)} new upstream name(s)" if added else "",
                            f"{len(dropped)} dropped upstream name(s)" if dropped else "",
                        ),
                    )
                )
                failures.append(
                    "i18n snapshot does not match the pinned Mihon file "
                    f"({detail or 'names differ'}) — run sync.py i18n-snapshot --write"
                )

    return (
        f"{len(upstream)} upstream shared strings "
        f"({len(absent)} recorded boundary, {len(fork - upstream)} fork-only), {len(fork)} declared"
    )


def i18n_snapshot(
    data: dict,
    mihon_repo: Path,
    write: bool,
    local_root: Path | None = None,
    persist: bool = True,
) -> int:
    """Re-record the pinned Mihon MR.strings names after an upstream update.

    Reads the file straight out of the pinned revision (never the checkout's worktree), so the
    snapshot cannot claim names from a different commit than the manifest pins. Recording names
    does not decide anything: a name this fork neither declares nor has a recorded reason for is
    printed as work still owed, and a reason whose name went away or is now declared is pruned.
    `persist=False` mutates the manifest in memory only, so a caller that is about to write the
    manifest itself (merge) stays atomic when a later step fails.
    """
    section = i18n_section(data)
    if section is None:
        print('manifest has no "i18n" layer', file=sys.stderr)
        return 1
    revision = data.get("mihon", {}).get("revision")
    if not revision:
        print("manifest has no mihon revision to snapshot", file=sys.stderr)
        return 1
    upstream_rel = section.get("upstreamFile", I18N_STRINGS_REL)
    try:
        names = sorted(set(read_string_names(git_bytes(mihon_repo, revision, upstream_rel).decode("utf-8"))))
    except (subprocess.CalledProcessError, UnicodeDecodeError) as error:
        print(f"cannot read {revision}:{upstream_rel}: {error}", file=sys.stderr)
        return 1
    if not names:
        print(f"no <string> declarations in {revision}:{upstream_rel}", file=sys.stderr)
        return 1

    old = set(section.get("names") or [])
    upstream = set(names)
    fork = fork_names(data, local_root)
    added = sorted(upstream - old)
    dropped = sorted(old - upstream)
    absent = dict(section.get("absentFromFork") or {})
    gone = sorted(name for name in absent if name not in upstream)
    claimed = sorted(name for name in absent if name in fork)
    stale = sorted(set(gone) | set(claimed))
    undecided = sorted(upstream - fork - set(absent))

    print(f"i18n snapshot {revision[:12]}: {len(names)} upstream name(s), {len(absent)} recorded boundary")
    if added:
        print("  new upstream name(s): " + ", ".join(added))
    if dropped:
        print("  removed from the snapshot: " + ", ".join(dropped))
    if gone:
        print("  boundary name(s) no longer upstream: " + ", ".join(gone))
    if claimed:
        print("  boundary name(s) this fork now declares: " + ", ".join(claimed))
    if undecided:
        print("  upstream name(s) this fork neither declares nor records a reason for:")
        for name in undecided:
            print(f"    {name}")
    if not write:
        print("dry run; pass --write to record the snapshot")
        return 1 if (added or dropped or stale or undecided) else 0

    section["revision"] = revision
    section["names"] = names
    for name in stale:
        absent.pop(name, None)
    section["absentFromFork"] = {name: absent[name] for name in sorted(absent)}
    if persist:
        save_manifest(data)
    print(
        f"recorded {len(names)} name(s) at {revision[:12]}; "
        f"{len(section['absentFromFork'])} recorded boundary, {len(undecided)} still undecided"
    )
    return 1 if undecided else 0


def verify(data: dict, mihon_repo: Path | None = None, renderer_repo: Path | None = None) -> int:
    failures: list[str] = []
    renderer = data["renderer"]
    renderer_dir = ROOT / renderer["directory"]

    for entry in data["mihon"]["files"]:
        local = ROOT / entry["local"]
        label = entry["local"]
        if not local.is_file():
            failures.append(f"missing {label}")
            continue
        content = local.read_bytes()
        if has_conflict_markers(content):
            failures.append(f"conflict marker in {label}")
        actual = sha256(content)
        if actual != entry["overlaySha256"]:
            failures.append(
                f"unreviewed overlay drift in {label}: {actual} != recorded {entry['overlaySha256']} "
                "(review the change, then use refresh --write if intentional)"
            )
        if mihon_repo is not None:
            check_base_hash(
                mihon_repo, data["mihon"]["revision"], entry["upstream"],
                entry["baseSha256"], label, failures,
            )
            try:
                canonical = git_bytes(mihon_repo, data["mihon"]["revision"], entry["upstream"])
            except subprocess.CalledProcessError:
                continue
            check_hook_boundary(canonical, content, label, failures)

    for relative in data["mihon"]["supportFiles"]:
        if not (ROOT / relative).is_file():
            failures.append(f"missing support file {relative}")

    if not renderer_dir.is_dir():
        failures.append(f"missing renderer directory {renderer['directory']}")
    else:
        try:
            tagged_revision = git(renderer_dir, "rev-parse", f"{renderer['tag']}^{{commit}}")
            if tagged_revision != renderer["revision"]:
                failures.append(
                    f"renderer tag {renderer['tag']} resolves to {tagged_revision}, "
                    f"not pinned {renderer['revision']}"
                )
            contains_base = subprocess.run(
                ["git", "-C", str(renderer_dir), "merge-base", "--is-ancestor", renderer["revision"], "HEAD"],
            )
            if contains_base.returncode != 0:
                failures.append(
                    f"renderer HEAD does not contain pinned base {renderer['revision']}; "
                    "integrate the new upstream revision after a renderer overlay merge"
                )
        except subprocess.CalledProcessError:
            failures.append("cannot resolve renderer HEAD/tag/base ancestry")

        check_undeclared_renderer_deltas(renderer, renderer_dir, failures)

        for entry in renderer["files"]:
            local = renderer_dir / entry["local"]
            label = f"{renderer['directory']}/{entry['local']}"
            if not local.is_file():
                failures.append(f"missing {label}")
                continue
            content = local.read_bytes()
            if has_conflict_markers(content):
                failures.append(f"conflict marker in {label}")
            actual = sha256(content)
            if actual != entry["overlaySha256"]:
                failures.append(
                    f"unreviewed overlay drift in {label}: {actual} != recorded {entry['overlaySha256']} "
                    "(review the change, then use refresh --write if intentional)"
                )
            # The renderer checkout itself carries the pinned canonical objects, so base drift can
            # always be checked even when no second upstream checkout was supplied.
            check_base_hash(
                renderer_dir, renderer["revision"], entry["upstream"],
                entry["baseSha256"], label, failures,
            )
            try:
                canonical = git_bytes(renderer_dir, renderer["revision"], entry["upstream"])
            except subprocess.CalledProcessError:
                continue
            check_hook_boundary(canonical, content, label, failures)
            if renderer_repo is not None:
                check_base_hash(
                    renderer_repo, renderer["revision"], entry["upstream"],
                    entry["baseSha256"], label + " (external checkout)", failures,
                )

        for relative in renderer["extensionFiles"]:
            if not (renderer_dir / relative).is_file():
                failures.append(f"missing renderer extension file {relative}")

    i18n_summary = check_i18n(data, failures, mihon_repo) or "i18n check could not run"

    if failures:
        print("\n".join(failures), file=sys.stderr)
        return 1
    print(
        f"OK: {len(data['mihon']['files'])} Mihon overlays, "
        f"{len(data['mihon']['supportFiles'])} support files, "
        f"{len(renderer['files'])} renderer overlays, "
        f"{len(renderer['extensionFiles'])} renderer extensions, "
        f"{i18n_summary}; renderer {renderer['tag']}"
    )
    return 0


def refresh(data: dict, write: bool) -> int:
    changed: list[str] = []
    for layer in ("mihon", "renderer"):
        section = data[layer]
        base_dir = ROOT if layer == "mihon" else ROOT / section["directory"]
        for entry in section["files"]:
            path = base_dir / entry["local"]
            if not path.is_file():
                print(f"missing {path}", file=sys.stderr)
                return 1
            content = path.read_bytes()
            if has_conflict_markers(content):
                print(f"refusing to refresh unresolved conflict markers in {path}", file=sys.stderr)
                return 1
            actual = sha256(content)
            if actual != entry["overlaySha256"]:
                changed.append(entry["local"])
                if write:
                    entry["overlaySha256"] = actual
    for path in changed:
        print(f"refresh {path}" + ("" if write else " (dry run)"))
    if not changed:
        print("No overlay-hash changes")
    if write and changed:
        save_manifest(data)
    return 0


def merge_entries(
    layer: str,
    section: dict,
    repo: Path,
    revision: str,
    local_root: Path,
    write: bool,
) -> tuple[list[str], list[tuple[str, int]], str]:
    old_revision = section["revision"]
    new_revision = resolve_revision(repo, revision)
    conflicts: list[tuple[str, int]] = []
    changed: list[str] = []
    merged_hashes: dict[str, str] = {}
    new_base_hashes: dict[str, str] = {}
    merged_outputs: dict[str, bytes] = {}

    with tempfile.TemporaryDirectory(prefix=f"webgpu-{layer}-sync-") as temp:
        for index, entry in enumerate(section["files"]):
            upstream_path = entry["upstream"]
            local_path = local_root / entry["local"]
            label = entry["local"]
            try:
                old = git_bytes(repo, old_revision, upstream_path)
                new = git_bytes(repo, new_revision, upstream_path)
            except subprocess.CalledProcessError as error:
                raise RuntimeError(f"cannot read canonical inputs for {label}: {error}") from error
            if sha256(old) != entry["baseSha256"]:
                raise RuntimeError(
                    f"{label}: pinned base does not match its recorded hash; "
                    "refusing to use an unverified three-way base"
                )
            new_base_hashes[label] = sha256(new)
            current = local_path.read_bytes()
            if sha256(current) != entry["overlaySha256"]:
                raise RuntimeError(
                    f"{label}: local overlay differs from its reviewed hash; "
                    "review/refresh it before merging a new upstream base"
                )
            base_file = Path(temp) / f"base-{index}"
            new_file = Path(temp) / f"new-{index}"
            local_file = Path(temp) / f"local-{index}"
            base_file.write_bytes(old)
            new_file.write_bytes(new)
            local_file.write_bytes(current)
            result = subprocess.run(
                ["git", "merge-file", "-p", str(local_file), str(base_file), str(new_file)],
                capture_output=True,
            )
            if result.returncode < 0:
                raise RuntimeError(f"git merge-file failed for {label}")
            if result.stdout != current:
                changed.append(label)
                merged_hashes[label] = sha256(result.stdout)
                merged_outputs[label] = result.stdout
            if result.returncode:
                conflicts.append((label, result.returncode))

    # Validate and merge every input before touching any local file. A bad pin or unreviewed edit
    # in a later entry must not leave the earlier entries half-updated.
    if write:
        for label, content in merged_outputs.items():
            (local_root / label).write_bytes(content)

    for path in changed:
        print(f"changed {layer}:{path}" + ("" if write else " (dry run)"))
    for path, count in conflicts:
        print(f"CONFLICT {layer}:{path}: {count} conflict(s)", file=sys.stderr)
    if not changed:
        print(f"No {layer} managed-file changes")

    # A write that contains conflicts deliberately does not bless the result as reviewed. The pins
    # advance only after every merged file is conflict-free; conflicted files remain for resolution.
    if write and not conflicts:
        section["revision"] = new_revision
        for entry in section["files"]:
            label = entry["local"]
            entry["baseSha256"] = new_base_hashes[label]
            if label in merged_hashes:
                entry["overlaySha256"] = merged_hashes[label]
            else:
                entry["overlaySha256"] = sha256((local_root / label).read_bytes())
    return changed, conflicts, new_revision


def merge(
    data: dict,
    mihon_repo: Path | None,
    mihon_revision: str | None,
    renderer_repo: Path | None,
    renderer_revision: str | None,
    renderer_tag: str | None,
    write: bool,
) -> int:
    mihon_conflicts = False
    renderer_conflicts = False
    i18n_incomplete = False
    try:
        if mihon_repo is not None:
            _, conflicts, _ = merge_entries(
                "mihon", data["mihon"], mihon_repo, mihon_revision or "", ROOT, write,
            )
            mihon_conflicts = bool(conflicts)
            if mihon_revision and not mihon_conflicts and write:
                # The pinned Mihon revision just moved, so the shared i18n snapshot moves with it.
                # Names this fork neither declares nor records a reason for are printed here, and
                # keep failing `verify` until they are ported or their absence is recorded.
                i18n_snapshot(data, mihon_repo, True, persist=False)
                section = i18n_section(data)
                i18n_incomplete = section is None or section.get("revision") != data["mihon"]["revision"]
            elif mihon_revision and not mihon_conflicts:
                print("i18n snapshot will be re-recorded from the new revision after a conflict-free write")
        if renderer_repo is not None:
            _, conflicts, _ = merge_entries(
                "renderer", data["renderer"], renderer_repo, renderer_revision or "",
                ROOT / data["renderer"]["directory"], write,
            )
            renderer_conflicts = bool(conflicts)
            if write and not renderer_conflicts and renderer_tag:
                data["renderer"]["tag"] = renderer_tag
    except RuntimeError as error:
        print(str(error), file=sys.stderr)
        return 1
    if write:
        save_manifest(data)
    return 1 if mihon_conflicts or renderer_conflicts or i18n_incomplete else 0


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest="command", required=True)

    verify_parser = sub.add_parser("verify", help="verify pins, hashes, paths and conflict markers")
    verify_parser.add_argument(
        "--mihon-dir", type=Path,
        help="optionally validate Mihon base hashes and the shared i18n snapshot against a checkout",
    )
    verify_parser.add_argument("--renderer-dir", type=Path, help="optionally validate a second renderer checkout")

    refresh_parser = sub.add_parser("refresh", help="record reviewed local overlay hashes")
    refresh_parser.add_argument("--write", action="store_true", help="write hashes; default is dry run")

    i18n_parser = sub.add_parser(
        "i18n-snapshot",
        help="re-record the MR.strings names the pinned Mihon revision declares",
    )
    i18n_parser.add_argument("--mihon-dir", type=Path, help="Mihon checkout (default: sibling Mihon clone)")
    i18n_parser.add_argument("--write", action="store_true", help="record the snapshot; default reports drift")

    merge_parser = sub.add_parser("merge", help="three-way merge managed Mihon and/or renderer files")
    merge_parser.add_argument("--mihon-dir", type=Path)
    merge_parser.add_argument("--revision", help="new Mihon revision")
    merge_parser.add_argument("--renderer-dir", type=Path)
    merge_parser.add_argument("--renderer-revision", help="new renderer revision")
    merge_parser.add_argument("--renderer-tag", help="new renderer tag recorded after a conflict-free write")
    merge_parser.add_argument("--write", action="store_true", help="write merged files and pins; default dry run")
    args = parser.parse_args()

    data = load_manifest()
    if args.command == "verify":
        return verify(
            data,
            args.mihon_dir.resolve() if args.mihon_dir else None,
            args.renderer_dir.resolve() if args.renderer_dir else None,
        )
    if args.command == "refresh":
        return refresh(data, args.write)
    if args.command == "i18n-snapshot":
        repo = mihon_repo(args.mihon_dir.resolve() if args.mihon_dir else None)
        if not repo.is_dir():
            print(f"Mihon checkout not found at {repo}; pass --mihon-dir", file=sys.stderr)
            return 2
        return i18n_snapshot(data, repo, args.write)

    if args.mihon_dir is None and args.renderer_dir is None:
        parser.error("merge requires --mihon-dir and/or --renderer-dir")
    if args.mihon_dir is not None and not args.revision:
        parser.error("--revision is required with --mihon-dir")
    if args.renderer_dir is not None and not args.renderer_revision:
        parser.error("--renderer-revision is required with --renderer-dir")
    return merge(
        data,
        args.mihon_dir.resolve() if args.mihon_dir else None,
        args.revision,
        args.renderer_dir.resolve() if args.renderer_dir else None,
        args.renderer_revision,
        args.renderer_tag,
        args.write,
    )


if __name__ == "__main__":
    raise SystemExit(main())
