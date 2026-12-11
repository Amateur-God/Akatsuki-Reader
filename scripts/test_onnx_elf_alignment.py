#!/usr/bin/env python3
"""Verify that the resolved ONNX Runtime AAR supports 16 KB Android page sizes."""

import os
from pathlib import Path
import re
import struct
import unittest
import zipfile

REPO_ROOT = Path(__file__).resolve().parents[1]
CATALOG = REPO_ROOT / "gradle" / "libs.versions.toml"
ARTIFACT_ROOT = Path(
    os.environ.get("GRADLE_USER_HOME", Path.home() / ".gradle"),
) / "caches" / "modules-2" / "files-2.1" / "com.microsoft.onnxruntime" / "onnxruntime-android"
MIN_ALIGNMENT = 0x4000
PT_LOAD = 1
ELF64_PROGRAM_HEADER_SIZE = 56


def catalog_version() -> str:
    match = re.search(r'^onnxruntime\s*=\s*"([^"]+)"', CATALOG.read_text(), re.MULTILINE)
    if match is None:
        raise AssertionError("onnxruntime version is missing from gradle/libs.versions.toml")
    return match[1]


def resolved_aar(version: str) -> Path:
    candidates = sorted((ARTIFACT_ROOT / version).glob("*/onnxruntime-android-*.aar"))
    if not candidates:
        raise AssertionError(
            f"ONNX Runtime {version} AAR is not resolved under {ARTIFACT_ROOT / version}; "
            "compile :upscale first",
        )
    return candidates[0]


def load_alignments(elf: bytes) -> list[int]:
    if len(elf) < 64 or elf[:4] != b"\x7fELF":
        raise AssertionError("native library is not an ELF file")
    if elf[4] != 2 or elf[5] != 1:
        raise AssertionError("only little-endian ELF64 libraries are expected")
    program_offset = struct.unpack_from("<Q", elf, 32)[0]
    entry_size = struct.unpack_from("<H", elf, 54)[0]
    entry_count = struct.unpack_from("<H", elf, 56)[0]
    if entry_size < ELF64_PROGRAM_HEADER_SIZE:
        raise AssertionError("invalid ELF64 program-header size")
    alignments = []
    for index in range(entry_count):
        offset = program_offset + index * entry_size
        if offset + ELF64_PROGRAM_HEADER_SIZE > len(elf):
            raise AssertionError("truncated ELF program-header table")
        entry = elf[offset:offset + ELF64_PROGRAM_HEADER_SIZE]
        if struct.unpack_from("<I", entry, 0)[0] == PT_LOAD:
            alignments.append(struct.unpack_from("<Q", entry, 48)[0])
    return alignments


class OnnxElfAlignmentTest(unittest.TestCase):
    def test_arm64_and_x86_64_load_segments_support_16kb_pages(self) -> None:
        version = catalog_version()
        with zipfile.ZipFile(resolved_aar(version)) as aar:
            for abi in ("arm64-v8a", "x86_64"):
                for library in ("libonnxruntime.so", "libonnxruntime4j_jni.so"):
                    with self.subTest(version=version, abi=abi, library=library):
                        alignments = load_alignments(aar.read(f"jni/{abi}/{library}"))
                        self.assertTrue(alignments, "no LOAD segments found")
                        self.assertGreaterEqual(min(alignments), MIN_ALIGNMENT)


if __name__ == "__main__":
    unittest.main()
