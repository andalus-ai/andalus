"""Tests for the first-party Maven reactor dependency-version audit."""
from __future__ import annotations
import pathlib, sys, tempfile, unittest

# The CI command discovers tests from scripts/tests; expose the sibling audit module.
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parents[1]))

from audit_maven_reactor_dependency_versions import scan, render

def write(path, content):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(content, encoding="utf-8")

class ReactorDependencyVersionAuditTest(unittest.TestCase):
    def test_detects_literal_mismatch(self):
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d)
            write(root/"pom.xml", """<project><groupId>tech.kayys.andalus</groupId><artifactId>root</artifactId><version>0.1.3-SNAPSHOT</version><packaging>pom</packaging><modules><module>a</module><module>b</module></modules></project>""")
            write(root/"a/pom.xml", """<project><parent><groupId>tech.kayys.andalus</groupId><artifactId>root</artifactId><version>0.1.3-SNAPSHOT</version></parent><artifactId>a</artifactId><dependencies><dependency><groupId>tech.kayys.andalus</groupId><artifactId>b</artifactId><version>9.9.9</version></dependency></dependencies></project>""")
            write(root/"b/pom.xml", """<project><parent><groupId>tech.kayys.andalus</groupId><artifactId>root</artifactId><version>0.1.3-SNAPSHOT</version></parent><artifactId>b</artifactId></project>""")
            projects, findings, missing = scan(root)
            self.assertEqual(len(projects), 3)
            self.assertEqual(missing, [])
            self.assertEqual(findings[0].classification, "literal-mismatch")
            self.assertIn("Literal mismatches: **1**", render(projects, findings, missing))

    def test_preserves_independent_versions_and_skips_properties_and_external_artifacts(self):
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d)
            write(root/"pom.xml", """<project><groupId>tech.kayys.andalus</groupId><artifactId>root</artifactId><version>0.1.3-SNAPSHOT</version><packaging>pom</packaging><modules><module>schema</module><module>consumer</module></modules></project>""")
            write(root/"schema/pom.xml", """<project><parent><groupId>tech.kayys.andalus</groupId><artifactId>root</artifactId><version>0.1.3-SNAPSHOT</version></parent><artifactId>schema</artifactId><version>1.0.0-SNAPSHOT</version></project>""")
            write(root/"consumer/pom.xml", """<project><parent><groupId>tech.kayys.andalus</groupId><artifactId>root</artifactId><version>0.1.3-SNAPSHOT</version></parent><artifactId>consumer</artifactId><dependencies>
            <dependency><groupId>tech.kayys.andalus</groupId><artifactId>schema</artifactId><version>1.0.0-SNAPSHOT</version></dependency>
            <dependency><groupId>tech.kayys.andalus</groupId><artifactId>schema</artifactId><version>${project.version}</version></dependency>
            <dependency><groupId>tech.kayys.andalus</groupId><artifactId>external</artifactId><version>0.1.3-SNAPSHOT</version></dependency>
            </dependencies></project>""")
            _, findings, _ = scan(root)
            self.assertEqual(len(findings), 1)
            self.assertEqual(findings[0].classification, "literal-match")
            self.assertEqual(findings[0].reactor_version, "1.0.0-SNAPSHOT")

    def test_nested_aggregator_and_dependency_management(self):
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d)
            write(root/"pom.xml", """<project><groupId>tech.kayys.andalus</groupId><artifactId>root</artifactId><version>1</version><packaging>pom</packaging><modules><module>framework</module></modules></project>""")
            write(root/"framework/pom.xml", """<project><parent><groupId>tech.kayys.andalus</groupId><artifactId>root</artifactId><version>1</version></parent><artifactId>framework</artifactId><packaging>pom</packaging><modules><module>spi</module><module>consumer</module></modules></project>""")
            write(root/"framework/spi/pom.xml", """<project><parent><groupId>tech.kayys.andalus</groupId><artifactId>root</artifactId><version>1</version></parent><artifactId>spi</artifactId></project>""")
            write(root/"framework/consumer/pom.xml", """<project><parent><groupId>tech.kayys.andalus</groupId><artifactId>root</artifactId><version>1</version></parent><artifactId>consumer</artifactId><dependencyManagement><dependencies><dependency><groupId>tech.kayys.andalus</groupId><artifactId>spi</artifactId><version>2</version></dependency></dependencies></dependencyManagement></project>""")
            _, findings, _ = scan(root)
            self.assertEqual(len(findings), 1)
            self.assertEqual(findings[0].section, "dependencyManagement")
            self.assertEqual(findings[0].classification, "literal-mismatch")

if __name__ == "__main__": unittest.main()
