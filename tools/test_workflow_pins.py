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

        self.assertIn("POCO_INPUT_PIN: ${{ steps.build.outputs.receipt }}", workflow)
        self.assertIn("POCO_INPUT_PIN: ${{ steps.sign.outputs.receipt }}", workflow)

    def test_self_hosted_job_definitions_keep_scoped_triggers_and_reviewed_actions(self):
        directory = Path(__file__).resolve().parents[1] / ".github/workflows"
        for name in ("poco-rescue", "poco-continuous-release", "poco-runner-smoke"):
            body = (directory / (name + ".yml")).read_text()
            with self.subTest(workflow=name):
                self.assertNotIn("pull_request", body)
                self.assertIn("timeout-minutes:", body)
                self.assertIn("contents: read", body)
                self.assertNotIn("RUNNER_NAME", body)
                self.assertNotIn("id -un", body)
                if name != "poco-runner-smoke":
                    self.assertIn("github.repository == 'khoa412729/POCO'", body)
                    self.assertIn("github.ref == 'refs/heads/", body)
                    self.assertIn("ref: ${{ github.sha }}", body)
                    self.assertIn("persist-credentials: false", body)
                    self.assertEqual(re.findall(r"uses:\s*([^\s]+)", body),
                                     ["actions/checkout@11d5960a326750d5838078e36cf38b85af677262"])
