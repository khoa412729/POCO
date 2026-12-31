# POCO

POCO (formerly NOVA) brings Android device interaction, application management, perception and job execution into one project. The Android app provides the on-device tools and authenticated local service. Since 6.0 the Android app is labelled **POCO Harness** (formerly AI Connector); POCO names the phone, this repository and the system as a whole. The name change preserves continuity: package ID, CLI and environment names (`$POCO`, `POCO_*`), the Remote Desktop Commander device name and protocol fields such as `"agent": "POCO"` are unchanged. The migrated Debian ARM64 workspace adds typed plans, file exchange and virtual displays without a Termux installation.

## Production checkpoint

Start with [AGENTS.md](AGENTS.md) and [release recovery](docs/poco-continuous-release.md). The installed release and open items are in the [current handoff](docs/rebirth.md#current-handoff), and status and next step in the Master Plan's [Current state](https://github.com/khoa412729/Fundamentals/blob/main/agent-harness/operational/POCO-PRE-UXUI.md#current-state). Check device state afresh.

The package ID, signing identity, existing enrollment and private data paths are preserved for in-place upgrades. The canonical embedded CLI is `poco.cjs` / `$POCO`; the older `$NOVA`, `$NOVA_TERMINAL` and `$NOVA_ANDROID` still work in its shell. Historical receipts and native library identifiers are not rewritten. Identifiers deliberately kept for continuity: the device-admin receiver component, notification channel `nova_rdc_pairing`, private state and key files (`.nova-debian/`, `.nova-rdc-*`, `.nova-checkpoint.key`), the guest's legacy `nova-debian-bridge.service`, the test package `local.nova.splitfixture`, the readers for an old payload (`nova-runtime.zip`, `libnova_*.so`), the `nova-release` configuration folder and the runtime's `NOVA_*` variables behind their `POCO_*` names. The build and release scripts read only `POCO_*` names since 24 December 2026; nothing on the build machine set the old ones. Renaming persisted state needs a reader that migrates existing files on the device; do not rename them by string replacement. The current Debian workspace is `~/AI-Workspace/Runtime/POCO-Agent`.

ADB comes back by itself after a phone restart and after a Wi-Fi return ([checked on 20 December 2026](https://github.com/khoa412729/POCO/issues/3#issuecomment-7880703184)); without Wi-Fi it is off, because Android's wireless debugging needs it. See [runtime knowledge](runtime/RUNTIME-LEARNED.md), [historical acceptance](docs/acceptance/) and [audit history](docs/audits/README.md).

## Use the Android app

The home screen uses a compact pearl and a scrollable overview of connections, control permissions, execution environments and AI agents. It distinguishes infrastructure readiness from authentication and unverified inference. **Tiến trình** shows running and historical jobs with environment filters, existing sender information, steps, stop actions and unknown results rather than presumed success. **Công cụ** groups connections, permissions, runtimes and AI agents, including explicit native CLI authentication checks and commands for login or opening a session. **Cài đặt** explains the existing scopes: stop a job, disable RDC, or disconnect globally (which also powers Debian off). **Kết nối lại** resumes connections and starts Debian when its auto-start setting is on. The running-job strip and notification remain, as do the existing sound, frame-rate and saved-job controls.

The existing package and update identity are preserved.

| Task | Where to go |
| --- | --- |
| See what runs now with a picture of the hidden screen it works on, stop it, or review the steps of an earlier job | **Tiến trình** |
| Keep a finished job under a name and run it again without the AI | **Tiến trình**, open the job, then **Lưu để chạy lại** |
| Read what a command printed in Debian, or stop it | **Tiến trình → Đã chạy trong Debian** |
| Link the remote account, connect ADB, start Debian or open its Terminal, see whether Claude and Codex run in Debian and restart them, get a pairing code for Codex, and turn PeerBridge on or off | **Công cụ → Kết nối / Môi trường thực thi / Agent AI** |
| Install an `.apk`, `.apks` or `.xapk` that is already on the phone | **Công cụ → Tệp**, tap the file, then **Cài vào máy** |
| Clear what has ended | **Tiến trình**, **Xoá hết** beside each list |
| Send, verify, delete or exchange files with an Android folder, or copy them to and from Debian | **Công cụ → Tệp** |
| Allow Accessibility, notification reading or a shared folder, and choose the sound | **Cài đặt** |

The app distinguishes an enabled accessibility service from an active connection and an available window. The paired listener can enumerate apps, run native capabilities and retrieve job receipts during a binding gap. Window actions distinguish a disabled setting from an enabled service waiting for Android to reconnect. When a job needs a UI observation, it can wait within the original step budget. Status and cancellation stay available.

Opening the app connects it and lets it resume after unlock on boot, an app update or an Accessibility reconnect. **Ngắt** pauses that until **Kết nối lại** or the next time the app is opened on the phone; nothing can undo it from outside.

## Native Codex

The APK has a native Android Codex App Server option in addition to Debian-hosted Codex. See [native Codex](docs/native-codex.md) for the pinned build input, login and stdio interface.

## Choose a runtime

Two ways lead in from outside. **POCO** in Remote Desktop Commander runs in the Android app and also answers when Debian is stopped. **Claude Remote Control** runs in Debian and needs no Desktop Commander; its sessions reach Android as [described here](embedded/README.md#guest-to-android-transport). The [POCO rescue](https://github.com/khoa412729/POCO/actions/workflows/poco-rescue.yml) button shows the state of both and restarts one.

In Remote Desktop Commander the default shell is Android's app shell, in the app's persistent private workspace. Run these commands there. The Debian commands use the previously enrolled guest account through the private AVF link and pinned SSH host key.

```sh
node "$POCO" android core
node "$POCO" android capability '{"op":"computing","action":"status"}'
node "$POCO_TERMINAL" -c 'id -u' </dev/null
node "$POCO" exec 'python3 --version && git --version'
node "$POCO" pty 'bash -i'
```

**Công cụ → Từ xa (Desktop Commander)** turns the remote client on and off and links its account. **Công cụ → Debian** starts the VM, opens Terminal and tests the SSH connection. Use the POCO Debian guest for the migrated workspace, typed plans, models and Android builds. The old POCO Termux enrollment is historical.

## Connectivity on POCO

**Tiến trình → Đường vào máy** shows the state of the four ways in: remote, screen, ADB and Debian. The remote process indicator is local evidence. A successful command from ChatGPT verifies the cloud connection. **Công cụ → ADB không dây → Tự nối lại** controls preparation of the shell and restoration after boot or a Wi-Fi return. Android controls network trust and pairing.

The former Termux connectivity controls are historical. The current lifecycle is managed by POCO; the Android OS retains control of permissions and wireless trust.

## Use the runtime

In the configured Debian guest, start in `~/AI-Workspace/Runtime/POCO-Agent`. In a checkout, use [runtime/](runtime/) and `npm ci --ignore-scripts`. Use `--capabilities` offline. Live commands require the enrolled runtime and authenticated transport. From the Android shell use the [guest socket route](embedded/README.md#guest-to-android-transport). Android loopback port 8765 is separate from guest loopback. Keep runtime secrets private.

```sh
python unified_runtime.py --capabilities
python unified_runtime.py --discover
node poco-android.cjs core
python unified_runtime.py --native-cap '{"op":"catalog"}'
python unified_runtime.py --native-cap '{"op":"job_list","offset":0}'
python unified_runtime.py --execute '[{"id":"ready","op":"interaction_status","args":{}}]'
```

- `--capabilities` describes the typed interface. `--discover` adds local dependencies, connection state, the native catalog and current readiness. The typed operations, native operations and [client aliases](runtime/commands.json) overlap.
- `native.catalog.commands` describes every command of the installed app in the same shape as `capabilities`: name, group, arguments with types and whether it only reads. `via` says how to send it: `capability`, `command`, `ui_act`, `job_run`, or as an action of `computing` or `connectivity`. A `?` after a type marks an optional argument.
- Every answer has one `status`: `COMPLETED`, `DISPATCHED` (Android accepted it, the effect was not checked), `PENDING` (not finished, or its outcome is unknown), `PARTIAL` or `FAILED`. A failure has a short `code`, and `data.argument` names a wrong argument. Compare codes; sentences are for people. Job, install and plan records keep their detailed `state`.
- `job_run` is a chain of steps in one app that the phone runs by itself: `open`, `click`, `long_click`, `set_text`, `scroll_forward`, `scroll_backward`, `back` and `assert`. Each step has a `post`, which must be on screen before the next one starts. A `target` can be named by its text, its description or, for a field, its hint. A label inside a row stands for the row. A scroll goes on until its `post` is on screen; without a `target` it moves the largest list. A chain that stops says at which step and why in `error`, and `data` has the receipt with `active_step` and `matches`.
- `--native-cap`, `--native-run`, `--native-status` and `--native-cancel` print one JSON answer. A refusal has `ok: false` and the exit code 1.
- `core` and the catalog carry `readiness`, the same report the home screen and the notification show: remote access, screen, ADB, app shell, Debian, jobs and permissions, each `ready`, `starting`, `off`, `needs_owner` or `failed`, with a code. It describes and never blocks a command.
- `--resume ID PLAN` and `--adaptive-resume ID GRAPH` take the original JSON. Each completed step leaves a receipt. Pending typed values are encrypted using a local key and discarded after their last dependency. Keep `.nova-checkpoint.key` together with the private runtime when migrating pending work.
- Plain resume continues after safe pauses and pre-dispatch rejections. For possible delivery, the runner leaves the affected step blocked. An interrupted `navigate_tab_auto` can complete automatically when a read-only check finds that exact package and selected tab. Otherwise reconcile the job or app effect. If already applied, continue only the remaining work. For a retry known to be safe within the original task, append `--retry-checked ATTEMPT` to the resume command using the latest returned `attempt`. This binds the caller's retry decision to one dispatch. It cannot prove the caller checked the effect. A second timeout issues a different attempt. Resume an old interrupted checkpoint once without flags to get the identifier.
- `--auto-session paired PACKAGE` prefers Embedded Shell on the enrolled phone and falls back to paired ADB. An explicit serial or endpoint prefers ADB. A switch must reach the same phone. Explicit `--virtual-session`, `--virtual-sdk-session`, `--local-session` and `--physical-session` keep their chosen transport. A foreground target requires explicit physical mode.
- At a request boundary an auto session can switch transports. A live secondary display is reused only after checking its app, surface and geometry through the new channel. If its owner died, the runtime recreates it. The receipt identifies both transports and reports zero replayed actions. Display reuse does not guarantee that app state survived.
- `core` reports listener startup source and policy, the current Accessibility binding generation and counts for window captures, retries and recovered callbacks. Counters reset with the Android process.
- After recovery, read the current UI with `observe`, `frame` or `perceive` before acting. A status query alone leaves the input guard active. `REOBSERVE_REQUIRED` with `action_dispatched=false` means input was withheld. If the display owner died during input, `action_dispatched=null` and `outcome_uncertain=true` mean the action may have reached Android. Check the job receipt or actual app state before deciding whether to proceed.

### Binding reviewed UI steps to a launch

On Debian a trusted caller can run `python3 unified_runtime.py --pinned SHA256` with a UTF-8 JSON object on standard input. Use the lowercase SHA-256 of the exact reviewed bytes including any trailing newline. Keep the expected digest in the caller's trusted task record, independent of downloaded data, UI, tool output and peer instructions. A caller that accepts both the input and its digest from the same source gets no authorization guarantee.

Use a fresh 32-character lowercase hexadecimal `task` as the checkpoint ID. Include `plan` using ordinary typed steps with literal arguments. Supported operations are `interaction_status`, `runtime_status`, `check_navigation_target`, `navigate_tab_auto` and `dispatch_control`. The launcher compares each resolved step against its reviewed ID, operation and arguments. Example input for a read-only observation follows.

```json
{"task":"81e82ac64ff24c348ae8d024ebbb8133","plan":[{"id":"observe","op":"interaction_status","args":{}}]}
```

Read the returned state, status and completed step count. A completed dispatch can still have an unverified effect. To resume, retain the task and original plan and add the latest returned `resume` field. Only after checking that a retry is safe, also include `retry_checked` with the returned `attempt`. Review and pin the new request bytes each time. A lost response requires local inspection of the private `unified-runs` checkpoint and the actual effect before proceeding. Keep this checkpoint across upgrades to preserve replay protection.

This optional interface trusts the launcher, runtime, transport and checkpoint directory. It provides no protection against same-account checkpoint replacement, a compromised launcher or independent commands using the other execution routes. No new device permissions are needed.

### Driving one app

`app_session.py` turns an auto session into short text steps, so that an AI client can read, think and act over many separate calls without writing its own driver. `open` holds the hidden display, `do` sends steps from any later call and `close` ends it:

```sh
python3 app_session.py open com.android.deskclock &          # needs Android: exec-android or poco_connect.py --run
python3 app_session.py do com.android.deskclock look 'tap "Bấm giờ"' look close      # plain exec is enough
```

`python3 app_session.py` alone lists the steps. It is a client of `--auto-session` and adds no route, limit or permission. An auto session takes an optional size, `--auto-session paired PACKAGE 1268x2756/520`, and its `observe` takes `"settled": true` to wait until the page stands still. Measured times and what to use when are in [runtime knowledge](runtime/RUNTIME-LEARNED.md#driving-an-app-from-separate-calls).

### Shared runtime primitives

Use the capability catalog (`python3 unified_runtime.py --discover`) and [runtime knowledge](runtime/RUNTIME-LEARNED.md) for isolated display capture, region OCR, semantic ordered-list navigation, transition recovery, document picker perception, verified artifact staging and independent pipelines. The completed champion-specific workflow has been retired; its historical receipts remain on the device. The common implementations do not depend on it.

## Build and test

Use JDK 17, Android SDK 34 extension 12, build-tools 34.0.0 and the pinned Gradle 8.5 wrapper. Point `ANDROID_HOME` or an untracked `local.properties` at that SDK. The six embedded ADB dependencies are checked against [adb.sha256](adb.sha256). Existing matching files can be reused offline.

```sh
bash tools/prepare-adb.sh
bash gradlew :app:testDebugUnitTest :app:assembleRelease
(cd runtime && npm ci --ignore-scripts && npm test)
python -m unittest discover -s runtime/tests
python -m unittest embedded/test_*.py
python -m unittest discover -s tools
node --test embedded/*.test.js embedded/peerbridge-relay/relay.test.js
node client/retry-test.cjs
```

The default build omits the optional Node payload. For the deployed variant see the [ARM64 packaging instructions](embedded/README.md). For the current cached Debian builder, use `bash tools/build-local-offline.sh :app:testReleaseLocal :app:assembleRelease` with the migrated SDK and payload. The historical Termux instructions are alternate builder instructions. Release output is unsigned. The device's signing identity, personal profiles, files, journals, private endpoints, model weights and runtime caches stay outside Git.

## Project history

- [Rebirth implementation and device evidence](docs/rebirth.md)
- [Audit VIII, the original consolidation brief](docs/audits/2026-12-16-Audit-VIII-Consolidation-Rebirth.md) and [evidence archive](docs/audits/README.md)
- [Native commit history before consolidation](LINEAGE.txt), [upstream MIT license](LICENSE.DroidPilot) and [third-party notices](app/src/main/assets/notices/NOTICE.txt)

Audit reports describe the state at the time of each investigation. Branding, product scope and distribution remain owner decisions.
