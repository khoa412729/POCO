# Unified connectivity and autonomous bootstrap on POCO

16 December 2026 ICT · [Independent acceptance 03](https://github.com/khoa412729/NOVA/blob/main/docs/acceptance/2026-12-16-Rebirth-Acceptance-03.md) · [Initial implementation 5e444d3](https://github.com/khoa412729/NOVA/commit/5e444d35f971f0458b764b2b45f226c9e7d089fb)

**Result on 5.1.50.** The second authorized reboot reached a single RDC client, paired listener, bound Accessibility, both ADB clients and an active Binder shell. A new ChatGPT command completed real work through both display backends and the file runtime. This is one successful cold start on the configured POCO after one failed cold start on 5.1.49. The timing and limitations are below.

## Starting conditions

The starting APK was 5.1.48-nova, code 108. The test device reported Android 16, API 36, HyperOS 3.0. The prior stabilization record covered process replacement with an existing connection. There were two independent startup paths on this phone.

- The running RDC client was a manually launched npm process. A separate Termux:Boot script invoked a local installation of the same version. Its old launcher exited when another client existed or when its own process died. Its history included an exit with status 1.
- NOVA already handled package replacement and Accessibility reconnect. There was no listener receiver for the Android boot broadcast. ADB recovery used libadb discovery, but the companion could not reuse the resulting address. On this build of Termux, `adb mdns services` reported unsupported. The TLS port system property was empty even from the shell.
- HyperOS initially showed auto-start off for NOVA, Termux, Termux:Boot and Termux:API. The four switches were enabled in the system auto-start page on a secondary display. All four were subsequently verified as allowed. The existing runtime path and the older POCO control panel path pointed to the same files.

## What runs

[The Termux entrypoint](https://github.com/khoa412729/POCO/blob/83a4ca6a12fcd7d2282f1d47961776c513a8a4a0/runtime/nova_connect.py) uses the installed Desktop Commander Remote package and existing account. It recognizes the official CLI and npm launcher, distinguishes the local MCP worker, serializes launcher instances with a file lock, adopts a running client for monitoring and backs off on exit. The client's own transport handles in-process reconnection. A persisted Android job through Termux:API provides an additional launch opportunity. Android controls its timing. Only the supervised client is stopped by the local pause control.

[The Android receiver](../../app/src/main/kotlin/com/mobilemcp/pro/service/PackageUpdateReceiver.kt) handles normal boot after unlock and app replacement. The listener uses the same paired-server preference and persisted Stop decision. The existing recovery worker handles Wi-Fi return, local libadb service discovery, reconnection and preparation of the Binder shell. The authenticated companion can reuse the local address, validate `adb get-state` and report observed process state. It never scans ports or other devices. An active Binder session supports shell commands and virtual work without a live wireless connection.

The Android setting for automatic wireless recovery is optional. It is separate from the paired listener. The recovery worker requests Wireless Debugging after a boot change or Wi-Fi return if enabled for a reconnecting client. It does not continually turn the setting back on during the same live Wi-Fi session. Android controls pairing and network trust. An explicit restore is also available. No permission prompt or trust decision is answered by the runtime.

## Setup on a configured device

1. Keep the existing NOVA identity and local pairing. Enable server resume in NOVA. Install and initially open Termux:Boot from a distribution compatible with Termux. Enable background auto-start on devices that require it. The fallback job uses Termux:API and the matching command-line package.
2. Use the [official RDC Android instructions](https://desktopcommander.app/help/devices/connect-android-phone) to enroll the device if needed. The installer expects an already installed local copy of `@wonderwhy-er/desktop-commander` in `$NOVA_RDC_HOME/node_modules`. Defaults match the existing POCO workspace. It creates private backups of replaced entrypoints. It does not copy RDC enrollment material.
3. From the repository run the commands below in Termux. Preserve existing runtime credentials when deploying the matching app and client. The optional scheduler requests Android's 15-minute minimum period. Check the actual scheduled job on the device.

```sh
bash runtime/install-connectivity.sh
~/bin/nova-connect schedule
~/bin/nova-connect start
~/bin/nova-connect status
```

4. Enable the optional reconnect switch in Wireless ADB. Android's `WRITE_SECURE_SETTINGS` grant is broad. Only grant it if the owner wants NOVA itself to restore Wireless Debugging without an existing shell. The APK does not grant itself this permission. The POCO owner authorized it after testing the unprivileged path. An authorized Android shell can grant or revoke it.

```sh
adb shell pm grant com.mobilemcp.pro android.permission.WRITE_SECURE_SETTINGS
adb shell pm revoke com.mobilemcp.pro android.permission.WRITE_SECURE_SETTINGS
```

Use one of those two commands as appropriate. To stop automatic RDC launch, run `~/bin/nova-connect pause` and `~/bin/nova-connect unschedule`. Use the app's **Disconnect** and **Stop** controls for the ADB client and listener. When undoing the installation, restore the original entrypoints from the backup directory printed during setup and revert the corresponding HyperOS switches if desired.

## Direct RDC integration

Desktop Commander's Android help describes its Termux path as experimental. The installed 0.3.6 package specifies Node >=22.12.0, contains 36 direct dependencies, uses Node child processes and has no AAR or APK. NOVA's native Binder shell has Android shell identity. It cannot substitute for the Termux account's Node runtime, filesystem and RDC enrollment. Running the official package inside NOVA would require a supported Android runtime, a separate device enrollment and a design for the full desktop tool surface. No native SDK was established in this evaluation. The deployed integration keeps RDC and companion workflows in Termux. Android boot, the NOVA listener, local ADB discovery and embedded shell preparation run in the app. No additional network service or new copy of the RDC credential was introduced.

## Evidence before restarting the phone

- On resume after an extended gap the remote session and NOVA 5.1.48 listener were alive. Both ADB clients were down. Android reported Wireless Debugging off. The existing Binder shell returned UID 2000 and ran Clock and Settings on displays 185 and 186, including verified JPEGs and Android release readback. The embedded shell re-enabled Wireless Debugging. Native reconnection succeeded but the Termux client still lacked the new endpoint.
- Installed the signed 5.1.49 update via the existing Binder terminal when Termux ADB was absent. The terminal disappeared with its parent process during replacement. A separate authenticated version and installed digest check verified the update. libadb resolved the new local port. The Termux companion connected and verified device state.
- The persisted Termux:API job was invoked by Android's job scheduler. Its launcher detected the existing manual client. After the manual remote CLI was deliberately terminated, the connector reported Offline and then Online with the same enrollment. A new ChatGPT command verified exactly one remote CLI and all local links. The foreground check in the first app run on display 187 failed after Clock. A live process or a successful ping alone does not establish task completion.
- With Wireless Debugging turned off again, native ADB and Termux transport disconnected while Binder remained independently usable. On the final APK, Nova's direct settings request received a security denial before the grant. The ordinary Termux UID was also denied access by Android. With the owner's conditional permission, the shell granted `WRITE_SECURE_SETTINGS` to NOVA. The Android component requested no other new permission.
- With wireless still off, a same-APK replacement retired the existing Binder process. The listener resumed and directly reported both ADB and shell unavailable. An authenticated restore request changed the system setting. Android discovery, shell activation and the next companion check restored all links without a manually supplied endpoint in about 49 seconds. A single ADB device and a verified shell probe were observed. This was an explicit recovery request, separate from the reboot test.
- Before reboot a full Binder run passed Clock and Settings on 193 and 194. Earlier attempts on 188–190 encountered foreground changes or an unavailable physical window. An ADB run completed Clock on 191 but did not establish the expected Settings screen on 192. The file workflow passed its content, hash and resume checks but failed its final foreground comparison. These failures remain recorded. The owner may change the foreground during background work and those checks were not relaxed.
- The signed release, code 109, matched the installed APK by SHA-256 `d09311b5b706fea069e52aa9c80ef2c9ee6f0010e17d6e56bda2875ee9712d6b`. The final build passed 54 Android unit tests, 18 Python tests, 11 Node tests and six direct retry cases. The POCO staging directory and source checkout matched on the 16 changed implementation files. The live companion matched with the exception of the private contract, where only the release fields were updated.

## First hardware reboot on 5.1.49

**Partial recovery.** At 14:31:58 ICT a single authorized reboot was requested from the verified local transport. The Android boot count advanced from 32 to 33. At 14:35:05 the Android receiver recorded the boot event. At 14:36:01 the Termux supervisor logged a new remote process. At 14:36:03 it received an authenticated NOVA response. By 14:36:12 a new command from ChatGPT ran on the phone. These are wall clock observations including any time before the first unlock. The connector's cached Online flag alone was insufficient evidence.

The paired listener, Accessibility and a real file task survived this transition. The task verified typed execution, restart from a saved checkpoint, byte equality and cleanup. The 131,083-byte round trip took 4,948 ms using separate processes and 983 ms using a persistent session. Both virtual app runs failed the unchanged Embedded Shell readiness assertion. Android reported Wi-Fi and Wireless Debugging enabled. A fresh libadb discovery timed out at 10 seconds and the companion had no local endpoint. No shell was available for the initial Binder rendezvous. The mismatch persisted for over five minutes.

The 5.1.49 code recorded a successful settings write as a handled boot. That proves neither service advertisement nor a connection. In 5.1.50 the existing background worker distinguishes a local discovery timeout from a caller deadline or an authentication failure. An outstanding NOVA restore may refresh Wireless Debugging once after a complete, unsuccessful discovery while the paired client is idle and both shell and companion are down. The second half is persisted across process replacement. The next successful native connection marks the request verified. The companion separately checks its own ADB transport and the Binder state. A command requesting recovery returns a failing exit code if the three links are still unavailable.

## Recovery on [5.1.50](https://github.com/khoa412729/NOVA/commit/83a4ca6a12fcd7d2282f1d47961776c513a8a4a0)

While the original failure was present, a local diagnostic received its own four mDNS queries and no local TLS connect advertisement. The fault was observable outside the app. The evidence does not establish which system component suppressed the announcement.

The authenticated bridge staged and verified the signed update while neither shell was available. Android rejected the no-interaction self-update with `INSTALL_FAILED_ABORTED: Permission denied` despite the package update permission. The owner confirmed the stock installer notification for the update. The result was SUCCESS, the app returned through package replacement and the temporary APK was removed. The installed digest matched `2dbba28b3ab811c4e5f80c47c71ed5fb31a274ff9d92d433d7bb112afe9a83a1` (code 110). The boot count remained 33.

A single authenticated restore on this existing boot encountered the stale flag. A scheduled discovery was already in progress when the request arrived. The log below measures from the request, rounded to the observation interval. Android's ADB manager independently logged a stop, a start and Wi-Fi client connections.

| Elapsed | Observation |
| --- | --- |
| 2.09 s | Local discovery timeout, rearming, setting off |
| 7.25 s | Refresh requested, setting on |
| 8.28 s | Native ADB connected |
| 8.79 s | Embedded Shell connected |
| 19.11 s | Termux ADB connected and both probes verified |

The ChatGPT command then passed both Clock and Settings workflows on displays 2–3 over ADB and 4–5 over Binder. Ten JPEGs passed the display and geometry checks. Seven transient interval rejections recovered with no callback timeouts. The file and checkpoint workflow passed. This was a recovery test with an explicit restore, separate from the next boot.

On POCO, 55 Kotlin tests and 19 Python tests passed. The Node suite passed all 11 tests in the matched build checkout. Running it from the standalone installed companion failed a source-path check because the sibling Android source tree is absent there. Live device tests used the deployed runtime. The Python unit suite also passed on the cloud checkout.

## Second hardware reboot on 5.1.50

No restore command, manual endpoint, app launch or connection repair was issued by the test after reboot. The owner was asked to unlock the phone and leave the existing Wi-Fi connection in place. The reboot request ended in a transport timeout and was never replayed. The first read-only request made during the outage also timed out. The following observations use ICT on the device.

| Time | Evidence |
| --- | --- |
| 14:50:39 | Reboot requested after checking APK digest, idle jobs, display 0 only, a single RDC client and boot count 33 |
| 14:51:26 | Android logged wireless ADB start |
| 14:51:37 | Android logged ADB debugging thread stop |
| 14:51:39 | NOVA recorded the boot broadcast. Android boot count reached 34 |
| 14:51:41 | Android logged another wireless ADB start |
| 14:52:19 | Termux supervisor and remote CLI started. Android job history includes the Termux:Boot job service |
| 14:52:20 | First companion report already had verified native ADB, Termux ADB, Embedded Shell, bound Accessibility and a running listener |
| 14:53:35 | Fresh read-only delivery from ChatGPT confirmed exactly one remote CLI, boot count 34 and the same live connections |

The first post-boot ADB run reached display 2 but failed the initial comparison between Android's physical top activity and the package reported by Accessibility. No cause for this difference was established. The Binder run passed on 3–4 and the file workflow passed. The next run started after three paired activity and Accessibility readings agreed. No application on the physical display was selected or brought back by the test.

The [terminal client fix](https://github.com/khoa412729/NOVA/commit/1750a9879743fa788707e1f208891c02ec01453d) handles a separate race observed during these runs. A short command could finish before the server received stdin EOF. A late error then printed after a valid exit. The regression failed on the old client and passed on the new one. Five live UID checks, an intentional exit 7 and piped input all returned the correct output and exit status with empty stderr. The source-path test now accepts `NOVA_SOURCE_ROOT` for a standalone runtime and still reads the actual Kotlin router. All 12 Node tests passed from the deployed companion against the synchronized checkout.

### Final repeat on boot 34

All three commands below ran in sequence through the existing ChatGPT connection with unchanged assertions, including `--previous-boot 33` on both display workflows.

| Route | Result |
| --- | --- |
| Wireless ADB and Termux | PASS on 5–6. Clock stopwatch and timer controls, original tab restored, five verified JPEGs, Settings Android version compared to the shell and return to overview |
| Embedded Shell | PASS on 7–8 with the same task and five verified JPEGs |
| Native file and execution runtime | PASS. Typed checkpoint after process exit, resume of remaining steps, adaptive observation, verified 131,083-byte round trips and cleanup. Separate processes took 7,067 ms and the persistent session took 1,091 ms |

Both display workflows verified UID 2000 through the terminal, retained the physical foreground at each assertion, released their secondary displays and returned the window cache to baseline. The ten JPEGs encountered seven retried interval rejections with zero callback timeouts. The adaptive observation is only evidence of resume, with no goal completion claimed for that observation.

A further interruption disconnected just the verified local Termux ADB client. During the gap native ADB and the Binder probe stayed live and Binder read the Android version. The supervisor restored the companion transport within 16.2 seconds without an explicit reconnect. A fresh ADB read matched the Binder value. A new command from ChatGPT then passed the ADB Clock and Settings workflow on displays 9–10, including five verified JPEGs.

Final checks found just display 0, no active jobs, zero cached secondary displays, the original 28 bridge files, one remote client and both shell probes verified. The persisted job and all four HyperOS auto-start settings remained enabled. The installed package still matched the signed 5.1.50 digest.

## Limits of this evidence

The configured phone already had valid pairing, a known Wi-Fi network, a user-enabled listener, HyperOS background auto-start and the optional settings grant. These tests cover the unlocked device after boot, process death and transport interruption. They do not establish unattended operation before unlock, after a user force-stop, on an untrusted network or after pairing revocation. A running shell can work while Wireless Debugging is off. A cold Binder start still needs an authorized shell transport. The owner had to approve the one APK update with both shell paths unavailable. No stock installer or network trust prompt is handled automatically.

## End-to-end retest

Use the paired ChatGPT connector to run the following in the configured companion runtime. Set `previous` to the Android boot count measured before the restart. These checks require fresh delivery, a changed Android boot count, the boot receiver, an authenticated listener, a previous companion report, a real shell and the installed Clock and Settings workflows. The ADB route also requires the companion to have already connected the local endpoint. Run on the unlocked device after Android has finished launching the services.

```sh
cd "$HOME/AI-Workspace/Runtime/POCO-Agent"
python tests/device_connectivity.py --previous-boot "$previous"
python tests/device_connectivity.py --previous-boot "$previous" --embedded
python tests/device_receipts.py
```

See the [Termux:Boot 0.8.1 receiver](https://github.com/termux/termux-boot/blob/v0.8.1/app/src/main/java/com/termux/boot/BootReceiver.java) and its [job service](https://github.com/termux/termux-boot/blob/v0.8.1/app/src/main/java/com/termux/boot/BootJobService.java) for the Android-side startup path. The ordinary boot broadcast and private runtime files depend on the first unlock. A persisted job's requested interval does not guarantee a delivery deadline.
