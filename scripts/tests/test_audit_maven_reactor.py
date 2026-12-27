"""Tests for the Maven reactor inventory script."""
from __future__ import annotations

import pathlib
import subprocess
import sys
import tempfile
import unittest

SCRIPT = pathlib.Path(__file__).resolve().parents[1] / "audit_maven_reactor.py"


def write(path: pathlib.Path, content: str) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(content, encoding="utf-8")


class MavenReactorInventoryTest(unittest.TestCase):
    def test_classifies_default_profile_and_orphan_projects(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            root = pathlib.Path(directory)
            write(
                root / "pom.xml",
                """<project xmlns="http://maven.apache.org/POM/4.0.0">
                  <modelVersion>4.0.0</modelVersion>
                  <groupId>tech.kayys.andalus</groupId><artifactId>root</artifactId>
                  <version>1</version><packaging>pom</packaging>
                  <modules><module>core</module></modules>
                  <profiles><profile><id>compat</id>
                    <modules><module>legacy</module></modules>
                  </profile></profiles>
                </project>""",
            )
            write(
                root / "core/pom.xml",
                """<project><parent><groupId>tech.kayys.andalus</groupId>
                  <artifactId>root</artifactId><version>1</version></parent>
                  <artifactId>core</artifactId>
                  <dependencies><dependency><groupId>tech.kayys.andalus</groupId>
                    <artifactId>spi</artifactId><version>${project.version}</version>
                  </dependency></dependencies>
                </project>""",
            )
            write(
                root / "legacy/pom.xml",
                "<project><groupId>tech.kayys.andalus</groupId>"
                "<artifactId>legacy</artifactId><version>1</version></project>",
            )
            write(
                root / "orphan/pom.xml",
                "<project><groupId>tech.kayys.andalus</groupId>"
                "<artifactId>orphan</artifactId><version>1</version></project>",
            )

            result = subprocess.run(
                [sys.executable, str(SCRIPT), "--root", str(root)],
                check=True,
                capture_output=True,
                text=True,
            )
            self.assertIn("POM files discovered: **4**", result.stdout)
            self.assertIn("Default root-reactor POMs: **2**", result.stdout)
            self.assertIn("Profile-only reachable POMs: **1**", result.stdout)
            self.assertIn("POMs not reachable from the root reactor: **1**", result.stdout)
            self.assertIn("tech.kayys.andalus:core:1", result.stdout)
            self.assertIn("spi:${project.version}", result.stdout)

    def test_reports_missing_module_and_can_fail(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            root = pathlib.Path(directory)
            write(
                root / "pom.xml",
                """<project><groupId>tech.kayys.andalus</groupId>
                  <artifactId>root</artifactId><version>1</version>
                  <packaging>pom</packaging><modules><module>missing</module></modules>
                </project>""",
            )
            result = subprocess.run(
                [sys.executable, str(SCRIPT), "--root", str(root), "--fail-on-missing"],
                capture_output=True,
                text=True,
            )
            self.assertEqual(result.returncode, 1)
            self.assertIn("missing/pom.xml", result.stdout)
            self.assertIn("declared module path(s) have no POM", result.stderr)


if __name__ == "__main__":
    unittest.main()
