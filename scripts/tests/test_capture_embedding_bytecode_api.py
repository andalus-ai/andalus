"""Tests for the compiled embedding bytecode API capture."""
from __future__ import annotations

import pathlib
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parents[1]))
from capture_embedding_bytecode_api import capture


class BytecodeApiCaptureTest(unittest.TestCase):
    def test_captures_javap_output_and_manifest(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            root = pathlib.Path(directory)
            classes = root / "classes"
            output = root / "reports"
            (classes / "tech/example").mkdir(parents=True)
            (classes / "tech/example/Api.class").write_bytes(b"compiled")
            (classes / "module-info.class").write_bytes(b"module")

            version = subprocess.CompletedProcess(
                args=["javap", "-version"], returncode=0, stdout="25", stderr=""
            )
            listing = subprocess.CompletedProcess(
                args=["javap"], returncode=0,
                stdout="public class tech.example.Api {\n  public void run();\n    descriptor: ()V\n}",
                stderr="",
            )
            with patch("capture_embedding_bytecode_api.shutil.which", return_value="/usr/bin/javap"), \
                 patch("capture_embedding_bytecode_api.subprocess.run", side_effect=[version, listing]) as run:
                manifest = capture(classes, output)

            self.assertEqual(manifest["class_count"], 1)
            self.assertEqual(manifest["javap_version"], "25")
            self.assertTrue((output / "embedding-bytecode-api.txt").is_file())
            self.assertTrue((output / "embedding-bytecode-api-manifest.json").is_file())
            self.assertIn("-protected", run.call_args.args[0])
            self.assertIn("tech.example.Api", run.call_args.args[0])

    def test_fails_when_no_compiled_classes_exist(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            root = pathlib.Path(directory)
            classes = root / "classes"
            classes.mkdir()
            with patch("capture_embedding_bytecode_api.shutil.which", return_value="/usr/bin/javap"):
                with self.assertRaisesRegex(RuntimeError, "no compiled class files"):
                    capture(classes, root / "reports")

    def test_fails_on_javap_error_instead_of_writing_partial_baseline(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            root = pathlib.Path(directory)
            classes = root / "classes"
            classes.mkdir()
            (classes / "Broken.class").write_bytes(b"bad")
            version = subprocess.CompletedProcess(
                args=["javap", "-version"], returncode=0, stdout="25", stderr=""
            )
            failure = subprocess.CompletedProcess(
                args=["javap"], returncode=1, stdout="", stderr="class not found"
            )
            with patch("capture_embedding_bytecode_api.shutil.which", return_value="/usr/bin/javap"), \
                 patch("capture_embedding_bytecode_api.subprocess.run", side_effect=[version, failure]):
                with self.assertRaisesRegex(RuntimeError, "javap_failures"):
                    capture(classes, root / "reports")
            self.assertFalse((root / "reports/embedding-bytecode-api.txt").exists())


if __name__ == "__main__":
    unittest.main()
