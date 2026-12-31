"""Inert companion and synthetic task IDs only."""
from contextlib import redirect_stdout
import hashlib
import io
import json
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch

sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
import unified_runtime as ur


class PinnedPlans(unittest.TestCase):
    def setUp(self):
        folder=tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        for p in (patch.object(ur,"BASE",Path(folder.name)),patch.object(ur.rt,"Session"),
                  patch.object(ur,"guard",return_value=True)):
            p.start()
            self.addCleanup(p.stop)
        self.request={"task":"a"*32,"plan":[{"id":"secret","op":"dispatch_control","args":{
            "package":"example.app","view_id":"example.app:id/test","label":"secret"}}]}
        dispatch=patch.object(ur.gw,"dispatch",return_value=dict(dispatch_verified=True,outcome_verified=False,
                                                               private="secret"))
        self.send=dispatch.start()
        self.addCleanup(dispatch.stop)

    def launch(self,**extra):
        raw=json.dumps(dict(self.request,**extra)).encode()
        return ur.pinned_plan(raw,hashlib.sha256(raw).hexdigest())

    def test_one_dispatch_no_private_receipt_or_replay(self):
        out=io.StringIO()
        with redirect_stdout(out):
            self.assertEqual(self.launch(),dict(state="DONE",status="DISPATCHED",completed=1))
        self.assertEqual(out.getvalue(),"")
        with self.assertRaises(RuntimeError):self.launch()
        self.send.assert_called_once()

    def test_tamper_duplicate_and_typed_reference_rejected(self):
        raw=json.dumps(self.request).encode()
        with self.assertRaises(ValueError):ur.pinned_plan(raw+b" ",hashlib.sha256(raw).hexdigest())
        duplicate=b'{"task":"untrusted",'+raw[1:]
        with self.assertRaises(ValueError):ur.pinned_plan(duplicate,hashlib.sha256(duplicate).hexdigest())
        second={"id":"second","op":"check_navigation_target","args":{
            "package":{"from":"secret","field":"package"},"target":"demo"}}
        with self.assertRaises(ValueError):self.launch(plan=self.request["plan"]+[second])
        self.send.assert_not_called()

    def test_dispatch_checks_resolved_arguments(self):
        args=dict(self.request["plan"][0]["args"],package="different.app")
        with patch.object(ur.gw,"resolve",return_value=args):
            self.assertEqual(self.launch()["state"],"PAUSED")
        self.send.assert_not_called()

    def test_timeout_requires_a_new_reviewed_retry_and_matching_attempt(self):
        self.send.side_effect=TimeoutError("secret")
        first=self.launch()
        self.assertEqual(first["state"],"BLOCKED")
        self.assertNotIn("secret",json.dumps(first))
        doc,path=ur.load_checkpoint(self.request["task"])
        with self.assertRaises(RuntimeError):
            ur.advance(None,self.request["plan"],doc,path,retry_checked=first["attempt"])
        second=self.launch(resume=first["resume"])
        with self.assertRaises(RuntimeError):self.launch(resume=first["resume"])
        with self.assertRaises(RuntimeError):self.launch(resume=second["resume"],retry_checked="b"*32)
        changed=[dict(self.request["plan"][0],op="check_navigation_target",
                      args={"package":"example.app","target":"demo"})]
        with self.assertRaises(RuntimeError):self.launch(resume=second["resume"],plan=changed)
        self.send.assert_called_once()
        self.send.side_effect=None
        done=self.launch(resume=second["resume"],retry_checked=second["attempt"])
        self.assertEqual(done["state"],"DONE")
        self.assertEqual(self.send.call_count,2)

    def test_cli_rejection_never_echoes_input(self):
        out=io.StringIO()
        stdin=io.TextIOWrapper(io.BytesIO(b"secret"))
        with redirect_stdout(out),patch.object(sys,"stdin",stdin),patch.object(sys,"argv",["runtime","--pinned","0"*64]):
            with self.assertRaises(SystemExit):ur.main()
        self.assertNotIn("secret",out.getvalue())
        self.assertEqual(json.loads(out.getvalue())["status"],"UNVERIFIED")
