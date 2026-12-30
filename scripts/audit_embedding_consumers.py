#!/usr/bin/env python3
"""Inventory source and resource references to the Andalus embedding artifact.

This is a lexical source scan, not a Java compiler or Maven dependency resolver.
It reports every matching line so reviewers can inspect imports, fully-qualified
references, descriptors, comments and configuration without treating absence of
a simple import as proof that a dependency is unnecessary.
"""
from __future__ import annotations

import argparse
import json
import pathlib
import re
import xml.etree.ElementTree as ET
from collections import Counter
from dataclasses import asdict, dataclass

DEFAULT_MODULES = (
    "runtime/andalus-memory-runtime",
    "runtime/andalus-runtime-core",
)
PACKAGE_PATTERN = re.compile(r"tech\.kayys\.andalus\.embedding(?:\.[A-Za-z_$][\w$]*)*")
ARTIFACT_PATTERN = re.compile(r"<artifactId>\s*andalus-embedding\s*</artifactId>")


@dataclass
class Reference:
    module: str
    path: str
    area: str
    line: int
    kind: str
    text: str


def classify_line(line: str, suffix: str, area: str) -> str:
    stripped = line.strip()
    if area == "pom" and suffix == ".xml" and ARTIFACT_PATTERN.search(line):
        return "maven-artifact-coordinate"
    if area in {"resources", "test-resources"}:
        return "resource-or-configuration-reference"
    if stripped.startswith("import ") and "tech.kayys.andalus.embedding" in line:
        return "java-import"
    if "tech.kayys.andalus.embedding" in line:
        return "fully-qualified-or-textual-reference"
    if area in {"main", "test"} and suffix == ".java":
        if stripped.startswith("import ") and "tech.kayys.andalus.embedding" in line:
            return "java-import"
        if "tech.kayys.andalus.embedding" in line:
            return "fully-qualified-or-textual-reference"
    return "resource-or-configuration-reference"


def scan_module(root: pathlib.Path, module: str) -> tuple[list[Reference], dict[str, int]]:
    module_path = root / module
    references: list[Reference] = []
    counts = {"java_main_files": 0, "java_test_files": 0, "resource_files": 0}
    if not module_path.is_dir():
        return references, counts

    for source_root, area in (
        (module_path / "src/main/java", "main"),
        (module_path / "src/test/java", "test"),
        (module_path / "src/main/resources", "resources"),
        (module_path / "src/test/resources", "test-resources"),
    ):
        if not source_root.is_dir():
            continue
        for path in sorted(source_root.rglob("*")):
            if not path.is_file():
                continue
            if area in {"main", "test"} and path.suffix == ".java":
                counts["java_main_files" if area == "main" else "java_test_files"] += 1
            elif area in {"resources", "test-resources"}:
                counts["resource_files"] += 1
            try:
                lines = path.read_text(encoding="utf-8").splitlines()
            except (UnicodeDecodeError, OSError):
                continue
            for number, line in enumerate(lines, start=1):
                package_match = PACKAGE_PATTERN.search(line)
                if package_match:
                    references.append(Reference(
                        module, path.relative_to(root).as_posix(), area, number,
                        classify_line(line, path.suffix, area), line.strip()[:500],
                    ))

    pom = module_path / "pom.xml"
    if pom.is_file():
        try:
            document = ET.parse(pom).getroot()
            for element in document.iter():
                if element.tag.rsplit("}", 1)[-1] == "artifactId" and (element.text or "").strip() == "andalus-embedding":
                    references.append(Reference(
                        module, pom.relative_to(root).as_posix(), "pom", 0,
                        "maven-artifact-coordinate", "artifactId=andalus-embedding",
                    ))
        except ET.ParseError as error:
            references.append(Reference(
                module, pom.relative_to(root).as_posix(), "pom", 0,
                "invalid-pom", str(error),
            ))
    return references, counts


def scan(root: pathlib.Path, modules: tuple[str, ...] = DEFAULT_MODULES) -> dict[str, object]:
    all_references: list[Reference] = []
    module_counts: dict[str, dict[str, int]] = {}
    for module in modules:
        references, counts = scan_module(root, module)
        all_references.extend(references)
        module_counts[module] = counts
    return {
        "schema_version": 1,
        "scan_type": "lexical-source-and-resource-inventory",
        "modules": module_counts,
        "reference_count": len(all_references),
        "references_by_kind": dict(sorted(Counter(item.kind for item in all_references).items())),
        "references": [asdict(item) for item in all_references],
        "limitations": [
            "This scan does not resolve Java symbols, generated sources, reflection, CDI/Jandex discovery or transitive Maven dependencies.",
            "A textual match may be a comment or documentation; inspect each reported line.",
            "No match is not proof that a dependency is unused.",
            "POM declarations are source declarations, not effective Maven model evidence.",
        ],
    }


def render_markdown(report: dict[str, object]) -> str:
    modules = report["modules"]
    references = report["references"]
    lines = [
        "# Embedding consumer source-reference scan",
        "",
        "> Generated by scripts/audit_embedding_consumers.py. Lexical evidence only; not a compiler or effective Maven model.",
        "",
        "## Scope",
        "",
    ]
    for module, counts in modules.items():
        lines.append(
            f"- `{module}`: {counts['java_main_files']} main Java files, "
            f"{counts['java_test_files']} test Java files, {counts['resource_files']} resource files"
        )
    lines.extend([
        "",
        f"- Matching lines: **{report['reference_count']}**",
        "",
        "## References",
        "",
        "| Module | Area | Kind | File:line | Matching line |",
        "|---|---|---|---|---|",
    ])
    for item in references:
        safe = lambda value: str(value).replace("|", "\\|").replace("\n", " ")
        location = f"`{safe(item['path'])}:{item['line'] or 'POM'}`"
        lines.append(
            f"| `{safe(item['module'])}` | {safe(item['area'])} | {safe(item['kind'])} "
            f"| {location} | {safe(item['text'])} |"
        )
    lines.extend(["", "## Limitations", ""])
    lines.extend(f"- {item}" for item in report["limitations"])
    lines.append("")
    return "\n".join(lines)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=pathlib.Path, default=pathlib.Path.cwd())
    parser.add_argument("--module", action="append", dest="modules")
    parser.add_argument("--output-dir", type=pathlib.Path)
    args = parser.parse_args()
    root = args.root.resolve()
    report = scan(root, tuple(args.modules or DEFAULT_MODULES))
    markdown = render_markdown(report)
    if args.output_dir:
        output = args.output_dir if args.output_dir.is_absolute() else root / args.output_dir
        output.mkdir(parents=True, exist_ok=True)
        (output / "embedding-consumer-source-scan.json").write_text(
            json.dumps(report, indent=2) + "\n", encoding="utf-8"
        )
        (output / "embedding-consumer-source-scan.md").write_text(markdown + "\n", encoding="utf-8")
        print(f"Wrote embedding source scan ({report['reference_count']} matches) to {output}")
    else:
        print(markdown)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
