# Rebirth engineering record

## Current handoff — 21 December 2026

POCO runs 5.2.11-poco/130 from [08d3a24](https://github.com/khoa412729/POCO/commit/08d3a24c44b3), installed by [50709402765](https://github.com/khoa412729/POCO/actions/runs/50709402765) at 08:54:38. Times in this section are ICT (UTC+7).

| Source | Actions | Evidence |
| --- | --- | --- |
| 08d3a24 | [50709402765](https://github.com/khoa412729/POCO/actions/runs/50709402765) | Replaced, SHA-256 `40cf159d…9b5b0ec7`, 114 tests, `POCO_TERMINAL_HANDOFF=returned`, `POCO_PRIMARY_SAMPLE=unchanged`. Receipt, signed artifact and installed APK agree. Debian kept boot `d0b4d98f` through the install |

- **08d3a24** ([PR #16](https://github.com/khoa412729/POCO/pull/16)):
  - Keeps Debian running when ttyd's WebSocket drops. This caused the stops at 22:50:38, 22:58:39 and 23:00:16 on 20 December; see [Terminal's connection to ttyd](../embedded/README.md#guest-system-settings).
  - Counts a VM only for a crosvm `run` process. Android 16 names the VM `crosvm_debian`, and the `crosvm` that POCO matched was a virtiofs helper. An orphaned helper had held POCO at `vm_stopping` after the 23:00:16 stop.
- **Guest checks:**
  - The guest system from PR #16 was installed at 08:41 from its branch head fbf7cac.
  - Clock and journal: the guest shut down at 23:50 on 20 December and started the next morning at the last synchronized minute, 23:50. The previous boot's journal was kept, and NTP synchronized.
  - ADB after a guest restart: guest poweroff at 08:41:33, POCO reopened Terminal at 08:41:42, and `poco-adb-connect` connected the paired device.
  - `systemctl restart ttyd` at 08:42:31: Terminal reconnected in about 0.15 s, on the same boot, and Android logged no Terminal finish.
  - After the install, POCO's `computing status` read `vm_running`, RDC `connected`, the relay `running` and the ADB endpoint synchronized.
- **Companion:** synced at 08:58:55 after comparing blobs. It took `surface_display.py` from [PR #14](https://github.com/khoa412729/POCO/pull/14) and two tests added on 19 December. All 70 tracked runtime files now match 08d3a24. `test_guest_restore` and `test_vm_startup_sync` read the Kotlin sources, so they pass only in a checkout.
- **Phone restart** (the owner, about 09:05):
  - POCO restarted the PeerBridge relay at 09:06:43 and opened Terminal in the background. It found Terminal's service 15.8 s later and read `vm_running`, with the ADB endpoint synchronized.
  - The new guest boot started at the last synchronized minute and kept the previous boot's journal. NTP synchronized, `poco-adb-connect` connected the paired device, the runner was active and no unit failed.
  - The previous boot's journal ends at 09:04:43 with no shutdown sequence. ext4 mounted without recovery.
- **PeerBridge after the restart** (on Zenny):
  - `where` answered at 09:08:27. `put` at 09:08:36 timed out in the SSH banner exchange.
  - The restart had moved the tap subnet, and the relay had cached the phone's own tap address, so it connected to itself; see [PeerBridge relay](../embedded/README.md#peerbridge-relay).
  - The fixed relay, now tracked as `embedded/peerbridge-relay/relay.cjs` (SHA-256 `2dda9019…`), was copied to the app's home at 09:10:50. POCO restarted it at 09:11:14.
  - `put` at 09:11:38 and `get` at 09:11:45 both returned `PASS` for 64 KiB, with SHA-256 `321eea8e…` matching both ways. The test files were removed from both ends.

**Open**
1. Find what drops ttyd's WebSocket. During the 20 December stops the phone's load average was about 20 with 4.2 GB of swap in use; it read 21 on 21 December.
2. On 20 December the VM was killed about 100 ms after Terminal's `onDestroy`, without the 3 s graceful shutdown. The phone restart on 21 December also left no shutdown sequence in the guest's journal.
3. The guest lost its network after the 20 December app update. This did not recur with 08d3a24. The cause is unknown.
4. Input from the IME on the secondary display.
5. The Terminal 30 s timeout is still covered only by offline chain tests.

## Historical handoff — 20 December 2026

POCO runs 5.2.11-poco/130 from [f3e6155](https://github.com/khoa412729/POCO/commit/f3e615591b81), installed by [50629024024](https://github.com/khoa412729/POCO/actions/runs/50629024024). Every installed release below passed the Android suite on the phone runner. Its receipt, signed artifact and installed APK agree on the digest.

| Source | Actions | Evidence |
| --- | --- | --- |
| 80d0e4c | [50579145809](https://github.com/khoa412729/POCO/actions/runs/50579145809) | Replaced, SHA-256 `7286f742…cf9e`, 87 tests |
| 1ae6c1a | [50617187173](https://github.com/khoa412729/POCO/actions/runs/50617187173) | Replaced, SHA-256 `eae84b28…5b8b3b61` |
| f987a05 | [50619568382](https://github.com/khoa412729/POCO/actions/runs/50619568382) | Replaced, SHA-256 `085da02a…664ba2a9` |
| 216ddf9 | [50626645022](https://github.com/khoa412729/POCO/actions/runs/50626645022) | Not installed. Attempt 1 stopped before install with no guest ADB. Attempt 2 cancelled by the owner to combine with f3e6155 |
| f3e6155 | [50629024024](https://github.com/khoa412729/POCO/actions/runs/50629024024) | Replaced, SHA-256 `9172ed4b…507aad7e`, 113 tests, `POCO_TERMINAL_HANDOFF=not_needed`, `POCO_PRIMARY_SAMPLE=unverified_or_changed`. The run shows failure: the runner was lost after installation. Do not rerun |

- **216ddf9** ([PR #9](https://github.com/khoa412729/POCO/pull/9)):
  - Reads Terminal's resumed task from the device's `Resumed:` lines.
  - Ignores Terminal failures logged before the current POCO process.
  - Adds the [guest system settings](../embedded/README.md#guest-system-settings), installed on the guest before the release.
  - Live check: `vm_open` with Terminal resumed on display 0 returned `terminal_shown`.
- **f3e6155** ([PR #12](https://github.com/khoa412729/POCO/pull/12)) adds the [PeerBridge relay](../embedded/README.md#peerbridge-relay).
  - The owner's relay was enabled at 15:29 UTC and reported `running` on port 48765.
  - After a kill at 15:34:23, POCO restarted the relay at 15:34:52. The delay is one 15 s check plus the backoff.
  - Codex ran Zenny's `where`, `put` and `get`: all passed, with SHA-256 matching in both directions. Recovery after a phone restart is not yet shown.
- **Guest restart after the update:**
  - The guest kept its VM but lost its IPv4 address, so SSH returned `EHOSTUNREACH`.
  - With the owner's consent Codex restarted Debian only. Terminal again stopped the VM without the shutdown channel (`mShutdownRunnable is not ready`), and e2fsck repaired the file system.
  - The following start opened the shutdown and forwarding queues and has stayed ready. Codex also restored ADB, and device connectivity tests passed.

**Open at that time** (see the current handoff for what remains)
1. Find why the guest lost its network after the app update, and why the shutdown channel was missing although it had opened before.
2. Show PeerBridge recovering after a phone restart: on Zenny run `node peer.cjs where`, then a small `put` and `get`. The phone restart needs the owner.
3. After the next guest start, confirm the clock starts near real time and the previous boot's journal is kept.
4. Nothing in the guest reconnects ADB after a guest restart. A release then stops with `Paired device unavailable` until `adb connect` to the cached endpoint.
5. The Terminal 30 s timeout is still covered only by offline chain tests.

## Historical handoff — 19 December 2026

[Release 130](https://github.com/khoa412729/POCO/actions/runs/50379852053) installed 5.2.11-poco from [f8f78f5](https://github.com/khoa412729/POCO/commit/f8f78f552c481ee8a2ee83ac24e7bab5e721fe5c). The installed APK and the signed outputs for f8f78f5 and a56c6ad matched the [production digest](../README.md), 88,609,824 bytes. The original install recorded an authenticated replacement. Its primary display sample was inconclusive. ADB synchronization, cache and paired serial matched on readback.

| Source | Actions | Evidence |
| --- | --- | --- |
| dae62f1 | [50420614933](https://github.com/khoa412729/POCO/actions/runs/50420614933) | Success, already installed |
| 4cb6936 | [50422006642](https://github.com/khoa412729/POCO/actions/runs/50422006642) | Runner lost during build, install never started |
| 1ec3b21 | [50422822647](https://github.com/khoa412729/POCO/actions/runs/50422822647) | Cancelled |
| fd82143 | [50423710139](https://github.com/khoa412729/POCO/actions/runs/50423710139) | Success, already installed, primary samples unchanged |
| a56c6ad | [50440338502](https://github.com/khoa412729/POCO/actions/runs/50440338502) | Success, already installed, primary samples unchanged |

The three later successful deploy receipts identify the same authenticated version and APK hash. No replay is needed. The [workflow](../.github/workflows/poco-continuous-release.yml) now excludes documentation-only pushes. The [local intelligence research](audits/2026-12-19-POCO-Local-Intelligence-Evidence-Map.md) and [v17 evidence](audits/2026-12-19-POCO-LiteRT-LM-v17-Research.md) belong to a separate research app.

The [stable_screen fix](https://github.com/khoa412729/POCO/commit/e59466a0a9939aa68db64c0966c374d23a9b72e6) and its regression matched the deployed Debian companion. Run `python3 -B -m unittest discover -s runtime/tests` in the source checkout. The Kotlin command test needs the Android source tree. See [current open work](https://github.com/khoa412729/Fundamentals/blob/main/agent-harness/operational/POCO-PRE-UXUI.md#current-state).

## Historical handoff — 18 December 2026

[129](https://github.com/khoa412729/POCO/actions/runs/50237734609) completed through runner cleanup. The [installed digest](../README.md) and both deployment and verification receipts were confirmed. Terminal stayed independent and guest boot identity held. On [128](https://github.com/khoa412729/POCO/actions/runs/50077684407) the runner channel failed after installation. Installed bytes were reconciled separately. Preserve [ADB recovery](https://github.com/khoa412729/POCO/commit/5bbc8d63958b074a261bc34ff189a1507030f552) and see the subsequent repair in the [Clean Foundation history](https://github.com/khoa412729/Fundamentals/blob/main/agent-harness/operational/archive/POCO-PRE-UXUI-history.md#execution-evidence--2026-12-17-utc).

Use [Debian](../embedded/README.md) and [continuous release](poco-continuous-release.md) for current operations. The Termux builder, source locations, acceptance scripts and test counts below describe the earlier installation.

## Historical acceptance — 16 December 2026

POCO acceptance on 16 December 2026, local device time. The [consolidation brief](audits/2026-12-16-Audit-VIII-Consolidation-Rebirth.md) defines the original findings. This document records the implementation and its verification.

## What runs where

| Component | Source and responsibility |
| --- | --- |
| Android | [app](../app) contains the console, server, Android accessibility integration, embedded ADB and Binder shell, native jobs, package lifecycle tools, file bridge and bundled Latin OCR. The package remains `com.mobilemcp.pro`. |
| Transport | [commands.json](../runtime/commands.json) supplies all 37 public client names to Python and Node. [poco-android.cjs](../runtime/poco-android.cjs) owns authenticated requests, correlation, deadlines and the persistent session. [legacy.cjs](../runtime/legacy.cjs) adapts historical UI calls using current observations and actions. The [client path](../client/) points to the same implementation. |
| Execution | [unified_runtime.py](../runtime/unified_runtime.py) executes typed plans, serves virtual sessions and exposes discovery. [agent_gateway.py](../runtime/agent_gateway.py) retains schemas and dispatch. [adaptive_task.py](../runtime/adaptive_task.py) journals conditional progress. Goal plans, recipes and the native job engine retain distinct scheduling or execution responsibilities. |
| Perception and input | Android ML Kit, Termux Tesseract, pixel and template matching, semantic actions, gesture input, physical and virtual backends remain selectable. The model runs externally in Termux. |
| Local deployment | The configured POCO runtime remains at `~/AI-Workspace/Runtime/POCO-Agent`. The original working tree at `~/AI-Workspace/Sandbox/DroidPilot-Nova-5.1.1-separation` is preserved. Use this Git branch for new native builds. |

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

On the configured device, use a private temporary folder for the lab images. The commands below create a temporary file in Downloads, temporary private bridge files and real job receipts. Keep Python assertions enabled. The UI tests create and close their own secondary display. The current physical app must be different from the NOVA console for the background checks.

```sh
cd "$HOME/AI-Workspace/Runtime/POCO-Agent"
python tests/device_receipts.py
serial=$(adb get-serialno)
screens=$(mktemp -d)
NOVA_SCREEN_DIR="$screens" python -u tests/device_ui.py "$serial" | tee "$screens/ui.log"
python tests/device_console.py "$serial" "$screens/lab.jpg" "$(awk '/job verified/{print $3}' "$screens/ui.log")"
python tests/device_ui.py "$serial" --embedded
```

The test output includes local run identifiers. Keep those logs out of Git. For the transfer regression, run `node client/receipt-test.cjs` from the repository root on POCO with its existing deployment configured.

## Remaining boundaries

The tests cover representative workflows. There was no real message send, cloud ACC registration, unrelated application installation, change of permissions, live service unbinding or locked-device restart. Existing historical journals have mixed provenance. New checkpoints carry source and parent links where applicable. A dispatched action still needs independent observation before a user goal can be claimed. The complete set of engines has not been shown equivalent, so the specialized routes remain available.
