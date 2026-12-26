#!/usr/bin/env python3
"""Verify that the active monorepo is the sole documented Maven publisher."""
from __future__ import annotations

import argparse
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

NS = {"m": "http://maven.apache.org/POM/4.0.0"}
CANONICAL_REPOSITORY = "https://maven.pkg.github.com/andalus-ai/andalus"
LEGACY_REPOSITORY = "maven.pkg.github.com/andalus-ai/andalus-framework"


def verify(root: Path) -> list[str]:
    errors: list[str] = []
    pom_path = root / "pom.xml"
    workflow_path = root / ".github/workflows/publish.yml"

    if not pom_path.is_file():
        return ["root pom.xml is missing"]
    if not workflow_path.is_file():
        return [".github/workflows/publish.yml is missing"]

    try:
        pom = ET.parse(pom_path).getroot()
    except ET.ParseError as error:
        return [f"root pom.xml is invalid: {error}"]

    distribution = pom.find("m:distributionManagement", namespaces=NS)
    if distribution is None:
        errors.append("root pom.xml has no distributionManagement")
    else:
        for section in ("repository", "snapshotRepository"):
            entry = distribution.find(f"m:{section}", namespaces=NS)
            if entry is None:
                errors.append(f"distributionManagement/{section} is missing")
                continue
            server_id = entry.findtext("m:id", namespaces=NS)
            url = entry.findtext("m:url", namespaces=NS)
            if server_id != "github":
                errors.append(f"distributionManagement/{section} must use server id 'github'")
            if url != CANONICAL_REPOSITORY:
                errors.append(
                    f"distributionManagement/{section} must publish to {CANONICAL_REPOSITORY}; found {url!r}"
                )

    workflow = workflow_path.read_text(encoding="utf-8")
    required_markers = {
        "GitHub Packages write permission": "packages: write",
        "Maven server credential id": "server-id: github",
        "Maven deploy invocation": "./mvnw deploy",
    }
    for label, marker in required_markers.items():
        if marker not in workflow:
            errors.append(f"publish workflow is missing {label} ({marker!r})")

    for label, content in (("root pom.xml", pom_path.read_text(encoding="utf-8")),
                           ("publish workflow", workflow)):
        if LEGACY_REPOSITORY in content:
            errors.append(f"{label} still references the archived Framework package endpoint")

    return errors


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=Path(__file__).resolve().parents[1])
    args = parser.parse_args()

    errors = verify(args.root.resolve())
    if errors:
        print("Canonical Maven publication policy failed:", file=sys.stderr)
        for error in errors:
            print(f"  - {error}", file=sys.stderr)
        return 1

    print("Validated canonical Maven release/snapshot endpoints and GitHub Packages publisher.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
