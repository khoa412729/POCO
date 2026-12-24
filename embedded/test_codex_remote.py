"""The wrapper around Codex Remote Control, with a stand-in codex that keeps its server like the real one."""
import json
import os
import signal
import subprocess
import sys
import tempfile
import time
import unittest
from pathlib import Path

SCRIPT = Path(__file__).resolve().parent / "guest-system/codex-remote/poco-codex-remote"

# `start` leaves a server of its own behind and writes its pid down. It fails while $HOME/offline is there.
CODEX = """#!%s
import json, os, subprocess, sys
home = os.environ["HOME"]
with open(home + "/calls", "a") as f: f.write(" ".join(sys.argv[1:]) + "\\n")
if os.path.exists(home + "/offline"):
    os.remove(home + "/offline"); sys.exit(1)
os.makedirs(home + "/.codex/app-server-daemon", exist_ok=True)
server = subprocess.Popen(["sleep", "30"], start_new_session=True, stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
with open(home + "/.codex/app-server-daemon/daemon.pid", "w") as f: json.dump({"pid": server.pid}, f)
print("private environment")
""" % sys.executable


class WrapperTest(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.home = Path(temporary.name)
        self.codex = self.home / "codex"
        self.codex.write_text(CODEX)
        self.codex.chmod(0o755)
        self.addCleanup(self.end_server)

    def server(self):
        try:
            return json.loads((self.home / ".codex/app-server-daemon/daemon.pid").read_text())["pid"]
        except (OSError, ValueError):
            return None

    def end_server(self):
        if self.server():
            try:
                os.kill(self.server(), signal.SIGKILL)
            except ProcessLookupError:
                pass

    def start(self):
        wrapper = subprocess.Popen([sys.executable, "-B", str(SCRIPT), str(self.codex)], stdout=subprocess.PIPE, text=True,
                                   env={**os.environ, "HOME": str(self.home), "POCO_CODEX_LOOK_SECONDS": ".05"})
        self.addCleanup(lambda: (wrapper.poll() is None and wrapper.kill(), wrapper.communicate()))
        return wrapper

    def until(self, true):
        end = time.monotonic() + 10
        while not true():
            self.assertLess(time.monotonic(), end)
            time.sleep(.01)

    def calls(self):
        return (self.home / "calls").read_text().splitlines()

    def test_it_stays_while_the_server_runs_and_prints_nothing_private(self):
        wrapper = self.start()
        self.until(self.server)
        time.sleep(.5)
        self.assertIsNone(wrapper.poll())
        self.assertEqual(self.calls(), ["remote-control start"])
        wrapper.terminate()
        self.assertEqual(wrapper.communicate(timeout=10)[0], "")

    def test_it_ends_when_the_server_is_gone_so_that_systemd_starts_both(self):
        wrapper = self.start()
        self.until(self.server)
        self.end_server()
        self.assertEqual(wrapper.wait(timeout=10), 1)

    def test_an_update_that_replaces_the_server_is_not_its_end(self):
        wrapper = self.start()
        self.until(self.server)
        new = subprocess.Popen(["sleep", "30"])
        self.addCleanup(lambda: (new.kill(), new.wait()))
        old = self.server()
        (self.home / ".codex/app-server-daemon/daemon.pid").write_text(json.dumps({"pid": new.pid}))
        os.kill(old, signal.SIGKILL)
        time.sleep(.5)
        self.assertIsNone(wrapper.poll())

    def test_a_start_that_fails_is_tried_again(self):
        (self.home / "offline").touch()
        self.start()
        self.until(self.server)
        self.assertEqual(self.calls(), ["remote-control start"] * 2)


if __name__ == "__main__":
    unittest.main()
