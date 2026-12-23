# POCO commands and states: map and proposal

Date: 22 December 2026, Vietnam time (ICT, UTC+7). Source read: `61e25ac` (`main`); the app code equals the installed `0e07350`, and the Debian code equals the installed `8326d21`. This covers item G of the [Master Plan](https://github.com/khoa412729/Fundamentals/blob/main/agent-harness/operational/POCO-PRE-UXUI.md).

**Status: implemented and installed on 22 December 2026.** The owner approved all three steps and one installation; see [what was built and measured](#result). The sections before it describe the source as it was at `61e25ac` and come from reading it. Repeat their counts with [`inventory.py`](evidence/2026-12-22-command-inventory/inventory.py) in a checkout of that commit; it does not read the new table.

## In short

- Commands are defined in four places by hand. The app's own list gives 72 names and no arguments.
- Several failures are reported as completed, and "ready" is worked out in at least six places with different rules.
- Proposal: define each command once, where it runs, and serve all of them in one shape. Map every result to the five words the app already has. Work out readiness once, in the app.
- No command is removed, and no permission check, confirmation or limit is added.

## Where commands are defined today

| Place | What it holds | Arguments described? |
| --- | --- | --- |
| `NativeCapabilities.operations` | 72 app operations (files, OCR, apps, audio, notifications, ADB, Debian) | No |
| `UniversalExecutionCore.executeCommand` | 20 wire commands, 22 screen actions such as `click` and `swipe_xy`, and the navigation keys | No; the screen actions are in no catalog |
| `runtime/commands.json` | 31 client names for 18 of the wire commands | No |
| `agent_gateway.CAPABILITIES` | 34 plan operations in Debian | Yes, with types and outputs |

Further hand-kept lists depend on these: five name lists in `WebSocketCommandServer` choose which queue runs a command, `unified_runtime.catalog` repeats the 12 background-display operations, and `embedded/poco.cjs` lists its own actions.

- All 72 names match the code that runs them. The names are not the problem; the missing description is.
- The only text that names nearly all of them (69) is the old [UX proposal](../archive/NOVA-UX-OVERHAUL.md) of 15 December. The current README names 7.
- 33 of the 72 have no caller in the repository. An AI client can still send them, so this is not evidence that they are unused.

## Where the reported state is not true

1. **Failures that read as completed.** `installExecutionStatus` returns `COMPLETED` when a result has neither `install_state` nor `outcome_verified`. So these answer `success: true`, `COMPLETED`:
   - `adb_connect` when no connection was made (only `connected: false` and `last_error` show it);
   - `connectivity` with `restore` when Android denied or rejected the change;
   - `computing` when it returns `error`, for example `RUNTIME_NOT_READY` or a refused Debian connection.
2. **The status light on the home screen.** Its color follows only the local listener. It stays green while the title next to it says "Reconnecting" or "Partially Connected".
3. **"Ready" has several meanings.** `ConnectionForegroundService.summary` needs remote access, Accessibility and ADB, plus Debian when it is set up. It does not check for a readable window, so the title can say "Ready" while the Accessibility line says "window unavailable". `MainActivity`, `RuntimeHealth.catalog`, Python `production_status`, `poco_connect.snapshot` and `interaction_status` each use other rules.
4. **Errors lose their cause.** Every capability call that throws gets one of four sentences. A missing `sha256` and a wrong state both read "Invalid capability arguments or current state mismatch", although the code knows which argument it was.
5. **Clients compare English sentences.** At least 15 checks in 9 runtime files decide what to do from the app's error text. One sentence has already drifted: the runtime expects "Accessibility service is not running…", and the app now says "Accessibility is disabled…". An earlier check on the same path hides this today. Only three codes exist for refused requests.
6. **A status question can wait behind a download.** `computing`, `connectivity` and `apk_status` share one single-worker queue with downloads (client limit 600 s) and OCR. The default client limit is 18 s, so such a question can time out while the phone is fine. Not measured.

## Proposal

**Step 1. One description per command.**
- In the app, replace the name list and the five queue lists with one table: name, group, arguments with types, whether it only reads, and its queue. Include the wire commands, the screen actions, the job actions and the actions of `computing` and `connectivity`.
- `catalog` keeps its present `operations` field and adds the descriptions. `--discover` returns the app's and Debian's commands in the same shape.
- Debian's 34 operations stay where they are, already described.
- "Only reads" is information for clients and for choosing a queue. It does not block or ask anything.
- Status questions get the status queue, which settles point 6.

**Step 2. One vocabulary for results.**
- Use the existing five words everywhere at the top level: `DISPATCHED`, `COMPLETED`, `PARTIAL`, `PENDING`, `FAILED`. Job, install and plan records keep their detailed words and map to these in one place.
- Correct the three cases in point 1.
- Give every failure a short code, and name the argument when one is wrong. Clients then compare codes. The sentences stay for people.

**Step 3. One readiness report.**
- The app works out one report: remote access, screen control, ADB, app shell, Debian, jobs and permissions. Each part says ready, starting, off, needs the owner or failed, with a code.
- The home screen, the notification, `catalog`, `core_info` and the Debian runtime read that report. The light follows the same result as its title.
- Existing screens keep their layout. New screens belong to phase 2.

## Choices considered

| Choice | For | Against |
| --- | --- | --- |
| **Define each command where it runs, serve one shape** (proposed) | Always matches the installed version. `--discover` already asks the app | The app's commands cannot be listed while it is unreachable |
| One shared JSON file for app and Debian | One file to open | The Debian copy is updated separately, so it can describe another version than the one installed |
| Keep the lists and only add a comparison test | Smallest change | Still no arguments, and the states stay wrong |

## What it gives later work

- **UX/UI (phase 2):** screens can show real states and build their actions from the same list.
- **Local assistant (phase 5):** the table supplies tool descriptions. A small model still needs a short selection, not all commands; see the [research summary](2026-12-22-POCO-Local-Intelligence-Summary.md).

## Not proposed

Removing any of the 72 operations, any new permission step or limit, a new dashboard, new wording or language on the screens, or changes to Android's own checks.

## Risks and checks

- Step 2 changes what some callers receive. `embedded/poco.cjs`, `poco_connect`, `provision_debian` and `tools/deploy.py` read `computing` or `connectivity` results, so they change in the same release and get tests first. For one release the app sends both sentence and code, because the app and the Debian copy are not replaced in the same second.
- Tests before release: each listed command runs, each command that runs is listed, declared arguments equal those the code reads, every state maps to one of the five words, and each point above has a test that fails on today's source.
- Baseline on this source, without a phone: 95 Python and 12 Node transport tests pass. The Android tests run in the release build.
- One release at the end for all three steps, then the Debian copy, then a check on the phone: `--discover`, one plan, one failed ADB connection, one status question during a download, and the home screen while remote access reconnects.

## Result

[#36](https://github.com/khoa412729/POCO/pull/36) holds the change. Release [`48bef4c`](https://github.com/khoa412729/POCO/actions/runs/51086426134) installed it at 21:53:33 ICT, still as version 5.2.11-poco (130). The Debian copy followed at 21:54, with a backup of the 17 replaced files (`companion-7cd0262-20261222T145426.tar.gz` in the guest's `Checkpoints`); all 77 runtime files then matched the release.

**What a client sees now**

- `catalog.commands` lists 149 entries: the 72 app operations, the wire commands, the screen and job actions, and the actions of `computing` and `connectivity`. Each has its name, group, arguments with types, whether it only reads, and its queue. The table is [`CommandCatalog.kt`](../../app/src/main/kotlin/com/mobilemcp/pro/service/CommandCatalog.kt). `--discover` shows these and Debian's 34 operations in one shape.
- Every answer has one of the five words. A failure adds `code`, and `data.argument` when an argument is at fault. The [README](../../README.md) describes both.
- `catalog`, `core_info` and Debian's `runtime_status` carry `readiness`. The home screen title, its light and the notification use the same report. **The light is now yellow while the title says "Partially Connected" or "Reconnecting"**, for example on mobile data without ADB.

Found while writing the tests, and corrected: three install commands read an argument, `user_action`, that no list mentioned, and a cancelled install session was reported as failed.

**Measured on the phone (locked, on Wi-Fi)**

| Check | Result |
| --- | --- |
| `--discover` | 149 app and 34 Debian entries, one shape; the 72 operations equal those in the table |
| One plan of two steps | `COMPLETED` |
| Failed ADB connection (port 1) | `FAILED`, `ADB_NOT_CONNECTED`, `connected: false`; then reconnected by discovery in 284 ms |
| Six wrong requests | Each `FAILED` with `INVALID_ARGUMENT`, `STATE_MISMATCH` or `UNKNOWN_COMMAND` and the argument, for a job `steps[0].target` |
| Status questions during a 12.8 MB download (8.9 s) | 33 rounds of three questions, slowest 47 ms |
| Readiness while the app restarted | "Starting" and yellow from 21:53:36, "Ready" and green from 21:53:48; the notification showed the same title within about 3 s |

Tests: 156 Android (also run on the phone by the release), 107 Python, 17 transport, 9 host, 12 packaging and 8 deploy tests pass.

**Not checked:** the home screen itself was not opened, because the owner's screen is left alone; its title and light come from the tested report. "Reconnecting" and "Partially Connected" were tested without the phone only.

**Left over**

- For about 7 s after a restart the Debian part said `failed` instead of `starting`; the title was right. Corrected in the source after this installation, so it reaches the phone with the next release.
- A plan that Debian rejects before running it still ends in a Python error without a code.
- The app keeps sending sentences next to codes. The clients' fallback for an app without codes can go once the next release is installed.
