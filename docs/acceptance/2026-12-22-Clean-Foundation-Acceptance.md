# Clean Foundation: integrated acceptance (item H)

22 December 2026, Vietnam time (ICT, UTC+7). Item H of the [Master Plan](https://github.com/khoa412729/Fundamentals/blob/main/agent-harness/operational/POCO-PRE-UXUI.md), run by Claude Code on the owner's phone with one approved installation. The phone was locked and its screen off for the whole run; apps opened on background displays.

## Artifact

| What | Value |
| --- | --- |
| Source | `dcf73a6` on `main` and `rebirth` |
| Release | [run 51089991516](https://github.com/khoa412729/POCO/actions/runs/51089991516), 156 Android tests on the phone |
| Installed | AI Connector 5.2.11-poco (130), SHA-256 `a7aee4c6…c7c`, signed with the existing key, `POCO_INSTALL=replaced`; authenticated and the Terminal window handed back |
| Debian | All 77 runtime files equal `dcf73a6`. Five test files were then replaced by the corrected ones below; backup `companion-dcf73a6-*.tar.gz` |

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
| One plan over five apps | Calculator, Gallery, Settings and File Manager, two text files opened and read, one checksum | 15 of 16 steps in 51 s |
| Typing | `device_native_input.py` | TYPING |

The sixteenth step looked for "Wi-Fi" in a picture of the Settings page, where at most 9 pixels of that row are visible. It stopped with `PARTIAL` and `OBSERVATION_UNVERIFIED`, which is the right answer. OCRLINE

## Speed against 16 December

Single runs, so small differences mean nothing. In December the runtime ran in Termux on the phone; now it runs in the Debian guest and reaches the app over SSH.

| Measure | [16 December](2026-12-16-Production-Stabilization.md) | Now |
| --- | ---: | ---: |
| Eight questions on one connection | 93 ms | 184 ms |
| Eight questions, a new process each | 2,934 ms | 4,189 ms |
| 128 KB there and back, one connection | 1,054 ms | 1,897 ms |
| 128 KB there and back, a new process each | 5,929 ms | 7,633 ms |

## Corrected here

Only tests needed a change; the product code did not.

- Five phone tests took the main app from the window on top. On a locked phone that is System UI, so they stopped before testing anything. They now ask Android which app is on the main display.
- `device_computing.py` looked for `/sdcard/Download`, which Debian does not have. It now uses the runtime's own Downloads folder.

## Not covered

- AI Connector's own screens (`device_ui.py`, `device_console.py`, `device_geometry.py`): they open the app's main screen, which the working rules exclude.
- A restart of the phone. The last one is recorded for 20 December.
- Downloads and installs of other apps, messages to people, and long runs over hours.
