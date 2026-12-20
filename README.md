# POCO

POCO (formerly NOVA) brings Android device interaction, application management, perception and job execution into one project. The Android app provides the on-device tools and authenticated local service. The migrated Debian ARM64 workspace adds typed plans, file exchange and virtual displays without a Termux installation.

## Production checkpoint — 19 December 2026

Start with [AGENTS.md](AGENTS.md) and [release recovery](docs/poco-continuous-release.md). [Release 50379852053](https://github.com/khoa412729/POCO/actions/runs/50379852053) installed 5.2.11-poco/130 from f8f78f5, which repairs Debian ADB endpoint synchronization. Independent readback found the signed APK matching the installed bytes and `adb_endpoint_synced=true`. The installed APK matched SHA-256 `8f746a38a69e228ab597a947713e7a60ebb6a9db125cba1495d16bf95c96773c` on 19 December. The two later queued releases completed with `already_installed`. See [receipt reconciliation](docs/rebirth.md) before any retry. Check device state afresh.

The package ID, signing identity, existing enrollment and private data paths are preserved for in-place upgrades. The canonical embedded CLI is `poco.cjs` / `$POCO`; older NOVA command and environment names remain compatible during migration. Historical receipts and native library identifiers are not rewritten. Identifiers deliberately kept for continuity: the device-admin receiver component, notification channel `nova_rdc_pairing`, private state and key files (`.nova-debian/`, `.nova-rdc-*`, `.nova-checkpoint.key`), the guest's legacy `nova-debian-bridge.service`, the signing reference APK and `NOVA_*` environment and `novaEmbeddedDir` fallbacks behind their `POCO_*` names. Renaming persisted state needs a reader that migrates existing files on the device; do not rename them by string replacement. The current Debian workspace is `~/AI-Workspace/Runtime/POCO-Agent`.

Sharp PNG creation, resize and JPEG readback passed on 129. On 130 the Android ADB endpoint sync flag reads true; controlled port rotation and cold-boot recovery remain to be exercised. See [runtime knowledge](runtime/RUNTIME-LEARNED.md), [historical acceptance](docs/acceptance/) and [audit history](docs/audits/README.md).

## Use the Android app

Open **Workspace** in POCO. The existing package and update identity are preserved.

| Task | Where to go |
| --- | --- |
| Find a project, track its releases, inspect updates or check an installation | **Apps & updates** |
| Review a job's steps and observed results or cancel running work | **Job history & receipts** |
| Verify a file, read image text or exchange files with an Android folder | **Files & text recognition** |
| Inspect device connectivity, media, notifications, shell availability and the native catalog | **Device & tools** |

The home screen shows service status and distinguishes an enabled accessibility service from an active connection and an available window. The paired listener can enumerate apps, run native capabilities and retrieve job receipts during a binding gap. Window actions distinguish a disabled setting from an enabled service waiting for Android to reconnect. When a job needs a UI observation, it can wait within the original step budget. Status and cancellation stay available.

Enable **Resume paired server after reconnect or update** to resume an already paired listener after unlock on boot, an app update or Accessibility reconnect. **Stop** pauses it across lifecycle events while retaining the preference. **Start Server** clears that pause. Disabling automatic resume leaves the current session running.

## Choose a runtime

Select **POCO** (formerly NOVA) in Remote Desktop Commander for the app's persistent private workspace. The default shell is Android's app shell. Run these commands there. The Debian commands use the previously enrolled guest account through the private AVF link and pinned SSH host key.

```sh
node "$POCO" android core
node "$POCO" android capability '{"op":"computing","action":"status"}'
node "$POCO_TERMINAL" -c 'id -u' </dev/null
node "$POCO" exec 'python3 --version && git --version'
node "$POCO" pty 'bash -i'
```

**Device & tools → POCO RDC** controls the app's remote client. **Debian · Linux Terminal** controls VM startup and provides an SSH check. Use the POCO Debian guest for the migrated workspace, typed plans, models and Android builds. The old POCO Termux enrollment is historical.

## Connectivity on POCO

**Device & tools → Kết nối nền** shows native ADB, Embedded Shell and related connectivity state. The remote process indicator is local evidence. A successful command from ChatGPT verifies the cloud connection. **Wireless ADB → Tự kết nối** controls preparation of the shell and restoration after boot or a Wi-Fi return. Android controls network trust and pairing.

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
- `--resume ID PLAN` and `--adaptive-resume ID GRAPH` take the original JSON. Each completed step leaves a receipt. Pending typed values are encrypted using a local key and discarded after their last dependency. Keep `.nova-checkpoint.key` together with the private runtime when migrating pending work.
- `--auto-session SERIAL PACKAGE` selects a secondary display through paired ADB or the embedded shell. With `paired` it prefers the embedded shell of this phone and uses paired ADB only when the shell is unavailable; an explicit serial or endpoint uses paired ADB and falls back to the embedded shell only when that shell reports the same device. If the transport of an auto session is lost between requests, the session moves to the other one, recreates its display and answers `REOBSERVE_REQUIRED` with `previous_transport` in the receipt; nothing is replayed. `--virtual-session`, `--local-session` and `--physical-session` never change transport. If the target is already active on the physical display, request `--physical-session` explicitly to work there. Use `--virtual-session` or `--local-session` for explicit transport selection.
- `core` reports listener startup source and policy, the current Accessibility binding generation and counts for window captures, retries and recovered callbacks. Counters reset with the Android process.
- A persistent session reconnects for the next request. When a display is recreated, use a fresh observation before acting. A `REOBSERVE_REQUIRED` response with `action_dispatched=false` confirms the requested input was withheld; `action_dispatched=null` with `outcome_uncertain=true` means the display owner was lost during the request, so the input may or may not have reached Android. If delivery is uncertain, check the job receipt or observe the actual app state before deciding what to do.
- The optional Messenger self profile uses `POCO_SELF_NAME` or a private `messenger.local.json` with a `name` field. The [local ACC adapter](runtime/ACC-mobile-contract.json) has no send action.

### Shared runtime primitives

Use the capability catalog (`python3 unified_runtime.py --discover`) and [runtime knowledge](runtime/RUNTIME-LEARNED.md) for isolated display capture, region OCR, semantic ordered-list navigation, transition recovery, document picker perception, verified artifact staging and independent pipelines. The completed champion-specific workflow has been retired; its historical receipts remain on the device. The common implementations do not depend on it.

## Build and test

Use JDK 17, Android SDK 34 extension 12, build-tools 34.0.0 and the pinned Gradle 8.5 wrapper. Point `ANDROID_HOME` or an untracked `local.properties` at that SDK. The six embedded ADB dependencies are checked against [adb.sha256](adb.sha256). Existing matching files can be reused offline.

```sh
bash tools/prepare-adb.sh
bash gradlew :app:testDebugUnitTest :app:assembleRelease
(cd runtime && npm ci --ignore-scripts && npm test)
python -m unittest discover -s runtime/tests
node client/retry-test.cjs
```

The default build omits the optional Node payload. For the deployed variant see the [ARM64 packaging instructions](embedded/README.md). For the current cached Debian builder, use `bash tools/build-local-offline.sh :app:testReleaseLocal :app:assembleRelease` with the migrated SDK and payload. The historical Termux instructions are alternate builder instructions. Release output is unsigned. The device's signing identity, personal profiles, files, journals, private endpoints, model weights and runtime caches stay outside Git.

## Project history

- [Rebirth implementation and device evidence](docs/rebirth.md)
- [Audit VIII, the original consolidation brief](docs/audits/2026-12-16-Audit-VIII-Consolidation-Rebirth.md) and [evidence archive](docs/audits/README.md)
- [Native commit history before consolidation](LINEAGE.txt), [upstream MIT license](LICENSE.DroidPilot) and [third-party notices](app/src/main/assets/notices/NOTICE.txt)

Audit reports describe the state at the time of each investigation. Branding, product scope and distribution remain owner decisions.
