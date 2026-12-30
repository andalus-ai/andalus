"""Tests for the preliminary Java API source declaration inventory."""
from __future__ import annotations

import pathlib
import tempfile
import unittest

import sys
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parents[1]))
from audit_java_api_surface import render_markdown, scan


class JavaApiSurfaceTest(unittest.TestCase):
    def test_captures_public_types_methods_and_protected_fields(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            root = pathlib.Path(directory)
            source = root / "framework/example/src/main/java/example/Contract.java"
            source.parent.mkdir(parents=True)
            source.write_text(
                """package example;

public interface Contract {
    String name();

    public default String describe(
            String prefix) {
        return prefix + name();
    }
}

class InternalType {
    protected String compatibilityField;
    private String hidden;
}
""",
                encoding="utf-8",
            )

            report = scan(root, ("framework/example",))
            declarations = report["modules"][0]["declarations"]
            self.assertTrue(any(item["name"] == "Contract" and item["kind"] == "type" for item in declarations))
            self.assertTrue(any(item["name"] == "name" for item in declarations))
            self.assertTrue(any(item["name"] == "describe" for item in declarations))
            self.assertTrue(any(item["name"] == "compatibilityField" for item in declarations))
            self.assertFalse(any(item["name"] == "hidden" for item in declarations))
            self.assertFalse(report["binary_compatibility_baseline"])

    def test_report_states_binary_limitations(self) -> None:
        report = {
            "declaration_count": 0,
            "modules": [],
            "limitations": ["Source declarations are not compiled JVM signatures."],
        }
        rendered = render_markdown(report)
        self.assertIn("not a binary API baseline", rendered)
        self.assertIn("compiled JVM signatures", rendered)


if __name__ == "__main__":
    unittest.main()
