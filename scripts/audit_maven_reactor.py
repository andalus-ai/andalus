#!/usr/bin/env python3
"""Inventory Maven POMs and modules reachable from the repository root reactor.

Uses only the Python standard library. Run from any directory:
  python3 scripts/audit_maven_reactor.py
  python3 scripts/audit_maven_reactor.py --output docs/architecture/MAVEN_REACTOR_INVENTORY.md
  python3 scripts/audit_maven_reactor.py --fail-on-missing
"""
from __future__ import annotations

import argparse
import pathlib
import sys
import xml.etree.ElementTree as ET
from dataclasses import dataclass, field
from typing import Iterable

FIRST_PARTY_GROUP = "tech.kayys.andalus"


def local_name(element: ET.Element) -> str:
    return element.tag.rsplit("}", 1)[-1]


def child(element: ET.Element | None, name: str) -> ET.Element | None:
    if element is None:
        return None
    return next((item for item in element if local_name(item) == name), None)


def children(element: ET.Element | None, name: str) -> list[ET.Element]:
    if element is None:
        return []
    return [item for item in element if local_name(item) == name]


def value(element: ET.Element | None, name: str) -> str:
    item = child(element, name)
    return (item.text or "").strip() if item is not None else ""


@dataclass
class Dependency:
    artifact: str
    version: str
    scope: str
    optional: bool


@dataclass
class Project:
    path: pathlib.Path
    group: str
    artifact: str
    version: str
    packaging: str
    parent: str
    default_modules: list[str] = field(default_factory=list)
    profile_modules: list[tuple[str, str]] = field(default_factory=list)
    dependencies: list[Dependency] = field(default_factory=list)

    @property
    def gav(self) -> str:
        return f"{self.group}:{self.artifact}:{self.version}"


def parse_project(path: pathlib.Path) -> Project:
    root = ET.parse(path).getroot()
    parent = child(root, "parent")
    group = value(root, "groupId") or value(parent, "groupId")
    version = value(root, "version") or value(parent, "version")
    artifact = value(root, "artifactId")
    packaging = value(root, "packaging") or "jar"
    parent_gav = ":".join(
        (value(parent, "groupId"), value(parent, "artifactId"), value(parent, "version"))
    ) if parent is not None else ""

    module_block = child(root, "modules")
    default_modules = [
        (item.text or "").strip() for item in children(module_block, "module")
    ]
    profile_modules: list[tuple[str, str]] = []
    for profile in children(child(root, "profiles"), "profile"):
        profile_id = value(profile, "id") or "(unnamed profile)"
        profile_block = child(profile, "modules")
        profile_modules.extend(
            (((item.text or "").strip()), profile_id)
            for item in children(profile_block, "module")
        )

    dependencies: list[Dependency] = []
    for item in children(child(root, "dependencies"), "dependency"):
        if value(item, "groupId") != FIRST_PARTY_GROUP:
            continue
        dependencies.append(
            Dependency(
                artifact=value(item, "artifactId"),
                version=value(item, "version"),
                scope=value(item, "scope") or "compile",
                optional=value(item, "optional").lower() == "true",
            )
        )

    return Project(
        path=path,
        group=group,
        artifact=artifact,
        version=version,
        packaging=packaging,
        parent=parent_gav,
        default_modules=default_modules,
        profile_modules=profile_modules,
        dependencies=dependencies,
    )


def module_pom(parent_pom: pathlib.Path, module: str) -> pathlib.Path:
    module_path = pathlib.Path(module)
    if module_path.name == "pom.xml":
        return (parent_pom.parent / module_path).resolve()
    return (parent_pom.parent / module_path / "pom.xml").resolve()


def inventory(
    root_dir: pathlib.Path,
) -> tuple[list[tuple[Project, str]], list[str], list[pathlib.Path]]:
    all_poms = sorted(
        path.resolve()
        for path in root_dir.rglob("pom.xml")
        if not any(part in {".git", "target"} for part in path.parts)
    )
    root_pom = (root_dir / "pom.xml").resolve()
    if root_pom not in all_poms:
        raise FileNotFoundError(f"Root Maven POM not found: {root_pom}")

    status: dict[pathlib.Path, str] = {}
    missing: list[str] = []

    def visit(pom: pathlib.Path, classification: str) -> None:
        pom = pom.resolve()
        previous = status.get(pom)
        if previous == "default" or previous == classification:
            return
        status[pom] = classification
        if not pom.exists():
            try:
                missing.append(pom.relative_to(root_dir.resolve()).as_posix())
            except ValueError:
                missing.append(str(pom))
            return
        project = parse_project(pom)
        for module in project.default_modules:
            visit(module_pom(pom, module), classification)
        for module, _profile_id in project.profile_modules:
            visit(module_pom(pom, module), "profile")

    visit(root_pom, "default")

    rows = [
        (parse_project(pom), status.get(pom, "orphan"))
        for pom in all_poms
    ]
    return rows, sorted(set(missing)), all_poms


def markdown(root_dir: pathlib.Path) -> tuple[str, list[str]]:
    rows, missing, all_poms = inventory(root_dir)
    counts = {
        key: sum(status == key for _, status in rows)
        for key in ("default", "profile", "orphan")
    }
    gav_paths: dict[str, list[str]] = {}
    for project, _status in rows:
        gav_paths.setdefault(project.gav, []).append(
            project.path.relative_to(root_dir).as_posix()
        )
    duplicates = {gav: paths for gav, paths in gav_paths.items() if len(paths) > 1}

    lines = [
        "# Maven reactor and artifact inventory",
        "",
        "> Generated by `scripts/audit_maven_reactor.py`. Re-run after changing Maven modules or POM coordinates.",
        "> This is a POM-source inventory, not Maven's interpolated effective model; property expressions remain literal. Use Maven effective-POM and dependency-tree output to verify resolved versions.",
        "",
        "## Summary",
        "",
        f"- POM files discovered: **{len(all_poms)}**",
        f"- Default root-reactor POMs: **{counts['default']}**",
        f"- Profile-only reachable POMs: **{counts['profile']}**",
        f"- POMs not reachable from the root reactor: **{counts['orphan']}**",
        f"- Declared module paths without a POM: **{len(missing)}**",
        f"- Duplicate literal GAVs in the repository: **{len(duplicates)}**",
        "",
        "## POM inventory",
        "",
        "| Classification | Path | GAV | Packaging | Parent | First-party dependencies |",
        "|---|---|---|---|---|---|",
    ]
    for project, classification in rows:
        path = project.path.relative_to(root_dir).as_posix()
        deps = ", ".join(
            f"{dep.artifact}:{dep.version or '(no version)'}"
            + (f" [{dep.scope}]" if dep.scope != "compile" else "")
            + (" [optional]" if dep.optional else "")
            for dep in project.dependencies
        ) or "—"
        deps = deps.replace("|", "\\|")
        lines.append(
            f"| {classification} | `{path}` | `{project.gav}` | `{project.packaging}` "
            f"| `{project.parent or '—'}` | {deps} |"
        )

    lines.extend(["", "## Missing declared modules", ""])
    lines.extend(f"- `{item}`" for item in missing) if missing else lines.append("- None")
    lines.extend(["", "## Duplicate literal GAVs", ""])
    if duplicates:
        for gav, paths in sorted(duplicates.items()):
            lines.append(f"- `{gav}`: " + ", ".join(f"`{path}`" for path in paths))
    else:
        lines.append("- None")
    lines.append("")
    return "\n".join(lines), missing


def main(argv: Iterable[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=pathlib.Path, default=pathlib.Path.cwd())
    parser.add_argument("--output", type=pathlib.Path)
    parser.add_argument("--fail-on-missing", action="store_true")
    args = parser.parse_args(argv)
    root_dir = args.root.resolve()
    report, missing = markdown(root_dir)
    if args.output:
        output = args.output if args.output.is_absolute() else root_dir / args.output
        output.parent.mkdir(parents=True, exist_ok=True)
        output.write_text(report + "\n", encoding="utf-8")
        print(f"Wrote {output}")
    else:
        print(report)
    if args.fail_on_missing and missing:
        print(
            f"ERROR: {len(missing)} declared module path(s) have no POM.",
            file=sys.stderr,
        )
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
