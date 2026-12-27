#!/usr/bin/env python3
"""Report explicit Maven project-version declarations across the repository.

This is a source-POM audit, not Maven model interpolation. It deliberately does
not rewrite POMs or fail on findings until effective-POM evidence and reviewed
exceptions are available.
"""
from __future__ import annotations

import argparse
import json
import pathlib
import xml.etree.ElementTree as ET
from collections import Counter
from dataclasses import asdict, dataclass


def local_name(element: ET.Element) -> str:
    return element.tag.rsplit("}", 1)[-1]


def child(element: ET.Element | None, name: str) -> ET.Element | None:
    if element is None:
        return None
    return next((item for item in element if local_name(item) == name), None)


def value(element: ET.Element | None, name: str) -> str:
    item = child(element, name)
    return (item.text or "").strip() if item is not None else ""


@dataclass
class Finding:
    path: str
    group_id: str
    artifact_id: str
    parent_group_id: str
    parent_artifact_id: str
    parent_version: str
    declared_project_version: str
    effective_source_version: str
    classification: str
    note: str


def classify(path: str, root: ET.Element) -> Finding:
    parent = child(root, "parent")
    group = value(root, "groupId") or value(parent, "groupId")
    artifact = value(root, "artifactId")
    parent_group = value(parent, "groupId")
    parent_artifact = value(parent, "artifactId")
    parent_version = value(parent, "version")
    declared = value(root, "version")

    if parent is None:
        classification = "root-or-standalone"
        effective = declared
        note = "No parent POM; this declaration establishes this project's version."
    elif not declared:
        classification = "inherited"
        effective = parent_version
        note = "Project version is inherited from the declared parent."
    elif not parent_version:
        classification = "parent-version-unresolved"
        effective = declared
        note = "Child declares a version but parent version is absent; inspect Maven model resolution."
    elif declared == parent_version:
        classification = "redundant-explicit"
        effective = declared
        note = "Child repeats the exact parent version expression; verify no intentional publication boundary before cleanup."
    elif "${" in declared or "${" in parent_version:
        classification = "expression-divergence-review"
        effective = declared
        note = "Child and parent version expressions differ; source text alone cannot establish resolved equality."
    else:
        classification = "literal-override"
        effective = declared
        note = "Child literal version differs from parent literal version; verify intentional independent versioning."
    return Finding(
        path=path,
        group_id=group,
        artifact_id=artifact,
        parent_group_id=parent_group,
        parent_artifact_id=parent_artifact,
        parent_version=parent_version,
        declared_project_version=declared,
        effective_source_version=effective,
        classification=classification,
        note=note,
    )


def scan(root: pathlib.Path) -> list[Finding]:
    findings: list[Finding] = []
    for pom in sorted(root.rglob("pom.xml")):
        if any(part in {".git", "target"} for part in pom.parts):
            continue
        try:
            document = ET.parse(pom).getroot()
        except ET.ParseError as error:
            findings.append(Finding(
                path=pom.relative_to(root).as_posix(), group_id="", artifact_id="",
                parent_group_id="", parent_artifact_id="", parent_version="",
                declared_project_version="", effective_source_version="",
                classification="invalid-pom", note=str(error),
            ))
            continue
        findings.append(classify(pom.relative_to(root).as_posix(), document))
    return findings


def render_markdown(findings: list[Finding]) -> str:
    counts = Counter(item.classification for item in findings)
    lines = [
        "# Maven project-version declaration audit",
        "",
        "> Generated from source POMs. This is not an effective Maven model and does not prove resolved versions.",
        "> No POMs are changed and no finding is treated as an error by this report-only audit.",
        "",
        "## Summary",
        "",
        f"- POMs scanned: **{len(findings)}**",
    ]
    lines.extend(f"- {name}: **{counts[name]}**" for name in sorted(counts))
    lines.extend([
        "",
        "## Findings",
        "",
        "| Classification | POM | Artifact | Parent version | Declared project version | Interpretation |",
        "|---|---|---|---|---|---|",
    ])
    for item in findings:
        safe = lambda value: value.replace("|", "\\|").replace("\n", " ")
        artifact = f"{item.group_id}:{item.artifact_id}"
        lines.append(
            f"| {item.classification} | `{safe(item.path)}` | `{safe(artifact)}` "
            f"| `{safe(item.parent_version or '—')}` | `{safe(item.declared_project_version or '—')}` "
            f"| {safe(item.note)} |"
        )
    lines.append("")
    return "\n".join(lines)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=pathlib.Path, default=pathlib.Path.cwd())
    parser.add_argument("--output-dir", type=pathlib.Path)
    args = parser.parse_args()
    root = args.root.resolve()
    findings = scan(root)
    markdown = render_markdown(findings)
    if args.output_dir:
        output = args.output_dir if args.output_dir.is_absolute() else root / args.output_dir
        output.mkdir(parents=True, exist_ok=True)
        (output / "maven-project-version-audit.md").write_text(markdown + "\n", encoding="utf-8")
        (output / "maven-project-version-audit.json").write_text(
            json.dumps([asdict(item) for item in findings], indent=2) + "\n",
            encoding="utf-8",
        )
        print(f"Wrote Maven project-version audit for {len(findings)} POM(s) to {output}")
    else:
        print(markdown)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
