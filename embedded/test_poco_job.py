"""poco-job, run as its callers run it. sudo refuses here, so jobs stay in this session."""
import json
import os
import shutil
import signal
import socket
import subprocess
import sys
import tempfile
import threading
import time
import unittest
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

SCRIPT = Path(__file__).resolve().parent / "guest-system/job/poco-job"


class Connection:
    """One client of `poco-job serve`: sends a request, reads frames."""

    def __init__(self, test, **request):
        self.process = subprocess.Popen([sys.executable, "-IS", SCRIPT, "serve"], env=test.env, cwd=test.home,
                                        stdin=subprocess.PIPE, stdout=subprocess.PIPE)
        test.addCleanup(self.drop)
        self.got, self.end = {"stdout": b"", "stderr": b""}, None
        self.send(json.dumps(request).encode() + b"\n")
        kind, self.hello = self.frame()
        assert kind == "h", (kind, self.hello)

    def send(self, data):
        self.process.stdin.write(data)
        self.process.stdin.flush()

    def feed(self, data):
        self.send(b"i %d\n" % len(data) + data)

    def frame(self):
        head = self.process.stdout.readline().decode()
        if not head:
            return None, None
        kind, rest = head[0], head[2:]
        if kind in "oe":
            data = self.process.stdout.read(int(rest))
            self.got["stdout" if kind == "o" else "stderr"] += data
            return kind, data
        return kind, json.loads(rest)

    def until(self, text):
        while text not in self.got["stdout"]:
            assert self.frame()[0], "the connection ended before " + repr(text)
        return self

    def finish(self):
        while True:
            kind, value = self.frame()
            if kind == "x":
                return value
            assert kind, "the connection ended without a result"

    def drop(self):
        for pipe in (self.process.stdin, self.process.stdout):
            pipe.close()
        self.process.wait(10)


class JobTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory(prefix="pj-")
        self.addCleanup(folder.cleanup)
        self.home = Path(folder.name)
        self.jobs = self.home / ".local/state/poco-jobs"
        tools = self.home / "bin"
        tools.mkdir()
        (tools / "sudo").write_text("#!/bin/sh\nexit 1\n")
        (tools / "sudo").chmod(0o755)
        self.env = {"HOME": str(self.home), "PATH": f"{tools}:{os.environ['PATH']}", "LANG": "C.UTF-8", "MARK": "from the caller"}
        self.addCleanup(self.end_all)

    def end_all(self):
        for line in self.tool("list").stdout.splitlines():
            if json.loads(line)["state"] == "running":
                self.tool("stop", json.loads(line)["id"])

    def tool(self, *args, **kw):
        return subprocess.run([sys.executable, "-IS", SCRIPT, *map(str, args)], env=self.env, cwd=kw.pop("cwd", self.home),
                              capture_output=True, text=True, stdin=subprocess.DEVNULL, timeout=30, **kw)

    def run_job(self, *args, **kw):
        result = self.tool("run", *args, **kw)
        self.assertEqual(0, result.returncode, result.stderr)
        return result.stdout.strip()

    def status(self, job):
        return json.loads(self.tool("status", job).stdout)

    def wait_for(self, check, what="the expected state"):
        end = time.monotonic() + 10
        while time.monotonic() < end:
            if value := check():
                return value
            time.sleep(.02)
        self.fail("never saw " + what)

    def runner(self, job):
        """The process that watches over a job."""
        return int(json.loads((self.jobs / job / "job.json").read_text())["runner"])

    def age(self, job, **changes):
        path = self.jobs / job / "job.json"
        path.write_text(json.dumps(json.loads(path.read_text()) | changes))

    # What a caller gets back

    def test_the_result_and_both_outputs_can_be_read_afterwards(self):
        job = self.run_job("echo out; echo err >&2; exit 7")
        seen = self.tool("follow", job)
        self.assertEqual(("out\n", "err\n", 7), (seen.stdout, seen.stderr, seen.returncode))
        status = self.status(job)
        self.assertEqual(("done", 7, None), (status["state"], status["exit_code"], status["signal"]))

    def test_run_returns_while_the_command_goes_on(self):
        start = time.monotonic()
        job = self.run_job("sleep 1; echo late")
        self.assertLess(time.monotonic() - start, .9)
        self.assertEqual("running", self.status(job)["state"])
        self.assertEqual("late\n", self.tool("follow", job).stdout)

    def test_several_words_are_one_command_with_its_arguments(self):
        job = self.run_job("printf", "%s|", "a b", "$HOME")
        self.assertEqual("a b|$HOME|", self.tool("follow", job).stdout)

    def test_the_command_sees_the_callers_folder_environment_and_umask(self):
        folder = self.home / "work here"
        folder.mkdir()
        job = self.run_job('pwd; echo "$MARK"; umask', cwd=folder, umask=0o027)
        self.assertEqual(f"{folder}\nfrom the caller\n0027\n", self.tool("follow", job).stdout)

    def test_a_command_ended_by_a_signal_says_which(self):
        job = self.run_job("kill -SEGV $$")
        self.assertEqual(128 + signal.SIGSEGV, self.tool("follow", job).returncode)
        self.assertEqual((None, "SEGV"), tuple(self.status(job)[k] for k in ("exit_code", "signal")))

    def test_a_folder_that_is_gone_is_reported_and_not_a_missing_job(self):
        folder = self.home / "gone"
        folder.mkdir()
        job = subprocess.run(["/bin/sh", "-c", f'rmdir "$PWD"; exec {sys.executable} -IS {SCRIPT} run echo hi'], cwd=folder,
                             env=self.env, capture_output=True, text=True)
        self.assertNotEqual(0, job.returncode)
        self.assertIn("folder", job.stderr)

    def test_output_shows_what_there_is_without_waiting(self):
        job = self.run_job("echo first; sleep 20")
        self.wait_for(lambda: self.tool("output", job).stdout == "first\n")

    def test_the_list_names_each_job_and_its_state(self):
        done, running = self.run_job("--title", "Short one", "true"), self.run_job("sleep 20")
        self.tool("follow", done)
        rows = {row["id"]: row for row in map(json.loads, self.tool("list").stdout.splitlines())}
        self.assertEqual(("done", "Short one"), (rows[done]["state"], rows[done]["title"]))
        self.assertEqual(("running", "sleep 20"), (rows[running]["state"], rows[running]["command"]))

    def test_an_unknown_job_is_an_error(self):
        for action in ("status", "follow", "output", "stop"):
            with self.subTest(action):
                result = self.tool(action, "nothing-here")
                self.assertEqual(2, result.returncode)
                self.assertIn("nothing-here", result.stderr)

    def test_metadata_only_projects_typed_status_without_free_text(self):
        job = self.run_job("--title", "dummy secret", "echo dummy; exit 7")
        self.tool("follow", job)
        expected = dict(id=job, state="done", exit_code=7, repeat=0, runs=1)
        self.assertEqual(json.loads(self.tool("status", job, "--metadata-only").stdout), expected)
        self.assertEqual(json.loads(self.tool("list", "--metadata-only").stdout), expected)
        self.assertEqual(self.status(job)["title"], "dummy secret")
        result = self.jobs / job / "result.json"
        result.write_text(json.dumps(dict(state="dummy", signal="dummy", exit_code=["dummy"], error="dummy")))
        self.age(job, repeat="dummy")
        self.assertEqual(json.loads(self.tool("list", "--metadata-only").stdout), dict(id=job, state="unknown", runs=1))
        error = self.tool("status", "dummy", "--metadata-only")
        self.assertEqual(error.returncode, 2)
        self.assertNotIn("dummy", error.stderr)

    def test_metadata_only_replaces_custom_ids_and_ignores_mismatched_records(self):
        job = self.run_job("true")
        self.tool("follow", job)
        self.age(job, id="dummy")
        self.assertEqual(self.tool("list", "--metadata-only").stdout, "")
        (self.jobs / job).rename(self.jobs / "dummy")
        row = json.loads(self.tool("list", "--metadata-only").stdout)
        self.assertRegex(row["id"], r"^sha256-[0-9a-f]{64}$")
        self.assertEqual(row["state"], "done")

    def test_a_directory_link_is_not_a_job(self):
        job = self.run_job("true")
        self.tool("follow", job)
        (self.jobs / "alias").symlink_to(self.jobs / job, target_is_directory=True)
        self.assertEqual(self.tool("status", "alias").returncode, 2)
        self.assertEqual(self.tool("remove", "alias").returncode, 2)
        self.assertEqual(self.status(job)["state"], "done")

    def test_records_are_private(self):
        job = self.run_job("true")
        self.tool("follow", job)
        self.assertEqual(0o700, self.jobs.stat().st_mode & 0o777)
        self.assertEqual({0o600}, {f.stat().st_mode & 0o777 for f in (self.jobs / job).iterdir()})

    # Ending a job

    def test_stop_ends_the_command_and_what_it_started(self):
        job = self.run_job(f"sleep 5{os.getpid()} & sleep 5{os.getpid()} & wait")
        self.assertEqual(0, self.tool("stop", job).returncode)
        self.assertEqual("stopped", self.wait_for(lambda: (s := self.status(job)["state"]) != "running" and s))
        self.assertEqual("", subprocess.run(["pgrep", "-f", f"sleep 5{os.getpid()}"], capture_output=True, text=True).stdout)

    def test_a_job_whose_watcher_was_killed_is_cut_and_not_done(self):
        job = self.run_job("sleep 20")
        os.kill(self.runner(job), signal.SIGKILL)
        state = self.wait_for(lambda: (s := self.status(job))["state"] != "running" and s)
        self.assertEqual(("cut", "killed"), (state["state"], state["reason"]))
        self.assertEqual(75, self.tool("follow", job).returncode)

    def test_a_shutdown_that_ends_the_command_is_a_cut_and_not_a_result(self):
        # systemd sends SIGTERM to every process of a job at once.
        job = self.run_job("trap 'exit 3' TERM; echo ready; while :; do sleep .05; done")
        self.wait_for(lambda: self.tool("output", job).stdout)
        runner = self.runner(job)
        child = int(subprocess.run(["pgrep", "-P", str(runner)], capture_output=True, text=True).stdout.split()[0])
        os.kill(child, signal.SIGTERM)
        os.kill(runner, signal.SIGTERM)
        state = self.wait_for(lambda: (s := self.status(job))["state"] != "running" and s)
        self.assertEqual("cut", state["state"])

    # After Debian stopped

    def cut(self, *args):
        """A job that another boot of Debian left unfinished."""
        job = self.run_job(*args)
        self.wait_for(lambda: self.tool("output", job).stdout)
        runner = self.runner(job)
        for pid in [*subprocess.run(["pgrep", "-P", str(runner)], capture_output=True, text=True).stdout.split(), runner]:
            os.kill(int(pid), signal.SIGKILL)
        self.wait_for(lambda: self.status(job)["state"] != "running")
        self.age(job, boot="an earlier boot")
        return job

    def test_after_a_debian_stop_an_unfinished_job_is_cut_and_not_run_again(self):
        job = self.cut("echo run >> runs; echo started; sleep 20")
        self.assertEqual(("cut", "debian_stopped"), tuple(self.status(job)[k] for k in ("state", "reason")))
        self.assertIn(job, self.tool("resume").stdout)
        self.assertEqual(("cut", "debian_stopped"), tuple(self.status(job)[k] for k in ("state", "reason")))
        self.assertEqual("run\n", (self.home / "runs").read_text())
        self.assertEqual("", self.tool("resume").stdout, "a cut job is reported once")

    def test_a_job_marked_to_repeat_runs_again_after_a_debian_stop(self):
        job = self.cut("--repeat", "1", 'echo run >> runs; echo "$PATH"; [ "$(wc -l < runs)" = 2 ] || sleep 20')
        self.env["PATH"] = self.env["PATH"].split(":", 1)[0] + ":/usr/bin:/bin"
        self.assertIn(job, self.tool("resume").stdout)
        seen = self.tool("follow", job)
        self.assertEqual(0, seen.returncode, seen.stderr)
        first, second = seen.stdout.splitlines()
        self.assertEqual(first, second, "the second run finds the same programs")
        self.assertIn("run 2", seen.stderr)
        self.assertEqual(("done", 2), tuple(self.status(job)[k] for k in ("state", "runs")))

    def test_recovery_keeps_each_commands_environment_separate(self):
        args = ("--repeat", "1", 'echo "$LANG|$MARK"; test -f ready || sleep 20')
        first = self.cut(*args)
        self.age(first, environment={"LANG": "C", "MARK": "not a saved setting"})
        second = self.cut(*args)
        self.age(second, environment={})
        (self.home / "ready").touch()
        resumed = self.tool("resume")
        self.assertEqual(resumed.returncode, 0, resumed.stderr)
        for job, lang in [(first, "C"), (second, self.env["LANG"])]:
            seen = self.tool("follow", job)
            self.assertEqual(seen.returncode, 0, seen.stderr)
            self.assertEqual(seen.stdout.splitlines(), ["C.UTF-8|from the caller", lang + "|from the caller"])
        self.assertEqual(self.tool("resume").stdout, "")

    def test_invalid_recovery_settings_do_not_prevent_other_restarts(self):
        args = ("--repeat", "1", "echo started; test -f ready || sleep 20")
        bad, good = self.cut(*args), self.cut(*args)
        self.age(bad, environment={"PATH": None})
        (self.home / "ready").touch()
        self.assertEqual(self.tool("resume").returncode, 0)
        self.assertEqual(self.tool("follow", good).stdout, "started\nstarted\n")
        self.assertEqual(self.status(bad)["state"], "failed")
        self.assertEqual(self.tool("output", bad).stdout, "started\n")

    def test_a_job_repeats_only_as_often_as_its_sender_said(self):
        job = self.cut("--repeat", "1", "echo run >> runs; echo started; sleep 20")
        self.age(job, runs=2)
        self.tool("resume")
        self.assertEqual("cut", self.status(job)["state"])
        self.assertEqual("run\n", (self.home / "runs").read_text())

    def test_resume_leaves_finished_and_running_jobs_alone(self):
        done, running = self.run_job("--repeat", "3", "true"), self.run_job("--repeat", "3", "echo run >> runs; sleep 20")
        self.tool("follow", done)
        self.age(done, boot="an earlier boot")
        self.assertEqual("", self.tool("resume").stdout)
        self.assertEqual(("done", 1), tuple(self.status(done)[k] for k in ("state", "runs")))
        self.assertEqual(("running", 1), tuple(self.status(running)[k] for k in ("state", "runs")))

    def test_a_finished_job_can_be_removed_and_a_running_one_stays(self):
        done, busy = self.run_job("echo kept"), self.run_job("sleep 30")
        self.tool("follow", done)
        gone = self.tool("remove", done, busy)
        self.assertEqual((1, f"poco-job: {busy} is still running\n"), (gone.returncode, gone.stderr))
        self.assertEqual([busy], [json.loads(line)["id"] for line in self.tool("list").stdout.splitlines()])
        self.assertFalse((self.jobs / done).exists())
        self.assertEqual(2, self.tool("remove", done).returncode)

    def test_clear_forgets_what_has_ended_and_nothing_that_is_still_wanted(self):
        ended, cut, again, busy = (self.run_job(*words) for words in (
            ["exit 3"], ["sleep 30"], ["--repeat", "1", "sleep 30"], ["sleep 30"]))
        self.tool("follow", ended)
        for job in (cut, again):
            os.kill(self.runner(job), signal.SIGKILL)
            self.wait_for(lambda: self.status(job)["state"] == "cut")
        # Its caller is away and comes back for the result.
        Connection(self, id="fresh", command="echo hello; sleep .2").until(b"hello\n").drop()
        self.wait_for(lambda: self.status("fresh")["state"] == "done")
        self.assertEqual(0, self.tool("clear").returncode)
        left = {json.loads(line)["id"] for line in self.tool("list").stdout.splitlines()}
        self.assertEqual({again, busy, "fresh"}, left)

    def test_records_go_a_week_after_the_job_ended(self):
        old, fresh, running = self.run_job("true"), self.run_job("true"), self.run_job("sleep 20")
        for job in (old, fresh):
            self.tool("follow", job)
        for job, days in ((old, 8), (fresh, 6), (running, 8)):
            when = time.time() - days * 86400
            result = self.jobs / job / "result.json"
            if result.exists():
                result.write_text(json.dumps(json.loads(result.read_text()) | {"ended": when}))
            self.age(job, created=when)
        self.run_job("true")
        self.assertEqual([False, True, True], [(self.jobs / job).exists() for job in (old, fresh, running)])

    # Over a connection that can drop

    def test_a_connection_gets_output_and_result_as_they_come(self):
        c = Connection(self, id="one", command="echo out; echo err >&2; exit 5")
        end = c.finish()
        self.assertEqual({"stdout": b"out\n", "stderr": b"err\n"}, c.got)
        self.assertEqual(("done", 5, None), (end["state"], end["exit_code"], end["signal"]))

    def test_a_dropped_connection_loses_nothing_and_runs_nothing_twice(self):
        command = "echo run >> runs; for i in 1 2 3 4 5 6 7 8; do echo line $i; sleep .1; done; exit 4"
        first = Connection(self, id="one", command=command).until(b"line 2\n")
        first.drop()
        time.sleep(.3)
        second = Connection(self, id="one", command=command, out=len(first.got["stdout"]))
        self.assertEqual(4, second.finish()["exit_code"])
        self.assertEqual("".join(f"line {i}\n" for i in range(1, 9)).encode(), first.got["stdout"] + second.got["stdout"])
        self.assertEqual("run\n", (self.home / "runs").read_text())

    def test_a_result_that_arrived_while_nobody_was_connected_is_kept(self):
        Connection(self, id="one", command="echo hello; sleep .2; exit 6").until(b"hello\n").drop()
        time.sleep(.6)
        self.assertEqual(6, Connection(self, id="one", command="x", out=6).finish()["exit_code"])

    def test_the_record_goes_once_the_caller_has_the_result(self):
        c = Connection(self, id="one", command="echo hi")
        c.finish()
        self.assertTrue((self.jobs / "one").exists())
        c.send(b"k\n")
        c.process.wait(10)
        self.assertFalse((self.jobs / "one").exists())

    def test_two_connections_at_once_start_one_command(self):
        def one(_):
            return Connection(self, id="one", command="echo run >> runs; echo hi; sleep .3").finish()["exit_code"]
        with ThreadPoolExecutor(4) as pool:
            self.assertEqual([0] * 4, list(pool.map(one, range(4))))
        self.assertEqual("run\n", (self.home / "runs").read_text())

    def test_input_reaches_the_command_and_its_end_too(self):
        c = Connection(self, id="one", command="cat; echo done")
        self.assertEqual((0, False), (c.hello["stdin"], c.hello["closed"]))
        c.feed(b"a\n\0b")
        c.until(b"a\n\0b")
        c.send(b"c\n")
        c.finish()
        self.assertEqual(b"a\n\0bdone\n", c.got["stdout"])

    def test_input_goes_on_after_a_drop_where_it_stopped(self):
        first = Connection(self, id="one", command="cat; echo done")
        first.feed(b"12345")
        first.until(b"12345")
        first.send(b"i 5\n67")  # cut in the middle of a piece
        time.sleep(.2)
        first.drop()
        second = Connection(self, id="one", command="", out=5)
        self.assertEqual((5, False), (second.hello["stdin"], second.hello["closed"]), "an unfinished piece does not count")
        second.feed(b"67890")
        second.send(b"c\n")
        self.assertEqual(0, second.finish()["exit_code"])
        self.assertEqual(b"67890done\n", second.got["stdout"])

    def test_a_job_cut_while_debian_stops_says_so_at_once(self):
        job = self.run_job("sleep 30")
        os.kill(self.runner(job), signal.SIGKILL)
        self.wait_for(lambda: self.status(job)["state"] == "cut")
        for system, reason in ("running", "killed"), ("stopping", "debian_stopped"):
            systemctl = self.home / "bin/systemctl"
            systemctl.write_text(f"#!/bin/sh\necho {system}\nexit 1\n")
            systemctl.chmod(0o755)
            self.assertEqual(reason, self.status(job)["reason"])

    def test_input_ends_when_the_caller_does_not_come_back(self):
        self.env["POCO_JOB_CALLER_SECONDS"] = "1"
        c = Connection(self, id="one", command="cat; echo end")
        c.feed(b"some ")
        c.until(b"some ")
        time.sleep(1.2)  # as long as it is there, it may take its time
        c.feed(b"more ")
        c.until(b"more ")
        c.drop()
        self.wait_for((self.jobs / "one/result.json").exists, "the end of the command")
        self.assertEqual("some more end\n", (self.jobs / "one/stdout").read_text())

    def ending_watcher(self, read, answer):
        """A job that ends while a caller is connecting, the way its watcher does it."""
        folder = self.jobs / "one"
        folder.mkdir(parents=True)
        for name, text in {"job.json": '{"id": "one", "created": 0, "boot": "x", "keep": false}', "stdout": "hi\n", "stderr": ""}.items():
            (folder / name).write_text(text)
        listener = socket.socket(socket.AF_UNIX)
        self.addCleanup(listener.close)
        listener.bind(str(folder / "socket"))
        listener.listen()

        def end():
            client = listener.accept()[0]
            time.sleep(.1)
            client.recv(read) if read else None
            client.sendall(answer)
            (folder / "result.json").write_text('{"state": "done", "exit_code": 0, "signal": null}')
            (folder / "socket").unlink()
            client.close()
        threading.Thread(target=end).start()

    def test_a_job_that_ends_while_its_caller_connects_still_answers(self):
        for read, answer in (99, b'..{"stdin": 0, "closed": true}\n'), (99, b"."), (0, b""):
            with self.subTest(read=read, answer=answer):
                self.ending_watcher(read, answer)
                c = Connection(self, id="one", command="echo again")
                self.assertEqual("done", c.finish()["state"])
                self.assertEqual(b"hi\n", c.got["stdout"])
                shutil.rmtree(self.jobs / "one")

    def test_a_job_that_cannot_be_recorded_says_that_nothing_started(self):
        (self.home / ".local").write_text("no folder")
        done = subprocess.run([sys.executable, "-IS", SCRIPT, "serve"], env=self.env, cwd=self.home, capture_output=True,
                              input=b'{"id": "one", "command": "echo ran > ran"}\n')
        self.assertEqual((69, b""), (done.returncode, done.stdout))
        self.assertFalse((self.home / "ran").exists())

    def test_input_that_arrived_is_confirmed(self):
        c = Connection(self, id="one", command="cat > /dev/null")
        c.feed(b"12345")
        self.assertEqual(("a", 5), c.frame())
        c.feed(b"678")
        self.assertEqual(("a", 8), c.frame())
        c.send(b"c\n")
        c.finish()

    def test_much_input_and_output_pass_whole(self):
        data = os.urandom(3 << 20)
        c = Connection(self, id="one", command="cat")
        writer = os.fork()
        if not writer:
            for i in range(0, len(data), 100000):
                c.feed(data[i:i + 100000])
            c.send(b"c\n")
            os._exit(0)
        end = c.finish()
        os.waitpid(writer, 0)
        self.assertEqual((0, True), (end["exit_code"], c.got["stdout"] == data))

    def test_output_comes_although_the_command_ignores_its_input(self):
        c = Connection(self, id="one", command="echo hello; sleep 1; echo bye")
        writer = os.fork()
        if not writer:
            try:
                for _ in range(80):
                    c.feed(b"x" * 100000)
            finally:
                os._exit(0)
        start = time.monotonic()
        c.until(b"hello\n")
        self.assertLess(time.monotonic() - start, .8)
        c.finish()
        os.kill(writer, signal.SIGKILL)
        os.waitpid(writer, 0)
        self.assertEqual(b"hello\nbye\n", c.got["stdout"])

    def test_a_connection_can_stop_its_command(self):
        c = Connection(self, id="one", command="echo hello; sleep 20").until(b"hello\n")
        c.send(b"t\n")
        self.assertEqual("stopped", c.finish()["state"])

    def test_a_returning_connection_learns_of_a_cut(self):
        Connection(self, id="one", command="echo hello; sleep 20").until(b"hello\n").drop()
        os.kill(self.runner("one"), signal.SIGKILL)
        end = Connection(self, id="one", command="echo hello; sleep 20", out=6).finish()
        self.assertEqual(("cut", "killed"), (end["state"], end["reason"]))

    def test_a_returning_connection_does_not_start_a_job_that_is_gone(self):
        end = Connection(self, id="one", command="echo run >> runs", start=False).finish()
        self.assertEqual("unknown", end["state"])
        self.assertFalse((self.home / "runs").exists())


if __name__ == "__main__":
    unittest.main()
