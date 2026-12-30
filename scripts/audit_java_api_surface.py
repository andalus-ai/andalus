#!/usr/bin/env python3
"""Inventory Java public/protected source declarations for compatibility review.

This is a lexical source inventory, not a Java compiler, javap output, or binary
compatibility proof. It deliberately records declaration text and source lines.
"""
from __future__ import annotations

import argparse
import json
import pathlib
import re
from collections import Counter

DEFAULT_MODULES = ("framework/andalus-embedding",)
VISIBILITY = re.compile(r"^\s*(public|protected)\b")
TYPE_DECLARATION = re.compile(
    r"\b(class|interface|enum|record)\s+([A-Za-z_$][\w$]*)|"
    r"\b@interface\s+([A-Za-z_$][\w$]*)"
)


def _is_comment_or_annotation(line: str) -> bool:
    stripped = line.strip()
    return (not stripped or stripped.startswith(("//", "*", "/*", "*/", "@")))


def _declaration_end(buffer: str) -> bool:
    # A declaration signature ends at its first top-level opening brace or
    # semicolon. This lexical rule is intentionally conservative and does not
    # attempt to parse Java expressions or generic type syntax.
    return "{" in buffer or ";" in buffer


def scan_module(root: pathlib.Path, module: str) -> dict[str, object]:
    base = root / module
    java_root = base / "src/main/java"
    declarations: list[dict[str, object]] = []
    source_files = 0
    if java_root.is_dir():
        for path in sorted(java_root.rglob("*.java")):
            source_files += 1
            try:
                lines = path.read_text(encoding="utf-8").splitlines()
            except (OSError, UnicodeDecodeError):
                continue
            package = ""
            for index, line in enumerate(lines):
                if line.strip().startswith("package "):
                    package = line.strip().removesuffix(";").removeprefix("package ").strip()
                    break

            i = 0
            while i < len(lines):
                line = lines[i]
                if not VISIBILITY.match(line) or _is_comment_or_annotation(line):
                    i += 1
                    continue
                start = i
                parts = [line.strip()]
                # Gather multiline signatures, but never consume an entire
                # method body: only the signature through its first { or ;.
                while not _declaration_end(" ".join(parts)) and i + 1 < len(lines):
                    i += 1
                    candidate = lines[i].strip()
                    if candidate.startswith(("//", "*")):
                        continue
                    parts.append(candidate)
                declaration = re.sub(r"\s+", " ", " ".join(parts)).strip()
                match = TYPE_DECLARATION.search(declaration)
                if match:
                    kind = "type"
                    name = match.group(2) or match.group(3)
                elif "(" in declaration:
                    kind = "constructor-or-method"
                    before_paren = declaration.split("(", 1)[0].rstrip()
                    name_match = re.search(r"([A-Za-z_$][\w$]*)$", before_paren)
                    name = name_match.group(1) if name_match else None
                elif ";" in declaration or "=" in declaration:
                    kind = "field-or-constant"
                    field_match = re.search(r"([A-Za-z_$][\w$]*)\s*(?:=|;)", declaration)
                    name = field_match.group(1) if field_match else None
                else:
                    kind = "other"
                    name = None
                declarations.append({
                    "module": module,
                    "path": path.relative_to(root).as_posix(),
                    "package": package,
                    "line": start + 1,
                    "visibility": VISIBILITY.match(line).group(1),
                    "kind": kind,
                    "name": name,
                    "declaration": declaration[:1200],
                })
                i += 1
    return {
        "module": module,
        "java_main_files": source_files,
        "declaration_count": len(declarations),
        "declarations": declarations,
    }


def scan(root: pathlib.Path, modules: tuple[str, ...] = DEFAULT_MODULES) -> dict[str, object]:
    module_reports = [scan_module(root, module) for module in modules]
    declarations = [item for report in module_reports for item in report["declarations"]]
    return {
        "schema_version": 1,
        "inventory_type": "java-public-protected-source-declarations",
        "binary_compatibility_baseline": False,
        "modules": module_reports,
        "declaration_count": len(declarations),
        "counts_by_kind": dict(sorted(Counter(item["kind"] for item in declarations).items())),
        "limitations": [
            "Source declarations are not compiled JVM signatures and do not prove binary compatibility.",
            "The scanner is lexical; inspect multiline, nested, generic, annotation and record declarations manually.",
            "Implicitly public interface members without an explicit public/protected modifier are not captured.",
            "Inherited members, generated sources, compiler bridges, synthetic members and runtime-visible annotations are not resolved.",
            "A real binary baseline requires compiled classes or a verified released JAR and a bytecode-level tool such as javap, japicmp or Revapi.",
        ],
    }


def render_markdown(report: dict[str, object]) -> str:
    lines = [
        "# Embedding public/protected source declaration inventory",
        "",
        "> Preliminary source-level inventory only. This is not a binary API baseline.",
        "",
        f"- Source declarations: **{report['declaration_count']}**",
        f"- Modules scanned: **{len(report['modules'])}**",
        "",
        "## Declarations",
        "",
        "| Visibility | Kind | Type/package | File:line | Declaration |",
        "|---|---|---|---|---|",
    ]
    for module in report["modules"]:
        for item in module["declarations"]:
            declaration = str(item["declaration"]).replace("|", "\\|")
            owner = item["package"] or "(default package)"
            lines.append(
                f"| {item['visibility']} | {item['kind']} | "
                f"`{owner}` | `{item['path']}:{item['line']}` | {declaration} |"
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
        (output / "embedding-public-api-source.json").write_text(
            json.dumps(report, indent=2) + "\n", encoding="utf-8"
        )
        (output / "embedding-public-api-source.md").write_text(markdown, encoding="utf-8")
        print(f"Wrote {report['declaration_count']} source declarations to {output}")
    else:
        print(markdown)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
