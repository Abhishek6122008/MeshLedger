import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest


class StormReportTest(unittest.TestCase):
    def test_only_complete_balanced_runs_pass(self):
        script = Path(__file__).with_name("report.py")
        row = dict(ok=True, booksBalanced=True, settled=4, rejected=1,
                   payments=5, throughput=100, p50Ms=2, p99Ms=10)
        with tempfile.TemporaryDirectory() as tmp:
            def report(*rows):
                Path(tmp, "gratis.jsonl").write_text("".join(json.dumps(r) + "\n" for r in rows))
                return subprocess.run([sys.executable, script, tmp], env=dict(os.environ, RUNS="2"),
                                      capture_output=True, text=True)

            self.assertEqual(report(row, row).returncode, 0)
            first = dict(row, run=1)
            self.assertEqual(report(first, dict(row, run=2)).returncode, 0)
            for invalid in [(row,), (first, first), (row, dict(row, booksBalanced=False)),
                            (row, dict(row, settled=3)), (row, dict(row, ok=False))]:
                result = report(*invalid)
                self.assertEqual(result.returncode, 1)
                self.assertIn("N/A", result.stdout)
