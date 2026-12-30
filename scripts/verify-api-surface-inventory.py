#!/usr/bin/env python3
"""Validate that the provisional API surface inventory matches the Maven reactor."""

import argparse
import json
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

NS = {"m": "http://maven.apache.org/POM/4.0.0"}


def text_at(root, path):
    node = root.find(path, NS)
    return (node.text or "").strip() if node is not None else None


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--manifest", required=True, help="Path to the API surface JSON manifest")
    args = parser.parse_args()

    repo_root = Path(__file__).resolve().parents[1]
    manifest_path = repo_root / args.manifest
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    reactor_path = repo_root / manifest["reactor_pom"]
    reactor_root = ET.parse(reactor_path).getroot()
    reactor_modules = {
        (node.text or "").strip()
        for node in reactor_root.findall("./m:modules/m:module", NS)
    } | {
        (node.text or "").strip()
        for node in reactor_root.findall("./m:profiles/m:profile/m:modules/m:module", NS)
    }

    errors = []
    seen_paths = set()
    seen_artifacts = set()

    for item in manifest.get("modules", []):
        module_path = item["path"]
        artifact_id = item["artifact_id"]
        if module_path in seen_paths:
            errors.append(f"duplicate module path: {module_path}")
        if artifact_id in seen_artifacts:
            errors.append(f"duplicate artifact id: {artifact_id}")
        seen_paths.add(module_path)
        seen_artifacts.add(artifact_id)

        if module_path not in reactor_modules:
            errors.append(f"{module_path}: not declared in {manifest['reactor_pom']}")
            continue

        module_pom = reactor_path.parent / module_path / "pom.xml"
        if not module_pom.is_file():
            errors.append(f"{module_path}: missing {module_pom.relative_to(repo_root)}")
            continue

        module_root = ET.parse(module_pom).getroot()
        actual_artifact = text_at(module_root, "m:artifactId")
        if actual_artifact != artifact_id:
            errors.append(
                f"{module_path}: manifest artifact_id={artifact_id!r}, "
                f"pom artifactId={actual_artifact!r}"
            )

    if errors:
        print("API surface inventory validation failed:", file=sys.stderr)
        for error in errors:
            print(f" - {error}", file=sys.stderr)
        return 1

    print(
        f"Validated {len(manifest.get('modules', []))} provisional API surface "
        f"modules against {manifest['reactor_pom']} "
        f"(mode={manifest.get('compatibility_mode', 'unspecified')})."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
