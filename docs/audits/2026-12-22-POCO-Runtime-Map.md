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

Source work of 22 December 2026, on top of `b54bf7a`. **Not yet run on the phone, released or copied to the guest.**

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
- The guest runtime still equals `08d3a24`: the Python part of PR #23 (`agent_gateway`, `realtime_runtime`, `ui_agent`) has not been copied there yet.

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

Left: the separate stable-screen loops. Merging them can change timing on the device, so it needs runs on the phone for each caller.
