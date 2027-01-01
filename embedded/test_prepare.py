"""Build input checks. No Android device or network needed."""
import hashlib
import json
import os
import tempfile
import unittest
from unittest.mock import patch
import zipfile
from pathlib import Path

from embedded import prepare


class Packaging(unittest.TestCase):
    def test_bionic_wasm_packages_are_required_even_on_a_linux_builder(self):
        # npm can prune Sharp's optional FreeBSD and WebContainers branches
        # before extracting their transitive WebAssembly dependencies.
        manifest = json.loads((prepare.HERE / "package.json").read_text())
        entries = json.loads((prepare.HERE / "package-lock.json").read_text())["packages"]
        self.assertEqual(manifest["dependencies"], entries[""]["dependencies"])
        for name in ("@img/sharp-wasm32", "@emnapi/runtime"):
            with self.subTest(package=name):
                entry = entries["node_modules/" + name]
                self.assertEqual(manifest["dependencies"][name], entry["version"])
                self.assertFalse(entry.get("optional"))

    def test_desktop_overrides_preserve_archiver_and_commonjs(self):
        manifest = json.loads((prepare.HERE / "package.json").read_text())
        packages = json.loads((prepare.HERE / "package-lock.json").read_text())["packages"]
        desktop = "@wonderwhy-er/desktop-commander"
        version = manifest["dependencies"][desktop]
        scope = manifest["overrides"][desktop + "@" + version]
        excel = packages["node_modules/exceljs"]["version"]
        self.assertEqual(scope, {"glob@^14.0.6": "15.0.21", "node-forge": "1.7.0", "zod": "4.6.7",
                                 "exceljs@" + excel: {"unzipper": "0.12.5", "uuid": "11.1.1"}})
        for name, expected in (("node-forge", "1.7.0"), ("uuid", "11.1.1"), ("unzipper", "0.12.5"), ("zod", "4.6.7")):
            versions = {entry["version"] for key, entry in packages.items() if key.endswith("/" + name)}
            self.assertEqual(versions, {expected}, name)
        # Broad overrides also reach archiver-utils, which expects glob's old callable API.
        globs = {key: entry["version"] for key, entry in packages.items() if key.endswith("/glob")}
        self.assertEqual(globs.pop("node_modules/" + desktop + "/node_modules/glob"), "15.0.21")
        self.assertEqual(set(globs.values()), {"7.2.3"})

    def test_desktop_patch_checks_all_inputs_before_editing(self):
        entries = {prepare.DESKTOP: {"version": "0.3.6"}, "node_modules/zod": {"version": "4.6.7"}}
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            dist = root / prepare.DESKTOP / "dist"
            edits = {}
            sources = {}
            for name, (_, before, after, count) in prepare.DESKTOP_EDITS.items():
                path = dist / name
                path.parent.mkdir(parents=True, exist_ok=True)
                sources[path] = data = (before + b"\n") * count
                path.write_bytes(data)
                edits[name] = (hashlib.sha256(data).hexdigest(), before, after, count)
            with patch.object(prepare, "DESKTOP_EDITS", edits):
                with self.assertRaisesRegex(ValueError, "compatibility"):
                    prepare.adapt_desktop(root, {**entries, "node_modules/zod": {"version": "3.25.76"}})
                last = next(reversed(sources))
                last.write_bytes(sources[last] + b"changed")
                with self.assertRaisesRegex(ValueError, "source changed"):
                    prepare.adapt_desktop(root, entries)
                last.write_bytes(sources[last])
                self.assertEqual({p: p.read_bytes() for p in sources}, sources)
                self.assertFalse((dist / "desktop-schema.mjs").exists())
                prepare.adapt_desktop(root, entries)
                for name, (_, _, after, count) in edits.items():
                    self.assertEqual((dist / name).read_bytes().count(after), count)
                self.assertEqual((dist / "desktop-schema.mjs").read_bytes(),
                                 (prepare.HERE / "desktop-schema.mjs").read_bytes())
                with self.assertRaisesRegex(ValueError, "source changed"):
                    prepare.adapt_desktop(root, entries)

    def test_archive_uses_fresh_locked_staging_even_for_same_version(self):
        with tempfile.TemporaryDirectory() as tmp:
            home = Path(tmp)
            source = home / "embedded"
            source.mkdir()
            assets = home / "assets"
            assets.mkdir()
            runtime = home / "runtime"
            runtime.mkdir()
            for filename in ("poco-android.cjs", "poco-terminal.cjs", "commands.json", "legacy.cjs"):
                (runtime / filename).write_text("{}")
            names = ["node_modules/test", "node_modules/@img/sharp-wasm32", "node_modules/@emnapi/runtime"]
            entry = dict(version="1.0.0", integrity="sha512-" + "A" * 86 + "==",
                         resolved="https://registry.npmjs.org/test/-/test.tgz")
            lock = source / "package-lock.json"
            lock.write_text(json.dumps({"packages": {name: entry for name in names}}))
            (source / "package.json").write_text("{}")

            def populate(root, body):
                for name in names:
                    folder = root / name
                    folder.mkdir(parents=True)
                    (folder / "package.json").write_text(json.dumps({"version": "1.0.0"}))
                    (folder / "index.js").write_text(body)

            old = home / "npm"
            populate(old, "stale")
            (old / ".npmrc").write_text("fixture")
            folders = []

            def install(cmd, *, cwd, check):
                self.assertTrue(check)
                self.assertEqual(cmd[:3], ["npm", "ci", "--ignore-scripts"])
                self.assertEqual((cwd / lock.name).read_bytes(), lock.read_bytes())
                self.assertEqual({p.name for p in cwd.iterdir()}, {"package.json", lock.name})
                folders.append(cwd)
                populate(cwd, "clean")

            with patch.object(prepare, "HERE", source), patch.object(prepare.subprocess, "run", install):
                first = prepare.archive(assets, {})
                self.assertEqual(first, prepare.archive(assets, {}))
                self.assertEqual(len(set(folders)), 2)
                self.assertTrue(all(not p.exists() for p in folders))
                self.assertEqual((old / names[0] / "index.js").read_text(), "stale")
                with zipfile.ZipFile(assets / "poco-runtime.zip") as z:
                    self.assertEqual(z.read(names[0] + "/index.js"), b"clean")
                for bad in (dict(entry, integrity="invalid"), dict(entry, resolved="https://example.invalid/test.tgz")):
                    lock.write_text(json.dumps({"packages": {names[0]: bad}}))
                    with self.assertRaisesRegex(ValueError, "pinned"):
                        prepare.archive(assets, {})
                lock.write_text(json.dumps({"packages": {"node_modules/../other": entry}}))
                with self.assertRaisesRegex(ValueError, "pinned"):
                    prepare.archive(assets, {})
                self.assertEqual(len(folders), 2)
                self.assertEqual(first, prepare.sha(assets / "poco-runtime.zip"))

    def test_verified_input_is_renamed_without_modifying_its_bytes(self):
        with tempfile.TemporaryDirectory() as tmp:
            src = Path(tmp)
            inputs = src / 'libs' / prepare.ABI
            inputs.mkdir(parents=True)
            (src / 'assets').mkdir()
            dest = src / 'output'
            dest.mkdir()
            with zipfile.ZipFile(src / 'assets/nova-runtime.zip', 'w') as z:
                z.writestr('libraries.json', json.dumps({'rg': 'libnova_rg.so'}))
            manifest = {}
            for name in ['libnova_node.so', 'libnova_rg.so']:
                data = b'\x7fELF\x02\x01' + b'\0' * 12 + b'\xb7\x00' + name.encode()
                (inputs / name).write_bytes(data)
                manifest[name] = hashlib.sha256(data).hexdigest()
            (src / 'native-provenance.json').write_text(json.dumps(dict(native_files=manifest)))
            self.assertEqual(prepare.reuse_native(src, dest), {'rg': 'libpoco_rg.so'})
            for f in dest.iterdir():
                self.assertEqual(prepare.sha(f), manifest[f.name.replace('poco', 'nova')])
                f.unlink()
            (inputs / 'libnova_node.so').write_bytes(data)
            with self.assertRaisesRegex(ValueError, 'digest mismatch'):
                prepare.reuse_native(src, dest)
            (inputs / 'libnova_node.so').write_bytes(b'x86')
            with self.assertRaisesRegex(ValueError, 'ARM64'):
                prepare.reuse_native(src, dest)

    def test_release_requires_native_provenance_and_independent_staging(self):
        with tempfile.TemporaryDirectory() as tmp, patch.dict(os.environ, POCO_RELEASE_BUILD="1"):
            src = Path(tmp)
            lib, dest = src / "libs" / prepare.ABI, src / "stage"
            lib.mkdir(parents=True)
            dest.mkdir()
            (src / "libraries.json").write_text("{}")
            binary = lib / "libpoco_node.so"
            binary.write_bytes(b"\x7fELF\x02\x01" + b"\0" * 12 + b"\xb7\x00fixture")
            evidence = src / "native-provenance.json"
            valid = dict(upstream_commit="463d49939b992e4ea5acd12e636c4053fb8b3377",
                         artifact_sha256="18644a76af0efb7781ed65aa18da7073f6871539cf34b81e3ab356db85f49e16",
                         native_files={binary.name: prepare.sha(binary)})
            for field in [None, "artifact_sha256", "upstream_commit"]:
                if field:
                    evidence.write_text(json.dumps({**valid, field: "other"}))
                with self.assertRaisesRegex(ValueError, "provenance"):
                    prepare.reuse_native(src, dest)
            evidence.write_text(json.dumps(valid))
            prepare.reuse_native(src, dest)
            (dest / binary.name).write_bytes(b"changed in build")
            self.assertEqual(prepare.sha(binary), valid["native_files"][binary.name])

    def test_debian_and_android_use_the_same_wire_library(self):
        def load(folder):
            return json.loads((folder / 'package-lock.json').read_text())['packages']
        android = load(prepare.HERE)
        guest = load(prepare.HERE.parent / 'runtime')
        self.assertEqual(android['node_modules/ws']['integrity'], guest['node_modules/ws']['integrity'])
        for name in ('ws', 'ssh2', '@wonderwhy-er/desktop-commander'):
            self.assertEqual(android['']['dependencies'][name], android['node_modules/' + name]['version'])
        with tempfile.TemporaryDirectory() as tmp, patch.object(prepare.subprocess, "run") as install:
            with self.assertRaisesRegex(RuntimeError, "Incomplete npm installation"):
                prepare.dependencies(Path(tmp) / "npm")
            install.assert_called_once()
