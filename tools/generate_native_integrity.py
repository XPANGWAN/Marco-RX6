#!/usr/bin/env python3
"""Generate/verify the native SHA-256 manifest for release APK payloads."""
from __future__ import annotations

import argparse
import hashlib
import re
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
APK = ROOT / "app/build/outputs/apk/release/app-universal-release.apk"
HEADER = ROOT / "app/src/main/cpp/security_integrity.h"
DEX_RE = re.compile(r"^classes(?:[0-9]+)?\.dex$")


def collect_payload_hashes(apk_path: Path) -> dict[str, str]:
    if not apk_path.is_file():
        raise SystemExit(f"APK not found: {apk_path}")
    result: dict[str, str] = {}
    with zipfile.ZipFile(apk_path) as archive:
        for entry in archive.infolist():
            name = entry.filename
            is_dex = DEX_RE.fullmatch(name) is not None
            is_native = name.startswith("lib/") and name.endswith(".so") and not name.endswith("/libmarco_security.so")
            if entry.is_dir() or not (is_dex or is_native):
                continue
            result[name] = hashlib.sha256(archive.read(entry)).hexdigest()
    if not any(DEX_RE.fullmatch(name) for name in result):
        raise SystemExit("No classes*.dex entries were found in the universal APK")
    return dict(sorted(result.items()))


def make_manifest(payloads: dict[str, str]) -> str:
    return ";".join(f"{name}={digest}" for name, digest in payloads.items())


def read_embedded_manifest() -> str:
    text = HEADER.read_text(encoding="utf-8")
    match = re.search(r'^#define MARCO_RELEASE_PAYLOAD_MANIFEST "([^"]*)"$', text, re.MULTILINE)
    if not match:
        raise SystemExit("Native payload manifest macro is missing")
    return match.group(1)


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--verify", action="store_true")
    args = parser.parse_args()

    actual = make_manifest(collect_payload_hashes(APK))
    if args.verify:
        expected = read_embedded_manifest()
        if actual != expected:
            raise SystemExit("Final APK DEX/native payload hashes do not match the embedded native manifest")
        print("Verified final APK payload hashes against the native integrity manifest.")
        return

    HEADER.write_text(
        "#pragma once\n"
        "// Generated from the preliminary minified Release APK by tools/generate_native_integrity.py.\n"
        f'#define MARCO_RELEASE_PAYLOAD_MANIFEST "{actual}"\n',
        encoding="utf-8",
    )
    print(f"Generated native integrity manifest for {len(collect_payload_hashes(APK))} DEX/native payload entries.")


if __name__ == "__main__":
    main()
