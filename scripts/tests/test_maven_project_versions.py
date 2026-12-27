"""Tests for the source-level Maven project-version audit."""
from __future__ import annotations

import pathlib
import tempfile
import unittest
import xml.etree.ElementTree as ET
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parents[1]))
from audit_maven_project_versions import classify, scan


def project(version: str = "", parent_version: str = "1.2.3") -> ET.Element:
    child_version = f"<version>{version}</version>" if version else ""
    parent = (
        f"<parent><groupId>example</groupId><artifactId>parent</artifactId>"
        f"<version>{parent_version}</version></parent>"
        if parent_version is not None else ""
    )
    return ET.fromstring(
        f"<project><modelVersion>4.0.0</modelVersion>{parent}"
        f"<groupId>example</groupId><artifactId>child</artifactId>"
        f"{child_version}</project>"
    )


class MavenProjectVersionAuditTest(unittest.TestCase):
    def test_inherited_version(self) -> None:
        finding = classify("pom.xml", project())
        self.assertEqual(finding.classification, "inherited")
        self.assertEqual(finding.effective_source_version, "1.2.3")

    def test_redundant_explicit_version(self) -> None:
        finding = classify("pom.xml", project("1.2.3"))
        self.assertEqual(finding.classification, "redundant-explicit")

    def test_literal_override_is_not_silently_normalized(self) -> None:
        finding = classify("pom.xml", project("2.0.0"))
        self.assertEqual(finding.classification, "literal-override")
        self.assertEqual(finding.effective_source_version, "2.0.0")

    def test_expression_difference_requires_effective_model_review(self) -> None:
        finding = classify("pom.xml", project("${revision}", "${parent.revision}"))
        self.assertEqual(finding.classification, "expression-divergence-review")

    def test_root_version_is_a_baseline(self) -> None:
        root = ET.fromstring(
            "<project><modelVersion>4.0.0</modelVersion><groupId>example</groupId>"
            "<artifactId>root</artifactId><version>1.0.0</version></project>"
        )
        self.assertEqual(classify("pom.xml", root).classification, "root-or-standalone")

    def test_scan_reports_invalid_pom_without_aborting(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            root = pathlib.Path(directory)
            (root / "pom.xml").write_text("<project>", encoding="utf-8")
            findings = scan(root)
            self.assertEqual(len(findings), 1)
            self.assertEqual(findings[0].classification, "invalid-pom")


if __name__ == "__main__":
    unittest.main()
