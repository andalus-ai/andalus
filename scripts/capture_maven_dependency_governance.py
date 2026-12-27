#!/usr/bin/env python3
"""Capture reactor-wide Maven effective-POM and resolved dependency-tree evidence.

The reports are diagnostic artifacts, not a release gate. Both Maven commands
are executed independently and their exact exit codes are preserved in JSON.
"""
from __future__ import annotations

import argparse
import json
import pathlib
import subprocess
import sys
from typing import Sequence


def run_capture(
    root: pathlib.Path,
    output_file: pathlib.Path,
    command: Sequence[str],
) -> dict[str, object]:
    """Run one Maven evidence command and persist combined output and status."""
    try:
        result = subprocess.run(
            list(command),
            cwd=root,
            text=True,
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
            check=False,
        )
        output_file.write_text(result.stdout or "", encoding="utf-8")
        return {
            "command": list(command),
            "exit_code": result.returncode,
            "output_file": output_file.name,
            "output_bytes": output_file.stat().st_size,
        }
    except OSError as error:
        message = f"Unable to execute Maven command: {error}\n"
        output_file.write_text(message, encoding="utf-8")
        return {
            "command": list(command),
            "exit_code": 127,
            "output_file": output_file.name,
            "output_bytes": output_file.stat().st_size,
            "execution_error": str(error),
        }


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=pathlib.Path, default=pathlib.Path.cwd())
    parser.add_argument("--output-dir", type=pathlib.Path, default=pathlib.Path("governance-reports"))
    parser.add_argument("--maven-wrapper", default="./mvnw")
    args = parser.parse_args(argv)

    root = args.root.resolve()
    output_dir = args.output_dir
    if not output_dir.is_absolute():
        output_dir = root / output_dir
    output_dir.mkdir(parents=True, exist_ok=True)

    common = [args.maven_wrapper, "-B", "-ntp", "-Pci"]
    commands = [
        (
            "effective_pom",
            "effective-pom-reactor.txt",
            common + ["help:effective-pom", "-Dverbose"],
        ),
        (
            "dependency_tree",
            "dependency-tree-reactor.txt",
            common + ["dependency:tree", "-Dverbose"],
        ),
    ]

    results: dict[str, object] = {}
    for key, filename, command in commands:
        result = run_capture(root, output_dir / filename, command)
        results[key] = result
        print(f"{key}: exit={result['exit_code']} output={filename}")

    manifest = {
        "schema_version": 1,
        "mode": "report-only",
        "scope": "root Maven reactor",
        "reports": results,
        "interpretation": [
            "Effective POM output is captured from the root reactor invocation with verbose origin comments.",
            "Dependency tree output is captured from the root reactor invocation with verbose mediation details.",
            "Non-zero command exit codes are retained; an output file is not proof that resolution completed.",
            "Review module coverage, unresolved artifacts, omitted/conflict nodes, and build logs before drawing conclusions.",
            "This evidence does not replace a clean-repository build or downstream consumer validation.",
        ],
    }
    (output_dir / "maven-resolved-model-manifest.json").write_text(
        json.dumps(manifest, indent=2) + "\n", encoding="utf-8"
    )
    readme = [
        "# Maven resolved-model evidence",
        "",
        "These files are report-only evidence captured by CI from the root Maven reactor.",
        "",
        "- `effective-pom-reactor.txt`: verbose effective-POM output, including origin comments.",
        "- `dependency-tree-reactor.txt`: verbose resolved dependency-tree output, including mediation details.",
        "- `maven-resolved-model-manifest.json`: exact commands, exit codes, and output sizes.",
        "",
        "A non-empty report is not proof of success. Check the manifest exit codes and the corresponding Maven output for unresolved dependencies or incomplete module coverage.",
        "The workflow intentionally keeps this evidence step non-blocking while the dependency baseline is reviewed.",
        "",
    ]
    (output_dir / "MAVEN-RESOLVED-MODEL-README.md").write_text(
        "\n".join(readme), encoding="utf-8"
    )
    return 0 if all(
        result["exit_code"] == 0 for result in results.values()  # type: ignore[index]
    ) else 1


if __name__ == "__main__":
    raise SystemExit(main())
