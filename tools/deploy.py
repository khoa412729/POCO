#!/usr/bin/env python3
"""Install POCO in place and independently read the installed bytes and live listener."""
import argparse
import contextlib
import hashlib
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import time

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "runtime"))
import poco_connect as link
from surface_display import secondary_display, resumed_tasks as tasks, ACTIVITY_QUERY

PACKAGE = "com.mobilemcp.pro"
TERMINAL = "com.android.virtualization.terminal/.MainActivity"
SERVICE = PACKAGE + "/.service.ConnectionForegroundService"


def write_receipt(path, **fields):
    text = "".join(f"{k}={v}\n" for k, v in fields.items())
    if path:
        with tempfile.NamedTemporaryFile(mode="w", dir=path.parent, delete=False) as f:
            f.write(text)
            f.flush()
            os.fsync(f.fileno())
        os.replace(f.name, path)
        directory = os.open(path.parent, os.O_RDONLY)
        try:
            os.fsync(directory)
        finally:
            os.close(directory)
    print(text, end="", flush=True)


def until(read, reason, seconds):
    end = time.monotonic() + seconds
    backoff = .1
    while True:
        result = read()
        if result:
            return result
        remaining = end - time.monotonic()
        if remaining <= 0:
            raise RuntimeError(reason)
        time.sleep(min(remaining, backoff))
        backoff = min(1, backoff * 1.5)


def terminal_task_displays(raw):
    """Inspect current task history only. Last-focused and removed tasks are stale."""
    display = None
    live = set()
    for line in raw.splitlines():
        match = re.match(r"^Display #(\d+)\b", line)
        if match:
            display = int(match[1])
        elif display is not None and re.match(r"\s*\* Hist\s+#\d+:", line) and TERMINAL+" " in line:
            live.add(display)
    return live


class Device:
    def __init__(self, target, runtime, timeout):
        self.target = target
        self.runtime = runtime
        self.timeout = timeout
        self.adb = ["adb", "-s", target]

    def shell(self, *args):
        return link.adb_output("-s", self.target, "shell", *args, timeout=15)

    def activity(self):
        return tasks(self.shell(ACTIVITY_QUERY))

    def displays(self):
        return {int(v) for v in self.shell("cmd display get-displays -i").splitlines() if v.isdigit()}

    def installed(self):
        package = self.shell("pm path", PACKAGE).splitlines()
        if not package or not package[0].startswith("package:/data/app/"):
            raise RuntimeError("Could not verify installed POCO package")
        base = package[0].removeprefix("package:")
        digest = self.shell("sha256sum", base).split(" ", 1)[0]
        if not re.fullmatch("[0-9a-f]{64}", digest):
            raise RuntimeError("Could not read installed APK digest")
        return base, digest

    def client(self):
        return link.android_client(self.target, self.runtime, self.timeout)

    def move(self, task, source, target):
        if (source <= 0 or target <= 0 or source == target
                or self.activity().get(source) != (TERMINAL, task)):
            raise RuntimeError("Owned Terminal task changed before handoff")
        self.shell("am display move-stack", str(task), str(target))
        until(lambda: self.activity().get(target) == (TERMINAL, task),
              "Terminal handoff not observed", self.timeout)

    @contextlib.contextmanager
    def preserve_guest(self, base, info, call):
        # APK replacement closes the old app's Binder stdin, removing its virtual
        # display and stopping the Debian VM. Temporarily use the same helper via ADB.
        src = info.get("terminal", {}).get("display_id")
        if src is None:
            yield False
            return
        foreground = self.activity().get(src)
        if src <= 0:
            raise RuntimeError("Managed display is not isolated")
        if not foreground or foreground[0] != TERMINAL:
            # The user may have reopened Terminal independently after task trimming.
            # Removing an empty managed display cannot destroy that other task.
            live = terminal_task_displays(self.shell("dumpsys activity activities | grep -E '^Display #|\\* Hist.*virtualization[.]terminal/'"))
            if live and src not in live:
                yield False
                return
            raise RuntimeError("The managed VM display does not contain the expected Terminal")
        task = foreground[1]
        size = re.findall(r"size: (\d+x\d+)", self.shell("wm size -d", str(src)))
        dpi = re.findall(r"density: (\d+)", self.shell("wm density -d", str(src)))
        if not size or not dpi:
            raise RuntimeError("Cannot determine current Terminal geometry")
        geometry = size[-1] + "/" + dpi[-1]
        displays = self.displays()
        managed = None
        with secondary_display([*self.adb, "shell", "-T"], base, geometry, displays) as (temporary, _, _):
            try:
                self.move(task, src, temporary)
                yield True
            finally:
                if self.activity().get(temporary) == (TERMINAL, task):
                    # A failed install may leave the original display intact.
                    def destination():
                        current = call("capability", op="computing") or {}
                        if current.get("terminal", {}).get("display_id") == src:
                            return src
                        if not current.get("runtime_ready"):
                            return None
                        result = call("capability", op="computing", action="vm_start", prepare_display=True) or {}
                        return result.get("display_id")
                    managed = until(destination, "Unable to restore managed VM display", self.timeout)
                    self.move(task, temporary, managed)
        until(lambda: (ids := self.displays()) and temporary not in ids,
              "Temporary display release unverified", self.timeout)
        if self.activity().get(managed) != (TERMINAL, task):
            raise RuntimeError("Terminal task return unverified")

    def release(self, apk, check, receipt, commit, expected_digest=None):
        with self.client() as call:
            start = self.activity().get(0)
            base, before = self.installed()
            if apk:
                with apk.open("rb") as f:
                    expected = hashlib.file_digest(f, "sha256").hexdigest()
            else:
                expected = before
            if expected_digest is not None and expected != expected_digest:
                raise RuntimeError("Release input changed before installation")
            moved = False
            updated = False
            if before != expected:
                if check:
                    raise RuntimeError("Installed APK differs from the signed artifact")
                info = call("capability", op="computing")
                if info is None:
                    raise RuntimeError("Cannot inspect current VM ownership")
                with self.preserve_guest(base, info, call) as moved:
                    if expected_digest is not None:
                        with apk.open("rb") as f:
                            if hashlib.file_digest(f, "sha256").hexdigest() != expected_digest:
                                raise RuntimeError("Release input changed at installation")
                    # Persist intent before the only mutating install. Even if ADB loses
                    # its reply, compare the installed package before inferring failure.
                    write_receipt(receipt, POCO_SOURCE=commit, POCO_EXPECTED_SHA256=expected,
                                  POCO_PREVIOUS_SHA256=before, POCO_INSTALL="install_intent")
                    try:
                        subprocess.run(self.adb + ["install", "-r", str(apk)],
                                       capture_output=True, timeout=self.timeout)
                    except subprocess.TimeoutExpired:
                        pass
                    updated = self.installed()[1] == expected
                if not updated:
                    raise RuntimeError("Install not verified. Reconcile with verify before another install.")
            package = self.shell("dumpsys package", PACKAGE)
            version = re.search(r"versionName=(\S+)", package)
            code = re.search(r"versionCode=(\d+)", package)
            if not version or not code or self.installed()[1] != expected:
                raise RuntimeError("Installed package identity changed")
            def ready():
                if "isForeground=true" not in self.shell("dumpsys activity services", SERVICE):
                    return None
                core = call("core")
                if (core and core.get("version") == version[1] and core.get("version_code") == int(code[1])
                        and core.get("listener", {}).get("state") == "RUNNING"):
                    return core
            core = until(ready, "Service and authenticated version have not converged", self.timeout)
            end = self.activity().get(0)
            write_receipt(receipt, POCO_SOURCE=commit, APK_INSTALLED_SHA256=expected,
                          POCO_VERSION=core["version"], POCO_VERSION_CODE=core["version_code"],
                          POCO_INSTALL="verified_only" if check else ("replaced" if updated else "already_installed"),
                          POCO_FOREGROUND_SERVICE="ready", POCO_AUTHENTICATED="true",
                          POCO_TERMINAL_HANDOFF="returned" if moved else "not_needed",
                          POCO_PRIMARY_SAMPLE="unchanged" if start and start == end else "unverified_or_changed")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path, nargs="?")
    parser.add_argument("--expected-sha256")
    parser.add_argument("--check", action="store_true")
    parser.add_argument("--receipt", type=Path)
    parser.add_argument("--commit", default="local")
    parser.add_argument("--config", type=Path)
    args = parser.parse_args()
    if not args.apk and not args.check:
        parser.error("Select an APK or --check")
    runtime = Path(os.getenv("POCO_RUNTIME", Path.home() / "AI-Workspace/Runtime/POCO-Agent"))
    timeout = float(os.getenv("POCO_START_TIMEOUT_SECONDS", os.getenv("DROIDPILOT_START_TIMEOUT_SECONDS", "75")))
    if args.config or (link.config_dir() / "device.serial").exists():
        target = link.paired_target(args.config)
    else:
        # Original developer entrypoint accepts the explicit ANDROID_SERIAL or
        # the single authorized device selected by adb. CI always passes --config.
        target = link.adb_output("get-serialno")
        if not target or target == "unknown":
            raise RuntimeError("Select the authorized device with ANDROID_SERIAL")
    Device(target, runtime, timeout).release(args.apk, args.check, args.receipt, args.commit, args.expected_sha256)


if __name__ == "__main__":
    try:
        main()
    except RuntimeError as e:
        sys.exit(str(e))
