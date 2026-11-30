#!/usr/bin/env python3
"""Generate a report-only graph of first-party Maven module dependencies."""
import argparse, json
import xml.etree.ElementTree as ET
from collections import defaultdict
from pathlib import Path

NS = {"m": "http://maven.apache.org/POM/4.0.0"}
SKIP_DIRS = {".git", "target", "build", "node_modules", ".gradle", "aljabr", "gamelan", "aqli", "_aqli", "_andalus-framework", "suling"}

def value(parent, path):
    node = parent.find(path, NS)
    return (node.text or "").strip() if node is not None else None

def read_project(path, repo):
    try:
        root = ET.parse(path).getroot()
    except (ET.ParseError, OSError):
        return None
    group = value(root, "m:groupId") or value(root, "m:parent/m:groupId")
    artifact = value(root, "m:artifactId")
    version = value(root, "m:version") or value(root, "m:parent/m:version")
    if not group or not artifact:
        return None
    deps = []
    container = root.find("m:dependencies", NS)
    if container is not None:
        for dep in container.findall("m:dependency", NS):
            dg, da = value(dep, "m:groupId"), value(dep, "m:artifactId")
            if dg and da:
                deps.append({"group_id": dg, "artifact_id": da, "version": value(dep, "m:version"),
                             "scope": value(dep, "m:scope") or "compile",
                             "optional": value(dep, "m:optional") == "true"})
    return {"pom": path.relative_to(repo).as_posix(), "group_id": group, "artifact_id": artifact, "version": version,
            "packaging": value(root, "m:packaging") or "jar", "dependencies": deps}

def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--output-dir", default="governance-reports")
    args = parser.parse_args()
    repo = Path.cwd().resolve()
    out = repo / args.output_dir
    out.mkdir(parents=True, exist_ok=True)
    skip = SKIP_DIRS
    projects = []
    for pom in sorted(repo.rglob("pom.xml")):
        if any(part in skip for part in pom.relative_to(repo).parts):
            continue
        item = read_project(pom, repo)
        if item:
            projects.append(item)
    root = read_project(repo / "pom.xml", repo) if (repo / "pom.xml").is_file() else None
    group = root["group_id"] if root else "tech.kayys.andalus"
    projects = [p for p in projects if p["group_id"] == group]
    by_artifact = defaultdict(list)
    for p in projects:
        by_artifact[p["artifact_id"]].append(p)
    modules, edges, unresolved = [], [], []
    inbound = defaultdict(int)
    for p in projects:
        internal = []
        for dep in p["dependencies"]:
            if dep["group_id"] != group:
                continue
            edge = {"from": p["artifact_id"], "to": dep["artifact_id"], "version": dep["version"],
                    "scope": dep["scope"], "optional": dep["optional"],
                    "resolved_in_reactor": dep["artifact_id"] in by_artifact}
            edges.append(edge)
            internal.append(edge)
            if edge["resolved_in_reactor"]:
                inbound[dep["artifact_id"]] += 1
            else:
                unresolved.append({"from": p["artifact_id"], "to": dep["artifact_id"],
                                   "declared_version": dep["version"]})
        modules.append({k: p[k] for k in ("pom", "group_id", "artifact_id", "version", "packaging")} |
                       {"internal_dependencies": internal})
    report = {"schema_version": 1, "mode": "report-only", "first_party_group_id": group,
              "module_count": len(modules), "internal_dependency_edge_count": len(edges),
              "modules": modules, "edges": edges, "first_party_dependencies_not_found_in_reactor": unresolved,
              "notes": ["Direct POM declarations only; not a resolved transitive dependency graph.",
                        "Parent dependencyManagement and Maven property interpolation are not expanded.",
                        "External composite-build checkouts are excluded.",
                        "Unresolved first-party dependencies may be supplied by another repository."]}
    (out / "first-party-dependency-graph.json").write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    lines = ["# First-party Maven dependency graph", "", "- Group: " + group,
             "- Modules scanned: " + str(len(modules)),
             "- Internal direct dependency declarations: " + str(len(edges)),
             "- Mode: report-only", "", "## Modules and direct internal dependencies", "",
             "| Module | Internal dependencies | Inbound references |", "|---|---|---:|"]
    for p in sorted(modules, key=lambda x: x["artifact_id"]):
        targets = ", ".join(sorted({e["to"] for e in p["internal_dependencies"]})) or "—"
        lines.append("| " + p["artifact_id"] + " | " + targets + " | " + str(inbound[p["artifact_id"]]) + " |")
    lines += ["", "## First-party dependencies not found in this reactor", ""]
    if unresolved:
        for item in sorted(unresolved, key=lambda x: (x["from"], x["to"])):
            lines.append("- " + item["from"] + " -> " + item["to"] +
                         " (declared version: " + str(item["declared_version"] or "inherited/property") + ")")
    else:
        lines.append("- None detected.")
    lines += ["", "## Interpretation limits", "",
              "- Direct POM declarations only; transitive resolution is not represented.",
              "- Dependency-management versions and properties are not interpolated.",
              "- An edge is not automatically an architecture violation; classify intent before enforcing.",
              "- This report does not include external group IDs, licenses, vulnerabilities, or duplicate classes.", ""]
    (out / "first-party-dependency-graph.md").write_text("\n".join(lines), encoding="utf-8")
    print("Wrote dependency graph for " + str(len(modules)) + " modules and " + str(len(edges)) +
          " internal dependency declarations to " + str(out))
    return 0

if __name__ == "__main__":
    raise SystemExit(main())
