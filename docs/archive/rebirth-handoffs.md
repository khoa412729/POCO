# Rebirth handoff archive

Handoffs moved verbatim from [rebirth.md](../rebirth.md) on 21 December 2026, newest first. Relative links were adjusted for this folder, and each section keeps the time zone it was written in. "The current handoff" means the Current handoff in rebirth.md, which also keeps the 21 December open items. This is evidence, not current instructions: start from the Master Plan's [Current state](https://github.com/khoa412729/Fundamentals/blob/main/agent-harness/operational/POCO-PRE-UXUI.md#current-state).

## Handoff — 25 December 2026, AI Connector 5.5.2

The phone runs AI Connector 5.5.2-poco/140 from [4caaa03](https://github.com/khoa412729/POCO/commit/4caaa03), installed by [51751536731](https://github.com/khoa412729/POCO/actions/runs/51751536731) at 15:09:05 on 25 December 2026. The build ran 225 Android tests, and the installed SHA-256 `0a8995ca…3563a` equals the signed artifact. Debian ran on through the install on the same boot, ADB was connected again within a minute, the notification read "Sẵn sàng", and no crash was logged. `embedded/guest-system/install.sh` ran in Debian just before; it added only `poco-console-cursor.service`, and the running services kept their processes. The runtime files did not change, so the Debian companion needed no update. AI Connector is the app's displayed name; POCO names the phone, the repository and the system. Status, checklist and next step are in the Master Plan's [Current state](https://github.com/khoa412729/Fundamentals/blob/main/agent-harness/operational/POCO-PRE-UXUI.md#current-state); release, guest and companion detail is in the [handoff archive](rebirth-handoffs.md). At each handoff replace this section, keep only the installed release and open items, and move the old detail to the archive. Write times in Vietnam time (ICT, UTC+7).

## Handoff — 25 December 2026, Wireless debugging after a Wi-Fi drop

The phone runs AI Connector 5.5.1-poco/139 from [bcbaac1](https://github.com/khoa412729/POCO/commit/bcbaac1), installed by [51728605778](https://github.com/khoa412729/POCO/actions/runs/51728605778) at 12:10:42 on 25 December 2026. The build ran 215 Android tests, and the installed SHA-256 `58672c4f…02410` equals the signed artifact. Remote access, screen, ADB and Debian read ready afterwards, the notification read "Sẵn sàng", and no new crash was logged. The runtime files did not change, so the Debian companion needed no update.

**5.5.1 repairs Wireless debugging staying off after Wi-Fi came back**, seen on the phone on the morning of 25 December. At 12:13 the same day the owner switched Wi-Fi off for 38 s and on again: Android had turned Wireless debugging off with the drop, and it was on again 4 s after the phone rejoined the network, without help. Android turns the setting off with each Wi-Fi drop. When POCO read it just before the drop, or slept through the drop and the return, it took that for the owner's own choice and asked for nothing. An off now counts as the owner's only after 15 s on the network on which it was last on. In the emulator 5.5.0 left the setting off in both cases and 5.5.1 turned it on again within seconds; an off made by hand stayed off in 5.5.1. Which of the two happened on the phone that morning is not known, one drop does not show that both are gone there, and a move between access points that keeps the network number is not covered before 5.5.2. 5.5.1 also calls the screen's way in **Trợ năng**, which is what the owner has to allow, and takes out the button that read text in a picture; the AI keeps `image_ocr`.

## Handoff — 25 December 2026, Codex in Debian

The phone runs AI Connector 5.5.0-poco/138 from [d48975e](https://github.com/khoa412729/POCO/commit/d48975e), installed at 07:23:39 on 25 December 2026. [Run 51690952416](https://github.com/khoa412729/POCO/actions/runs/51690952416) built it, ran 207 Android tests and signed it. Its install step then failed because the phone was not on Wi-Fi, so ADB was off. With Wi-Fi back, `tools/poco-release.sh install` was run in Debian on the same signed file. The installed SHA-256 `ab1cdd8f…5a64d` equals the signed artifact. Debian ran on through the install, and its runtime matches main in all 79 tracked files. Since 5.4.1 the app has a row for Codex Remote Control with its pairing code, a switch for PeerBridge and buttons that clear old lists; the pages that followed and updated other apps are gone. Evidence and limits: [command review](../audits/2026-12-24-POCO-Command-Review.md#on-the-phone).

## Handoff — 24 December 2026, what only the AI could reach

The phone runs AI Connector 5.4.1-poco/137 from [4930e30](https://github.com/khoa412729/POCO/commit/4930e30), installed by [51611568496](https://github.com/khoa412729/POCO/actions/runs/51611568496) at 22:19:51 on 24 December 2026. The build ran 221 Android tests, and the installed SHA-256 `3841eace…06f19` equals the signed artifact. Debian ran on through the install, and its runtime matches main in all 79 tracked files. Since 5.4.0, installed at 21:53 the same day, the app has the fixes from the review of every command, and ten things that only the AI could reach are in the owner's hands. 5.4.1 names Debian's jobs by what they do. Evidence and limits: [command review](../audits/2026-12-24-POCO-Command-Review.md#on-the-phone).

## Handoff — 24 December 2026, jobs that outlive a connection

The phone runs AI Connector 5.3.3-poco/134 from [d43f54c](https://github.com/khoa412729/POCO/commit/d43f54c), installed by [51561531075](https://github.com/khoa412729/POCO/actions/runs/51561531075) at 17:12:13 on 24 December 2026. Every command from Android into Debian now goes through a [job](../../embedded/README.md#jobs-that-outlive-a-connection), so its caller connects again after a drop and still gets all the output and the true exit code ([PR #62](https://github.com/khoa412729/POCO/pull/62)). The build ran 173 Android tests, and the installed SHA-256 `31eb728c…a3af47` equals the signed artifact. Debian ran on through the install. Remote access, screen, ADB and Debian read ready afterwards, `exec`, `exec-android`, `exec-android-tcp`, `pty` and input over `exec` worked, and no new crash was logged. All 79 runtime files in the Debian companion match `main`.

## Handoff — 24 December 2026, resting home scene

The phone runs AI Connector 5.3.2-poco/133 from [eb3c83e](https://github.com/khoa412729/POCO/commit/eb3c83e), installed by [51520462610](https://github.com/khoa412729/POCO/actions/runs/51520462610) at 12:54:20 on 24 December 2026. The home scene now rests after 4 s in which nothing happens: 30 frames a second at half the pace, or 60 while work runs. A touch, a tilt or news brings back the screen's full rate with the next frame. The launcher icon is the home page's sphere and its four ways on an emerald ([PR #48](https://github.com/khoa412729/POCO/pull/48)). The build ran 173 Android tests, and the installed SHA-256 `10853b0f…3ba125` equals the signed artifact. Remote access, screen, ADB and Debian read ready afterwards, the notification read "Sẵn sàng", and no new crash was logged. The runtime files did not change, so the Debian companion needed no update. SurfaceFlinger counted 9,539 frames of the scene from 13:18:04 to 13:22:57 with the app open, 32.7 a second on average, against about 35,000 at the full rate; none was dropped. Most were 33 ms apart, which is the resting rate; close to one in five of the slow ones came one 8 ms refresh early or late. Remote commands count as work and wake the scene, so measure it from the totals afterwards. The battery it saves has not been measured. The three device tests for the new screens passed on the phone from 13:42 to 13:43 on 24 December, on displays of their own while the launcher stayed on the main screen: `device_ui.py` through ADB and twice without it, `device_console.py`, and `device_geometry.py` at 900 × 1440. Four faults showed on the way, all in the tests: they did not know the running count on the work tab, compared the main screen with the lock screen, did not scroll to the list of jobs, and waited for a page of running work to stand still. While several commands run at once, that page moves its rows about once a second.

## Handoff — 24 December 2026, what is running

The phone runs AI Connector 5.3.1-poco/132 from [57055d1](https://github.com/khoa412729/POCO/commit/57055d1), installed by [51510848035](https://github.com/khoa412729/POCO/actions/runs/51510848035) at 11:49:07 on 24 December 2026. Every page and the notification now say what is running, the inner pages are rebuilt, the owner chooses the sound in the app, headings use Noto Serif Display, and the demo screens are gone, the former home among them ([PR #45](https://github.com/khoa412729/POCO/pull/45)). The build ran 172 Android tests, and the installed SHA-256 `7d4c6676…bf0d1b3f` equals the signed artifact. Remote access, screen, ADB and Debian read ready afterwards, the notification read "Sẵn sàng", and no new crash was logged. The owner tried it on the phone and accepted it the same day. In one stretch of that use SurfaceFlinger counted 36,237 frames of the scene, 8 ms apart, with none dropped, so it holds 120 per second. The scene keeps drawing at that rate while the app is open; its battery cost has not been measured. The three rewritten device tests in `runtime/tests` have not run on the phone yet. The Debian companion got those three files at 11:50:16, and all 79 tracked files match; the backup is `companion-4781ec6-20261224T045016.tar.gz` in the guest's Checkpoints.

## Handoff — 24 December 2026, new home screen

The phone runs AI Connector 5.3.0-poco/131 from [4781ec6](https://github.com/khoa412729/POCO/commit/4781ec6), installed by [51483525745](https://github.com/khoa412729/POCO/actions/runs/51483525745) at 08:42:34 on 24 December 2026. It brings the new home screen (emerald and mother-of-pearl, [PR #43](https://github.com/khoa412729/POCO/pull/43)); the former home is behind "Cài đặt", unchanged. The build ran 166 Android tests, and the installed SHA-256 `80739fb0…dfe4c6d3` equals the signed artifact. Remote access, screen, ADB and Debian read ready afterwards. The home screen's 120 frames per second and its sounds have not been checked on the phone yet: tap the name "AI Connector" to see the frame rate. The Debian companion got the three changed device tests at 08:43:24 and all 79 tracked files match; the backup is `companion-4866291-20261224T014324.tar.gz` in the guest's Checkpoints.

## Handoff — 24 December 2026, before the new home screen

The phone runs AI Connector 5.2.11-poco/130 from [c64da7b](https://github.com/khoa412729/POCO/commit/c64da7b), installed by [51098824447](https://github.com/khoa412729/POCO/actions/runs/51098824447) at 22:48 on 22 December 2026. The Debian companion got the runtime of 24 December at 02:14:57, plus one test file at 02:17:47 ([items C to F](../audits/2026-12-24-POCO-Phase-1-C-to-F.md)). All 79 tracked files match; the backup is `companion-b164eab-20261223T191457.tar.gz` in the guest's Checkpoints.

## Handoff — 22 December 2026, consolidated runtime

The phone runs AI Connector 5.2.11-poco/130 from [0e07350](https://github.com/khoa412729/POCO/commit/0e073501fa2c), installed by [50949670879](https://github.com/khoa412729/POCO/actions/runs/50949670879) at 09:06:42 on 22 December 2026. The Debian companion got the consolidated 27-module runtime of that commit at 09:08:53 and the runtime of [8326d21](https://github.com/khoa412729/POCO/commit/8326d2132d6f) at 10:16:52, with the file search fixes, one shared settle loop and working retries for refused clicks; see [phone acceptance](../audits/2026-12-22-POCO-Runtime-Map.md#release-and-phone-acceptance) and [the settle loop](../audits/2026-12-22-POCO-Runtime-Map.md#one-settle-loop).

## Handoff — 21 December 2026, AI Connector label

The phone runs AI Connector 5.2.11-poco/130 from [a7b5e7c](https://github.com/khoa412729/POCO/commit/a7b5e7c1415c) ([PR #21](https://github.com/khoa412729/POCO/pull/21)), installed by [50715430154](https://github.com/khoa412729/POCO/actions/runs/50715430154) at 09:46:27. Times in this section are ICT (UTC+7).

- **Release:** the build took 6 min 48 s and reported `OK (114 tests)`. `POCO_INSTALL=replaced`, installed SHA-256 `a3c323e9…7069a4c` equals the signed artifact, `POCO_TERMINAL_HANDOFF=returned`, `POCO_PRIMARY_SAMPLE=unchanged`. Version name and code stayed 5.2.11-poco/130.
- **Label:** `aapt2 dump badging` of the signed artifact reads `application-label:'AI Connector'`, and the foreground notification reads "AI Connector · Ready". The Accessibility and notification-access grants were kept.
- **After the install:** `computing status` read RDC `connected`, `vm_running` and launch `ready`. Debian kept boot `e62eda00`. The PeerBridge relay restarted at 09:46:18 with `relay.cjs` `2dda9019…`, and port 48765 answered.
- **Companion:** no `runtime/` file changed since 08d3a24, so the companion needed no sync.

## Handoff — 21 December 2026

POCO runs 5.2.11-poco/130 from [08d3a24](https://github.com/khoa412729/POCO/commit/08d3a24c44b3), installed by [50709402765](https://github.com/khoa412729/POCO/actions/runs/50709402765) at 08:54:38. Times in this section are ICT (UTC+7).

| Source | Actions | Evidence |
| --- | --- | --- |
| 08d3a24 | [50709402765](https://github.com/khoa412729/POCO/actions/runs/50709402765) | Replaced, SHA-256 `40cf159d…9b5b0ec7`, 114 tests, `POCO_TERMINAL_HANDOFF=returned`, `POCO_PRIMARY_SAMPLE=unchanged`. Receipt, signed artifact and installed APK agree. Debian kept boot `d0b4d98f` through the install |

- **08d3a24** ([PR #16](https://github.com/khoa412729/POCO/pull/16)):
  - Keeps Debian running when ttyd's WebSocket drops. This caused the stops at 22:50:38, 22:58:39 and 23:00:16 on 20 December; see [Terminal's connection to ttyd](../../embedded/README.md#guest-system-settings).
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
  - The restart had moved the tap subnet, and the relay had cached the phone's own tap address, so it connected to itself; see [PeerBridge relay](../../embedded/README.md#peerbridge-relay).
  - The fixed relay, now tracked as `embedded/peerbridge-relay/relay.cjs` (SHA-256 `2dda9019…`), was copied to the app's home at 09:10:50. POCO restarted it at 09:11:14.
  - `put` at 09:11:38 and `get` at 09:11:45 both returned `PASS` for 64 KiB, with SHA-256 `321eea8e…` matching both ways. The test files were removed from both ends.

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
  - Adds the [guest system settings](../../embedded/README.md#guest-system-settings), installed on the guest before the release.
  - Live check: `vm_open` with Terminal resumed on display 0 returned `terminal_shown`.
- **f3e6155** ([PR #12](https://github.com/khoa412729/POCO/pull/12)) adds the [PeerBridge relay](../../embedded/README.md#peerbridge-relay).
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

[Release 130](https://github.com/khoa412729/POCO/actions/runs/50379852053) installed 5.2.11-poco from [f8f78f5](https://github.com/khoa412729/POCO/commit/f8f78f552c481ee8a2ee83ac24e7bab5e721fe5c). The installed APK and the signed outputs for f8f78f5 and a56c6ad matched the [production digest](../../README.md), 88,609,824 bytes. The original install recorded an authenticated replacement. Its primary display sample was inconclusive. ADB synchronization, cache and paired serial matched on readback.

| Source | Actions | Evidence |
| --- | --- | --- |
| dae62f1 | [50420614933](https://github.com/khoa412729/POCO/actions/runs/50420614933) | Success, already installed |
| 4cb6936 | [50422006642](https://github.com/khoa412729/POCO/actions/runs/50422006642) | Runner lost during build, install never started |
| 1ec3b21 | [50422822647](https://github.com/khoa412729/POCO/actions/runs/50422822647) | Cancelled |
| fd82143 | [50423710139](https://github.com/khoa412729/POCO/actions/runs/50423710139) | Success, already installed, primary samples unchanged |
| a56c6ad | [50440338502](https://github.com/khoa412729/POCO/actions/runs/50440338502) | Success, already installed, primary samples unchanged |

The three later successful deploy receipts identify the same authenticated version and APK hash. No replay is needed. The [workflow](../../.github/workflows/poco-continuous-release.yml) now excludes documentation-only pushes. The [local intelligence research](../audits/2026-12-19-POCO-Local-Intelligence-Evidence-Map.md) and [v17 evidence](../audits/2026-12-19-POCO-LiteRT-LM-v17-Research.md) belong to a separate research app.

The [stable_screen fix](https://github.com/khoa412729/POCO/commit/e59466a0a9939aa68db64c0966c374d23a9b72e6) and its regression matched the deployed Debian companion. Run `python3 -B -m unittest discover -s runtime/tests` in the source checkout. The Kotlin command test needs the Android source tree. See [current open work](https://github.com/khoa412729/Fundamentals/blob/main/agent-harness/operational/POCO-PRE-UXUI.md#current-state).

## Historical handoff — 18 December 2026

[129](https://github.com/khoa412729/POCO/actions/runs/50237734609) completed through runner cleanup. The [installed digest](../../README.md) and both deployment and verification receipts were confirmed. Terminal stayed independent and guest boot identity held. On [128](https://github.com/khoa412729/POCO/actions/runs/50077684407) the runner channel failed after installation. Installed bytes were reconciled separately. Preserve [ADB recovery](https://github.com/khoa412729/POCO/commit/5bbc8d63958b074a261bc34ff189a1507030f552) and see the subsequent repair in the [Clean Foundation history](https://github.com/khoa412729/Fundamentals/blob/main/agent-harness/operational/archive/POCO-PRE-UXUI-history.md#execution-evidence--2026-12-17-utc).
