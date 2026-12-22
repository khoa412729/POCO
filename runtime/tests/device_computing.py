"""Real POCO app UID -> pinned Debian SSH/SFTP and Android shared Download."""
import hashlib
from pathlib import Path
import shlex
import argparse
import uuid
from universal_runtime import Session
from reliability_runtime import downloads_root


def verify(bridge):
    with Session() as s:
        def compute(action, **params):
            result=s.call("capability",dict(op="computing",action=action,**params))
            if "error" in result:
                raise RuntimeError((action,result["error"]))
            return result
        def execute(cmd,rc=0,**kw):
            result=compute("exec",command=cmd,**kw)
            assert result["exit_code"]==rc,result["exit_code"]
            return result
        core=s.call("core")
        node=compute("node")
        assert node["uid"]>=10000 and node["platform"]=="android"
        print(core["version"],"Node",node["version"],"application UID",node["uid"])
        status=compute("status")
        assert status["runtime_ready"] and status["debian_configured"]
        probe=compute("probe")
        assert probe["exit_code"]==0 and probe["stdout"].splitlines()[-1]=="active"
        replies=execute('read word; printf "%s" "$word"; printf "stderr" >&2; exit 23',23,stdin="Xin chào POCO\n")
        assert replies["stdout"]=="Xin chào POCO" and replies["stderr"]=="stderr"
        print("UTF-8 stdin, stdout, stderr and exit 23 verified")
        checks=compute("exercise")
        assert checks["pty"] and checks["concurrent"]
        print("PTY input, 25x83 to 39x106 resize and four concurrent channels verified")
        # A real local Git repository in the guest. Compute and export its content hash.
        folder=execute("mktemp -d")["stdout"].strip()
        assert folder.startswith("/tmp/tmp.") and len(folder.split("/"))==3
        q=shlex.quote(folder)
        name="poco-compute-"+uuid.uuid4().hex
        shared=downloads_root()/name
        remote="/mnt/shared/"+name
        first=b"Debian \xe2\x86\x92 Android\n"+bytes(range(256))*512
        second=b"Android to Debian\n"+bytes(reversed(range(256)))*256
        staged=False
        try:
            code="""set -eu
cd """+q+"""
git init -q
python3 - <<'END'
from pathlib import Path
Path("artifact").write_bytes("Debian → Android\\n".encode()+bytes(range(256))*512)
END
git add artifact
git diff --cached --name-only
sha256sum artifact
"""
            output=execute(code)["stdout"].splitlines()
            digest=hashlib.sha256(first).hexdigest()
            assert output[0]=="artifact" and output[-1].split()[0]==digest
            for op,path in [("get",folder+"/artifact"),("put",remote)]:
                transfer=compute(op,local=str(bridge/name),remote=path)
                staged=True
                assert transfer["bytes"]==len(first) and transfer["sha256"]==digest
            assert shared.read_bytes()==first
            shared.write_bytes(second)
            assert execute("sha256sum "+shlex.quote(remote))["stdout"].split()[0]==hashlib.sha256(second).hexdigest()
            print("Python/Git, SFTP and VirtioFS verified",len(first),len(second))
        finally:
            # Only this run's disposable files.
            execute("rm -f -- "+shlex.quote(remote)+" && rm -rf -- "+q)
            if staged:
                removed=s.call("capability",dict(op="file_remove",name=name,sha256=digest,confirmed=True))
                assert removed["verified"]
        print("PASS")


if __name__=="__main__":
    parser=argparse.ArgumentParser()
    parser.add_argument("--bridge",type=Path,required=True,help="POCO app-private bridge directory")
    verify(parser.parse_args().bridge)
