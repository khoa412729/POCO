"""The wrapper around Claude Remote Control, with a stand-in server and network."""
import importlib.machinery
import importlib.util
import signal
import subprocess
import sys
import unittest
from pathlib import Path
from unittest.mock import patch

SCRIPT = Path(__file__).resolve().parent / "guest-system/claude-remote/poco-claude-remote"

# Runs until SIGTERM and says how many it got. A second one could cut a clean stop short.
SERVER = """
import signal, sys, time
terms = []
signal.signal(signal.SIGTERM, lambda *_: terms.append(1))
print("ready", flush=True)
end = time.monotonic() + 1
while not terms and time.monotonic() < end: time.sleep(.01)
time.sleep(.2)
print("terms", len(terms), flush=True)
sys.exit(0 if terms else 4)
"""

# The wrapper in its own process, with a network that answers in turn; the last answer stays.
WRAPPER = f"""
import importlib.machinery, importlib.util, sys
loader = importlib.machinery.SourceFileLoader("wrapper", {str(SCRIPT)!r})
wrapper = importlib.util.module_from_spec(importlib.util.spec_from_loader("wrapper", loader))
loader.exec_module(wrapper)
answers = [a == "1" for a in sys.argv[1]]
wrapper.reachable = lambda: answers.pop(0) if len(answers) > 1 else answers[0]
wrapper.CHECK_EVERY, wrapper.STOP_AFTER = .02, .2
raise SystemExit(wrapper.main([sys.executable, "-c", {SERVER!r}]))
"""


class WrapperTest(unittest.TestCase):
    def start(self, network):
        return subprocess.Popen([sys.executable, "-B", "-c", WRAPPER, network], stdout=subprocess.PIPE, text=True)

    def finish(self, network):
        p = self.start(network)
        out = p.communicate(timeout=10)[0]
        return p.returncode, out

    def test_a_long_loss_stops_the_server_cleanly_and_once(self):
        self.assertEqual(self.finish("10"), (0, "ready\nterms 1\n"))

    def test_short_losses_are_left_to_the_server(self):
        self.assertEqual(self.finish("1" + "0001" * 20), (4, "ready\nterms 0\n"))

    def test_the_servers_own_exit_is_passed_on(self):
        self.assertEqual(self.finish("1"), (4, "ready\nterms 0\n"))

    def test_systemds_stop_reaches_the_server_once(self):
        p = self.start("1")
        self.assertEqual(p.stdout.readline(), "ready\n")
        p.send_signal(signal.SIGTERM)
        self.assertEqual((p.communicate(timeout=10)[0], p.returncode), ("terms 1\n", 0))

    def test_it_waits_for_a_network_before_starting(self):
        loader = importlib.machinery.SourceFileLoader("wrapper", str(SCRIPT))
        wrapper = importlib.util.module_from_spec(importlib.util.spec_from_loader("wrapper", loader))
        with patch.object(sys, "dont_write_bytecode", True):
            loader.exec_module(wrapper)
        with patch.object(wrapper, "reachable", side_effect=[False, False, True]), \
                patch.object(wrapper.time, "sleep") as slept, patch.object(wrapper.signal, "signal"), \
                patch.object(wrapper.threading, "Thread"), patch.object(wrapper.subprocess, "Popen") as server:
            server.side_effect = lambda *a, **k: self.assertEqual(slept.call_count, 2) or server.return_value
            wrapper.main(["server"])
        self.assertEqual(server.call_count, 1)


if __name__ == "__main__":
    unittest.main()
