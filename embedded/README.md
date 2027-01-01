# Embedded Desktop Commander and Debian

The optional ARM64 variant runs the upstream Desktop Commander remote CLI and its stdio server under POCO's Android UID. It keeps the paired Android listener; the Termux client is historical on this deployment. A Debian outage leaves Android commands and local files available. Only Debian requests use SSH.

## Self-hosted build on POCO Debian

Use the existing POCO source checkout for development. The deployed companion and runner checkout serve different purposes. Inspect [build-local-offline.sh](../tools/build-local-offline.sh) and [continuous release](../docs/poco-continuous-release.md) for current defaults. The ARM64 builder uses JDK 17, Android SDK 34 extension 12, build-tools 34.0.0, Gradle 8.5 cache, Node 24, Python 3.11+, the verified ADB dependencies, local aapt2 and emulated SDK zipalign. The preserved Bionic payload and focus server are build inputs. POCO_NATIVE_PAYLOAD defaults to poco-native-463d499 under the environment directory and POCO_BUILD_PAYLOAD to poco-payload. Reuse the consolidated inputs and locked offline staging. No Termux installation or fresh upstream rebuild is required.

For actual build work see [cached build](#cached-self-hosted-build-without-daemon-port-prompts). For the installed version see [production checkpoint](../README.md). Use the existing enrollment and [direct guest transport](#guest-to-android-transport). The alternate builder and provisioning sections below are historical.

## Build the embedded variant

Use the [POCO build prerequisites](../docs/rebirth.md#build-on-poco) and an Android ARM64 build environment with Bionic Node 24.5 or later, npm, Python 3.11 or later, readelf and the matching shared libraries in the build prefix. This device used Termux as the builder. Keep the staging tree outside the repository and use it only for the payload. Each archive uses a fresh temporary `npm ci --ignore-scripts` installation from the reviewed lock. Offline builds need the matching tarballs in npm's cache. If a tarball is missing, restore it from a verified source and rerun the build. Previous staging trees are left untouched.

For dependency updates, review `npm audit signatures` and `npm audit` on a clean `npm ci --ignore-scripts` installation of the embedded manifest and lock. Keep the Desktop Commander glob override scoped to its declared range so archiver-utils retains its separate callable API.

Desktop Commander 0.3.6 expects Zod 3. The embedded lock selects 4.6.7 for [GHSA-mrhx-c7xc-m3w5](https://github.com/advisories/GHSA-mrhx-c7xc-m3w5). A plain npm install alone breaks its schema converter. During fresh payload staging, `prepare.dependencies` checks the versions and three upstream file digests before adapting record keys, parameter warnings and the server's converter. It uses the native Zod 4 input converter. The SDK still ships compatibility support for other schema versions. Registry signatures cover the upstream packages only. Review the local edits and archive digest separately.

To test the actual conversion, stage from the checkout root with a fresh private location and populated npm cache. Run the two Node checks in an isolated environment with networking disabled, an empty home, and no credentials. The second imports the real server and lists its tools over an in-memory transport with panel support enabled for that process. It makes no tool calls.

```sh
stage=$(mktemp -d)
npm_config_offline=true python3 -B -c 'from embedded import prepare; from pathlib import Path; import sys; prepare.dependencies(Path(sys.argv[1]))' "$stage/npm"
cp embedded/check-components.js embedded/check-tool-contract.mjs "$stage/npm/"
# Inside the isolated environment, in that npm directory
node check-components.js
node check-tool-contract.mjs
```

The contract fixture compares 28 complete input schemas to the reviewed conversion and to the previous payload at `018ba93`. Five tools gain explicit string key types, safe integer bounds or a date-time pattern. Inspect the full schema diff before adjusting either digest. Keep the new adapter and lock together when reverting or upgrading.

Keep `@img/sharp-wasm32` and `@emnapi/runtime` pinned as direct dependencies. On a clean Linux builder npm 11 can prune the optional platform branches that otherwise pull them in. Before a release, exercise `embedded.prepare.dependencies` in a new temporary directory with `npm_config_offline=true` using the builder’s Node and npm versions. This checks the cache without changing the installed runtime or signing an APK.

```sh
stage=$(mktemp -d)
# If rg is already installed under $PREFIX/bin the following subshell is optional.
(
  cd "$stage" &&
  apt download ripgrep &&
  dpkg-deb -x ripgrep_*.deb unpack
)
export POCO_RIPGREP="$stage/unpack$PREFIX/bin/rg"
python embedded/prepare.py "$stage"
bash gradlew --offline -PpocoEmbeddedDir="$stage" \
  -Pandroid.aapt2FromMavenOverride="$PREFIX/bin/aapt2" \
  :app:testDebugUnitTest :app:assembleRelease
```

For a builder with ripgrep installed, omit both the subshell and the export. Check the executable and its dependencies first. A build without either source for ripgrep lacks RDC content search. Omit `--offline` when populating Gradle's caches. Sign for the existing application identity. The default Gradle build without this property still supports the companion-only installation.

The packager includes the Node executable, shared libraries and optional rg as APK native libraries. At runtime, Android supplies the executable paths. The app verifies the ZIP against the digest packaged with it and stages extraction before switching directories. The workspace in `$HOME` is separate from the replaceable JavaScript tree. Keep your files in the workspace. No account, builder home, VM disk or signing material is needed in the source tree. Binaries are local build outputs. Review third-party licensing, provenance and supported Android page sizes before redistributing a build.

## Historical dual enrollment

These steps were first run on 16 December 2026, when the app was still called NOVA. The names below are the current ones.

1. Start the paired listener in AI Connector. For automatic startup enable its existing resume preference. Turn on **Công cụ → Từ xa (Desktop Commander)**.
2. Follow the **AI Connector · Desktop Commander** notification to enroll a separate device with Desktop Commander. **Liên kết tài khoản** under the same switch opens the same page. Leave the original Termux enrollment in place. Verify by running a command on the newly listed **POCO** device.
3. Turning that switch off stops only the in-app remote client. **Ngắt** on the home screen stops its listener and owned client and powers Debian off with `systemctl poweroff`. Termux's `nova-connect pause` controls the other client. These controls preserve the stored enrollments. Stopping only RDC does not shut down Debian.

The remote account can run processes as the Android application, including use of the paired local client, its authorized Android capabilities and the configured guest account. The guest on this POCO has sudo available. Treat access to both RDC devices accordingly. To retire guest access remove only the app's public key (comment `nova-android` or `poco-android`) from the guest's authorized keys. Unlink the device in Desktop Commander to retire its enrollment. Private credentials are never needed in chat.

## Historical forwarded SSH setup

Start Android's Linux Terminal once and finish its setup. Use the Terminal port controls to forward the guest's key-only SSH service. This deployment reuses the existing enabled `nova-debian-bridge.service`, the verified Ed25519 host key and the shared mount at `/mnt/shared`. The agent does not install a second SSH service, change the VM disk or configure a fixed port. Confirm forwarding and verify the host key independently before provisioning. From the paired companion directory, supply the existing verified connection values.

```sh
python provision_debian.py --user "$GUEST_USER" --port "$FORWARDED_PORT" \
  --known-hosts "$VERIFIED_HOSTS" --identity "$EXISTING_GUEST_KEY"
```

The app generates its own Ed25519 key in its private home. The helper verifies the existing SSH account, appends just the public key if missing, stores the host pin and connection profile in the app and executes a real guest probe. The helper uses the original account key only in the original client. On a new guest, establish the equivalent service and verified host entry first. The packaged client can also supply its public key with the `identity` action and accept a verified `username`, `port` and OpenSSH SHA256 `fingerprint` with `configure`.

## Use the POCO device

```sh
node "$POCO" node
node "$POCO" diagnostics
node "$POCO" android core
node "$POCO" android capability '{"op":"computing","action":"status"}'
node "$POCO_TERMINAL" -c 'id -u' </dev/null
node "$POCO" probe
node "$POCO" exec 'git --version && python3 -V'
node "$POCO" pty 'bash -i'
node "$POCO" put "$HOME/input.txt" /mnt/shared/input.txt
node "$POCO" get "$HOME/report.txt" /mnt/shared/report.txt
```

The local path precedes the guest path in **both** SFTP directions. Use new destinations. A successful transfer returns a byte count and SHA-256. On this device the shared mount maps to Android Download. Keep secrets in private storage. Use RDC's process input and output tools to interact with a PTY. A command sent with `exec` goes on when its connection drops, and its caller gets the whole output and the exit code. A `pty` ends with its connection. For work that should outlive its caller, use [`poco-job`](#jobs-that-outlive-a-connection).

Android UI operations without an explicit display ID use POCO’s own secondary display. Pass `display_id: 0` only for intentional physical-screen interaction; existing external secondary display IDs are preserved. The default does not switch an app that is already active on the physical screen into the agent display. The Android and Debian displays are separate and released by Disconnect & Exit.

The authenticated `computing` operation exposes `status`, `start`, `stop`, `authorize`, `vm_start`, `vm_open`, `vm_resume`, `peer_relay`, `node`, `diagnostics`, `identity`, `configure`, `probe`, `exec`, `exec-android`, `exec-android-tcp`, `pty`, `exercise`, `put` and `get`; `native.catalog.commands` lists them with their arguments. The structured command form takes `command` and optional `stdin`. It returns separate streams and the exit status. Use the direct CLI for interactive or long-running work. API requests inherit the caller's deadline.

**Khởi động Debian cùng AI Connector** opts into a startup check and wake on demand. With this preference on, direct CLI work can request launch on the managed secondary display when SSH is unavailable. The guest readiness check is independent of RDC startup. The CLI retries transient connection errors before dispatch for up to the configured window (default 60 seconds, `POCO_VM_WAIT_MS`). A probe by itself never launches the VM. Structured callers can request `vm_start` explicitly and use `wait_ms` on the subsequent guest operation. A launch request does not prove SSH availability. The Debian task is excluded from the user-facing Recent Apps list using the Android activity flag. Clear All behavior remains device-dependent. The isolated display stays owned by POCO until disconnect; if the backend is unavailable, the status reports the error rather than opening Terminal on display 0. The build uses POCO_SCRCPY_SERVER pointing to the audited focus-isolation server; it is bundled in the APK and needs no Termux at runtime. Authentication and pin failures require checking the account or verified key. For an interrupted command with unknown outcome, inspect the guest before deciding whether to repeat it.

Android 16 Terminal starts its VM for every new Terminal window and does not check for a VM that is still running or stopping. A second start then fails with `cannot create runner`. POCO therefore starts Terminal only with evidence that no VM is left: no started `VmLauncherService` owned by a live Terminal process, no crosvm process running a VM (`crosvm run`, named `crosvm_debian` on Android 16) and no `avf_tap` interface. A virtiofs helper (`crosvm device fs`) that outlives its VM does not count. On 20 December one stayed after a stop and held POCO at `vm_stopping` until Terminal was force-stopped, although Terminal deletes the helper's socket and spawns a new one at its next start. A service record that shows no VM for 45 seconds counts as stale. After its own launch POCO waits 45 seconds, which covers Terminal's 30-second wait for the guest's terminal service and its shutdown. SSH answering within that window does not confirm the launch: sshd listens seconds before Android finds the terminal service, and Terminal still stops the VM if it never does. A launch counts as good only when SSH answers after its window, so a guest that was up only briefly keeps the backoff growing, with or without Terminal's log. Launches not yet confirmed (`terminal.launches_since_ready`) back off to 2, 5 and then 10 minutes. `terminal.vm_state` reports `vm_running`, `vm_starting`, `vm_stopping`, `stale_service_record`, `vm_stopped` or `vm_state_unknown`. An unreadable Android state never starts Terminal. POCO starts Terminal with the launcher's own intent, and replaces a leftover Terminal window only when no VM is left. The session window is the one task that holds Terminal's `MainActivity`. Another Terminal window, such as its settings, can sit in a different task on another display and is never shown as the session. With two such tasks, or Terminal windows but none of them, `vm_open` keeps the session and reports `terminal_task_unclear`. Android 16 Terminal also recreates its window when it moves to a display of different density, because its `configChanges` lack density, and the destroyed window shuts its VM down. POCO's Debian display (160 dpi) and the main display differ, so POCO never moves a live Terminal window between displays. Opening Terminal from its system icon while Debian runs on POCO's display can therefore stop or restart the guest. The system launcher decides this and POCO cannot intercept it. **Mở Terminal hiện tại** (`vm_open`) brings a Terminal already on the main display to the front, and reports it shown only once it is resumed there. It starts a new Terminal only when no VM is left and POCO's own launch grace has passed. For a live Debian on POCO's display it keeps the session and tells the owner why. Terminal's own log lines give `terminal.last_terminal_failure`: `terminal_service_timeout` is the error screen after 30 seconds without the guest's terminal service, `terminal_start_failed` is another start failure, `vm_error` is an error reported by the VM, and `runner_create_conflict` is a start while the previous VM was not stopped. `terminal.last_terminal_event` also includes `vm_stopped`, which follows every failure, and `terminal_service_found`. `terminal.launch_outcome` ties the newest failure or found service within the 45-second window to POCO's last launch, so a failure from another launch is not charged to it. While the window is open POCO keeps reading Terminal's log, even once SSH answers, and reports `watching`. A window that ends without either event reports `not_observed`. `terminal_service_found_after_ms` records how long the last POCO launch took to reach that service, and is cleared at each launch. POCO never resets Terminal or its disk.

See the [POCO results and limitations](../docs/acceptance/2026-12-16-Embedded-RDC-Debian.md) for the command sequence and evidence.

### Guest-to-Android transport

From the enrolled Android app shell, run the guest client inside the forwarded session:

```sh
node "$POCO" exec-android 'cd "$HOME/AI-Workspace/Runtime/POCO-Agent" && python3 unified_runtime.py --discover'
```

The guest client receives `POCO_ANDROID_SOCKET` (a private per-invocation Unix-domain socket) and does not open a guest TCP listening port. The current guest uses direct AVF SSH on port 22; the legacy 18765 bridge is disabled. Existing external clients that explicitly require TCP 8765 can use `exec-android-tcp`. No Android permission is granted by this transport. Update the migrated first-party runtime client from `runtime/poco-android.cjs`; its TCP default remains compatible when the socket environment variable is absent.

A session that already runs inside Debian, such as [Claude Remote Control](#claude-remote-control), has no forwarded socket. Prefix one command with `poco_connect.py --run`: it opens a private socket over the paired ADB link, runs the command and removes the socket. Desktop Commander takes no part.

The fixed Python-to-Node UI clients pass PATH, locale, timezone, transport socket and timeout only. The checkpoint helper omits transport variables too. Keep the executable search path and companion files trusted. General shell commands, `--run` and jobs retain the caller's environment and OS access. Keep unreviewed code away from the enrolled account.

```sh
cd "$HOME/AI-Workspace/Runtime/POCO-Agent"
python3 poco_connect.py --run python3 unified_runtime.py --discover
python3 poco_connect.py --run node poco-terminal.cjs -c 'id -u' </dev/null
```

With `Paired device unavailable`, run `python3 poco_connect.py --request-restore` first.

### Cached self-hosted build without daemon-port prompts

For the migrated Debian build environment, use the existing cached distribution and payload:

```sh
bash tools/build-local-offline.sh :app:testReleaseLocal :app:assembleRelease
```

The local build starts Gradle directly in its matching JVM with the existing instrumentation agent and runs Kotlin in-process. The local JUnit task runs the compiled release tests with their Gradle runtime classpath via JUnitCore rather than the TCP test-worker protocol. Standard connected builds and Gradle test tasks remain available. Legacy Android Terminal port forwarding is managed by the OS; the current deployment does not use 18765. Internal build ports do not need Android host forwarding; do not grant them just to run a build.

### Direct AVF guest SSH (existing guest account)

The existing guest uses private AVF SSH with a pinned host key and account. Use `node "$POCO" probe` to check readiness. The client tries every IPv4 address on an `avf_tap` interface, the saved guest's subnet first, then the remaining taps in order, and looks for the guest only among each tap's own neighbors. Every route still has to present the pinned host key. Keep the private fallback and existing Android Terminal settings intact.

### PeerBridge relay

PeerBridge reaches the guest's restricted `peerbridge-sshd.service` through a small Node relay in the app's home, `peerbridge-relay/relay.cjs`, on LAN port 48765. The relay holds no secret. The peer checks the pinned SSH host key end to end. The owner turns it on or off with **Công cụ → PeerBridge**; the command for it is `node "$POCO" android capability '{"op":"computing","action":"peer_relay","enabled":true}'`. While it is on, POCO keeps it running whenever the app's runtime is attached, including after boot and after an update. After a phone restart that means after the first unlock. **Ngắt** stops the relay with everything else, and it stays stopped, across a phone restart too, until the app is opened or **Kết nối lại** is pressed. This is why the relay was off after the phone restart of 27 December 2026.

- POCO starts the file only if it exists and nothing listens on the port. It leaves a relay started by hand alone.
- A relay that exits is restarted after 1, 2, 4 … 60 s. Its output goes to `relay.log`, rotated once past 1 MiB.
- `computing status` shows the relay as `peer_relay`. `enabled=false` stops POCO's own relay.
- The relay never starts Debian.
- Its source is [peerbridge-relay/relay.cjs](peerbridge-relay/relay.cjs). To update it, copy the file to the app's home and stop the running relay: POCO starts the new file at its next check. Test it with `node --test peerbridge-relay/relay.test.js`.
- When the cached guest address stops answering, the relay scans the tap subnet for the port. It skips its own addresses, because it listens on `0.0.0.0` and its own tap address answers too. On 21 December a phone restart moved the tap subnet from 10.149.246.0/24 to 10.74.125.0/24. The relay cached the phone's own address and connected to itself, so `put` timed out in the SSH banner exchange. The fixed copy found the guest at the next connection.

## Guest system settings

[guest-system](guest-system/) holds the Debian guest's own settings that POCO depends on. Apply them inside the guest with `sudo sh embedded/guest-system/install.sh`; it is idempotent. Verified on POCO on 20 December 2026:

- **Terminal's guest agents.** `shutdown_runner`, `forwarder_guest_launcher` and `storage_balloon_agent` call Terminal's gRPC server on the gateway. Terminal starts that server only after Android finds the guest's `ttyd` service, about 7 s into boot. With systemd's default start limit (5 tries in 10 s) all three gave up first and stayed `failed`, so Terminal logged `mShutdownRunnable is not ready` and every stop it made was a hard stop: e2fsck recovered the ext4 journal at the next start. The drop-in retries every 2 s without a limit.
- **Avahi over IPv4 only.** Terminal accepts gRPC only from the address NSD resolved for `ttyd`. On a network with IPv6 the guest also announced a global IPv6 address, NSD returned it, and Terminal answered the agents' IPv4 requests with `blocked grpc request`. With `use-ipv6=no` NSD returns the guest's IPv4 address and Terminal logs `OpenForwardingRequestQueue` and `openShutdownRequestQueue`. The original file is kept as `avahi-daemon.conf.poco-orig`.
- **Terminal's 3-second shutdown.** When Terminal's window is destroyed it asks the guest to shut down and stops the VM 3 s later (`Stop the service directly because the VM instance isn't stopped with graceful shutdown`). `poco-shutdown-sync.service` flushes the journal and disks as soon as shutdown starts. journald also syncs every 10 s instead of every 5 minutes.
- **Boot clock.** The guest has no RTC, so systemd 252 started every boot at its build date (27 April 2026) until timesyncd synchronized. journald stamped and named files by that date. `poco-clock-epoch.timer` keeps `/usr/lib/clock-epoch` at the last synchronized minute, which systemd uses as the earliest boot time. It reads timesyncd's `/run/systemd/timesync/synchronized` flag. On 20 December the next boot started at 13:13:43, the last synchronized minute, and the previous boot's system journal was kept.
- **ADB after a guest restart.** The guest's adb server starts empty, so a release stopped with `Paired device unavailable`. `poco-adb-connect.service` runs `poco_connect.paired_target()` as `droid` after the network is up. It uses only the existing pairing and the endpoint POCO synchronizes, checks the serial, and retries every 30 s on failure.
- **Terminal's connection to ttyd.** Terminal injects `terminal_disconnect.js` into each tab. When the page logs `[ttyd] websocket connection closed with code: `, with any code, Terminal closes the tab. Closing its last tab finishes the window, and the window's `onDestroy` stops the VM. ttyd's page logs that line before it reconnects by itself after any close except a normal one (1000, the shell exited). So a dropped connection stopped Debian: on 20 December at 15:50:38, 15:58:39 and 16:00:16 UTC Android logged `wm_finish_activity … app-request` for Terminal on POCO's display, the VM was killed right after, and the guest's `last` shows both ttyd shells ended by `crash`, not by logout. `install.sh` writes a copy of the page embedded in the installed ttyd (`embedded/ttyd_index.py`) that logs that line only for 1000 and `connection lost` otherwise, so ttyd reconnects and Debian keeps running. A drop-in starts ttyd through `/usr/local/lib/poco/poco-ttyd`, which serves the copy only while it was made from the same ttyd binary and otherwise starts ttyd unchanged. Typing `exit` in the last tab still closes Terminal and stops Debian. The copy takes effect when ttyd next starts. `install.sh` never restarts ttyd, because a restart drops Terminal's connection.
- **Network change on the phone.** When Android moves its default network, for example from weak Wi-Fi to mobile data, open TCP connections to the guest can end: SSH commands, ttyd and Terminal's guest agents. On 24 December 2026 ConnectivityService switched to mobile data at 01:58:52 ICT, and all of them were reset 1 s later. The guest logged the same again at 01:59:44. After the return to Wi-Fi at 02:01:02 a command started on mobile data ran on for 30 s and was then cut, which fits Android's 30 s wait before it drops the old network. All seven mid-run resets of the agents from 21 to 24 December, these two included, came within a second of a new IPv6 address on the guest's link, while five other address changes reset nothing. The change to mobile data at 17:17 that day and the return at 17:39 reset nothing either. Debian keeps running and new connections work at once. A command run through `exec` is a [job](#jobs-that-outlive-a-connection), so it goes on and its caller connects again. Up to 5.3.2 the caller got `COMMAND_OUTCOME_UNKNOWN` instead, and the command ended at the next line it printed.
- **Idle processor use.** After each interrupt from a virtual device the guest's first processor spins for about 100 ms instead of sleeping, on the phone's side of the hypervisor, where nothing in the guest can change it. So an idle Debian costs as much as it has interrupts. On 25 December 2026 it was busy 65% of the time. The text console's blinking cursor, five drawings a second on a screen nobody watches, was half of that: 34% without it. `poco-console-cursor.service` turns the blinking off. AI Connector's look at the guest every 10 s opened a login each time, whose session set-up was also 95% of the journal; from 5.5.2 it keeps one (`poco.cjs --watch`). With both installed it was busy 34% of the time, and the VM took 40% of a core on Android's side instead of 65–70%. What remains is mostly keepalives that adb and Claude Code send every second.
- **Terminal's own icon.** AI Connector keeps Terminal on a hidden display, so starting Debian does not take the owner's screen. A tap on Terminal's icon moves that window to the main screen. The two displays differ in density, touch and colour range (`160dpi -touch` against `520dpi hdr widecg finger`), and Terminal's `MainActivity` declares none of the three in `configChanges` (`0xff3` on 25 December 2026). Android 16 then recreates the window, and its `onDestroy` stops the VM. AI Connector starts Debian again by itself; what was running in it is cut off. By those flags, giving the hidden display the same density would not be enough on Android 16; this was not tried, because a try would stop Debian. [Android 17](https://developer.android.com/guide/topics/resources/runtime-changes) no longer recreates a window for touch or colour range, so there a matching density should be, unless Terminal asks for the old behaviour.
- **Runner stop.** At guest poweroff the runner listener's session deletion hung until RunnerService.js killed it after 30 s; a plain service restart deleted the session in 1.4 s. The drop-in bounds the stop at 15 s and then stops the whole unit. The next boot's runner can report `A session for this runner already exists` and then connects.

## Jobs that outlive a connection

`poco-job` runs a command in Debian so that a dropped connection ends neither the command nor its output. `install.sh` puts [guest-system/job/poco-job](guest-system/job/poco-job) in `/usr/local/bin`.

```sh
poco-job run --title 'Unit tests' 'python3 -m unittest discover -s runtime/tests'   # prints an id at once
poco-job follow ID      # output until the end, then the command's own exit code; safe to call again
poco-job status ID      # also: output ID, stop ID, list
poco-job list --metadata-only
poco-job status ID --metadata-only
```

- The command gets the caller's folder, environment and umask, as over SSH. Its input is empty.
- For agent handoff prefer `--metadata-only`. It returns job state, counts and exit information, with generated IDs or a SHA-256 label for custom IDs. Keep the original ID locally for follow-up. The ordinary local view still includes the command, directory, title and possible errors.
- Each job has a watcher in a systemd scope of its own, so ending the SSH session, Claude Remote Control or the runner does not end the job. The folder `~/.local/state/poco-jobs/ID` holds the command and its output, readable by `droid` only, until a week after the job ended. `poco-job remove ID` or `poco-job clear` forgets finished jobs sooner. `clear` keeps a job that will run again and a result whose caller may still come for it.
- A job without a result reads `cut`, with `debian_stopped` or `killed` as the reason. `follow` then exits with 75.
- `poco-jobs.service` looks at the unfinished jobs when Debian starts. It runs one again only when its sender allowed that with `--repeat N`, at most N times, and `follow` shows the output of all runs. Only the restarted command receives its saved PATH and LANG overrides. Missing fields inherit service defaults. Malformed saved values fail that job while unrelated restarts continue. Ordinary jobs still use the caller's environment.
- `exec`, `exec-android` and `exec-android-tcp` on Android use `poco-job serve`: the same over a connection that can drop. The frames are described in the script.
  - The caller connects again for up to two minutes and goes on where it stopped. The way back to Android opens again too. After that it reports `COMMAND_OUTCOME_UNKNOWN` with the id as `job`, for `poco-job follow`.
  - `COMMAND_CUT_OFF` means that the command itself ended early, with the same reasons as above. Nothing runs it again.
  - Ctrl+C, SIGTERM or closing the output ends the command. A caller that is killed leaves it running, and its input ends after five minutes.
  - The record goes as soon as the caller has the result.
  - Without `poco-job` in Debian, or with `"direct": true` in a structured request, the command runs on the connection itself.

The tests are `python3 -m unittest embedded/test_poco_job.py`, `embedded/test_claude_remote.py` and `embedded/test_codex_remote.py` and, for the Android side, `node --test embedded/compute.test.js`. They use neither sudo nor the real job folder.

## Claude Remote Control

`poco-claude-remote.service` runs `claude remote-control` in `~/AI-Workspace/Repositories/POCO-main`. POCO then appears in the owner's Claude app and at claude.ai/code, and the sessions run in Debian as `droid`. It makes outgoing HTTPS requests only and opens no port.

- It starts with Debian and restarts 30 s after it exits. A plain restart brings back the sessions of the last four hours. Left alone, the server gives up after 10 minutes without a network and forgets its sessions, and the next start then opens a second, empty POCO in the app. `/usr/local/lib/poco/poco-claude-remote` therefore stops it cleanly after 7 minutes and starts it again once there is a network.
- New sessions start in [Auto](https://code.claude.com/docs/en/permission-modes), as the owner chose on 24 December: a classifier reviews commands, where Manual asks the owner before nearly every one. Change it for one session in the Claude app under **+ → Permission**.
- `systemctl status poco-claude-remote` says only that the process runs, which it also does without a network. `python3 tools/rescue.py status` gives the connection itself. The journal holds session links, so keep it out of public records.
- It works without Desktop Commander, and stops with Debian. Desktop Commander runs in the Android app and answers when Debian is down.
- The [POCO rescue](https://github.com/khoa412729/POCO/actions/workflows/poco-rescue.yml) workflow shows the state of both, or restarts one. In Debian the same is `python3 tools/rescue.py status`, `claude` or `desktop-commander`. The workflow uses the runner in Debian, prints states only and takes no free text.
- Turn it off with `sudo systemctl disable --now poco-claude-remote`.

## Codex Remote Control

`poco-codex-remote.service` runs `codex remote-control` in the same checkout, so the owner's ChatGPT app can open Codex sessions in Debian. It makes outgoing HTTPS requests only and opens no port. OpenAI calls the feature experimental.

- `codex remote-control start` leaves two processes behind, the server and its updater, and returns. `/usr/local/lib/poco/poco-codex-remote` starts them and stays beside them, so that systemd sees when the server is gone. The updater installs new versions of Codex and replaces the server itself; three missed looks, 45 s, count as gone.
- Start it only through the service. A server started by hand lives in that shell's scope, and its updater outlives `codex remote-control stop`: on 24 December 2026 such an updater moved the new server out of the service.
- A phone is linked once, with a code that is good for ten minutes: **Công cụ → Codex trong Debian → Lấy mã ghép**, or `codex remote-control pair --json` (`manualPairingCode`). In the ChatGPT app: Codex → connect a computer → pair by hand. The link outlives restarts. Keep the code and the environment id out of public records.
- The app shows whether the server runs, not whether it is connected. Codex keeps its connection log in `~/.codex/logs_2.sqlite`.
- Turn it off with `sudo systemctl disable --now poco-codex-remote`.

Opening Terminal from its system icon, or swiping its window away, still stops the VM within Terminal's 3 seconds. Prefer **Mở Terminal hiện tại** or SSH.
