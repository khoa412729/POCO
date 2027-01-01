"""Bind POCO stage outputs to this checkout, workflow run and attempt.

The checkout and runner remain trusted. An Actions step output is a second
record outside the APK directory. A local checksum alone cannot authenticate
a replacement by someone with write access to both files.
"""
import hashlib
import os
from pathlib import Path
import re
import stat
import subprocess
import sys
import tempfile

REPO = "khoa412729/POCO"
REF = "refs/heads/rebirth"
FLOW = REPO + "/.github/workflows/poco-continuous-release.yml@" + REF


def require(ok):
    if not ok:
        raise ValueError("release inputs changed")


def git(*args):
    return subprocess.check_output(["git", "--no-replace-objects", *args],
                                   stderr=subprocess.DEVNULL)


def release_head():
    # Public metadata only. Do not use checkout credentials or local URL rewrites.
    line = subprocess.check_output(
        ["git", "ls-remote", "--exit-code", "https://github.com/" + REPO + ".git", REF],
        cwd="/", timeout=30, stderr=subprocess.DEVNULL,
        env={"PATH": os.environ["PATH"], "GIT_TERMINAL_PROMPT": "0",
             "GIT_CONFIG_NOSYSTEM": "1", "GIT_CONFIG_GLOBAL": "/dev/null"})
    oid, ref = line.decode().strip().split()
    require(ref == REF)
    return oid


def actions():
    return os.environ.get("GITHUB_ACTIONS") == "true"


def source(sha):
    require(re.fullmatch("[0-9a-f]{40}", sha) and git("rev-parse", "HEAD").decode().strip() == sha)
    if actions():
        env = os.environ
        require(env["GITHUB_REPOSITORY"] == REPO and env["GITHUB_REF"] == REF
                and env["GITHUB_SHA"] == env["GITHUB_WORKFLOW_SHA"] == sha
                and env["GITHUB_WORKFLOW_REF"] == FLOW
                and env["GITHUB_EVENT_NAME"] in ("push", "workflow_dispatch")
                and release_head() == sha)
    # Compare actual bytes, even if the index was changed or told to assume
    # a file stayed unchanged. Don't follow a replaced link or gitlink.
    for entry in git("ls-tree", "-rz", sha).split(b"\0"):
        if not entry:
            continue
        header, raw = entry.split(b"\t", 1)
        mode, kind, oid = header.split()
        path = Path(os.fsdecode(raw))
        require(kind == b"blob" and all(not p.is_symlink() for p in path.parents))
        info = path.lstat()
        if mode == b"120000":
            require(stat.S_ISLNK(info.st_mode) and path.resolve().is_relative_to(Path.cwd()))
            data = os.readlink(raw)
        else:
            require(stat.S_ISREG(info.st_mode) and bool(info.st_mode & 0o111) == (mode == b"100755"))
            data = path.read_bytes()
        actual = hashlib.sha1(b"blob %d\0" % len(data) + data).hexdigest().encode()
        require(oid == actual)
    require(not git("ls-files", "--others", "--exclude-standard", "-z"))


def pin(sha, kind, digest):
    env = os.environ
    run, attempt = env["GITHUB_RUN_ID"], env["GITHUB_RUN_ATTEMPT"]
    require(all(v.isdecimal() and int(v) > 0 for v in (run, attempt)))
    fields = [FLOW, sha, run, attempt, kind, digest]
    return hashlib.sha256("\n".join(fields).encode("ascii")).hexdigest()


def copy_apk(path, dest):
    # The consumer uses this private snapshot, never the path checked earlier.
    before = path.lstat()
    require(stat.S_ISREG(before.st_mode) and before.st_size > 0)
    digest = hashlib.sha256()
    with os.fdopen(os.open(path, os.O_NOFOLLOW | os.O_RDONLY | os.O_NONBLOCK), "rb") as src:
        require(os.path.samestat(before, os.fstat(src.fileno())))
        for chunk in iter(lambda: src.read(1024 * 1024), b""):
            digest.update(chunk)
            dest.write(chunk)
        after = os.fstat(src.fileno())
        require(os.path.samestat(after, path.lstat()) and before.st_size == dest.tell()
                and before.st_ctime_ns == after.st_ctime_ns)
    dest.flush()
    os.fsync(dest.fileno())
    return digest.hexdigest()


def publish(sha, kind, candidate, artifact):
    # Finish both files before replacing the previous successful release.
    # An interruption between renames leaves a detectable mismatch.
    with tempfile.TemporaryDirectory(dir=artifact.parent) as tmp:
        apk, record = Path(tmp) / "apk", Path(tmp) / "checksum"
        with apk.open("xb") as f:
            digest = copy_apk(candidate, f)
        with record.open("x") as f:
            print(digest, artifact.name, sep="  ", file=f)
            f.flush()
            os.fsync(f.fileno())
        prior = Path(tmp) / "previous"
        if artifact.exists():
            require(stat.S_ISREG(artifact.lstat().st_mode))
            os.link(artifact, prior)
        os.replace(apk, artifact)
        try:
            os.replace(record, artifact.parent / (kind + ".sha256"))
        except OSError:
            if prior.exists():
                os.replace(prior, artifact)
            raise
    if actions():
        with open(os.environ["GITHUB_OUTPUT"], "a") as output:
            print("receipt=" + pin(sha, kind, digest), file=output)
    return digest


def consume(sha, kind, artifact, snapshot):
    record = artifact.parent / (kind + ".sha256")
    require(stat.S_ISREG(record.lstat().st_mode))
    expected = record.read_text().split(None, 1)[0]
    require(re.fullmatch("[a-f0-9]{64}", expected))
    if actions():
        require(pin(sha, kind, expected) == os.environ["POCO_INPUT_PIN"])
    elif "POCO_EXPECTED_SHA256" in os.environ:
        require(expected == os.environ["POCO_EXPECTED_SHA256"])
    with snapshot.open("xb") as f:
        actual = copy_apk(artifact, f)
    require(expected == actual)
    return actual


def main(command, sha, *args):
    source(sha)
    if command == "check" and not args:
        return
    kind, src, dst = args
    require(kind in ("unsigned", "signed"))
    operation = {"publish": publish, "consume": consume}[command]
    print(operation(sha, kind, Path(src), Path(dst)))


if __name__ == "__main__":
    try:
        main(*sys.argv[1:])
    except (ValueError, OSError, subprocess.SubprocessError, IndexError, KeyError):
        sys.exit("Release check failed. Verify the ref, checkout, run, attempt and artifact before retrying.")
