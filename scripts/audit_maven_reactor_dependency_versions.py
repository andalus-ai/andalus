#!/usr/bin/env python3
"""Report literal first-party dependency versions against the active Maven reactor."""
from __future__ import annotations
import argparse, json, pathlib, xml.etree.ElementTree as ET
from dataclasses import asdict, dataclass

FIRST_PARTY_GROUP = "tech.kayys.andalus"

def child(e, name):
    return next((x for x in e if x.tag.rsplit("}", 1)[-1] == name), None) if e is not None else None

def children(e, name):
    return [x for x in e if x.tag.rsplit("}", 1)[-1] == name] if e is not None else []

def value(e, name):
    x = child(e, name)
    return (x.text or "").strip() if x is not None else ""

@dataclass(frozen=True)
class Project:
    path: str
    group: str
    artifact: str
    version: str
    profile_only: bool = False

@dataclass(frozen=True)
class Finding:
    path: str
    section: str
    artifact: str
    declared_version: str
    reactor_version: str
    classification: str
    note: str

def parse_project(path, root, profile_only):
    doc = ET.parse(path).getroot()
    parent = child(doc, "parent")
    group = value(doc, "groupId") or value(parent, "groupId")
    version = value(doc, "version") or value(parent, "version")
    artifact = value(doc, "artifactId")
    modules = [(x.text or "").strip() for x in children(child(doc, "modules"), "module")]
    profile_modules = []
    for profile in children(child(doc, "profiles"), "profile"):
        pid = value(profile, "id") or "(unnamed profile)"
        profile_modules.extend(((x.text or "").strip(), pid) for x in children(child(profile, "modules"), "module"))
    sections = []
    deps = child(doc, "dependencies")
    managed = child(child(doc, "dependencyManagement"), "dependencies")
    if deps is not None: sections.append(("dependencies", deps))
    if managed is not None: sections.append(("dependencyManagement", managed))
    return Project(path.relative_to(root).as_posix(), group, artifact, version, profile_only), modules, profile_modules, sections

def module_pom(parent_pom, module):
    p = pathlib.Path(module)
    if p.name != "pom.xml": p = p / "pom.xml"
    return (parent_pom.parent / p).resolve()

def scan(root):
    root = root.resolve()
    if not (root / "pom.xml").is_file(): raise FileNotFoundError(f"Root POM not found: {root / 'pom.xml'}")
    projects, sections, missing, visited = [], [], [], {}
    def visit(pom, profile_only=False):
        pom = pom.resolve()
        if pom in visited and (visited[pom] is False or profile_only): return
        visited[pom] = profile_only
        if not pom.is_file():
            missing.append(pom.relative_to(root).as_posix()); return
        project, modules, profile_modules, dep_sections = parse_project(pom, root, profile_only)
        projects.append(project)
        sections.extend((project, label, block) for label, block in dep_sections)
        for module in modules: visit(module_pom(pom, module), profile_only)
        for module, _ in profile_modules: visit(module_pom(pom, module), True)
    visit(root / "pom.xml")
    reactor = {(p.group, p.artifact): p for p in projects}
    findings = []
    for project, section, block in sections:
        for dep in children(block, "dependency"):
            group, artifact, declared = value(dep, "groupId"), value(dep, "artifactId"), value(dep, "version")
            target = reactor.get((group, artifact))
            if group != FIRST_PARTY_GROUP or not artifact or target is None or not declared or "${" in declared:
                continue
            if "${" in target.version:
                kind, note = "target-version-expression-review", "Target version is an expression; effective Maven model is required."
            elif declared == target.version:
                kind, note = "literal-match", "Literal matches the reactor source version; property-based alignment may improve maintainability."
            else:
                kind, note = "literal-mismatch", "Declared literal differs from the reactor source version; verify effective Maven model before changing."
            findings.append(Finding(project.path, section, artifact, declared, target.version, kind, note))
    return projects, findings, sorted(set(missing))

def render(projects, findings, missing):
    kinds = ("literal-mismatch", "literal-match", "target-version-expression-review")
    counts = {k: sum(x.classification == k for x in findings) for k in kinds}
    lines = ["# First-party Maven reactor dependency-version audit", "",
      "> Source-POM report only; Maven properties, inherited dependency management, imported BOMs and effective models are not resolved.",
      "> Profile-only modules are included as potential reactor members. This report never rewrites POMs or fails a release.", "",
      "## Summary", "", f"- Reactor projects: **{len(projects)}**",
      f"- Literal mismatches: **{counts[kinds[0]]}**", f"- Literal matches: **{counts[kinds[1]]}**",
      f"- Target expressions needing review: **{counts[kinds[2]]}**", f"- Missing declared modules: **{len(missing)}**", "",
      "## Findings", "", "| Classification | Source POM | Section | Artifact | Declared | Reactor source version | Interpretation |",
      "|---|---|---|---|---|---|---|"]
    for x in findings:
        safe = lambda s: s.replace("|", "\\|").replace("\n", " ")
        lines.append(f"| {x.classification} | `{safe(x.path)}` | {x.section} | `{x.artifact}` | `{x.declared_version}` | `{x.reactor_version}` | {safe(x.note)} |")
    lines += ["", "## Missing modules", ""]
    lines.extend(f"- `{p}`" for p in missing) if missing else lines.append("- None")
    return "\n".join(lines) + "\n"

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=pathlib.Path, default=pathlib.Path.cwd())
    parser.add_argument("--output-dir", type=pathlib.Path)
    args = parser.parse_args()
    projects, findings, missing = scan(args.root)
    report = render(projects, findings, missing)
    if args.output_dir:
        output = args.output_dir if args.output_dir.is_absolute() else args.root / args.output_dir
        output.mkdir(parents=True, exist_ok=True)
        (output / "first-party-maven-dependency-audit.md").write_text(report, encoding="utf-8")
        (output / "first-party-maven-dependency-audit.json").write_text(json.dumps([asdict(x) for x in findings], indent=2) + "\n", encoding="utf-8")
        print(f"Wrote audit for {len(projects)} reactor projects to {output}")
    else: print(report)
    return 0

if __name__ == "__main__": raise SystemExit(main())
