"""Offline synthetic release. No SDK, credentials, real signatures or device."""
import hashlib
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest
from unittest.mock import patch

from tools import release_receipt as receipts


class StageTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)
        self.repo = self.root / "repo"
        self.home = self.root / "home"
        self.bin = self.root / "bin"
        for p in [self.repo / "tools", self.repo / ".github/workflows", self.home, self.bin]:
            p.mkdir(parents=True)
        self.env = dict(PATH=str(self.bin) + ":" + os.environ["PATH"], HOME=str(self.home),
                        GIT_CONFIG_NOSYSTEM="1", GIT_CONFIG_GLOBAL="/dev/null")
        self.fake(self.bin / "git", 'if [ "$1" = ls-remote ]; then cat "' + str(self.root / "ref") +
                  '"; exit; fi\nexec "' + shutil.which("git") + '" "$@"')
        self.fake(self.bin / "uname", "echo x86_64")
        for name in ("release_receipt.py", "poco-release.sh"):
            shutil.copyfile(Path(__file__).with_name(name), self.repo / "tools" / name)
        # These stand-ins copy synthetic bytes only. Fail on ambient caller state.
        self.fake(self.repo / "tools/build-local-offline.sh", """
test -z "${DUMMY_PRIVATE:-}${GITHUB_OUTPUT:-}${POCO_RELEASE_KEYSTORE:-}"
test -d "$HOME" && test -d "$TMPDIR"
test "$POCO_RELEASE_BUILD" = 1
echo 'synthetic-log-marker'
mkdir -p app/build/outputs/apk/release
echo unsigned > app/build/outputs/apk/release/app-release-unsigned.apk
""")
        (self.repo / "tools/deploy.py").write_text("""
import hashlib, pathlib, sys
args=sys.argv
artifact=pathlib.Path(args[-1])
assert args[args.index('--expected-sha256')+1]==hashlib.sha256(artifact.read_bytes()).hexdigest()
assert artifact.read_bytes()==b'unsigned\\nfixture\\n'
(pathlib.Path.home()/'observed').touch()
""")
        (self.repo / ".gitignore").write_text("local.properties\napp/build/\n")
        (self.repo / "lock").write_text("reviewed")
        (self.repo / ".github/workflows/test.yml").write_text("pinned")
        self.git("init", "-q")
        self.git("add", ".")
        self.git("-c", "user.name=fixture", "-c", "user.email=test@example.invalid", "commit", "-qm", "fixture")
        self.sha = self.git("rev-parse", "HEAD")
        self.out = self.home / "AI-Workspace/Releases/ci" / self.sha
        self.outputs = self.root / "output"
        (self.root / "ref").write_text(self.sha + "\t" + receipts.REF + "\n")
        self.env.update(GITHUB_ACTIONS="true", GITHUB_REPOSITORY=receipts.REPO, GITHUB_REF=receipts.REF,
                        GITHUB_SHA=self.sha, GITHUB_WORKFLOW_REF=receipts.FLOW, GITHUB_WORKFLOW_SHA=self.sha,
                        GITHUB_RUN_ID="77", GITHUB_RUN_ATTEMPT="1", GITHUB_EVENT_NAME="push",
                        GITHUB_OUTPUT=str(self.outputs), DUMMY_PRIVATE="not for the build")
        env = self.home / "AI-Workspace/Environments"
        (env / "poco-native-463d499").mkdir(parents=True)
        for path in ("codex-android-0.180.0-poco-hostfix-run9.tar.gz", "claude-android-2.1.357.tar.gz"):
            (env / path).touch()
        config = self.home / ".config/poco-release"
        config.mkdir(parents=True)
        (config / "signer.sha256").write_text("fixture")
        (config / "keystore.pass").write_text("unused placeholder")
        sdk = env / "android-sdk/build-tools/34.0.0"
        sdk.mkdir(parents=True)
        self.fake(sdk / "zipalign", "exit 0")
        self.fake(sdk / "apksigner", """
if [ "$1" = verify ]; then echo "Signer #1 certificate SHA-256 digest: fixture"; exit; fi
while [ "$1" != --out ]; do shift; done
touch "$HOME/consumed"
cat "$3" > "$2"; echo fixture >> "$2"
""")

    def fake(self, script, body):
        script.write_text("#!/bin/sh\nset -eu\n" + body + "\n")
        script.chmod(0o700)

    def git(self, *args):
        return subprocess.check_output(["git", *args], cwd=self.repo, env=self.env, text=True).strip()

    def stage(self, action, success=True, **changes):
        self.outputs.write_text("")
        result = subprocess.run(["bash", "tools/poco-release.sh", action], cwd=self.repo,
                                env={**self.env, **changes}, capture_output=True, text=True, timeout=30)
        logs = result.stdout + result.stderr
        self.assertNotIn(str(self.home), logs)
        self.assertNotIn("synthetic-log-marker", logs)
        self.assertEqual(result.returncode == 0, success, logs)
        if success and action != "install":
            line = self.outputs.read_text().strip()
            self.assertRegex(line, r"^receipt=[a-f0-9]{64}$")
            self.env["POCO_INPUT_PIN"] = line.split("=")[1]

    def test_fixture_reaches_the_consumer_only_with_matching_outputs(self):
        self.stage("build")
        self.stage("sign")
        self.stage("install")
        self.assertTrue((self.home / "observed").is_file())
        self.assertEqual(list(self.out.glob(".stage.*")), [])

    def test_stale_or_replaced_source_and_prior_attempt(self):
        self.stage("build")
        for env in [dict(GITHUB_RUN_ATTEMPT="2"), dict(POCO_INPUT_PIN=""), dict(GITHUB_REF="other"),
                    dict(GITHUB_WORKFLOW_SHA="0"*40), dict(GITHUB_REPOSITORY="other/repo")]:
            self.stage("sign", False, **env)
        for name in ["lock", ".github/workflows/test.yml"]:
            old = (self.repo / name).read_text()
            self.git("update-index", "--assume-unchanged", name)
            (self.repo / name).write_text("changed")
            self.stage("sign", False)
            (self.repo / name).write_text(old)
        (self.root / "ref").write_text("0"*40 + "\t" + receipts.REF + "\n")
        self.stage("sign", False)
        self.assertFalse((self.home / "consumed").exists())

    def test_local_sidecar_cannot_replace_stage_output(self):
        self.stage("build")
        apk = next(self.out.glob("*unsigned.apk"))
        apk.write_bytes(b"substituted")
        self.stage("sign", False)
        (self.out / "unsigned.sha256").write_text(hashlib.sha256(apk.read_bytes()).hexdigest())
        self.stage("sign", False)
        self.assertFalse((self.home / "consumed").exists())

    def test_link_or_mutated_signed_file_never_reaches_install(self):
        self.stage("build")
        self.stage("sign")
        apk = next(self.out.glob("*arm64.apk"))
        backup = apk.rename(self.root / "preserved")
        apk.symlink_to(backup)
        self.stage("install", False)
        apk.unlink()
        apk.write_bytes(b"other")
        self.stage("install", False)
        self.assertFalse((self.home / "observed").exists())

    def test_failed_write_preserves_previous_candidate(self):
        apk = self.root / "previous.apk"
        apk.write_bytes(b"previous")
        with patch.object(receipts.os, "fsync", side_effect=OSError("full")), self.assertRaises(OSError):
            receipts.publish(self.sha, "signed", apk, apk)
        self.assertEqual(apk.read_bytes(), b"previous")
        candidate = self.root / "candidate"
        candidate.write_bytes(b"new")
        rename = os.replace

        def fail_record(src, dst):
            if dst.name == "signed.sha256":
                raise OSError("full")
            rename(src, dst)

        with patch.object(receipts.os, "replace", fail_record), self.assertRaises(OSError):
            receipts.publish(self.sha, "signed", candidate, apk)
        self.assertEqual(apk.read_bytes(), b"previous")

    def test_local_snapshot_keeps_reviewed_bytes_and_respects_a_separate_recovery_pin(self):
        data = b"retained"
        apk = self.root / "signed.apk"
        apk.write_bytes(data)
        snapshot = self.root / "snapshot.apk"
        with patch.dict(os.environ, {}, clear=True):
            digest = receipts.publish(self.sha, "signed", apk, apk)
            with patch.dict(os.environ, POCO_EXPECTED_SHA256="0"*64), self.assertRaises(ValueError):
                receipts.consume(self.sha, "signed", apk, snapshot)
            self.assertFalse(snapshot.exists())
            with patch.dict(os.environ, POCO_EXPECTED_SHA256=digest):
                self.assertEqual(receipts.consume(self.sha, "signed", apk, snapshot), digest)
            apk.write_bytes(b"changed")
            self.assertEqual(snapshot.read_bytes(), data)
