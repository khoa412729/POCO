# POCO runtime map and consolidation proposal

Date: 22 December 2026, Vietnam time (ICT, UTC+7). Source read: `efa9c6e`, the commit of the installed APK. This covers items A and B of the [Master Plan](https://github.com/khoa412729/Fundamentals/blob/main/agent-harness/operational/POCO-PRE-UXUI.md). It is a source reading: nothing ran on the phone. The map and the proposal describe the source before any change. The owner approved steps 1 and 2 on 22 December; see [Implementation](#implementation-of-steps-1-and-2).

"Used" below means reachable from the entrypoints that README, the app, the guest units or the release scripts call. Reachability was computed per function from the syntax tree and checked by text search over the repository. It does not prove that nobody runs a module by hand.

## What the map shows

- `runtime/` has 34 Python modules and 6,708 lines. `unified_runtime.py` is the only general entrypoint and reaches 31 of them. The other three are run by hand: `native_bridge.py` (file transfer), `provision_debian.py` (first enrollment) and `messenger_task.py`.
- 24 modules also have their own command line. Most of those only run a self-test or an old acceptance suite.
- 969 lines inside the modules are self-tests, suites and fixtures.
- 28 modules form one import cycle. Imports placed inside functions hide it, so the code loads, but no layer can be changed or tested alone.
- Seven places keep their own plan or progress record:

| Layer | What it adds | Record | Runs seen by 16 December |
| --- | --- | --- | --- |
| `unified_runtime` + `agent_gateway` | Typed plan of 34 operations, checkpoint, resume | `unified-runs`, `gateway-runs` | 82 and 127 |
| `adaptive_task` | Branches between plans, final goal check | `adaptive-runs` | 7 |
| `goal_agent` | Four goal kinds, each expanded to a fixed short plan | `agent-runs` | 3 |
| `goal_runtime` | Eight Vietnamese phrases mapped to `navigate`, tab tables for Gallery and Calculator | Uses `unified-runs` | Not separated |
| `exploration_runtime` | Three pages of the MIUI calculator, own plan runner | `exploration-checkpoint.json` | 1 checkpoint |
| `messenger_task` | Draft or send to the owner's own chat | `task-runs` | 8, no send attempted |
| `acc_mobile` | ACC request adapter with five actions | `acc-receipts.sqlite3` | Not counted |

  Counts come from [Audit IV](2026-12-15-Audit-IV-Execution-Intelligence.md) and [Audit VII](2026-12-16-Audit-VII-Capability-Utilization.md). They include tests and have not been refreshed. The Android job engine (`NativeJobEngine.kt`) is a separate, native layer and stays.
- The [v20 research agent](https://github.com/khoa412729/POCO/pull/24) works on the phone without any of these Python planners. Its tools use Android `observe`, native capabilities and shell input directly.
- AVF Vision V2, the Python peer bridge, Tasker and the bootstrap trials named in item B are already gone from the source. PeerBridge's Android relay is in use and stays. Termux remains in build helpers, in historical documents and in one fallback branch of `agent_gateway.search_download_row`, which uses the old `rish` shell when it is installed.

## Findings that affect the work

1. **`main` was behind the phone.** The guard change ([#23](https://github.com/khoa412729/POCO/pull/23)) went straight to `rebirth`, so `main` lacked the installed source and a later fast-forward release would have been refused. The pull request that adds this file merges `rebirth` back into `main`.
2. **One runtime test failed on the installed source.** It still expected a locked screen to withhold UI operations, which #23 changed on the owner's instruction. The same pull request updates the test. The release pipeline runs the Android unit tests but none of the Python or Node runtime tests, so nothing reported it.
3. **The guest copy is separate.** The Python runtime in Debian is copied by hand and an APK release does not update it. Whether it already has the Python part of #23 was not checked.
4. **The ACC file is load-bearing.** `ui_agent.py` reads the supported protocol numbers from `ACC-mobile-contract.json`. They must move before that file can go.

## Proposal

**Step 1. Remove what only ACC, tests or nobody uses.** 34 to 31 modules.
- Remove `acc_mobile.py`, `ACC-mobile-contract.json`, `messenger_task.py`, `workflow.py`, the Messenger goal in `execution_engine.py` and the Messenger commands in `legacy.cjs` and `commands.json`. Keep the protocol numbers in `ui_agent.py`.
- Move offline self-tests to `runtime/tests/`. Remove suites that drive Gallery, Calculator, Clock or the old lab screen.
- Remove helpers without a caller: `await_control`, `verified_click`, `wait_label`, `save_capture`, `wait_stable`, `submit_reviewed_search`, `chrome_blank_search`.
- Keep the shared primitives that [RUNTIME-LEARNED](../../runtime/RUNTIME-LEARNED.md) advertises, even where no module calls them.
- **Capability lost:** drafting or sending a Messenger message to oneself through a ready-made command. General UI operations can still do it.

**Step 2. Keep one planner.** 31 to 27 modules.
- Keep `unified_runtime` for plans and `adaptive_task` for branches.
- Remove `goal_agent`, `goal_runtime` and `exploration_runtime`. Move the Gallery and Calculator tab tables to `adaptive_navigation`, because the matching rules of the generic tab reader do not cover those two layouts.
- Move the two helpers still used from `recipe_runner` to `graph_runner` and remove the rest.
- **Capability lost:** the eight fixed Vietnamese phrases, `--goal-*` commands and direct navigation to three converter pages. An AI client can send the equivalent plan.

**Step 3. Untangle the layers.** No behavior change.
- Five modules import owner limits through `agent_gateway`. Reading them from `autonomous_runtime`, where most are defined, splits the cycle left after step 2 from 23 modules into groups of 9, 3 and 3.
- Then reduce the separate "wait until the screen is stable" loops to `settled_window`, one caller at a time.

Steps 1 and 2 take about 1,700 of 6,708 lines out of the runtime modules. Some of that moves to the test folder.

**Not proposed.** Merging the vision modules: they use different techniques and no accuracy comparison supports dropping one. Merging small files only to lower the count. Any new framework.

## Order and checks

1. Before removing anything, list the run folders in the guest, read-only, to see whether `goal_agent`, `adaptive_task` or `messenger_task` had real use after 16 December. Wait until the v20 research queue on the phone has finished.
2. One pull request per step. Run the Python and Node runtime tests before and after.
3. Changes to `legacy.cjs` and `commands.json` ship inside the APK, so step 1 needs one release. The Python part needs a copy to the guest with a blob comparison.
4. On the phone, check `--discover`, one plan, one adaptive plan, tab navigation in Clock, Gallery and Calculator, and one virtual-display session.

## Implementation of steps 1 and 2

Source work of 22 December 2026, on top of `b54bf7a`, merged as [PR #26](https://github.com/khoa412729/POCO/pull/26) (`0e07350`). Released, copied to the guest and run on the phone the same day; see [Release and phone acceptance](#release-and-phone-acceptance).

| | Before | After |
| --- | --- | --- |
| Python modules in `runtime/` | 34 | 27 |
| Lines in those modules | 6,708 | 4,800 |
| Python tests | 69, plus 19 in-module self-tests | 86 |
| Node runtime tests | 13 | 12 |
| Typed operations | 34 | 34 |
| Client command names | 37 | 31 |

Use on the phone, read on 22 December without changing anything:

- The newest record is from 13 December in `agent-runs`, 15 December in `task-runs` and `gateway-runs`, 14 December in `universal-receipts.jsonl` and 13 December in the learned tab and converter routes.
- `acc-receipts.sqlite3` gained one row on 18 December and one on 19 December. Both match runs of `tests/device_receipts.py`, by request ID format and by the plans written in the same seconds.
- No crontab entry, systemd unit, shell history line or script of the ACC in the guest names a removed module or command. Old copies and checkouts do.
- Before this release the guest runtime equalled `08d3a24`: the Python part of PR #23 (`agent_gateway`, `realtime_runtime`, `ui_agent`) had not been copied there.

Differences from the proposal:

- `universal_runtime.navigate` and `exact` also had no caller and are gone. So is the second command line of `agent_gateway.py`; `unified_runtime.py` accepts the same plans.
- Leaving a converter page before a calculator tab change is kept in `adaptive_navigation`, because `calculator.standard` depended on it. Only the `converter.*` goals are gone.
- The removed goal test for resuming without replay now covers an ordinary plan.
- `--discover` no longer returns `acc_mobile`, `messenger_self_configured` or `goal_agent`, and `adoption_revision` is 8.
- Run records already on the phone (`agent-runs`, `task-runs`, `gateway-runs`, `acc-receipts.sqlite3`) are left in place. An unfinished goal task from `agent-runs` can no longer be resumed.

### Part of step 3, prepared while the phone was in use

- Owner limits are read from `autonomous_runtime`, where they are defined. The cycle of 23 modules is now three groups of 5, 3 and 2, counting imports inside functions; no cycle remains between top-level imports.
- The Xiaomi and Chrome search routes and the advertisement overlay code are gone from `execution_engine.py`. No typed operation reached them. The two remaining routes give the same steps as before on scripted screens.
- The `rish` branch is gone. File search always sends Enter through the shell that Debian already uses.
- The 34 typed operations and the rest of `--capabilities` are unchanged. The modules now have 4,730 lines and the Python tests number 87.

The separate stable-screen loops were left for runs on the phone; see [One settle loop](#one-settle-loop).

## Release and phone acceptance

22 December 2026, ICT.

**App.** [Run 50949670879](https://github.com/khoa412729/POCO/actions/runs/50949670879) built `0e07350` and replaced the app at 09:06:42, version 5.2.11-poco/130. The installed APK, the signed artifact and `deploy.receipt` agree on SHA-256 `01b16edd…02d4b7`. Debian kept its boot (`60489967`), and the runner was active afterwards.

**Companion.** Copied at 09:08:53 from `08d3a24` to `0e07350`: 13 files added, 25 changed, 8 removed. The files on the phone were compared with `08d3a24` first and none had local edits. All 75 tracked files then matched. The 33 replaced or removed files are in `~/AI-Workspace/Checkpoints/companion-08d3a24-20261222T020853.tar.gz` in the guest. Private and untracked files were left alone.

**Checks in the guest and on background displays:**

| Check | Result |
| --- | --- |
| Offline tests in the guest | 84 of 87 Python and 11 of 12 Node tests pass. The other four read the Kotlin source, which the companion folder does not have; all pass in a checkout |
| `--discover` | Connected, 34 typed operations, `adoption_revision` 8, no removed entry |
| `tests/device_receipts.py` | Passed: discovery with 31 client commands, a typed plan, resume after a killed worker, an adaptive plan, and a file round trip with resume |
| Gallery tabs | Photos to Collections and back; asking for the current tab does nothing |
| Calculator tabs | Standard to conversion and back, also from the open "Độ dài" page |
| Settings routes | About, Wi-Fi, Bluetooth and back to the overview |
| Clock and Settings in `tests/device_production.py` | Passed with the screen off: Clock stopwatch, timer and original tab, five window screenshots, the Android version in Settings, and both displays closed. Run through a small wrapper; see below |

- The Gallery and Calculator checks used the runtime's own tab goals with two calls replaced: opening the app and the tap both went through a test display. The unmodified route ran at 09:33; see below.
- The Calculator check first failed on the default background display. At 720x1280 and 240 dpi the second tab shows only 18 pixels: its label was missing in two runs, and in a third the tap did not switch the tab. It passes at the phone's own size, 1268x2756 at 520 dpi. The tab rules did not change in the consolidation.
- `tests/device_production.py` assumes that display 0 stays on one app and that the phone is awake. It stopped twice for those reasons: the owner went to the home screen during the first run, and the screen was off in the second. The wrapper runs the same Clock and Settings steps and checks that display 0 stays unchanged, whatever it shows.
- These commands need `node "$POCO" exec-android`, because the runtime talks to the app through that route. With plain `exec` they report a refused connection.

### Second run, without test changes

The owner freed the phone at 09:33. A plan with no display ID ran unmodified through `unified_runtime.py --execute`: Calculator conversion and standard, Gallery collections and photos, Wi-Fi and the Settings overview. All six steps passed in 21.5 s.

The apps opened on POCO's own display (143, 2756x1268 at 520 dpi), not on the owner's screen. That is the documented default for a request without a display ID; see [Embedded Debian](../../embedded/README.md). The runtime's plans have no route that takes over the main screen.

This run found two faults in the file search behind `open_text_file`, used when the file is not visible in the Downloads list:

- **Enter went to the wrong display.** `input keyevent 66` had no display number, so Android sent the key to the app the owner was using, and the search never ran. The line dates from 17 December, before the consolidation. The key now names the display of the file manager. Android's log since 08:00 shows two such stray keys, both from this test and both received by the launcher.
- **The result was clicked while the page still slid in.** The app rejected the click with `Node changed` in three of four attempts and dispatched nothing. The row is now read from a settled page.

Both fixes were merged in [#28](https://github.com/khoa412729/POCO/pull/28) and copied to the companion at 09:41:31; the backup is `companion-0e07350-20261222T024130.tar.gz` in the guest's Checkpoints folder. No app release was needed, because the app does not package the Python runtime.

### Third run, with the installed code

`open_text_file` passed on the first call and stopped on the next two with `Unknown File Manager page`. It leaves the file's viewer open, and the route back to Downloads did not know that page. The five passes recorded before the merge had hidden this, because the test script pressed Back after each file.

`downloads()` now leaves the viewer with Back when nobody is typing in it. With that change loaded for the test, four calls in a row on two files passed (6.4 to 6.6 s each), then the return to Downloads and one more file. All Enter keys went to the file manager. With an unsaved edit in the viewer, Back opened File Manager's own "Save / Don't save" dialog and the file stayed unchanged, so leaving the viewer does not discard text.

The change was merged in [#29](https://github.com/khoa412729/POCO/pull/29) and copied to the companion at 09:48:33; the backup is `companion-6fbe069-20261222T024832.tar.gz`. The installed code then ran one plan through `unified_runtime.py --execute`: three `open_text_file` steps in a row and the return to Downloads. All four steps passed, and all three Enter keys went to the file manager.

In the guest 86 of 89 Python tests pass; the other three read the Kotlin source, as before. `test_unified_runtime` also failed once while the live plan was running and passes without one, so run the tests and a live plan one after the other.

## One settle loop

This finishes step 3. Six places waited for a page to settle, each with its own loop. They now share `settled_window` in `universal_runtime.py`; the caller says what must stay the same (`key`) and for how long (`hold`).

| Caller | What must stay the same |
| --- | --- |
| Opening an app, handing off to another app, tab results | Window and geometry, 0.45 s |
| `inspect_app`, `discover_app`, `extract_visible_text`, `sample_ui` | Also the number of nodes |
| Tab goals, Downloads, file search, visual taps | Also the controls and their positions, in two frames in a row |
| Settings routes | Also the recognized page, in two frames in a row |
| Peer tabs | Window and geometry, 0.35 s, with the wanted tab selected |
| Scrolling to a label | The content of the scrolled list, 0.45 s |

- The plan was to move everything to the old `settled_window`. It only compared the window, not its content, so the click on a sliding search result would have come back.
- The loop observes again only for errors that the app sends during a transition. Four texts from an earlier app version are gone from that list, and `Window geometry unavailable` is new in it.
- A Settings route on an unknown page now stops with `No known navigation state`. Before, its receipt said `UNKNOWN_STATE`. The operation fails in both cases.
- The waits inside a text editor stay separate. They watch the cursor and the input method before typing, not a page.

### On the phone

Both versions ran on POCO's own background display (2756x1268 at 520 dpi) on 22 December, about 09:58–10:05 ICT, one after the other. Each time is the sum of one run, so small differences mean nothing.

| Group | Installed `2f42fe3` | New code | Result |
| --- | --- | --- | --- |
| Calculator and Gallery tabs (4 steps) | 12.4 s | 11.7 s | All pass |
| Settings routes, `inspect_app`, `discover_app` (6) | 8.4 s | 7.3 s | Bluetooth fails in both |
| Downloads, two text files, file search (5) | 17.7 s | 17.5 s | All pass |
| Clock tabs (2) | 7.1 s | 6.3 s | All pass |
| Sound Recorder tabs, the generic tab reader (2) | 7.5 s | 7.7 s | All pass |
| Scrolling Settings down and back up (3) | 21.9 s | 21.3 s | The downward search fails in both |

Leaving a child page that Settings restored was not run on the phone. Taps by image check (`visual_focus.py`) do run: the Calculator tabs use them every time. The review of [#31](https://github.com/khoa412729/POCO/pull/31) found that this path skipped the node count; it now has an offline test. Offline, 93 Python and 12 Node tests pass.

The change was merged as [aa32063](https://github.com/khoa412729/POCO/commit/aa320634c362) and copied to the companion at 10:07:33. The backup is `companion-2f42fe3-20261222T030732.tar.gz`. The installed code then ran the first four groups once more: all 17 steps passed, Bluetooth included, and the main screen stayed on the launcher. In the guest 90 of 93 Python tests pass; the other three read the Kotlin source, as before.

### Found on the way, not changed here

- **End of a list.** When `explore_label` reaches the end without the label, it reports `Android rejected action` instead of saying that the label was not found.
- **A page without a readable window.** The system widget picker (`com.mi.globalminusscreen`) on the background display makes `ui-current` fail, and tab operations check `ui-current` before they open their own app. They stayed blocked until that page was closed.
- **An advertisement on the owner's screen.** A probe for apps with tabs opened Xiaomi's Themes app on the background display. Xiaomi's ad service MSA (`com.miui.msa.global`) then drew a full-screen advertisement on the main screen, and closing Themes did not remove it. Stopping MSA at 10:06 ICT did. `RUNTIME-LEARNED.md` now warns about this.

## Refused clicks and Settings on the wide display

Two faults that predate the consolidation, fixed in [#33](https://github.com/khoa412729/POCO/pull/33) with the owner's go-ahead on 22 December.

- **Refused clicks.** `execution_engine.py`, `graph_runner.py` and `input_runtime.py` waited for texts such as `Node changed; observe again`, but the app sends `Node changed`. They now share the list `Agent.act` uses for refusals before dispatch. `Agent.act` can only find a control again by its own text or ID, which the rows in Settings lack, so those rows had no retry at all. After `Android rejected action` the runtime taps once by image check. A timeout or another unknown outcome is still never repeated. `vision_agent.py` was right and stays as it was: the app does send `Window geometry changed; observe again` for screenshots.
- **Settings.** The About page shows only its version card on the wide display, so the runtime recognizes the card's ID. Only 11 pixels of the Bluetooth row were visible, or none, depending on the scroll position; the route now scrolls to a row it cannot see.

The new tests fail on the old code. Offline, 95 Python and 12 Node tests pass. The companion got [8326d21](https://github.com/khoa412729/POCO/commit/8326d2132d6f) at 10:16:52 ICT. With the installed code the routes to About, Bluetooth and Wi-Fi, Downloads and file search passed on the background display. The refusals were simulated in the test client, once for a Settings row (second click passed) and once for the search button (image-checked tap passed). Scrolling to a hidden Bluetooth row is covered offline only, because the row was visible in every run. The backup is `companion-aa32063-20261222T031651.tar.gz`. In the guest 92 of 95 Python tests pass; the other three read the Kotlin source, as before.
