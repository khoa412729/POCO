# Rebirth engineering record

## Current handoff

**1 January 2027 ICT · Maintenance.** [POCO Harness 6.0.3-poco/146](https://github.com/khoa412729/POCO/actions/runs/53099541769) from [321b40c](https://github.com/khoa412729/POCO/commit/321b40c3fcc6205978b0a6906b9fdbe0a81ec09b) replaced 145 in place. The signed and installed APK matched SHA-256 `6b67e5c46b73a2c895378066da419028a73472fae36a054a180398b2ccfc9627`. The build passed 228 JVM tests. The authenticated service reported 146 with all seven readiness checks ready.

[PR #117](https://github.com/khoa412729/POCO/pull/117) updates the embedded dependency tree. Offline staging checked the 28 tool inputs. Prebuilt UI assets need independent review. Both existing local Desktop Commander profiles were retargeted to the verified runtime. Direct SDK checks using each configured command returned 56 bytes and two lines for the hosts file. The standard client saw 25 tools and the UI-capable fixture saw 28 with local review enabled. Check both targets after a payload change. The mobile Claude round trip below belongs to 145. Keep the [operational plan](https://github.com/khoa412729/Fundamentals/blob/main/agent-harness/operational/POCO-PRE-UXUI.md#current-state) current and verify the actual installed digest before recovery.

## Build 145

**31 December 2026 ICT.** Operational maintenance. [POCO Harness 6.0.2-poco/145](https://github.com/khoa412729/POCO/actions/runs/52862001778) replaced build 144 in place. Source b56a277, 228 JVM tests passed, installed SHA-256 matched signed APK 8e8cb5b2f675d63f6320c1aed8a8cea124d251a11b92e4741a59207dc754f913. Debian returned to the managed display. The seven readiness parts were ready.

Native Claude ran Bash and counted the nine-byte test fixture. Both Claude and Codex used Local MCP to confirm 56 bytes and two lines for the hosts file after correcting obsolete runtime paths. Check those paths after runtime updates. Debian Remote Control stayed connected. The mobile Claude app returned RC145, the expected AI-Workspace/Repositories/POCO-main path and b56a277 at test time. This identifies the tested checkout, not a requirement to roll back later changes. See the [current operational plan](https://github.com/khoa412729/Fundamentals/blob/main/agent-harness/operational/POCO-PRE-UXUI.md#current-state).

## Historical handoffs through build 144

**Owner decision — 28 December 2026 (ICT): CLOSED for active development; OPERATIONAL / MAINTENANCE.** The owner approved the final rename to POCO Harness and scoped UX/UI consolidation. **POCO Harness 6.0.1-poco/144 supersedes the digest-verified 6.0.0-poco/143 release.** [PR #105](https://github.com/khoa412729/POCO/pull/105) contains the accepted build 144 source. The prior installed release was AI Connector 5.7.0-poco/142. Use the existing system for real tasks and repair demonstrated failures on demand; no new development phase is queued.

**31 December 2026, 01:12 ICT — operational Claude check:** After the planned weekly reset, RDC read-only core confirmed 6.0.1-poco/144, all seven readiness parts ready and listener RUNNING. Native `claude auth status` returned `loggedIn=false` (only boolean retained). No inference or tool turn attempted; login is required before any further test. No reinstall, account change, quota purchase, retry or new development; reset availability itself was not verified.

**31 December 2026, 05:56–05:57 ICT — native Claude operational smoke test:** Owner completed OAuth again, `auth status` returned `loggedIn=true`. Minimal no-tools print produced exactly `POCO_NATIVE_CLAUDE_OK`, exit 0, runtime 4.92 s. One follow-up restricted read-only Bash attempt (`node "$POCO" android core`) emitted a real tool-use event but failed before command execution: `No suitable shell found` (POSIX shell environment/SHELL). Claude reported zero permission denials. Model inference verified; Android tool execution NOT verified. No retries, changes to permissions, reinstall or new development. No credential or token retained in this evidence.

**6.0 release evidence (28 December, build 143; historical):** [PR #100](https://github.com/khoa412729/POCO/pull/100), merged [804c929](https://github.com/khoa412729/POCO/commit/804c92972609afad55d92f6b404087cb1db82e5b); built from 6f5a061, identical Git tree. 228/228 Android JVM tests, 4/4 native launcher tests, 24/24 packaged libpoco payload digest comparisons, build and sign PASS. Signed APK SHA-256 `64dd87daf0707526bd923b049a878bccd2c94209b554b2b0975be04f5ef47222`. Android initially rejected unattended installation, so the standard PackageInstaller confirmation was opened. The owner then confirmed installation; at 16:09 ICT the device session reported version 6.0.0-poco/code 143, installed APK checksum equal to the signed artifact, RDC, ADB, Debian, Android shell and control permissions ready. The real user-path review independently verified build 143 and installed base APK SHA-256 against the signed digest; after closing the test display all seven readiness parts were ready (screen locked, ADB ready), listener RUNNING, no open app sessions or active jobs. Actual user-path acceptance on the phone's isolated 1268×2756/520 display: opened and visually examined all four tabs; both native CLI auth check buttons refreshed success, Codex guidance sheet opened, the Debian filter excluded ADB work, a named harmless Debian job was stopped via its own sheet (runtime stopped / TERM), and another completed job showed matching history, output and exit code 0. Settings displayed 6.0 and existing permission/scope labels; the old shared folder name is intentional. The busy-work card is tall, and dynamic list updates can make semantic taps stale. No destructive disconnect, permission change, TalkBack/large-text, recovery under connectivity loss or model inference turn was tested. No reinstall, rebirth push or new release is required; previous Codex model/tool evidence remains historical and Claude inference was quota-limited. See [UX/UI audit](audits/2026-12-28-POCO-UXUI-Audit.md#8-kết-quả-triển-khai-60) and [operational plan](https://github.com/khoa412729/Fundamentals/blob/main/agent-harness/operational/POCO-PRE-UXUI.md#current-state).

The previous release was AI Connector **5.7.0-poco/142**, from [56370f3](https://github.com/khoa412729/POCO/commit/56370f3a29846745c2cae1e69f66f29a141b5aab) ([#98](https://github.com/khoa412729/POCO/pull/98)), installed in place on 28 December 2026 at approximately 10:20 ICT. The local build commit 0eb59f4 and merged commit share the exact tree. Android regression 225/225, launcher 4/4 and all 12 native Claude/Codex library digest checks passed; build, signing and alignment passed. The signed and installed APK SHA-256 is `39a24753bf35815e67ecd5c433e0660533fe732b5e2d579d82f4fd8f2aec3f7a`. After Wi-Fi/ADB recovery, the install replaced the package but its first post-install digest read failed during reconnection; independent Android shell digest and a fresh `verify` run confirmed the same APK without reinstalling. Authenticated core reports build 142, listener package_update, readiness all ready, foreground service ready, primary display unchanged, terminal handoff not needed. Native Claude Code 2.1.357 is packaged/prepared and `--version`, `--init-only` and `auth status` work; official Claude.ai OAuth completed successfully at 10:26 ICT (Pro subscription, loggedIn=true). The first no-tools print request reached Claude and returned weekly usage limit (reset 31 December 01:00 ICT), so inference/tool execution and native Remote Control remain unverified; a single minimal turn and a read-only Android core tool test remain useful when Claude is next used after reset, but are not outstanding development work. No account secrets are recorded. Native Codex 0.180.0 is packaged/prepared, CLI version and ChatGPT login status PASS; the prior 5.6 App Server model/tool turn is historical evidence, not a new 5.7 turn. Debian remains available. This is native execution with hosted inference, not offline local intelligence. The direct release script was used; `rebirth` still points to 5.6 ([ffa35c8](https://github.com/khoa412729/POCO/commit/ffa35c8ae7f0ebd0aba5f8718b5fbe4ce376ba9e)) and no new GitHub Actions release has run. Do not redeploy merely to regenerate a receipt. See [native Claude](native-claude.md), [native Codex](native-codex.md), [prior 5.6 handoff](https://github.com/khoa412729/POCO/blob/2560de962b68cb4cba5452ce2f84d33776730473/docs/rebirth.md#current-handoff), the [Master Plan](https://github.com/khoa412729/Fundamentals/blob/main/agent-harness/operational/POCO-PRE-UXUI.md#current-state) and [handoff archive](archive/rebirth-handoffs.md).

Since 5.3.3 every command from Android into Debian goes through a [job](../embedded/README.md#jobs-that-outlive-a-connection), so its caller connects again after a drop and still gets all the output and the true exit code ([PR #62](https://github.com/khoa412729/POCO/pull/62)).

Two ways in were added on 24 December, both in Debian and without a new app version: [Claude Remote Control](../embedded/README.md#claude-remote-control) as a service, and the [POCO rescue](https://github.com/khoa412729/POCO/actions/workflows/poco-rescue.yml) button. Desktop Commander stays, as the way in that survives a stopped Debian. The deployed runtime has the new `poco_connect.py`. Evidence: [phase 3 result](audits/2026-12-24-POCO-Phase-3-Remote-Access-Survey.md#result).

Phase 4 is done. Debian notes at its start which jobs a stop cut off, and runs again only those whose sender allowed it. A 45-minute command from Android went through a real change to mobile data and back with nothing missing. Evidence: [phase 4 result](audits/2026-12-24-POCO-Phase-4-Persistent-Execution-Survey.md#result).

**Release history**

The release step on main checks the signer against one stored digest ([release stages](poco-continuous-release.md#existing-debian-builder)) and no longer reads the NOVA 5.2.7 APK, which was deleted on 24 December at the owner's word. 4930e30 and older commits still ask for that file, so their workflow cannot be run again. The 5.5.0 release was the first to use the new step.

**What 5.5.2 changed**
- An idle Debian takes about 40% of one core on Android's side instead of 65–70%. Inside the guest its first processor spins 34% of the time instead of 65% ([why, and what remains](../embedded/README.md#guest-system-settings)). Both were read within ten minutes of the install; there is no overnight figure yet.
- The app keeps one login to Debian. The guest had logged 61 logins in the ten minutes before the install, and none from the app between 15:10 and 15:12.
- The notification's button reads "Ngắt và tắt Debian". The screens after a disconnect are covered by tests only, because a try would stop Debian.
- Wireless debugging also comes back after a move between access points of one network. A real move has not been tried. Android's own record of who wrote the setting tells its off from the owner's.

Phase 3 is done: on 24 December the owner's own use from the Claude app with Desktop Commander switched off, a Debian restart and a Wi-Fi change all worked. The new pages of 5.4 and 5.5 can be reviewed in normal use; the 28 December UX/UI proposal was implemented in the scoped 6.0 release described above. Earlier decisions: on 24 December the owner settled the runner's name (it stays), the old APKs and the research models ([items C to F](audits/2026-12-24-POCO-Phase-1-C-to-F.md)). On 25 December the owner had the models and the leftovers from before AI Connector removed; 5.5.2 also cleared two dead entries from its notification settings. The owner directed on 21 December that an issue that has not recurred for a while moves to monitoring instead of further fixing.

**Monitor** (reopen if it recurs)
1. Connections between Android and Debian drop when the phone changes its network ([guest guide](../embedded/README.md#guest-system-settings)). Since 08d3a24 this no longer stops Debian. Since 5.3.3 it no longer loses a command either. The drops of 20 December left no trace of a network change in the guest's journal.
2. VM stops without the guest's shutdown sequence: on 20 December after a dropped WebSocket, and at the phone restart on 21 December. ext4 mounted without recovery after the restart. Watch for e2fsck or ext4 recovery at a guest boot. The stop at 01:25 on 24 December came from Terminal's own icon, 5 s after a start.
3. On 20 December the guest froze and lost its network after an app update, and the runner was lost after the install. Neither recurred with the 08d3a24, a7b5e7c and 0e07350 installs.
4. Android ended AI Connector for low memory on 21 and 22 December, and Debian with it, both times with a local model loaded. The models were removed on 25 December.
5. Terminal's 30 s wait for ttyd is covered by offline tests only. After the phone restart Terminal found ttyd in 15.8 s with a load average of 43. A timeout shows as `terminal_service_timeout` in `computing status`.

**Known limitations**
- Terminal's own icon stops Debian, because Android 16 recreates its window on the main display ([guest guide](../embedded/README.md#guest-system-settings)).
- Without Wi-Fi Android has no Wireless debugging, so a session in Debian cannot control Android.
- A Xiaomi system app opened on the background display can still put an advertisement on the owner's main screen. Themes did on 22 December. The advertisement belongs to `com.miui.msa.global`, so closing the app does not remove it.
- Android binds the IME to the top-focused display, which is the owner's. On POCO's own displays use Accessibility `set_text` or the SDK's `text_ascii`, both verified on 19 December. A native `commit_input` there would take the owner's keyboard focus.
- A `VirtualSession` test display with the default size (720x1280 at 240 dpi) can cut off the Calculator's second tab, so that its label cannot be read. With the scientific keys open it was there on 26 December. If it is missing, use the phone's own size: `app_session.py open com.miui.calculator 1268x2756/520`. POCO's own display (2756x1268 at 520 dpi), which plans use, is not affected.

Use [Debian](../embedded/README.md) and [continuous release](poco-continuous-release.md) for current operations. The Termux builder, source locations, acceptance scripts and test counts below describe the earlier installation.

## Historical acceptance — 16 December 2026

POCO acceptance on 16 December 2026, local device time. The [consolidation brief](audits/2026-12-16-Audit-VIII-Consolidation-Rebirth.md) defines the original findings. This document records the implementation and its verification.

## What runs where

| Component | Source and responsibility |
| --- | --- |
| Android | [app](../app) contains the console, server, Android accessibility integration, embedded ADB and Binder shell, native jobs, installing a package file, file bridge and bundled Latin OCR. The package remains `com.mobilemcp.pro`. |
| Transport | [commands.json](../runtime/commands.json) supplies all 31 public client names to Python and Node. [poco-android.cjs](../runtime/poco-android.cjs) owns authenticated requests, correlation, deadlines and the persistent session. [legacy.cjs](../runtime/legacy.cjs) adapts historical UI calls using current observations and actions. The [client path](../client/) points to the same implementation. |
| Execution | [unified_runtime.py](../runtime/unified_runtime.py) executes typed plans, serves virtual sessions and exposes discovery. [agent_gateway.py](../runtime/agent_gateway.py) retains schemas and dispatch. [adaptive_task.py](../runtime/adaptive_task.py) journals conditional progress. [adaptive_navigation.py](../runtime/adaptive_navigation.py) and [graph_runner.py](../runtime/graph_runner.py) own tab and Settings routes. The native job engine keeps its own execution. |
| Perception and input | Android ML Kit, Termux Tesseract, pixel and template matching, semantic actions, gesture input, physical and virtual backends remain selectable. The model runs externally in Termux. |
| Local deployment | The configured POCO runtime remains at `~/AI-Workspace/Runtime/POCO-Agent`. The original working tree `DroidPilot-Nova-5.1.1-separation` was removed on 25 December; its source and history are [kept packed](audits/2026-12-24-POCO-Phase-1-C-to-F.md#25-december-leftovers-from-before-ai-connector). Use this Git branch for new native builds. |

## Build on POCO

The source import at `0fd6b38` combines the native history through `64bf0018cd9e936a01b1fa6dc6d4041f15526ae1`, the working 5.1.45 release edits and a filtered snapshot of the external runtime. See [LINEAGE.txt](../LINEAGE.txt). Native changes for 5.1.46 are in `648a92b`. The clean device build used `a0b4392`. Later changes in this branch affect the companion runtime, tests and documentation.

Set up the SDK as described in [README](../README.md). These commands use the existing Termux environment. On a new machine omit `--offline` until Gradle dependencies are cached. The ADB preparation script fetches missing inputs from JitPack and Maven Central and checks their hashes.

```sh
export GRADLE_USER_HOME="$HOME/AI-Workspace/Environments/gradle-home"
bash tools/prepare-adb.sh
bash gradlew --offline -Pandroid.aapt2FromMavenOverride="$PREFIX/bin/aapt2" \
  :app:testDebugUnitTest :app:assembleRelease
```

The release APK is at `app/build/outputs/apk/release/app-release-unsigned.apk`. Sign with the existing local Android signing identity for an in-place update. Check the certificate before using `bash deploy-background.sh /absolute/path/to/signed.apk` on the configured POCO. The script uses paired ADB and waits for the package receiver, authenticated device query and version match. `bash deploy-background.sh --check` only checks the existing installation. No launcher activity is needed for startup.

| Artifact | SHA-256 |
| --- | --- |
| Original signed 5.1.45, code 105 | `a1ff5d81a79de1d502b6a528a173d87f57b5e6005fc0aed02a174a6c2cab99f0` |
| Clean unsigned 5.1.46, code 106 | `ceb6847706ea845d9c20662bf29b458ad5d25908488ac40fd5c4b9fe5122cb43` |
| Signed 5.1.46 installed on POCO | `5583fe4256683ca34ce4baed3e7c7b7eacdab6763b1e42974da261fc13dcb62a` |

A fresh Git clone plus the local SDK, Gradle cache and six verified ADB dependencies completed all 72 Gradle tasks in 1 min 50 s. All 35 Android unit tests passed, release lint completed and R8 produced the APK. The Termux resource tool emitted package-ID diagnostics during processing. The build succeeded and the installed app rendered on both virtual backends. An intermediate build differed in two license assets, DEX and its baseline profile. The final installed artifact came directly from the clean clone, includes both notices and matches the installed base APK. This demonstrates a functional rebuild. Bit-for-bit reproducibility across builds remains unestablished.

The private recovery directory on POCO holds the pre-update APK, a bundle of 11 native commits, the original release diff, the unsigned baseline and a signed 5.1.45 fallback rebuilt at code 106 to permit replacement without downgrading the version code. Both signed builds passed signer continuity checks. The fallback has not been installed. Recovery also holds a manifest and copies of replaced runtime files. Preserve the current private state when restoring code. Do not overwrite token, signing identity, file store, journals, profiles or checkpoint key with checkout contents.

### Native helpers

- The repository includes the tested ARM64 PTY helper and [C source](../native/terminal/pty-host.c). Run `bash native/terminal/build.sh` with Termux clang to rebuild for the current device. With `ANDROID_NDK_HOME` set on a host, the script targets four ABIs. Use `-PuniversalApk=true` for the wider library set. Check `terminal.pty_abis` and `pty_host_present` on the target. Only ARM64 was executed here.
- [build-helpers.sh](../tools/build-helpers.sh) uses Termux clang, X11 headers and libraries, Java and Android D8 to build the local video helper, X11 frame reader and template matcher. All three were rebuilt in isolation. The embedded display test also passed with the rebuilt helpers.
- The existing focus-aware scrcpy server was reused for device acceptance. [focus-server.sh](../tools/focus-server.sh) pins upstream revision `3d624f8bab1295f3e8afc104296024128f62189a` and applies the [focus patch](../runtime/scrcpy-focus.patch). This separate upstream SDK build has not been verified here.
- Termux OCR uses Tesseract with `eng.traineddata` and `vie.traineddata` under `runtime/native-tessdata/`. The historical llama.cpp experiment has been retired; no local LLM backend is configured by this runtime.

## Acceptance on the device

The installed Android build, the live companion at `29e1f33` and the local loopback service were used. All 63 implementation, test and supporting files other than the ACC metadata file matched the branch byte for byte. The device keeps its existing endpoint and authentication descriptions and two additional vision metadata fields. The runtime sync held the existing workflow lock and replaced only the selected source files and metadata, with the original versions kept privately.

| Audit VIII | Result and verification |
| --- | --- |
| N01, N02 | The local ACC health request authenticated on protocol 2, observed 5.1.46 and completed in 357 ms. Repeating the same request ID returned the stored receipt in a temporary SQLite database. The routing test covered all 37 names. Live calls included find, click, focus, set, append, screenshot and a native job. Self-conversation routing used synthetic inputs only. |
| N03 | With raw completion, the arithmetic prompt returned EOS and the wrapper reported `NO_OUTPUT`. With automatic GGUF template selection the same model returned “2 + 3 is equal to 5.” and answered the France question with “The capital of France is Paris.” Both contained the right answer, both missed the requested short format. The third prompt returned “The sky is usually a beautiful sight.” The receipts kept `outcome_verified=false`. Tests also cover prompt echo and truncated UTF-8. |
| N04, N15 | One persistent connection covered eight read operations in 80 ms after handshake. Eight fresh CLI processes took 2,919 ms. A 131,083-byte push and pull took 1,046 ms with reusable sessions and 5,418 ms with separate processes. Transfer timing includes session setup. The files matched by SHA-256 and byte comparison and were removed. These are single paired observations on this device. |
| N05, N06, N13 | The installed base APK matched the signed clean build. No DroidPilot focus entry was observed during replacement. A real interactive PTY reported a TTY and `24 80` through the embedded shell. |
| N07, N08, N09 | Discovery reported 70 native operations, 34 typed operations, 37 aliases and separate transport, semantic, visual and edit readiness. All four were available in the final run. Job history reads the application job engine directly. Locked, unbound and capture-unavailable combinations were exercised in isolated tests. The service was left enabled on the device. |
| N10, N12 | A generated file was located, read and checked by digest across two processes. A second test deliberately exited the worker after the first durable commit. Only the pending read and verify steps ran on recovery. Another test forced a pause before the first adaptive step and resumed the real predicate in a fresh process. It finished with `OBSERVATION_ONLY` and `goal_verified=false`. An interrupted child with uncertain side effects and a tampered dependency were tested offline. |
| N11 | Both paired ADB and embedded Binder navigated the four screens on secondary displays. A two-step job observed the initial state, pressed the lab button and observed the expected change. Its ID and final state were read back from both detail and list routes. The editor returned `Kiểm thử tiếng Việt 123` exactly and was cleared. ML Kit and Tesseract in three language modes recognized the lab header. Mixed-language OCR added a stray bracket beside the cursor. |
| N11, N12 | A separate console run filtered for the real job ID and checked the visible detail dialog for its observed postcondition. It filtered for the uploaded lab screenshot, verified the displayed checksum against the source image and read the expected text from the OCR dialog. The temporary image was deleted. The physical foreground was unchanged and only display 0 remained. |
| N14 | Upstream attribution, bundled notices, pinned build inputs and helper sources are in the tree. The unused local Shizuku Maven cache was excluded. Embedded Binder remains in use. A complete transitive licensing and redistribution review remains open. |

The independent transfer regression also checked a missing job, duplicate chunk, resumed transfer, duplicate finish, cleanup and rejection of a stale receipt. A read-only automatic session reused the physical connection for four status calls without changing the foreground. A separate fallback check used an unavailable test ADB serial while keeping the real device paired. The automatic selector chose the embedded backend. An actual loss of pairing was not induced.

## Repeat the checks

Run the offline tests in [README](../README.md) from the repository root. The clean POCO checkout passed 9 Python and 8 Node tests in addition to the Android suite. These include synthetic states, local WebSocket fixtures, encrypted checkpoint tests and a static comparison with the Kotlin router. They do not establish live app behavior on their own.

On the configured device, use a private temporary folder for the lab images. The commands below create a temporary file in Downloads, temporary private bridge files and real job receipts. Keep Python assertions enabled. The UI tests create and close their own secondary display. POCO Harness must not be the app on the phone's main screen: with it open there, even behind the lock screen, the tests stop with `Target active on physical display`. Go to the launcher first; the phone may then be locked.

```sh
cd "$HOME/AI-Workspace/Runtime/POCO-Agent"
python tests/device_receipts.py
serial=$(adb get-serialno)
screens=$(mktemp -d)
POCO_SCREEN_DIR="$screens" python -u tests/device_ui.py "$serial" | tee "$screens/ui.log"
python tests/device_console.py "$serial" "$screens/lab.jpg" "$(awk '/job verified/{print $3}' "$screens/ui.log")"
python tests/device_ui.py "$serial" --embedded
python tests/device_geometry.py "$serial" 900 1440
```

The test output includes local run identifiers. Keep those logs out of Git. For the transfer regression, run `node client/receipt-test.cjs` from the repository root on POCO with its existing deployment configured.

## Remaining boundaries

The tests cover representative workflows. There was no real message send, cloud ACC registration, unrelated application installation, change of permissions, live service unbinding or locked-device restart. Existing historical journals have mixed provenance. New checkpoints carry source and parent links where applicable. A dispatched action still needs independent observation before a user goal can be claimed. The complete set of engines has not been shown equivalent, so the specialized routes remain available.
