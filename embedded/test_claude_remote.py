"""The wrapper around Claude Remote Control, with a stand-in server."""
import importlib.machinery
import importlib.util
import os
import signal
import subprocess
import sys
import unittest
from pathlib import Path
from unittest.mock import patch

SCRIPT = Path(__file__).resolve().parent / "guest-system/claude-remote/poco-claude-remote"
LOST = "[2026-12-24T07:11:00.000Z] Reconnecting · retrying in 30.0s · disconnected {}"

# Prints the given lines, then runs until SIGTERM. A second SIGTERM would be an abrupt stop.
SERVER = """
import signal, sys, time
terms = []
signal.signal(signal.SIGTERM, lambda *_: terms.append(1))
print(*sys.argv[1:], sep="\\n", flush=True)
end = time.monotonic() + 1.5
while not terms and time.monotonic() < end: time.sleep(.01)
time.sleep(.2)
print("terms", len(terms), flush=True)
sys.exit(0 if terms else 4)
"""


class WrapperTest(unittest.TestCase):
    def start(self, *lines):
        return subprocess.Popen([sys.executable, str(SCRIPT), sys.executable, "-c", SERVER, *lines],
                                stdout=subprocess.PIPE, text=True, env=dict(os.environ, POCO_REMOTE_HOST="localhost"))

    def finish(self, *lines):
        p = self.start(*lines)
        out = p.communicate(timeout=10)[0]
        return p.returncode, out

    def test_a_long_loss_stops_the_server_cleanly_and_once(self):
        code, out = self.finish(LOST.format("6m 40s"), LOST.format("7m 10s"), LOST.format("7m 40s"))
        self.assertEqual(code, 0)
        self.assertIn("terms 1", out)
        self.assertIn("disconnected 6m 40s", out)

    def test_a_short_loss_is_left_to_the_server(self):
        code, out = self.finish(LOST.format("0s"), LOST.format("6m 59s"), "[x] Connected · y")
        self.assertEqual(code, 4)
        self.assertIn("terms 0", out)

    def test_systemds_stop_reaches_the_server_once(self):
        p = self.start("ready")
        self.assertEqual(p.stdout.readline(), "ready\n")
        p.send_signal(signal.SIGTERM)
        self.assertIn("terms 1", p.communicate(timeout=10)[0])
        self.assertEqual(p.returncode, 0)

    def test_it_waits_for_a_network_before_starting(self):
        loader = importlib.machinery.SourceFileLoader("wrapper", str(SCRIPT))
        wrapper = importlib.util.module_from_spec(importlib.util.spec_from_loader("wrapper", loader))
        loader.exec_module(wrapper)
        answers = [OSError(), OSError(), []]
        with patch.object(wrapper.socket, "getaddrinfo", side_effect=answers) as asked, \
                patch.object(wrapper.time, "sleep") as slept:
            wrapper.wait_for_network()
        self.assertEqual((asked.call_count, slept.call_count), (3, 2))


if __name__ == "__main__":
    unittest.main()
