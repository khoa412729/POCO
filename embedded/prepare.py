#!/usr/bin/env python3
"""Assemble the Android payload from the pinned Bionic libraries and one npm lock."""
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import tarfile
import zipfile

HERE = Path(__file__).resolve().parent
ABI = "arm64-v8a"
DISPLAY_SHA256 = "1573ae4addb8c6f9a37e5edcdabf1498edfca8b1fd1cd49a849b490ba1fa21ec"
SYSTEM_LIBS = {"libc.so", "libm.so", "libdl.so", "liblog.so", "libandroid.so"}
CODEX_ARCHIVE_SHA256 = "7ae73353476ff9edef5374950a91c70bec0247a4b242ff24b3d68fda04c61c80"
CODEX_FILES = {"codex": "libpoco_codex.so", "codex-code-mode-host": "libpoco_codex_code_mode_host.so"}

def stage_codex(source, lib):
    # Executables are the pinned Android ARM64 release packaged by Android,
    # not downloaded or made executable in app-private writable storage.
    if sha(source) != CODEX_ARCHIVE_SHA256:
        raise ValueError("Codex Android archive digest mismatch")
    with tarfile.open(source, "r:gz") as tar:
        members = {}
        for member in tar:
            name = Path(member.name).name
            if member.isfile() and name in CODEX_FILES:
                if name in members:
                    raise ValueError("Duplicate native Codex executable")
                members[name] = member
        if set(members) != set(CODEX_FILES):
            raise ValueError("Missing native Codex executable")
        for name, target in CODEX_FILES.items():
            dest = lib / target
            with tar.extractfile(members[name]) as src, dest.open("wb") as out:
                shutil.copyfileobj(src, out)
            check_abi(dest)
    print("Native Codex Android 0.180.0 packaged")



CLAUDE_ARCHIVE_SHA256 = "ea9a80dce186df6d4fe5d127019b5d08cc953fe826feef1d53c7089ba031d4ce"
CLAUDE_FILES = {
    "libpoco_claude.so", "libpoco_claude_ld.so", "libpoco_claude_c.so",
    "libpoco_claude_m.so", "libpoco_claude_pthread.so", "libpoco_claude_dl.so",
    "libpoco_claude_rt.so", "libpoco_claude_resolv.so", "libpoco_claude_gcc.so",
    "libpoco_claude_compat.so"
}

def stage_claude(source, lib, assets):
    if sha(source) != CLAUDE_ARCHIVE_SHA256:
        raise ValueError("Native Claude archive digest mismatch")
    needed = CLAUDE_FILES | {"glibc-copyright.txt"}
    with tarfile.open(source, "r:gz") as tar:
        members = {}
        for member in tar.getmembers():
            name = Path(member.name).name
            if member.isfile() and name in needed:
                if name in members:
                    raise ValueError("Duplicate native Claude input")
                members[name] = member
        if set(members) != needed:
            raise ValueError("Missing native Claude input")
        notices = assets / "notices"
        notices.mkdir(exist_ok=True)
        for name in sorted(needed):
            dest = lib / name if name in CLAUDE_FILES else notices / "native-claude-glibc-copyright.txt"
            with tar.extractfile(members[name]) as src, dest.open("wb") as out:
                shutil.copyfileobj(src, out)
            if name in CLAUDE_FILES:
                check_abi(dest)
    print("Native Claude Android 2.1.357 / Termux glibc 2.44 packaged")


def stage_bash(prefix, lib, assets):
    # Termux main aarch64. Verify the exact extracted files on every offline build.
    files = {
        "bin/bash": ("bash", "0365ac23661e9b31a229d553eddbf7a9b68e6d1f0eef23aa7061b478acbce7df"),
        "lib/libandroid-support.so": ("support", "739cf829511d71dafd6c67fdbb70f3f0c6048642ea2e1967790ee961fde14430"),
        "lib/libiconv.so": ("iconv", "540df15e445f9117ce757dedf54fefd93c4db34ecf2caf06ef1cb397ac6fc940"),
        "lib/libreadline.so": ("readline", "7437d5e30e2a326f3000286295cb9ba30a2e45f9ca5a91feba9ec12d0f1a161d"),
        "lib/libncursesw.so": ("ncurses", "b3926cd5debc735a6625d958f9e20538445b2a94aff4cffec473038cc6894a14"),
    }
    for name, (alias, digest) in files.items():
        data = (prefix / name).read_bytes()
        if hashlib.sha256(data).hexdigest() != digest:
            raise ValueError("Bash input mismatch: " + name)
        target = lib / ("libpoco_shell_" + alias + ".so")
        target.write_bytes(data)
        check_abi(target)
    for notice in [Path("/usr/share/common-licenses/GPL-3"), Path("/usr/share/common-licenses/LGPL-2.1"),
                   prefix / "share/doc/ncurses/copyright", prefix / "share/doc/libandroid-support/LICENSE.txt",
                   prefix / "share/doc/libandroid-support/LICENSE.txt.1"]:
        shutil.copyfile(notice, assets / "notices" / ("shell-" + notice.name))


def setting(name, default=None):
    return os.environ.get("POCO_" + name) or default


def sha(path):
    with path.open("rb") as f:
        return hashlib.file_digest(f, "sha256").hexdigest()


def check_abi(path):
    # ELF64, little endian, EM_AARCH64. Android loads these from the signed APK.
    with path.open("rb") as f:
        header = f.read(20)
    if header[:6] != b"\x7fELF\x02\x01" or header[18:20] != b"\xb7\x00":
        raise ValueError(f"Expected ARM64 ELF: {path.name}")


def collect_native(prefix, lib, rg=None):
    """Follow DT_NEEDED once for both the upstream rebuild and local Bionic builds."""
    aliases = {}

    def collect(path, name):
        check_abi(path)
        shutil.copyfile(path, lib / name)
        info = subprocess.check_output(["readelf", "-d", path], text=True)
        for needed in re.findall(r"\(NEEDED\).*?\[([^\]]+)\]", info):
            if needed in SYSTEM_LIBS or needed in aliases:
                continue
            alias = "libpoco_" + re.sub(r"[^a-zA-Z0-9_]", "_", needed) + ".so"
            if alias in aliases.values():
                raise ValueError("Conflicting native library names")
            aliases[needed] = alias
            collect(prefix / "lib" / needed, alias)

    collect(prefix / "bin/node", "libpoco_node.so")
    if rg is not None:
        collect(rg, "libpoco_rg.so")
        aliases["rg"] = "libpoco_rg.so"
    return aliases


def reuse_native(source, lib):
    manifest = source / "native-provenance.json"
    provenance = json.loads(manifest.read_text()) if manifest.is_file() else {}
    release = setting("RELEASE_BUILD") == "1"
    if release and (provenance.get("upstream_commit") != "463d49939b992e4ea5acd12e636c4053fb8b3377"
                    or provenance.get("artifact_sha256") != "18644a76af0efb7781ed65aa18da7073f6871539cf34b81e3ab356db85f49e16"
                    or not provenance.get("native_files")):
        raise ValueError("Native release provenance mismatch")
    expected = provenance["native_files"] if manifest.is_file() else None
    mapping = source / "libraries.json"
    if mapping.is_file():
        names = json.loads(mapping.read_text())
    else:
        # Previously verified payloads carry the SONAME mapping inside the ZIP.
        archives = [source / "assets" / (prefix + "-runtime.zip") for prefix in ("poco", "nova")]
        with zipfile.ZipFile(next(p for p in archives if p.is_file())) as z:
            names = json.loads(z.read("libraries.json"))
    inputs = source / "libs" / ABI
    node = "libpoco_node.so" if (inputs / "libpoco_node.so").is_file() else "libnova_node.so"
    native = {node, *names.values()}
    if expected is not None and set(expected) != native:
        raise ValueError("Native input set differs from provenance")

    def canonical(name):
        return name.replace("libnova_", "libpoco_", 1)

    for name in sorted(native):
        if not re.fullmatch(r"lib(?:poco|nova)_[a-zA-Z0-9_]+\.so", name):
            raise ValueError("Invalid native alias")
        path = inputs / name
        check_abi(path)
        if expected is not None and sha(path) != expected[name]:
            raise ValueError(f"Native digest mismatch: {name}")
        dest = lib / canonical(name)
        # Build outputs must not share a writable inode with release inputs.
        if release:
            shutil.copyfile(path, dest)
            if sha(dest) != expected[name]:
                raise ValueError("Native staging digest mismatch")
            continue
        # The input is immutable. Unlink the old staging name before replacing it.
        try:
            os.link(path, dest)
        except OSError:
            shutil.copyfile(path, dest)
    return {k: canonical(v) for k, v in names.items()}


DESKTOP = "node_modules/@wonderwhy-er/desktop-commander"
# The upstream converter expects v3, as does the unsupported-parameter warning.
# Edit only npm's fresh copy, after verifying every input. Keep the registry
# cache and lockfile integrity values intact.
DESKTOP_EDITS = {
    "server.js": (
        "1892483ecf5b81df4215cfbff811b7b05fbc712575facfd2b0d723320775c6e3",
        b'import { zodToJsonSchema } from "zod-to-json-schema";',
        b'import { zodToJsonSchema } from "./desktop-schema.mjs";', 1),
    "tools/schemas.js": (
        "7d4c62e2099d757d8fba68011cfe25d3088426f56c0b77d5b8fa3edb4ec49c2c",
        b"z.record(z.", b"z.record(z.string(), z.", 3),
    "utils/unsupportedParams.js": (
        "e8953050c30c181bd414705bc778fe9a60bce4eaba812e6f6e2e31fc9895de51",
        b"function getObjectShape(schema) {",
        b'function getObjectShape(schema) {\n    if (schema?.type === "object") return schema.shape;', 1),
}


def adapt_desktop(root, entries):
    versions = {entry["version"] for key, entry in entries.items() if key.endswith("/zod")}
    if entries[DESKTOP]["version"] != "0.3.6" or versions != {"4.6.7"}:
        raise ValueError("Review Desktop Commander and Zod compatibility")
    dist = root / DESKTOP / "dist"
    pending = {}
    for name, (expected, before, after, count) in DESKTOP_EDITS.items():
        path = dist / name
        if path.resolve() != root.resolve() / DESKTOP / "dist" / name or path.stat().st_nlink != 1:
            raise ValueError("Indirect Desktop Commander source")
        data = path.read_bytes()
        if hashlib.sha256(data).hexdigest() != expected or data.count(before) != count:
            raise ValueError("Desktop Commander source changed")
        pending[path] = data.replace(before, after)
    with (dist / "desktop-schema.mjs").open("xb") as out:
        out.write((HERE / "desktop-schema.mjs").read_bytes())
    for path, data in pending.items():
        path.write_bytes(data)


def dependencies(root):
    # Reuse npm's content-addressed tarball cache, never a prior installation.
    # A matching version in package.json says nothing about the files beside it.
    root.mkdir(mode=0o700)
    lock_bytes = (HERE / "package-lock.json").read_bytes()
    lock = json.loads(lock_bytes)
    entries = lock["packages"]
    for key, entry in entries.items():
        if key and (not key.startswith("node_modules/") or set(key.split("/")) & {"", ".", ".."}
                    or not re.fullmatch(r"sha512-[A-Za-z0-9+/]{86}==", entry.get("integrity", ""))
                    or not entry.get("resolved", "").startswith("https://registry.npmjs.org/")):
            raise ValueError("Expected pinned public npm package")
    required = {key for key, entry in entries.items() if key and not entry.get("optional")}
    # These are optional to upstream desktop packages, but required on Bionic.
    required.update(("node_modules/@img/sharp-wasm32", "node_modules/@emnapi/runtime"))

    def incomplete():
        for key in sorted(required):
            try:
                package = json.loads((root / key / "package.json").read_text())
                if package["version"] != entries[key]["version"]:
                    return key
            except (OSError, ValueError, KeyError):
                return key

    shutil.copyfile(HERE / "package.json", root / "package.json")
    (root / "package-lock.json").write_bytes(lock_bytes)
    subprocess.run(["npm", "ci", "--ignore-scripts", "--no-fund", "--no-audit"], cwd=root, check=True)
    missing = incomplete()
    if missing:
        raise RuntimeError("Incomplete npm installation: " + missing)
    if DESKTOP in entries:
        adapt_desktop(root, entries)
    # Names, host architectures and npm's optional selections vary across builders.
    excluded = set()
    for key, entry in entries.items():
        for field, value in (("os", "android"), ("cpu", "arm64")):
            allowed = entry.get(field, [])
            if "!" + value in allowed or (any(not a.startswith("!") for a in allowed) and value not in allowed):
                excluded.add(key)
    return entries, excluded


def archive(assets, aliases):
    omit_maps = setting("OMIT_SOURCE_MAPS") == "1"
    runtime = HERE.parent / "runtime"
    with tempfile.TemporaryDirectory(dir=assets.parent) as work:
        root = Path(work) / "npm"
        entries, excluded = dependencies(root)
        path = Path(work) / "poco-runtime.zip"
        with zipfile.ZipFile(path, "w") as z:
            def write(name, data):
                # Stable timestamps allow reuse of an unchanged extracted runtime.
                z.writestr(zipfile.ZipInfo(name), data, compress_type=zipfile.ZIP_DEFLATED, compresslevel=6)
            write("libraries.json", json.dumps(aliases, sort_keys=True))
            for folder, dirs, files in os.walk(root / "node_modules"):
                base = Path(folder)
                rel = base.relative_to(root)
                dirs[:] = sorted(d for d in dirs if d != ".bin" and (rel / d).as_posix() not in excluded)
                if base.name == "node_modules":
                    # Ignore unrelated, stale installs. A scope contains package subdirectories.
                    dirs[:] = [d for d in dirs if d.startswith("@") or (rel / d).as_posix() in entries]
                elif base.parent.name == "node_modules" and base.name.startswith("@"):
                    dirs[:] = [d for d in dirs if (rel / d).as_posix() in entries]
                for name in sorted(files):
                    f = base / name
                    if f.is_symlink() or name == ".package-lock.json" or (omit_maps and f.suffix == ".map"):
                        continue
                    if name in (".npmrc", ".env", "device.json", "droidpilot.token"):
                        raise ValueError("Unexpected credential file in npm tree")
                    write((rel / name).as_posix(), f.read_bytes())
            for f in sorted(HERE.glob("*.cjs")):
                write(("compute/" if f.name == "compute.cjs" else "") + f.name, f.read_bytes())
            for name in ("poco-android.cjs", "poco-terminal.cjs", "commands.json", "legacy.cjs"):
                write(name, (runtime / name).read_bytes())
        digest = sha(path)
        path.replace(assets / path.name)
        (assets / "poco-runtime.sha256").write_text(digest)
    return digest


def prepare(out):
    native = setting("NATIVE_PAYLOAD")
    source = Path(native).resolve() if native else None
    if source == out:
        raise ValueError("Keep immutable native inputs separate from generated files")
    lib, assets = out / "libs" / ABI, out / "assets"
    lib.mkdir(parents=True, exist_ok=True)
    assets.mkdir(parents=True, exist_ok=True)
    for pattern in ("libpoco_*.so", "libnova_*.so"):
        for old in lib.glob(pattern):
            old.unlink()
    if source:
        aliases = reuse_native(source, lib)
    else:
        prefix = Path(os.environ["PREFIX"])
        node = prefix / "bin/node"
        meta = subprocess.check_output([node, "-p", "[process.platform,process.arch,process.versions.node].join(' ')"], text=True).strip()
        if not meta.startswith("android arm64 ") or tuple(map(int, meta.split()[-1].split("."))) < (24, 5, 0):
            raise SystemExit("Use an Android ARM64 build of Node >=24.5")
        rg = Path(setting("RIPGREP", prefix / "bin/rg"))
        if not rg.is_file() and not setting("RIPGREP"):
            print("No ripgrep supplied. RDC content search will be unavailable.", file=sys.stderr)
            rg = None
        aliases = collect_native(prefix, lib, rg)
    codex = setting("CODEX_ARCHIVE")
    if codex:
        stage_codex(Path(codex), lib)
    claude = setting("CLAUDE_ARCHIVE")
    if claude:
        stage_claude(Path(claude), lib, assets)
        if setting("BASH_PREFIX"):
            stage_bash(Path(setting("BASH_PREFIX")), lib, assets)
    display = assets / "secondary-display/scrcpy-server.jar"
    display.parent.mkdir(exist_ok=True)
    default = source / "assets/secondary-display/scrcpy-server.jar" if source else HERE.parent / "runtime/scrcpy-focus-server"
    server = Path(setting("SCRCPY_SERVER", default if default.is_file() else display))
    if not server.is_file() or sha(server) != DISPLAY_SHA256:
        raise ValueError("Supply the audited display server via POCO_SCRCPY_SERVER")
    if server.resolve() != display.resolve():
        shutil.copyfile(server, display)
    digest = archive(assets, aliases)
    for suffix in ("zip", "sha256"):
        (assets / f"nova-runtime.{suffix}").unlink(missing_ok=True)
    print("POCO ARM64 libraries", len(aliases) + 1, "archive", digest)


if __name__ == "__main__":
    prepare(Path(sys.argv[1]).resolve())
