"""Tests for the embedding consumer lexical source scan."""
from __future__ import annotations

import pathlib
import sys
import tempfile
import unittest

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parents[1]))
from audit_embedding_consumers import render_markdown, scan


class EmbeddingConsumerScanTest(unittest.TestCase):
    def test_scans_main_test_resources_and_direct_pom_edge(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            root = pathlib.Path(directory)
            module = root / "runtime/example-runtime"
            (module / "src/main/java/example").mkdir(parents=True)
            (module / "src/test/java/example").mkdir(parents=True)
            (module / "src/main/resources/META-INF/services").mkdir(parents=True)
            (module / "src/test/resources").mkdir(parents=True)
            (module / "pom.xml").write_text(
                "<project><dependencies><dependency><artifactId>andalus-embedding</artifactId>"
                "</dependency></dependencies></project>", encoding="utf-8"
            )
            (module / "src/main/java/example/Consumer.java").write_text(
                "import tech.kayys.andalus.embedding.EmbeddingProvider;\n", encoding="utf-8"
            )
            (module / "src/test/java/example/ConsumerTest.java").write_text(
                "class ConsumerTest { String type = \"tech.kayys.andalus.embedding.EmbeddingService\"; }\n",
                encoding="utf-8",
            )
            (module / "src/main/resources/META-INF/services/example.Service").write_text(
                "tech.kayys.andalus.embedding.node.EmbeddingNodeProvider\n", encoding="utf-8"
            )
            (module / "src/test/resources/application.properties").write_text(
                "andalus.embedding.provider=tech.kayys.andalus.embedding.TestProvider\n", encoding="utf-8"
            )

            report = scan(root, ("runtime/example-runtime",))

            self.assertEqual(report["modules"]["runtime/example-runtime"]["java_main_files"], 1)
            self.assertEqual(report["modules"]["runtime/example-runtime"]["java_test_files"], 1)
            kinds = {item["kind"] for item in report["references"]}
            self.assertIn("java-import", kinds)
            self.assertIn("fully-qualified-or-textual-reference", kinds)
            self.assertIn("resource-or-configuration-reference", kinds)
            self.assertIn("maven-artifact-coordinate", kinds)
            resource_references = [item for item in report["references"] if item["area"] == "resources"]
            self.assertEqual(len(resource_references), 1)
            self.assertEqual(resource_references[0]["kind"], "resource-or-configuration-reference")
            self.assertEqual(report["reference_count"], 4)

    def test_markdown_includes_scope_and_limitations(self) -> None:
        report = {
            "modules": {"runtime/example": {"java_main_files": 2, "java_test_files": 1, "resource_files": 0}},
            "reference_count": 0,
            "references": [],
            "limitations": ["A lexical scan is not a compiler."],
        }
        rendered = render_markdown(report)
        self.assertIn("2 main Java files", rendered)
        self.assertIn("not a compiler", rendered)


if __name__ == "__main__":
    unittest.main()
