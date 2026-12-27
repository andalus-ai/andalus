"""Tests for reactor-wide Maven evidence capture."""
from __future__ import annotations

import pathlib
import sys
import tempfile
import unittest
from types import SimpleNamespace
from unittest.mock import patch

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parents[1]))
from capture_maven_dependency_governance import run_capture


class MavenEvidenceCaptureTest(unittest.TestCase):
    def test_successful_command_persists_output_and_exit_code(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            root = pathlib.Path(directory)
            output = root / "effective-pom.txt"
            with patch(
                "capture_maven_dependency_governance.subprocess.run",
                return_value=SimpleNamespace(returncode=0, stdout="effective model"),
            ) as run:
                result = run_capture(root, output, ["./mvnw", "help:effective-pom"])
            self.assertEqual(result["exit_code"], 0)
            self.assertEqual(output.read_text(encoding="utf-8"), "effective model")
            self.assertEqual(run.call_args.kwargs["cwd"], root)

    def test_failed_command_keeps_output_and_nonzero_status(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            root = pathlib.Path(directory)
            output = root / "dependency-tree.txt"
            with patch(
                "capture_maven_dependency_governance.subprocess.run",
                return_value=SimpleNamespace(returncode=17, stdout="[ERROR] resolution failed"),
            ):
                result = run_capture(root, output, ["./mvnw", "dependency:tree"])
            self.assertEqual(result["exit_code"], 17)
            self.assertIn("resolution failed", output.read_text(encoding="utf-8"))

    def test_missing_maven_executable_is_recorded(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            root = pathlib.Path(directory)
            output = root / "effective-pom.txt"
            with patch(
                "capture_maven_dependency_governance.subprocess.run",
                side_effect=FileNotFoundError("mvnw missing"),
            ):
                result = run_capture(root, output, ["./mvnw", "help:effective-pom"])
            self.assertEqual(result["exit_code"], 127)
            self.assertIn("mvnw missing", output.read_text(encoding="utf-8"))


if __name__ == "__main__":
    unittest.main()
