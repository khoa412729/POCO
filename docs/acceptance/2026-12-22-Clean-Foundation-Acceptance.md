# Clean Foundation: integrated acceptance (item H)

22 December 2026, Vietnam time (ICT, UTC+7). Item H of the [Master Plan](https://github.com/khoa412729/Fundamentals/blob/main/agent-harness/operational/POCO-PRE-UXUI.md), run by Claude Code on the owner's phone with one approved installation. The phone was locked and its screen off for the whole run; apps opened on background displays.

## Artifact

| What | Value |
| --- | --- |
| Source | `dcf73a6` on `main` and `rebirth` |
| Release | [run 51089991516](https://github.com/khoa412729/POCO/actions/runs/51089991516), 156 Android tests on the phone |
| Installed | AI Connector 5.2.11-poco (130), SHA-256 `a7aee4c6…c7c`, signed with the existing key, `POCO_INSTALL=replaced`; authenticated and the Terminal window handed back |
| Debian | All 77 runtime files equal `dcf73a6`. The corrections below were then copied from `a94faf6`; backups `companion-dcf73a6-20261222T151616.tar.gz` and `companion-01b0e56-20261222T152001.tar.gz` in the guest's `Checkpoints` |

## Results

| Area | Check | Result |
| --- | --- | --- |
| Connections | `device_connectivity.py`, over ADB and over the app shell | Pass |
| Debian | `device_computing.py`: UTF-8, exit codes, terminal resize, four parallel channels, file copy both ways | Pass, 8 s |
| Files and receipts | `device_receipts.py`: 34 operations found, resume in another process, worker killed after the first step, resumed upload | Pass, 23 s |
| Apps in the background | `device_production.py`: Clock tabs, five window pictures, Android version in Settings; over ADB and over the app shell | Pass, 17 s and 26 s |
| Lost connection | `device_transport.py`, fixed and automatic route: private ADB server cut, display recreated, no tap repeated | Pass, 8 s and 15 s |
| Lost display process | `device_recovery.py adb` and `embedded` | Pass |
| Accessibility off and on again | `device_recovery.py rebind` and `cancel`, `device_routing.py`: a running job waits, resumes or cancels with its receipts; settings restored | Pass |
| One plan over four apps | Calculator, Gallery, Settings and a file manager; two text files opened, one read and its checksum compared | 15 of 16 steps, 51 s and, after the correction, 63 s |
| Typing | `device_native_input.py`: Vietnamese text set, selected and read back on a background display passes. Typing through the keyboard connection does not, locked or unlocked: Android gives the keyboard to one display at a time, and it was on the main one | Pass for setting text; the keyboard route is limited to the display in use |

The sixteenth step looked for "Wi-Fi" in a picture of the Settings page, where at most 9 pixels of that row are visible. It stopped with `PARTIAL` and `OBSERVATION_UNVERIFIED`, which is the right answer.

## Speed against 16 December

Single runs, so small differences mean nothing. The likely reason for the slower numbers is the route: the runtime moved from Termux on the phone to the Debian guest and now reaches the app over SSH.

| Measure | [16 December](2026-12-16-Production-Stabilization.md) | Now |
| --- | ---: | ---: |
| Eight questions on one connection | 93 ms | 184 ms |
| Eight questions, a new process each | 2,934 ms | 4,189 ms |
| 128 KB there and back, one connection | 1,054 ms | 1,897 ms |
| 128 KB there and back, a new process each | 5,929 ms | 7,633 ms |

## Corrected here

- **A plan could not start from an unreadable page.** With the phone locked, the last page of the file manager on the background display gave no readable window. Every following plan then stopped with `NO_ACCESSIBLE_WINDOW` before its first step, even when that step opens another app. The runtime now lets steps that open their own app start. Steps that work on the open page still report the reason. From the same stuck page the plan then ran; its first step took 18 s instead of 5 s because the app first waits for the unreadable window.
- **Phone tests on a locked phone.** Four tests took the main app from the window on top, which is System UI on a locked phone, and stopped before testing anything. They now ask Android which app is on the main display.
- **Downloads in Debian.** `device_computing.py` looked for `/sdcard/Download`, which Debian does not have. It now uses the runtime's own Downloads folder.

The first two are Debian files, so the installed app did not change. Python: 109 tests pass.

## Not covered

- AI Connector's own screens (`device_ui.py`, `device_console.py`, `device_geometry.py`): they open the app's main screen, which the working rules exclude.
- A restart of the phone; it last started on 21 December, about 09:05.
- Downloads and installs of other apps, messages to people, and long runs over hours.
