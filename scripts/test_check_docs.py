#!/usr/bin/env python3
"""Tests for scripts/check_docs.py (stdlib unittest, fixtures under check_docs_fixtures/)."""
import subprocess
import sys
import unittest
from pathlib import Path

HERE = Path(__file__).resolve().parent
SCRIPT = HERE / "check_docs.py"
FIXTURES = HERE / "check_docs_fixtures"


def run(case):
    proc = subprocess.run(
        [sys.executable, str(SCRIPT), "--root", str(FIXTURES / case)],
        capture_output=True, text=True, timeout=60,
    )
    return proc.returncode, proc.stdout + proc.stderr


class CheckDocsTest(unittest.TestCase):
    def test_good_fixture_passes(self):
        code, out = run("good")
        self.assertEqual(code, 0, out)

    def test_broken_link_fixture_fails(self):
        code, out = run("broken-link")
        self.assertNotEqual(code, 0, out)
        self.assertIn("LINK", out)

    def test_unanchored_figure_fails(self):
        code, out = run("unanchored-figure")
        self.assertNotEqual(code, 0, out)
        self.assertIn("FIGURE", out)

    def test_duplication_fixture_fails(self):
        code, out = run("duplication")
        self.assertNotEqual(code, 0, out)
        self.assertIn("DUP", out)

    def test_coverage_diff_fixture_fails(self):
        code, out = run("coverage-diff")
        self.assertNotEqual(code, 0, out)
        self.assertIn("COVERAGE", out)

    def test_key_case_fixture_fails(self):
        code, out = run("key-case")
        self.assertNotEqual(code, 0, out)
        self.assertIn("COVERAGE", out)
        self.assertIn("key_similarity_score_wordsOnly", out)

    def test_wrong_symbol_fixture_fails(self):
        code, out = run("wrong-symbol")
        self.assertNotEqual(code, 0, out)
        self.assertIn("FIGURE", out)

    def test_split_count_fixture_fails(self):
        code, out = run("split-count")
        self.assertNotEqual(code, 0, out)
        self.assertIn("FIGURE", out)

    def test_generated_anchor_fixture_fails(self):
        code, out = run("generated-anchor")
        self.assertNotEqual(code, 0, out)
        self.assertIn("FIGURE", out)

    def test_gradlew_dup_fixture_fails(self):
        code, out = run("gradlew-dup")
        self.assertNotEqual(code, 0, out)
        self.assertIn("DUP", out)


if __name__ == "__main__":
    unittest.main(verbosity=2)
