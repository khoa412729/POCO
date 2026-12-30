# Native Claude in AI Connector 5.7

The Android ARM64 process uses the official Claude Code 2.1.357 Linux executable and the Termux glibc 2.44 compatibility runtime that passed the independent Android 16/targetSdk 34 probe. This is hosted online inference, not local inference. Android manages permissions; the existing Node/RDC process launches the CLI with a separate HOME, Android DNS and trust roots, and no guest requirement. No credential copying. The executable is downloaded from Anthropic and adapted locally for the owner's installation; it is not committed to Git. The Termux glibc package and libgcc provenance are pinned in `tools/prepare-native-claude.sh`. DNS interposition derives from MIT-licensed claude-code-termux-native; see `native/claude/LICENSE`. Glibc copyright is included in generated app assets. Claude Code's own terms apply.

Commands:

```sh
node "$POCO" claude --version
node "$POCO" claude auth status
node "$POCO" claude auth login
node "$POCO" claude -p "your task"
```

Use the existing authenticated Android capability transport (e.g. `node "$POCO" android core`) when an Android operation is needed. Login state is separate from Debian and Codex. The native updater is disabled because the official stock executable is not Android-compatible, and APK-installed code is read-only; upgrade via the signed AI Connector release.

An isolated 28 Dec probe verified official binary digest, glibc runtime, CLI version, initialization and unauthenticated account status; production login, model/tool operations and native Remote Control need live evidence. See [research handoff](https://github.com/khoa412729/POCO/issues/3#issuecomment-8136971366).


## 6.0.2 maintenance

Use node "$POCO" claude-workspace auth status for the Debian project profile.
The noninteractive workspace command runs in AI-Workspace/Repositories/POCO-main.
Use the existing poco-claude-remote service for Remote Control. Native Claude
keeps its own HOME and uses the APK shell for local Android tasks. No shared login.

The private offline build uses POCO_BASH_PREFIX pointing to the extracted
data/data/com.termux/files/usr tree from Termux main aarch64 packages bash
5.3.20, libandroid-support 29-1, libiconv 1.19.1, readline 8.3.6 and ncurses
6.6.20260307+really6.5.20250830-1. Verify against the package index before
extraction. The packager checks each ELF digest and includes license notices.
