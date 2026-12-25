# Clean Foundation, items C to F

24 December 2026. The owner chose to finish items C, D, E and F of phase 1 before phase 2. Times are ICT (UTC+7). Nothing here needed a new app version.

## C. Storage and dependencies

87,515 files in the Debian workspace were hashed. A file was removed only when its SHA-256 matched a copy that stays, or when it is a Gradle intermediate whose sources and built APK stay. Each place has a `dedup.receipt`.

| Removed | Size | Kept |
| --- | --- | --- |
| `prefix`, `termux-packages` and `smoke` in `Environments/native-upstream-463d499` | 325 MB | All 1,918 files are in `candidate.zip` or `poco-native-463d499`. The release script reads only those two |
| Signed and unsigned APK of `a56c6ad` | 169 MB | Identical APKs of `f8f78f5`; checksum file, receipts and log of `a56c6ad` |
| `app/build/intermediates` of two finished research apps | 184 MB | Sources and debug APKs |
| `/data/local/tmp/nova-upstream-463d499` on Android | 96 MB | 12 files in `poco-native-463d499`, one in the guest, `host.cjs` in Git at `071f98d` |

- About 774 MB in total. Free space in Debian went from 27,962 to 28,650 MB.
- `Migration/termux-private` looks like leftover data but holds the live runtime: `Runtime/POCO-Agent` resolves into it. Do not delete it.
- Copies in the runner's work folder and Gradle's cache come back with every build and were left.
- **Removed later that day, with the owner's agreement:** the APKs of the 20 oldest releases (57 files, 3.2 GB). The three newest (`c64da7b`, `dcf73a6`, `48bef4c`) and the signing reference stay, and so do all logs and receipts.
- **Removed after 13:00 the same day, with the owner's agreement (3.2 GB):** 10 app builds from 5.2.0 to 5.2.5 in `Checkpoints/android-staging-20261219`, the two 5.2.7 terminal test builds, the APKs of `c64da7b`, `dcf73a6` and `48bef4c`, npm's cache, the rebuildable LiteRT caches in Debian and in `poco-npu/cache`, 71 sandboxes of agent test runs and the old `nova-*` test logs and screen dumps on Android. The APKs of `4781ec6`, `57055d1` and `eb3c83e` and the signing reference `NOVA-5.2.7-arm64.apk` stay. The list is in `Checkpoints/cleanup-20261224.receipt`; Android's install logs moved to `Checkpoints/android-staging-20261219/nova-update-logs`.
- **Removed at 13:16, with the owner's agreement (684 MB):** 20 older builds of the research app (v20, the installed one, stays in `research-v20`), the unsigned APKs of `4781ec6`, `57055d1` and `eb3c83e` (the signed ones stay), and the three Xiaomi AI APKs copied from the phone's own system apps. Same receipt.
- **Also removed:** the 15 compiled pieces of the 1.7B model (`p17`, 2.9 GB). Each was first rebuilt from the joined model with an identical SHA-256; offsets, headers and logs are in `p17-small` (1 MB). The models themselves (5.7 GB) stayed for phase 5 until 25 December, see below.

### 25 December: leftovers from before AI Connector

The owner agreed to all of it, the research models and the Wild Rift pictures included. Sizes and paths are in `Checkpoints/cleanup-20261225.receipt` in Debian.

| Removed | Size | Kept |
| --- | --- | --- |
| APKs of `10b1a89`, `d43f54c`, `eb3c83e`, `57055d1` and `4781ec6`, and the unsigned ones of `bcbaac1`, `d48975e` and `4930e30` | 1.0 GB | Signed APKs of 5.5.1, 5.5.0 and 5.4.1; every log, receipt and checksum |
| `Migration/termux-private/AI-Workspace/Sandbox`: DroidPilot and NOVA trees, probes, five clones of other projects | 0.3 GB | 3,515 source and text files, each compared, in `Checkpoints/old-sandbox-source-20261225.tar.xz` (2.7 MB); commit `64bf001` in `Migration/recovery/recovery/native.bundle` |
| Runner installer, the runner's old NOVA checkout, two worktrees of 17 December, five stale worktree entries | 0.13 GB | Their commits are on main |
| Research models and downloaded libraries in Debian, in the app's private folder, in `poco-npu` and in the test app | 14.7 GB | Code, logs, receipts, `p17-small`, `sk17.tar`, the small native tools with their libraries, probe v20. A new trial downloads the models again and rebuilds them |
| Test app `local.poco.research` v20 with its data: about 3,700 raw request, answer, task and checkpoint files | 80 MB | Its APK in `Knowledge/Local-Intelligence/research-v20`. 186 of its 198 tasks are also in `research-local-intelligence-20261221`; the raw files of the other 12 are gone |
| 2,162 Wild Rift pictures under `acceptance-runs` | 0.6 GB | JSON receipts and scripts. The receipt of 17 December counts 1,304 accepted pictures in Google Drive |
| Test files on Android: Shizuku, probes, NOVA screen dumps and pictures, empty folders in Download | 21 MB | `poco-avf-vision-*` in Download, last used on 23 December |
| Settings of the app-updates pages that 5.5.0 removed | 3 KB | Their text, in the receipt |

- `Migration/termux-private/poco-workspace` still holds the live runtime, and `Repositories/POCO` holds eight branches that exist nowhere else. Do not delete them.
- Android's free space went from 275 to 290 GiB, and Debian's disk holds 9.8 GiB instead of 15.
- Afterwards the runtime was connected with every part ready, no Debian service had failed and no job was open.
- Android's notification settings still list "Production Vision" and "Streaming Vision Lab", two features removed long ago. The source now deletes both entries when the service starts, so they go with the next app version. All 216 Android tests pass on the phone's own build tools; the new one failed before the change.

## D. Shared primitives

The catalog advertises eight. Only two had a caller inside the runtime; the others came from one earlier upload job and had only unit tests with made-up input. [device_primitives.py](../../runtime/tests/device_primitives.py) now runs all eight on ordinary files: it writes 26 text files, opens their folder in Android's file browser on a background display and finds four of them. It passed on the phone at 02:05 in 88 s and removed its files.

| Primitive | Caller in the runtime | Shown live on 24 December |
| --- | --- | --- |
| `isolated_surface` | Background sessions | Host for the file browser; the main screen was not used |
| `region_ocr` | Picture reading | Folder titles and file rows |
| `ordered_navigation` | None | Four files; the search turned back for a row that a long swipe had passed |
| `transition_recovery` | None | Waits for three screens. The repeat tap was not needed, so only unit tests cover it |
| `document_picker` | None | Two folders opened by picture, four files confirmed in the accessibility tree |
| `artifact_integrity` | None | 26 files copied and checked; a second pass rewrote none |
| `parallel_pipeline` | None | 26 files produced by four workers |
| `knowledge` | Served by the catalog | Names every advertised function |

New in the guide: OCR can lose the dot in a file name (`Zulu.txt` was read as `Zulutxt`), so scroll by the word and take the exact row from the accessibility tree.

## E. Names

- The build and release scripts read only `POCO_*` names. Nothing on the build machine set the old ones.
- The enrollment guide uses today's labels. Two UX briefs from 15 December moved to the [archive](../archive/).
- [README](../../README.md) lists the old identifiers that stay, because stored state, signing or enrollment on the phone depends on them.
- **Kept:** the runner stays `NOVA-POCO`. The owner agreed on 24 December that renaming it brings nothing.

## F. Defects

| Item | Result |
| --- | --- |
| Phone reported lost after a reconnect | **Fixed.** Debian's adb 34.0.5 sometimes loses a new TLS connection during its handshake. The runtime tried once and gave up. It now tries up to five times for this one answer; a closed port still fails at once (18 ms). With 40 fresh servers, 9 first connections were lost and all 9 recovered |
| Debian stop at 01:25 on 24 December | **Explained, not a POCO fault.** A tap on Terminal's own icon moved its window to the main screen 5 s after the start. Android rebuilt the window and stopped the machine. A second tap crashed Terminal; the third worked. Open Terminal from AI Connector instead |
| Dropped connections to Debian (ttyd, SSH) | **Explained.** They come with a change of the phone's network; see [the guest guide](../../embedded/README.md#guest-system-settings). Debian keeps running |
| Debian I/O stall | Did not recur: no hung task or I/O error in the last five boots |
| Session recovery | Passes on both routes with the installed runtime. Runs that stopped did so on the check that the main screen or the display list is unchanged: someone used the phone, or another test of ours opened a display. The check now says so |
| Sharp | Version 0.35.6 wrote, resized and read back a picture in 1.1 s with every pixel right |
| Latency | Median 9.2 ms for a ping from Debian to the app, 90% under 15.5 ms (30 calls). It was 11.25 ms after release 129 (8 calls) |
| Source and runtime | Debian had no local edits. After the copy at 02:17:47 all 79 tracked files equal this change |
| Input | Accepted in [item H](../acceptance/2026-12-22-Clean-Foundation-Acceptance.md): typing through the keyboard works only on the display in use, an Android limit. Not measured again |
| Duplicate job logic | Cancelled jobs and repeated requests go through one journal since [29a00a2](https://github.com/khoa412729/POCO/commit/29a00a2). Not measured again |

## Tests

129 Python and 26 Node tests pass offline. The changed build scripts were run in full on the phone in a separate folder: 160 Android tests pass, the release APK builds, and the packaged runtime has the same hash as the installed one (`9d35d679…`). That APK was not installed and was deleted with the folder.
