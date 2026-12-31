"""Offline checks on the published workflow definitions."""
from pathlib import Path
import re
import unittest


class WorkflowPins(unittest.TestCase):
    def test_remote_actions_use_commit_pins(self):
        directory = Path(__file__).resolve().parents[1] / ".github/workflows"
        for path in directory.glob("*.y*ml"):
            for line in path.read_text().splitlines():
                action = re.match(r"""^\s*(?:-\s+)?uses:\s*["']?([^\s"'#]+)""", line)
                if action and not action[1].startswith("./"):
                    with self.subTest(workflow=path.name, action=action[1]):
                        self.assertRegex(action[1], r"^[^@]+@[a-f0-9]{40}$")

    def test_production_runner_stays_on_release_ref(self):
        path = Path(__file__).resolve().parents[1] / ".github/workflows/poco-continuous-release.yml"
        workflow = path.read_text()
        self.assertIn("github.ref == 'refs/heads/rebirth'", workflow)
        self.assertNotIn("pull_request", workflow)
        self.assertIn("persist-credentials: false", workflow)
