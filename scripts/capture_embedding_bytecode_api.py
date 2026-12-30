#!/usr/bin/env python3
"""Capture a reproducible javap public/protected ABI listing from compiled classes.

This is a bytecode-level inventory of the current build output. It is not a
comparison against a historical release unless a verified old JAR is supplied
and separately inspected.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import pathlib
import shutil
import subprocess
import sys


def class_names(classes_dir: pathlib.Path) -> list[str]:
    names = []
    for path in sorted(classes_dir.rglob("*.class")):
        relative = path.relative_to(classes_dir).as_posix()
        if relative in {"module-info.class"} or relative.endswith("/module-info.class"):
            continue
        names.append(relative[:-6].replace("/", "."))
    return names


def capture(classes_dir: pathlib.Path, output_dir: pathlib.Path, javap: str = "javap") -> dict[str, object]:
    classes_dir = classes_dir.resolve()
    output_dir.mkdir(parents=True, exist_ok=True)
    executable = shutil.which(javap)
    if executable is None:
        raise RuntimeError(f"javap executable not found: {javap}")
    if not classes_dir.is_dir():
        raise RuntimeError(f"compiled classes directory not found: {classes_dir}")
    version_result = subprocess.run([executable, "-version"], text=True, capture_output=True, check=False)
    if version_result.returncode != 0:
        raise RuntimeError(f"javap version query failed: {version_result.stderr.strip()}")
    javap_version = (version_result.stdout or version_result.stderr).strip()
    names = class_names(classes_dir)
    if not names:
        raise RuntimeError(f"no compiled class files found under {classes_dir}")

    outputs: list[str] = []
    failures: list[dict[str, object]] = []
    for name in names:
        command = [executable, "-classpath", str(classes_dir), "-protected", "-s", "-constants", name]
        result = subprocess.run(command, text=True, capture_output=True, check=False)
        if result.returncode != 0:
            failures.append({
                "class": name,
                "returncode": result.returncode,
                "stderr": result.stderr.strip(),
                "command": command,
            })
            continue
        outputs.append(result.stdout.rstrip())

    if failures:
        raise RuntimeError(json.dumps({"javap_failures": failures}, indent=2))

    listing = "\n\n".join(outputs) + "\n"
    listing_path = output_dir / "embedding-bytecode-api.txt"
    listing_path.write_text(listing, encoding="utf-8")
    manifest = {
        "schema_version": 1,
        "inventory_type": "javap-protected-bytecode-api",
        "classes_directory": str(classes_dir),
        "class_count": len(names),
        "javap_executable": executable,
        "javap_version": javap_version,
        "javap_arguments": ["-protected", "-s", "-constants"],
        "listing_file": listing_path.name,
        "listing_sha256": hashlib.sha256(listing.encode("utf-8")).hexdigest(),
        "historical_comparison": False,
        "limitations": [
            "This captures compiled API for the current build only; it does not prove compatibility with a prior release.",
            "The result depends on the JDK javap version and compiler output; retain the JDK/toolchain version with the CI run.",
            "Annotations, generic signatures and constant values may need additional javap flags or classfile tooling for a complete ABI contract.",
            "A verified historical JAR is required for japicmp/Revapi compatibility comparison.",
        ],
    }
    (output_dir / "embedding-bytecode-api-manifest.json").write_text(
        json.dumps(manifest, indent=2) + "\n", encoding="utf-8"
    )
    return manifest


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--classes", type=pathlib.Path, default=pathlib.Path(
        "framework/andalus-embedding/target/classes"
    ))
    parser.add_argument("--output-dir", type=pathlib.Path, default=pathlib.Path("governance-reports"))
    parser.add_argument("--javap", default="javap")
    args = parser.parse_args()
    try:
        manifest = capture(args.classes, args.output_dir, args.javap)
    except (OSError, RuntimeError) as error:
        print(f"ERROR: {error}", file=sys.stderr)
        return 1
    print(
        f"Captured {manifest['class_count']} compiled classes; "
        f"SHA-256 {manifest['listing_sha256']}"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
