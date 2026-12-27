"""Tests for the canonical Maven publication policy check."""
from __future__ import annotations

import pathlib
import subprocess
import sys
import tempfile
import unittest

SCRIPT = pathlib.Path(__file__).resolve().parents[1] / "verify-canonical-publication.py"


def write(root: pathlib.Path, pom: str, workflow: str) -> None:
    (root / "pom.xml").write_text(pom, encoding="utf-8")
    path = root / ".github/workflows/publish.yml"
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(workflow, encoding="utf-8")


def pom(release_url: str, snapshot_url: str) -> str:
    return f"""<project xmlns="http://maven.apache.org/POM/4.0.0">
      <distributionManagement>
        <repository><id>github</id><url>{release_url}</url></repository>
        <snapshotRepository><id>github</id><url>{snapshot_url}</url></snapshotRepository>
      </distributionManagement>
    </project>"""


WORKFLOW = """permissions:
  packages: write
with:
  server-id: github
run: ./mvnw deploy
"""


class CanonicalPublicationPolicyTest(unittest.TestCase):
    def run_check(self, root: pathlib.Path) -> subprocess.CompletedProcess[str]:
        return subprocess.run(
            [sys.executable, str(SCRIPT), "--root", str(root)],
            capture_output=True,
            text=True,
        )

    def test_accepts_canonical_release_and_snapshot_endpoints(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            root = pathlib.Path(directory)
            endpoint = "https://maven.pkg.github.com/andalus-ai/andalus"
            write(root, pom(endpoint, endpoint), WORKFLOW)
            result = self.run_check(root)
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertIn("Validated canonical Maven", result.stdout)

    def test_rejects_legacy_snapshot_endpoint(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            root = pathlib.Path(directory)
            canonical = "https://maven.pkg.github.com/andalus-ai/andalus"
            legacy = "https://maven.pkg.github.com/andalus-ai/andalus-framework"
            write(root, pom(canonical, legacy), WORKFLOW)
            result = self.run_check(root)
            self.assertEqual(result.returncode, 1)
            self.assertIn("snapshotRepository must publish", result.stderr)

    def test_rejects_workflow_without_deploy_step(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            root = pathlib.Path(directory)
            endpoint = "https://maven.pkg.github.com/andalus-ai/andalus"
            write(root, pom(endpoint, endpoint), "permissions:\n  packages: write\nwith:\n  server-id: github\n")
            result = self.run_check(root)
            self.assertEqual(result.returncode, 1)
            self.assertIn("Maven deploy invocation", result.stderr)


if __name__ == "__main__":
    unittest.main()
