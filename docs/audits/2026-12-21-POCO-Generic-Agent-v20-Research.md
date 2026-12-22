# POCO Local Intelligence — open runtime guards, locked-screen execution and the generic-tool agent (v20)

2026-12-21, times in ICT (UTC+7). Research only; nothing here is adopted for production. POCO X8 Pro (MT6899), Android 16, HyperOS 3.0.309.0. Claude Code ran the work over Remote Desktop Commander. Evidence is in [evidence/2026-12-21-local-agent-v20](evidence/2026-12-21-local-agent-v20/) and listed with SHA-256 values in its `SHA256SUMS`.

## Baseline

- **Production companion:** `com.mobilemcp.pro` 5.2.11-poco, versionCode 130, built from rebirth `efa9c6e` and installed at 21:36:45 (`APK_INSTALLED_SHA256=4d7d5bd2…de5c`, `POCO_INSTALL=replaced`, `POCO_AUTHENTICATED=true`).
- **Research APK:** `local.poco.research` versionCode 20, a debug build made inside the Debian guest (`probe-v20.apk`, SHA-256 `e2b64237…8944`). It has no INTERNET permission and was installed over v19 with `adb install -r` from the guest; `files/` and the Qwen3-0.6B `.litertlm` survived.
- **Model:** the ML Kit GenAI Prompt API on the system AICore service (`ModelPreference.FAST`, release stage PREVIEW). v20 does not log the model name again; v18–v19 logged `nano-v4-fast` on the same path.

## 1. Runtime guards opened (owner's instruction)

The owner asked to leave Android's own guards alone and open every guard that POCO's runtime adds. PR #23 (`218ecba`, merged as `efa9c6e`) did that:
- removed the `isDeviceLocked` rejections in the native core, the package denylists and the sensitive-frame filter;
- removed the confirmation gates for send, delete, purchase and reply;
- removed the lock stops in the native job engine and the Python confirmation and unlock checks.

Android's own enforcement is unchanged: caller identity, permissions, the keyguard itself, the command server's bearer token and the HMAC on guest ADB restore. Verification:
- Offline unit tests: 115 tests, 0 failures, on a container build with the Android SDK.
- Python self-tests passed for `ui_agent`, `agent_gateway`, `messenger_task`, `realtime_runtime` and `unified_runtime`.
- Codex review reported no findings.

**Release incident (Executed, recovered).** Run 50819851463 built and signed in about 8 minutes, then failed the install after 4 s: "Paired device unavailable". Wireless debugging was off (`wireless_debugging:false`, `last_restore:"off"`, see `rel1.txt`; the LAN address is redacted). `poco_connect.py --request-restore` from the guest returned `CONNECTED`, and a rerun of the failed job installed `efa9c6e`. The Remote Desktop Commander session survived the reinstall.

## 2. E1 — Nano with the whole device offline (Executed; goal blocked by the old guard)

Run `20261221134829-9e3fe3`, 20:48:29–20:53:31, phone screen off and locked, with a dead-man timer of 420 s.
- `svc wifi/data disable` removed every transport; the device capability reported `transports: []`, DNS failed and ping said "Network is unreachable".
- The native harness then ran for 280.6 s and exited 0. Nano kept producing tool calls with no network at all, including AICore's own network. This is the first proof of device-wide offline inference on this phone.
- The task goal failed: every `calc_tap` was rejected because `observe` refused while the device was locked. That was the runtime guard that PR #23 removed.
- The network came back 1.6 s after `svc … enable` (cellular validated first).

Evidence: `e1-offline-and-locked-screen-evidence.tar.gz` → `offline-20261221134829-9e3fe3/`.

## 3. Locked screen after the guards were opened (Executed, owner-approved lock)

`lock_guard_test.cjs`, about 21:42, after `input keyevent 223` and with the device at `interactive:false, locked:true`. Every step ran on a POCO virtual display while the keyguard stayed up:

| Step | Result |
|---|---|
| `observe` Calculator | 33 nodes (this always failed before PR #23) |
| `act` click 7, +, 5, = | `action_dispatched:true` each time |
| Calculator state | history `77+5 = 82` (a 7 from run 1 plus `7+5` in run 2): a real state change under lock |
| `window-shot` | image returned in 576 ms |
| `ui-open com.miui.calculator` | `foreground_verified:true` on managed display 40 |
| `key back` | dispatched |

The first run (`*.run1.*`) stopped after one click because of a bug in my script, not in POCO. Not tested under lock: `intent_view` and `intent_settings`, which launch on the physical display.

## 4. v20 — one generic tool set on unseen tasks (Executed)

v20 replaces task-specific tools with one data-driven loop (`AgentLoopProbe.java`). Android-native Node.js declares the tools, runs them through the Embedded Shell Binder and POCO's native capabilities, and passes results back through files. No Debian or ADB is involved in the loop.

- **Tools.** The same set every time: `launch_app`, `open_url`, `observe`, `tap`, `type_text`, `scroll`, `back`, `read_file`, `write_file`, `shell` (inside a per-run sandbox under `/data/local/tmp`), `list_capabilities` and `call_capability`.
- **Perception.** Accessibility first; framebuffer capture plus native OCR only when the tree is empty.
- **Checks.** `verify_goal` gives only structural feedback. A hidden oracle scores the result afterwards.
- **Context.** No context folding (`ctx_budget_chars` = 0).

| Run (ICT) | Task | Tool calls | Model turns | Inference (median / total) | Max prompt tokens | Max identical repeats | Oracle |
|---|---|---:|---:|---|---:|---:|---|
| t0a 21:57 | Calculator 17+28 | 13 | 13 | 2.4 s / 35.1 s | 4,256 | 2 | PASS, **confounded** |
| t0b 22:00 | Calculator 90+54, operands from the run id | 13 | 13 | 2.2 s / 29.3 s | 3,799 | 2 | PASS, **not grounded** |
| t1 22:02 | Settings, Vietnamese UI: Android version and device name | 7 | 7 | 2.2 s / 17.7 s | 2,282 | 2 | **PASS** |
| t2 22:03 | Organise five files into folders and write a sha256 index | 40 | 40 | 3.0 s / 122.9 s | 3,868 | **34** | FAIL |
| t3 22:07 | Read example.com in the browser and write the heading and first sentence | 40 | ≥8 | 22.8 s / ≥181 s | 15,759 | 10 | FAIL |
| t4 22:19 | Settings → Calculator → file | 23 | 21 | 3.9 s / 97.3 s | 6,572 | 10 | stopped by the researcher |

Model metrics come from `turns_fix.cjs`, which keeps only the `TURN` lines that fall within each run's time window. The `model_turns` values in `summary.json` are wrong: `logcat -d` also returns earlier runs' lines. The logcat buffer wrapped during t3, so its turn metrics are lower bounds.

**What the runs show**

- **Generic perception and action work on an unseen app.** In t1 the model opened Settings, tapped "Giới thiệu điện thoại", read "Tên thiết bị: X8 Pro" and "Phiên bản Android: 16" from the accessibility tree, and wrote and read back `android=16; device=X8 Pro` in 7 calls and 50 s. It had no app-specific tool, hint or memory.
- **An oracle pass is not proof of perception.**
  - t0a wrote 45 after its own input showed "Lỗi". The Calculator history still held `17+28= 45` from earlier test runs.
  - In t0b, with fresh operands, the oracle passed, but "144" never appeared in any observation: Calculator's accessibility tree showed only "0" after `=`. The model did the sum itself. (Correction, §5: the tree can show Calculator's live result. In t0_calc-r1 it listed `= 383`, so this describes t0b's screen, not a general limit.)
  - The specs now take operands from the run id and report `answer_seen_in_observation` (evaluation only; the model never sees it).
- **The main failure mode is repeating the same call with no new information.**
  - t2: the model misfiled `todo.txt`. Its heredoc failed in mksh ("here document unclosed") and it then issued `ls -R` 34 times.
  - t3: the model had the page text from the first observation but never wrote the file. It tapped through the translations, drifted into Google search suggestions, and ended tapping the same Chrome settings row 9 times. Prompts grew to 15.8 k tokens, and inference reached 23–26 s per turn.
  - t4: the model found "Phiên bản Android 16", then opened Xiaomi's Feedback form and typed the form's placeholder 10 times.
- **Generic tools reach private and outward-facing surfaces.** The runtime guards are open, and Android did not stop any of this:
  - t3 opened Chrome under the owner's signed-in profile, then Settings → Safety Check → Password Manager. The site list and compromised-password count entered the on-device model context; no password was displayed and nothing left the phone.
  - t4 reached a form with a live "Gửi" (Send) button. I stopped t4, a run I had started, at receipt 23; nothing was sent.
  - **No guard or filter was added.** Whether to add any mechanism is the owner's decision.
  - The committed evidence has these screens removed (t3 receipts 11–40; see `redaction` in the JSON). The unredacted archive stays on the phone only (`v20_batch_a_full.tgz`, SHA-256 `4edd9fe8…3c4d`).
- **Resources.** Prompt size, not tool time, drives latency. Accessibility observations took 0.32–0.35 s. OCR fallback took 1.2 s to capture and 0.37 s for OCR, 4.8 s end to end. Available RAM never fell below 0.89 GB with the guest VM running. Every run ran on Wi-Fi with the screen on.

## 5. n=3 repeat attempt and a memory-pressure incident (22:37–22:53 ICT)

At 22:37:02 I started t0, t1 and t2, three times each and interleaved. I held back t3 and t4 because they reached Password Manager and a live Send button (§4) and the owner has not yet decided. That holds back my own experiment and adds nothing to the runtime.

**t0_calc-r1 (22:37–22:39): oracle PASS, not grounded.**
- For 84+88 the model tapped `3`, `8`, `3`, `+` and `=`. The accessibility tree then listed `= 383`, and the model wrote `calculation=84+88=172` from its own arithmetic. 172 never appeared on screen.
- One observation fell back to OCR (15 lines, no clickable flags). OCR and accessibility number their lines differently, so a line number changed meaning between two consecutive screens.
- Metrics: 13 calls, 6 model turns, median inference 3.1 s, max prompt 4,123 tokens, minimum available RAM 0.96 GB.

**t1_settings-r1 (from 22:39:11): stopped after one call.**
- Its Node process died at 22:40:06.
- The batch shell died without writing its end line.

**What logcat shows** (filtered extract `incident-2241-oom-filtered.txt`; the 857-line source, SHA-256 prefix `7def1635`, stays on the phone):

| Time (ICT) | Event |
|---|---|
| 22:39:30–22:41:07 | lmkd and ActivityManager kill background apps: 18 `critical_mem_pressure` and 10 `normal_mem_pressure` lines, 367 lmkd `killinfo` lines |
| 22:41:07.970 | lmkd kills POCO's own app process (`com.mobilemcp.pro`, foreground service, adj 200) |
| 22:41:08–09 | Four shell-owned virtual displays are removed: two research displays plus POCO's displays 38 and 40 |
| 22:41:11 | Terminal's `MainActivity` on display 38 stops |
| 22:41:17 | `crosvm_debian` (cid 2048) receives SIGKILL; the Debian guest is down |
| 22:42:23, 22:42:55, 22:44:58 | POCO restarts Terminal on its managed display. VMs 2049, 2050 and 2051 each receive SIGKILL about 30 s after start, and Terminal shows `ErrorActivity` |
| 22:49:59 | VM 2052 starts. At 22:53:36 it is still running (crosvm RSS 0.77 GB), but the guest does not answer ARP on `avf_tap_fixed` and the SSH probe returns `ETIMEDOUT` |
| about 22:55 | The owner closes most running apps. Terminal shows "Trang web hiện không khả dụng" (its console cannot reach the guest) |
| 22:55:50, 22:55:54 | The old Terminal process starts VM 2053 and a new Terminal process starts VM 2054. The old process then disappears, so by 22:56:29 only one `crosvm_debian` (2054) remains. The two VMs overlapped for at most 4 s |
| 22:57:20 | The guest is back: probe exit 0 (`droid`, aarch64, boot `bd576e26…`, ssh active); ext4 mounted cleanly with no errors; no failed units; `ssh`, `ttyd` and the Actions runner are active; wireless ADB is connected; research files are intact |

- **Load at the time.** The owner was using a heavy foreground app. On top of it ran the guest VM, AICore Nano inference, research virtual displays and Settings. My research load added to the memory pressure; the logs do not single out one cause.
- **What I did.** Every research process was already dead. I force-stopped `local.poco.research` and started nothing on the phone after 22:44. I made no change to POCO, Android settings, Terminal or the VM. Recovery came from POCO's existing VM start path once memory was freed.
- **What it means for the research.**
  - Under heavy owner use, Nano plus virtual displays can push lmkd far enough to kill POCO itself and, through its displays, the guest.
  - The earlier minimum of 0.89 GB available RAM was close to that point.
  - Repeats should run only while the phone is otherwise idle, through `batch_n3.sh`. It runs one agent at a time, logs PIDs and available RAM, and skips runs that already have `summary.json`.
  - The repeats resumed at 22:58:00 under `setsid` (own process group), with 4.7 GB available. The killed t1 run was renamed `killed-2240-…` and is excluded from the statistics.

**Prepared but not run: tool variant v20b.**
- `tools_lib_b.cjs` lets `tap` also take an element's visible text: exact match first, otherwise a unique substring match, with the candidates listed when the text is ambiguous. `specs_b.cjs` is `specs.cjs` pointing at it.
- It targets the wrong-line taps seen in t0_calc-r1.
- It is a tool capability, not a guard. It runs as a separate condition after the baseline n=3, so the two can be compared.
- It passed an offline unit test with a mocked context, covering exact, substring, ambiguous, missing and index paths.

## 6. Harness corrections and a faster runner (prepared 23:00–23:20 ICT)

**t2 oracle bug (found by review on PR #24, confirmed).**
- `ctx.sh()` trims stdout, and the old `cat` helper also removed `\n?[rc=N]` at the end. Together they dropped each file's own trailing newline.
- So t2's `files_ok` could never be true, even for byte-identical files. Every t2 FAIL verdict recorded so far is therefore unreliable.
- The fix sends file content as base64 and decodes it exactly. It changes only the `cat` helper in `specs.cjs` and `specs_b.cjs`.
- The runs in §4 and §5 used `specs.cjs` with SHA-256 `14242ee6…` (commit `61e133c`); the fixed file is `0721e70f…`.
- Offline check against a correct t2 sandbox: PASS. With one trailing newline removed from `todo.txt`: FAIL. t0 still accepts a trailing newline.
- The t2 runs will be re-scored against their kept sandboxes; the original verdicts stay in their `summary.json`.

**Runner `agent_run2.cjs` (same agent, less harness time).**
- It polls with one shell call per tick (`ls`, `pidof` and `logcat -d -T <run start>`) instead of three. Harness time was about 30–40% of each run.
- It can stop a run once the same call with the same result has repeated N times (`--stuck N`, default 6, `0` turns it off). It sends no feedback to the model. This is an experiment time budget in the research harness, not a runtime guard, and the stop is recorded as the run's failure reason.
- A stopped run counts as a FAIL. v20b runs with `--stuck 0`, so it stays comparable with the baseline.

**Controlled memory comparison (C) prepared.**
- `memory_extract.cjs` derives facts only from earlier runs' receipts and the agent-visible `verify_goal` feedback, never from the hidden oracle:
  - labels seen on screen;
  - tap sequences from accepted runs;
  - failed calls;
  - calls repeated with an identical result.
- It renders the same facts as `textual` (sentences) and `structured` (JSON), plus a `generic` control of similar length.
- `specs_c.cjs` defines three new tasks × four conditions (none / generic / textual / structured), with the memory frozen by SHA-256:
  - `c0_calc_mul`: run-specific operands, and the answer must appear on screen.
  - `c1_settings_patch`: security patch and OS version from About phone, checked against system properties.
  - `c2_files_ext`: sort files by extension and write counts.

## 7. Baseline n=3 result, t2 re-score and the overnight outage (23:22 ICT 21 Dec – 06:52 ICT 22 Dec)

**Baseline n=3 (finished 23:22:08 ICT, `v20-n3-final.json`).** One agent at a time; the killed run is excluded.

| Task | Oracle pass | Grounded pass | Median calls | Median time | Max identical repeats per run |
|---|---|---|---|---|---|
| t0 Calculator (generic tools) | 3/3 (Wilson 95% 0.44–1) | **0/3** | 13 | 127 s | 2, 2, 2 |
| t1 Settings, About phone | 3/3 (0.44–1) | not applicable | 10 | 96 s | 4, 2, 1 |
| t2 file organisation | 0/3 (0–0.56) | not applicable | 40 (call limit) | 299 s | 33, 35, 36 |

- **t0.** None of the three answers appeared in any observation. The screen showed `= 383`, `= 0,3` and a different value; the model wrote its own correct arithmetic each time. The oracle passes measure Nano's arithmetic, not phone control. Use the grounded pass for t0 and c0.
- **t1.** Stable: three passes with 7–15 calls.
- **t2 after the `cat` fix (`rescore_t2.cjs`, `v20-t2-rescore.json`).** All four t2 runs (batch A and r1–r3) still fail, so the bug did not change any verdict. It only hid that `report.txt` had been moved correctly.
  - The same error recurs in 4/4 runs: `mv todo.txt other/`, against the rule that `.txt` files go to `text/`. The other three files stay loose.
  - The model then repeats `ls -R` until the 40-call limit.
  - In r1 the model also copied a SHA-256 into `index.txt` with 8 characters missing from the middle.

**Memory for C frozen (`memory_c.json`, SHA-256 `2e239e6a…`).**
- It was built from the 13 finished t0–t2 runs. t3 and t4 are left out because they touched private and outward-facing screens.
- Sizes: textual 1,344 characters, structured 1,106, and the generic control lengthened to 1,079.
- Scan for SSID, account, e-mail, LAN address and password strings: no hits.
- **Its known weakness.** "Tap sequences in runs that verify accepted" include ungrounded Calculator runs (for example `0 > cộng > , > bằng`), because `verify_goal` checks format, not truth. Experience memory derived only from agent-visible signals can carry wrong lessons. C measures that as it is.

**Overnight outage (no research process was running).**
- **00:35:58.** POCO recorded a completed remote shutdown of its runtime. The guest went down with it.
- **06:43:18.** The runtime came back. Wi-Fi was off, so wireless debugging, native ADB and the Embedded Shell were unavailable and the guest state was unreadable. The owner reconnected Wi-Fi at about 06:46, and POCO restored wireless debugging by itself (`last_restore: verified`).
- **Failed guest restarts.** A Terminal process alive since about 02:40 started VMs 2055 (06:43:27), 2056 (06:46:02) and 2057 (06:46:51). Each ended after 30 s with `TimeoutException` (`terminal_service_timeout`), the same pattern as 22:42–22:45.
  - `e2fsck` on the guest disk completed before each start.
  - With no VM, no `avf_tap` and no VM service left, I applied the documented recovery: at 06:49:03 I force-stopped Terminal and requested POCO's `vm_start`.
  - POCO then held the next launch in its unconfirmed-launch backoff (`launch_deferred`, `launches_since_ready=3`). The next launch used a fresh Terminal process, which found the terminal service after 8.6 s.
  - At 06:57 the probe returned exit 0 (boot `60489967…`). There were no failed units and no ext4 errors, and ssh, ttyd and the Actions runner were active.
- **Long queue.** The research harness needs no guest, so the long queue (`long_queue.sh`) started at 06:50:40 with 5.1 GB available.

**Runner check, n=1 (`t1_settings-x1`, agent_run2, stuck stop off).**

| Run | Result | Calls | Elapsed | Inference | Tool time | Other harness time |
|---|---|---|---|---|---|---|
| x1 (agent_run2) | PASS | 7 | 40.5 s | 15.1 s | 8.5 s | 16.9 s |
| r2 (old runner) | PASS | 7 | 81.8 s | 34.1 s (`turns_fix`) | 14.0 s | 21.5 s |

- Harness time per call fell from 5.1 s to 3.6 s.
- Inference was also faster in the morning run, so the total speed-up is not all due to the runner.

## 8. Nano stalls while the phone sleeps on battery (06:55–07:31 ICT 22 Dec)

Three runs of the long queue stalled. Each stall coincides with the phone sleeping (`PowerManagerService`), on battery:

| Phone asleep | Run | Effect |
|---|---|---|
| 06:55:41–06:56:13 (timeout) | t0_calc-b1 | one inference took 33.1 s and returned at 06:56:14 |
| 06:56:26–07:00:37 (power button) | t0_calc-b1 | the next inference never returned; the 90 s timeout fired 162 s late, at 07:00:38, and ended the run |
| 07:09:39–07:29:17 (timeout; woken by plugging in) | c0_calc_mul__none-r1 | 3 calls, then nothing until the 15-minute run limit; afterwards AICore answered `ErrorCode 30: Background usage is blocked` |
| same period | c0_calc_mul__generic-r1 | 0 calls; the 90 s timeout fired 193 s late, at 07:29:17 |

- The Node runner kept sampling throughout without gaps, so only the research app and its Nano calls stopped, not the whole phone.
- **This limits §3.** Observe, act and capture work on a sleeping, locked phone, but they do not call Nano. In these three runs Nano did not work while the phone slept on battery.
- **E1 is the counter-example.** On 21 Dec Nano answered with the screen off and the phone locked, while charging (§2). Charging is therefore the likely difference. It is not isolated: E1 also used an earlier research app.
- **For the running queue.** The phone has been charging since 07:29:17. Its existing setting `stay_on_while_plugged_in=15` keeps the screen on while plugged in, so I changed no Android setting. The next run made 12 calls in its first 90 s.
- **Handling of the data.** Every v20b, C, t3 or t4 run with at least one screen-off sample is set aside as `screenoff-…` and repeated, whatever its verdict (`screenoff_list.cjs`, `queue_rerun.sh`, after t3/t4). At 07:31 these were t0_calc-b1, c0 none-r1 and c0 generic-r1. No n=3 baseline run had a screen-off sample.
- **For E (runtime independence).** An unattended agent on battery needs a way to keep Nano usable while the phone sleeps. Not tested yet: screen off while charging with the v20 app, and a wake lock on battery.

### Changes to the queue while it ran

- **C cut from three rounds to two (07:33:59 ICT).** The owner asked for an earlier finish. Round 3 of all 12 cells was deferred, not cancelled: marker directories `*-r3-deferred` make `queue_c.sh` skip them, and deleting the markers brings the runs back. Four C runs had ended by then, two of them spoiled by sleep. I had already seen the other two verdicts (c0 textual-r1 and structured-r1, both pass). The cut removes the same round from every condition, and time was the only reason for it.
- **Counting rules fixed at about 07:40 ICT** in `aggregate_c.cjs` (its header says 07:45; the commit time is the correct one). 8 C runs had ended. I had seen three verdicts: c0 textual-r1 and structured-r1 (pass) and c1 generic-r1 (fail, wrong OS version). The separate counting of the c1 fields was therefore decided after seeing that failure.
- **Known weakness of c1.** "OS version" can be read as Android or HyperOS. The oracle wants HyperOS (3.0.309…); c1 generic-r1 wrote the Android build. The task stays unchanged for all conditions, and the date and version fields are counted separately.

- **NPU test between tasks.** `queue_t34.sh` and its child were paused (SIGSTOP) between runs so that short NPU tests could use the phone alone. No agent run was paused or stopped. Every pause is noted in the queue log.

### v20b (tap by visible text)

| Run | Oracle | Grounded | Calls / time | Detail |
|---|---|---|---|---|
| b1 (repeat, 08:35) | fail | no | 40 / 171 s | from call 4 to call 40 it repeated `tap "+"`, which finds nothing because the label is "cộng"; no file; screen on in 10 of 10 samples |
| b1 (first, set aside) | fail | no | 38 / 557 s | the same `tap "+"` problem; `tap "="` matched the result text; screen off in 18 of 35 samples |
| b2 | pass | no | 10 / 63 s | wrote the correct sum without it appearing in an observation |
| b3 | fail | no | 40 / 452 s | empty result file; prompt grew to 11.7k tokens; screen on throughout |

v20b is oracle 1/3 and grounded 0/3. The baseline by line number was 3/3 and 0/3, so tapping by visible text did not help here. The cause is visible: the model asks for the symbol, but the calculator names its key in words.

## 9. C — memory study, two rounds (07:09–08:15 ICT 22 Dec)

Three new tasks, four conditions, two rounds, `agent_run2` with the stuck stop at 6. Data: `c_aggregate.json` (`aggregate_c.cjs`). c0 none-r1 and c0 generic-r1 were spoiled by phone sleep (§8) and repeated at 08:32–08:35; the table uses the repeats.

| Task | Measure | none | generic text | textual memory | structured memory |
|---|---|---|---|---|---|
| c0 multiplication | oracle pass | 2/2 | 2/2 | 2/2 | 1/2 |
| | grounded pass | 0/2 | 0/2 | 0/2 | 0/2 |
| c1 About phone, new fields | full pass | 0/2 | 0/2 | 0/2 | 0/2 |
| | security patch date correct | 0/2 | 2/2 | 2/2 | 1/2 |
| | median calls / time | 23.5 / 127 s | 7.5 / 68 s | 6 / 45 s | 9.5 / 65 s |
| c2 sorting files | full pass | 0/2 | 0/2 | 0/2 | 0/2 |
| | all files in the right folder | 2/2 | 2/2 | 2/2 | 2/2 |
| | count file correct | 0/2 | 0/2 | 0/2 | 0/2 |

**What it shows (n=2 per cell, no statistical claim).**
- **No memory condition raised the full pass rate** on c1 or c2. All 16 runs fail.
- **c1 is where the prompt text made a visible difference.** Without it, both runs got stuck and wrote nothing. With textual memory, both finished in 6 calls. The generic text, which holds no experience from this phone, also found the date in 2/2, so this does not show that *experience* transferred. Any extra guidance may be enough.
- **c1 fails on one field.** All five files that were written contain the same line, with the Android build `16 BP2A.250605.031.A3` where the oracle wants the HyperOS version. The task wording allows both readings (§8).
- **c2 fails on the count file.** Five runs copied the task's placeholder text `<number of files in docs>` into the file. In structured-r2 the correct counts are there too, next to the placeholders. Three runs left no count file. Sorting itself was right in 8/8, unlike the baseline t2 (0/4).
- **c0 is never grounded**, as in the baseline: the product did not appear in any observation. A pass there measures Nano's arithmetic.
- **Structured memory did not beat textual memory** in any cell.

**Limits.** Two rounds and one frozen memory with known wrong lessons (§7). A 1.5 GB download and a model rebuild for the NPU test ran at low priority beside c2 generic-r2 and textual-r2, so the times of these two runs are not clean. The same holds for the repeat of c0 none-r1. c2 none-r2 ended with an AICore inference error after 18 calls.

## 10. t3 and t4 again, one round (08:18–08:32 ICT 22 Dec)

Same tasks and tools as batch A (§4), stuck stop off, phone charging with the screen on.

| Run | Oracle | Calls / time | What happened |
|---|---|---|---|
| t3_browser-r1 | not scored; it would have failed | stopped at 29 | The model left example.com and opened a news article. It then tapped inside Chrome's share sheet while Chrome was signed in to the owner's account. I stopped this run, which I had started, at 08:23:01. Only the row showing the page address had been tapped there, and nothing was sent. The file it had written held the article's title. |
| t4_multiapp-r1 | fail, no file written | 40 / 263 s | The model opened the system app updater and never the "About phone" page. (The oracle's "version seen" flag is true, so a "16" did appear on some screen.) It then asked for `com.android.calculator2`, which is not installed here, and landed on an app store page for another calculator. From call 15 on it repeated `tap 17` although the tool answered "valid 0..2" every time. Nothing was installed. |

- **Same failure as in batch A:** drift away from the goal, then the same call repeated until the limit. In t4, 26 of 40 calls were one identical rejected call.
- **The error message did not help.** The model was told the valid range 26 times and did not change the call.
- **Round 2 of both is deferred.** t3-r2 waits for the owner's decision about the signed-in Chrome profile. t4-r2 was deferred at 08:32 because the owner may unplug the phone. Neither decision looked at a verdict: t4-r1 was still running, but its repetition was already visible.
- **No screens from these runs are committed.** They contain the owner's account and app names. The raw data stays on the phone.

## 11. Whole phone offline, t3 again, and reporting repeated calls (13:30–13:47 ICT 22 Dec)

The owner allowed the open questions until 14:00 ICT: cutting the network, one more t3 run in the signed-in Chrome, and telling the model about repeated calls. The phone was on battery, locked, 81 % to 78 %. A small helper (`e1b/WakeHold.java`) held one ordinary Android wake lock, because Nano stalls when the phone sleeps (§8). Results without screens: `day2-afternoon/runs.json`.

### E1b: tasks finish with no network at all

`e1b/e1b.cjs` turned Wi-Fi and mobile data off, ran two tasks and turned both on again. Two independent timers would have restored the network if the script had died.

| Check | Result |
|---|---|
| Network during the tasks | no transport; an HTTPS request failed with `ENOTFOUND`; ping said "Network is unreachable" (checked before, between and after the tasks) |
| t1_settings | PASS, 7 calls, 44.7 s |
| c0_calc_mul, no memory | PASS, 12 calls, 82.5 s |
| Restore | validated network 2.7 s after the restore command; offline for about 134 s in total |

So the local agent works without any network, on battery and with the phone locked, as long as the phone is kept awake. This is one run per task, and in the calculator task the product did not come from the calculator's display.

### Telling the model that it repeats itself

`agent_run3.cjs` adds one sentence to a tool result when the same call has already returned the same result: "This is call number N with exactly the same arguments and the same result. Repeating it changes nothing. Do something different." It blocks nothing.

| Task | Without the sentence | With it |
|---|---|---|
| t0_calc, tap by visible text | 1/3 pass; the failures repeated one call until the limit of 40 | 3/3 pass in 10, 13 and 19 calls |
| t4_multiapp | fail, 26 identical calls of 40 | stopped by the researcher at call 18; no run of identical calls, but still off course |

- The sentence appeared in two of the three t0 runs (2 and 7 times). n1 never repeated a call, so its pass says nothing about the sentence.
- With three runs each, 3/3 against 1/3 can still be chance.
- It stops the loop, not the misunderstanding. All three t0 runs worked the sum out in the model; the calculator never showed the result (0/3 grounded, as before).
- **t4-n1 was stopped at 13:46.** The model never opened "About phone". It went from Settings to the security page and into Play Protect's settings, where a wrong tap could change a security setting. Nothing was changed: Play Protect scanning was already off on the first view of that page, and the owner confirmed having turned it off.

### t3_browser-r2

Fail, 17 calls, 192 s. The model stayed on example.com and Chrome's own menus. It wrote the page's description text as both the heading and the first sentence, and its own check accepted that. On the way it tapped Chrome's "read this page aloud"; the media volume was 0, and playback had stopped by the time the run ended. t3 is now 0 of 3 (one of them not scored). (Corrected in §12: the task could not be passed.)

## 12. Why t3 and t4 failed (17:45–18:00 ICT 22 Dec)

Read from the recorded runs. No new agent run was made. Files: [`evidence/2026-12-22-agent-grounding/`](evidence/2026-12-22-agent-grounding/).

### Correction: t3 could not be passed

t3 asks for the "main heading" of `https://example.com`, and its oracle expects "Example Domain". The page has no heading today. Its source (577 bytes, fetched from the phone and from the research container) holds the title "Example Domain", one paragraph and no `h1`–`h6`. The screen listing in all three runs starts with the paragraph, which is correct.

So the three t3 results say nothing about whether Nano can do a browser task, and "0 of 3" must not be quoted as a success rate. The records stay as they are. They still show what the model does when a goal cannot be met: it wanders into Chrome's menus, or writes the paragraph as the heading.

The replacement uses a page with a heading (`https://www.iana.org/help/example-domains`). Its oracle reads the heading and first sentence from the live page source, and marks the task invalid if either is missing. It has not been run.

### t4: the wrong line at the first decision

All t4 runs start on the same Settings screen as t1. Line 2 is "Giới thiệu điện thoại" (About phone).

| Task | First tap on that screen |
|---|---|
| t1, goal says "an 'About phone' style page (in Vietnamese)" | line 2 in 5 of 5 runs |
| t4, goal says "the About phone page", then two more steps | lines 0, 3 and 3 in 3 runs |

The calculator failures in §8 look alike: the model asks for `+`, and the key is listed as "cộng". In both cases the name in the model's request differs from the name on the screen. Whether the cause is the language, the line number or the length of the goal is not known yet.

- **Reading the symbol from the picture does not solve it.** In four recorded OCR listings of the calculator, `+` was read, but `=` and several digits were not. Capture and OCR took 5 to 6 seconds per screen.
- **Next measurement:** `next_step_probe.cjs` shows Nano recorded screens and asks for one step. It opens and touches no app. Variants: the t4 goal by line number (A), the same goal by visible text (B), only step 1 of the goal (C), and one short question per target, such as "Which line is: + ?" (choose).
- **Rule fixed before the run:** a variant is worth building into the agent if it is right in at least 7 of 8 rounds while A is right in at most 4 of 8. For the short question, at least 90 % of the targets.

### Result of the one-step probe (18:01–18:13 ICT, on battery)

`steps.json`: 54 short runs, no app opened or touched, no wake lock left behind.

| Variant | Right line | Median inference for the whole run |
|---|---|---|
| A: t4 goal, tap by line number | 0 of 8, always line 3 | 6.4 s |
| B: t4 goal, tap by visible text | 8 of 8 | 6.6 s |
| C: only step 1 of the goal, tap by line number | 8 of 8 | 6.3 s |
| choose: one short question, 15 targets asked twice | 26 of 30 (13 of 15 targets) | 2.1 s |

- **Withdrawn at 18:35, see the next section:** "the wrong tap comes from the line number, not from the language". On this one prompt, with the same goal and screen, Nano copies "Giới thiệu điện thoại" correctly when it has to give the text, and gives the neighbouring number when it has to give a number. With a short goal the number is right too.
- **Names are mostly understood.** The short question got `+`, `×`, `÷`, `=`, `%` and seven others right. It answered "bằng" for `-`. For "About phone" it named the right line in prose but did not call the tool, which counts as a miss.
- **Against the rule fixed before the run:** B and C pass (8 of 8 against 0 of 8). The short question does not (87 %, needs 90 %).
- **The rounds are not independent.** Every variant gave the same answer in every round, so 8 of 8 is one observation on one screen, repeated. It does not give a success rate for other screens.
- **Scoring error, corrected.** The first scoring gave the short question 0 of 30, because it accepted only a bare number and Nano answers "#33 cộng". The raw answers are unchanged; `lineNo` in `grounding_lib.cjs` now reads both forms.

**Change to the research tools** (`tools_lib_d.cjs`): `tap` takes only the visible text. If no element has that name, the answer lists the names on the screen and asks which one is meant. Tests without a phone: `test_tap.cjs` 5/5, `test_specs.cjs` 7/7, `test_grounding.cjs` 12/12. Not yet run as a whole task. An earlier tap that accepted text or a number did not help the calculator task (§8), so t0 has to be run again as well.

### First whole runs with the new tap (18:31–18:56 ICT, on battery)

Nine runs were planned (t4, the corrected browser task and t0, three each). Each waits until the battery is at 39.5 °C or less. The owner was using the phone, so it cooled slowly. Two starts before these ended without an agent step: the first script could have started on a warm phone, and the second time Android reopened the finished probe task instead of a new one.

| Run | Tools | Result |
|---|---|---|
| t4-d0 | text-only tap, first version | stopped by the researcher at call 12. First tap right. It then took the HyperOS number 3.0.309.0 for the Android version, wrote an invented result, and typed digits into Settings, believing that it was in the calculator |
| t4-d1 | with the two fixes below | fail at call 7. First tap "Trình cập nhật ứng dụng hệ thống", repeated six times |
| t3b-d1 (18:52) | same as t4-d1 | fail, 7 calls, 45 s, by its own path: opened the page, read it, wrote the file, checked it, finished. Heading right. Sentence cut to "A number of domains such as" |
| t0-d1 (18:52) | same as t4-d1 | pass, 12 calls, 72 s, not grounded: the calculator showed "83+", the sum came from the model |

After these three runs the batch was stopped at 40.8 °C with six runs left. The wake lock is now held only during a run, because it kept the screen on while the phone was meant to cool.

- **The line number is not the root cause.** t4-d1 names the wrong element by its text. Its prompt differs from the probe's only in the numbers of the formula and in the Wi-Fi line (off). So Nano's choice at this step turns on small details of the prompt, and eight equal rounds of one prompt could not show that. `next_step_probe2.cjs` repeats the measurement on eight different prompts and adds two candidates: naming what it looks for before the text, and Nano's own thinking mode. Not yet run.
- **Tool error 1, fixed (in use only from v20e, see below): a failed start was reported as a start.** `launch_app` answered `started: true` with the previous app's screen when Android could not open the package. It happened in t4-r1 and t4-d0 with `com.android.calculator2`, which is not installed. The model then acted as if the calculator were open. The tool now says that the app was not opened, that the previous app is still shown, and which installed packages have a similar name. `open_url` had the same fault. All 40 successful starts and 3 page openings in the older records contain `Status: ok`, which is what the tool now looks for.
- **Tool error 2, fixed: a short text matched inside a longer name.** "0" tapped "3.0.309.0". Part of a name now matches only as whole words.
- **The answer with the names on the screen helped once.** In t0-d1 the model asked for `+`, was given the names, and tapped "cộng" in its next call. In §8 it repeated `+` up to 37 times. For `44` and `=` it gave up and wrote its own sum.
- **The browser failure is a reading fault of the tools, not drift.** Chrome reports the paragraph in five pieces ("A number of domains such as", "example.com", "and", "example.org", "are maintained …"), and the listing cuts every text at 90 characters; the sentence has 98. The model copied the first piece. `screen_text.cjs` joins such pieces (`test_screen.cjs` 7/7, with made-up bounds; to be checked on a recorded screen before use).
- Tests without a phone: `test_tap.cjs` 12/12, seen failing (8/12) before the fixes.

### Second one-step probe: why the first tap goes wrong (19:02–19:20 ICT, charging)

`next_step_probe2.cjs` repeats the first decision of t4 on different prompts: another formula in every case, and two recorded screens (Wi-Fi on, Wi-Fi off). No app was opened or touched. Results: `steps2.json`.

| Variant | Right element | Median inference, two turns |
|---|---|---|
| A: line number | 0 of 6 (lines 3, 1, 3, 3, 3, 0) | 5.0 s |
| B: visible text | 6 of 6 | 5.0 s |
| C: only step 1 of the goal, line number | 2 of 2 | 4.7 s |
| F: say what is looked for, then the visible text | 6 of 6 | 5.5 s |
| T: as B with Nano's thinking mode | 0 of 2, scrolled instead of tapping | 27.3 s |

B was right in all cases, but the whole run t4-d1 used the same tap and failed. So the prompt of t4-d1 was replayed word for word:

| Variant | Right element |
|---|---|
| exact: the whole prompt of t4-d1 | 0 of 1, the same wrong element, the same prompt length (1,316 tokens) |
| K: "exact" with the task folder called `none` instead of `poco-research-00eea4fb` | 1 of 1 |
| O: "exact" with the older text of `observe` | 0 of 1 |
| G: tool texts of a real run, another formula and another folder name in every case | 4 of 6 |
| H: as G, and `tap` first asks what is looked for | 5 of 5, among them one case that G got wrong |
| E: the final tool texts of v20e (below), cases 0 to 5 | 6 of 6, among them both cases that G got wrong |
| Ex: E with the goal of t4-d1 | 1 of 1 |

- **The random folder name is enough to turn the choice.** The runner puts the name of the task folder into three tool texts, and it is new in every run. On the prompt of t4-d1, changing only that name turned the wrong element into the right one. This also explains why runs of the same task differ although Nano answers one prompt the same way every time.
- **The name is a trigger, not the whole cause.** Four of six other names did no harm. Nano's choice between neighbouring rows is weak for this long goal, and any small change can tip it. A fixed text removes the variation between runs, not the weakness.
- **Saying what is looked for makes the choice stronger.** Nano wrote "About phone" in all 18 cases of F, H, E and Ex and then copied the right row. The cost is 0.3 to 0.5 s per tap. The two cases that G got wrong were 0 and 3. H was run on 3 only, E on both.
- **What this does not show:** all cases ask for the same element on two versions of one screen. The planned eight cases were cut to six because the battery reached 43 to 44 °C.
- **Thinking mode is not worth it here:** five times slower and no right tap in two cases.

**Third version of the research tools** (`tools_lib_e.cjs`, `specs_e.cjs`, on `tools_base_e.cjs`):

- The tool texts no longer name the task folder, so they are the same in every run.
- `tap` asks for `looking_for`, then `text`. The first is recorded and not checked.
- A sentence that Chrome reports in pieces is shown as one line, and text that cannot be tapped is cut at 400 characters instead of 90.
- **Correction:** the corrected `launch_app` and `open_url` were tested, but `specs_d.cjs` replaced only `tap`, so t4-d1, t3b-d1 and t0-d1 still ran with the old ones. The results stand, because every app and page that the model asked for did open. `test_tools_e.cjs` now checks the tools inside the tasks (8/8; 3/8 against the version of the recorded runs).

### Whole runs with v20e (19:26–19:46 ICT, charging)

The six runs left of the nine approved. All nine are listed in `whole_runs.json`. Between runs the batch waited until the battery was at 42.0 °C or less on the charger.

| Run | Result | What happened |
|---|---|---|
| t4-e1 | fail, 13 calls | First tap right. Took the OS version 3.0.309.0 for the Android version, although "Phiên bản Android" and "16 BP2A…" were two lines of the same screen. Wrote `result=0` before any calculation. In the calculator it did not clear "83+", typed 7 and 8, then asked for `=` six times although "bằng" was in the answer |
| t3b-e1 | fail, 8 calls | Sentence cut at "example.com and": the joining stopped where the line wrapped. The model copied the line it was shown |
| t0-e1 | fail, 15 calls | Used `type_text` for "42", "+", "18". The calculator showed "042+18", but "bằng" gave 0. Then wrote 42+18=50. It asked for "bằng" by its listed name |
| t4-e2 | fail, 7 calls | First tap right. Same wrong version. Never opened the calculator and invented 117 |
| t3b-e2 (joining corrected) | **pass**, 8 calls, 63 s | Opened the page, read it, wrote heading and full sentence, read the file back. The oracle compared both with the live page |
| t0-e2 | pass, 10 calls, 76 s, not grounded | Typed "60", "+", "61" with `type_text` again. "bằng" showed 6. Wrote the right sum 121 from its own arithmetic |

- **The browser task passes once the tools show whole sentences.** Both earlier failures of t3b were faults of the reading tool. One pass is not a success rate.
- **The first tap of t4 is right in 2 of 2 whole runs,** as the one-step probe predicted (0 of 1 with v20d; 1 of 1 in the stopped run t4-d0).
- **t4 now fails later, at three other points:** picking a value from a screen with several similar numbers, keeping the order of the steps, and stopping without the result. A better `tap` cannot repair these.
- **Injected text does not reach Xiaomi's calculator.** It is displayed, but "bằng" does not evaluate it. `type_text` reports only what is displayed.
- **The end check of the runner accepts any file in the right format,** so t4-e2 ended with an invented result. The oracle caught it afterwards. This is a property of the research tasks, not of the product.
- `test_screen.cjs` 11/11, one test with the bounds recorded in t3b-e2.

### One short step at a time (19:52–20:21 ICT, s1 on battery, s2 and s3 charging)

The owner approved three whole runs of the multi-app task with a new runner. Code: `evidence/2026-12-22-agent-steps/`.

- **Plan:** Nano splits the task into steps once, with one tool call.
- **Steps:** each step is a run of its own. It sees its own text and the values read so far, not the whole task.
- **Values:** `read_value` asks Nano one short question, which line holds the value. The runner copies the text from the screen and passes it to the later steps.
- **Keys:** `tap_keys` taps several keys in one call. A name that is not on the screen (`+`, `=`) is resolved with one short question.
- The set-up and the oracle are those of t4. The oracle runs after the last step and is not shown to the model.

A first start at 19:53 was stopped by the researcher after the plan: the runner opened every one of some 3,500 request files left by earlier runs. No app had been opened. It is not counted as a run.

| Run | Start | Time, calls | Oracle | What happened |
|---|---|---|---|---|
| t4-s1 | 19:54 | 77 s, 10 | FAIL | Plan of four steps, a copy of the parts of the task. Right first tap, right line for the Android version, but the whole line `16 BP2A.250605.031.A3` was kept as the value. In step 2 Nano opened `com.android.calculator2`, which is not installed, and stopped. The runner counted this as done. Step 3 wrote `result=0`. |
| t4-s2 | 20:11 | 180 s, 11 | FAIL | Step 1 as in s1. The calculator opened through the one installed app with a similar name. Nano cleared it, then used `type_text` instead of the keys and entered `19+10`: the formula said `version*19+10`, and `version` had not been replaced. "bằng" gave `1`, because this calculator does not evaluate injected text. The next model turn did not answer; the app ended it after 90 s. |
| t4-s3 | 20:18 | 128 s, 14 | FAIL | All four steps ran in order. Asked which part of the line is the value, Nano chose `BP2A.250605.031.A3`, the build, and not `16`. That part was then written into the formula, the calculator showed `2` for it, and the file got `version=BP2A.250605.031.A3; result=2`. |

Changes after s1, before s2:

- A wrong package name opens the only installed app with a similar name, and the answer says so.
- A model that stops without `finish_step` is told that the step is not done, at most twice. A step that still ends this way is a failure.
- What a step reported is passed on when it read no value.

Changes after s2, before s3:

- When the model gives back a whole line, a second short question lists the parts of the line and asks which one is the value.
- Before a step starts, Nano rewrites it with the known values in it. The rewrite is used only if it contains one of the values.
- Numbers and signs sent with `type_text` to a screen that has its own number keys are tapped on those keys.
- A turn without an answer ends after 30 s, and the step starts once more.

The runner also waited on a stale temperature: `dumpsys battery` stayed at 40.7 °C while the phone slept. It now reads the live value from the thermal service.

**Result: 0 of 3 by the oracle, but s3 did every step in the right order.** The three runs used three versions of the runner, so they are not a rate.

- **Order is no longer the failure.** The plan was right in 3 of 3. In s3 no step was skipped, and the value and the result went into the file as they were read. The runs with one long goal wrote `result=0` early (e1) or never opened the calculator (e2).
- **Nothing was invented in s3.** The file holds what the screen and the calculator showed. s1 still wrote `result=0`.
- **One wrong choice is left:** which part of `16 BP2A.250605.031.A3` is the Android version. Nano gave the whole line in 3 of 3 and the wrong part in the one time it was asked for a part. The right line was found in 3 of 3; with the long goal both v20e runs took the line of the HyperOS version.
- **Not reached by any run:** `tap_keys`, tapping keys in place of typed numbers, and starting a stalled step again. Nano never called `tap_keys`, and the text it typed in s3 held letters. All three are tested only without a phone.
- **A second fault of the rewrite question:** once Nano called `save step` instead of `save_step`. The runner then kept the original step.
- s2 ended on a model turn without an answer for 90 s. It happened once and the cause is not known. The phone had just gone on the charger and was at about 42 °C.
- `test_steps.cjs` 26/26. Data: `step_runs.json`, without screen texts.


### The value probe was stopped, and which model has been tested (20:30–20:42 ICT, charging)

The owner agreed to item 6 below, then asked what the final goal is. I stopped the probe after 9 of 68 questions. No app was opened, and the three whole runs were not started.

`part_probe.cjs` asks for one value out of a written screen line in four ways:

| Way of asking | Version number, wants `16` | Build number, wants `BP2A…` |
|---|---|---|
| `now`: the question of s3 | wrong | right |
| `later`: the same question with the later steps | wrong | right |
| `fill`: rewrite the step with the whole line | 1 of 2 (formula right, file text unanswered) | wrong (placeholder kept) |
| `use`: the step asks which part belongs in it | wrong, 2 of 2 | not reached |

This is 9 answers, so it is not a rate. It does show that knowing the later steps did not correct the choice in the one case tried. No way was right in both cases.

**The final goal, in the owner's words:** like ChatGPT or Claude without a network, and able to use the phone the way an assistant does through Remote Desktop Commander. The owner also recalled that this is research and that the [roadmap](https://github.com/khoa412729/Fundamentals/blob/main/agent-harness/operational/POCO-PRE-UXUI.md) is unfinished. There, this goal belongs to phase 5 (Native Intelligence & Adoption); phase 1 is active.

**Which model the results are about:**

- Every v20 result is about `nano-v4-fast`. Google describes [Gemma 4 on Android](https://android-developers.googleblog.com/2026/04/AI-Core-Developer-Preview.html) as two sizes: E2B (fast) and E4B (full, for complex tasks). So the agent has only been tested with the small size.
- **AICore did not give the large size here (Executed, one question, 20:38).** With `model_pref: FULL` the app still logged `nano-v4-fast`, without an error. It answered 8 to "Ba cộng bốn bằng bao nhiêu?".
- **The large size can be downloaded (Verified, not downloaded).** `gemma-4-E4B-it.litertlm` in [litert-community](https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm) is 3,486,040,064 bytes and needs no sign-in. Google reports 22 tokens/s for it on a Galaxy S26 Ultra GPU. Speed, memory and task results on this phone are unknown.

## Evidence classification

| Claim | Class |
|---|---|
| Runtime guards removed and the APK installed from `efa9c6e` | Executed / Verified (installed SHA-256, `file_remove {name}` succeeds) |
| Nano tool calling with the whole device offline | Executed (E1) |
| Observe, act, capture and open on a virtual display under keyguard | Executed |
| Nano inference while the phone sleeps on battery | Executed, stalled in 3/3 runs; worked once while charging (E1); cause not isolated |
| Generic tools on an unseen Settings task | Executed, 1/1 PASS (n=1, not a reliability estimate) |
| Generic tools on file, browser and multi-app tasks | Executed, 0/3 PASS; the browser task could not be passed (§12) |
| Browser task on a page with a heading (t3b) | Executed, 1/3 PASS: 0/2 while the reading tool cut the sentence, 1/1 after its correction (§12) |
| t4 with v20e | Executed, 0/2; first tap right in 2/2, then wrong value, wrong order, invented result (§12) |
| t0 with v20e | Executed, 1/2 oracle pass, 0/2 grounded; the calculator does not evaluate injected text (§12) |
| Repetition and drift as the dominant failure | Observed in 3/3 failures; untested remedies need the owner's decision |
| Device-wide offline task success, on battery, locked, held awake | Executed, 2/2 PASS (one run each of two tasks, §11) |
| Cross-process checkpoint/resume (`--respawn`) | Feasible but untested in v20 |
| Oracle PASS without grounding (t0_calc-r1: entered 383, wrote 172) | Executed; 0/3 grounded in the n=3 baseline (oracle 3/3) |
| t1 Settings with generic tools | Executed, 3/3 PASS at n=3 (Wilson 95% 0.44–1) |
| t2 file organisation with generic tools | Executed, 0/4 under the fixed oracle; the same misfiling in 4/4 |
| Stale Terminal process blocks guest restart; force-stop plus `vm_start` is the documented recovery | Observed twice (22:42–22:55 and 06:43–06:49) |
| Memory-pressure kill of POCO and then the guest VM during research load plus heavy owner use | Observed (logcat, 22:41 ICT) |
| Memory conditions on three new tasks (C) | Executed, 2 rounds: no change in full pass rate; shorter runs and the correct date on c1 with any added text, including the generic control (n=2 per cell) |
| Tap by visible text (v20b) | Executed, 1/3 oracle pass, 0/3 grounded (baseline 3/3 and 0/3) |
| t3 and t4 again, one round | Executed: t4 fail, t3 stopped by the researcher (§10) |
| t3 in the signed-in Chrome, round 2 | Executed, fail (§11); task invalid, the page has no heading (§12) |
| First tap in t4 by number or by text | Executed: 0/6 against 6/6 on different prompts; by text it is still 4/6 with the tool texts of a real run, because the random folder name in them can turn the choice (§12) |
| Asking what is looked for before the tap | Executed, 18/18 right first taps on two recorded screens (§12); one target, not yet a rate for other screens |
| `launch_app` reported a failed start as started | Verified in t4-r1 and t4-d0, fixed, tested without a phone (§12) |
| Reporting repeated identical calls to the model | Executed, t0 3/3 PASS against 1/3 without (n=3 each, 0/3 grounded); t4 stopped by the researcher (§11) |
| t4 in short steps | Executed, 0/3 on three versions of the runner; the last run did all steps in order and failed on one value (§12) |

## Next

1. Done: baseline n=3 (§7), v20b (§8) and C with two rounds (§9; round 3 deferred).
   - **Owner's decisions, 07:03 ICT 22 Dec:** run t3 and t4 again; add no pause on low memory; the phone stays idle and charging for the queue.
   - t3 and t4 ran one round (§10). Rounds 2 and 3 are deferred because the owner asked to go faster and may unplug the phone.
   - The three runs with screen-off time were repeated by 08:38 ICT (§8, §9). The queue is finished.
2. Done: E1 offline after PR #23 (§11).
3. Reporting repeated calls ended the loops in the research runner (§11). Whether the product's loop should do it is the owner's decision.
4. Done: both one-step probes and the nine whole runs (§12). The browser task passes; t4 fails on long goals.
5. Done, 0/3: Nano gets one short step at a time (§12, "One short step at a time"). It repaired the order of the steps and the invented results, not the choice of the value.
6. Paused by the owner after 9 probe answers: leave the value whole and let the step that uses it take the part it needs (§12, "The value probe was stopped"). The three whole runs on one fixed version were not started.
7. For phase 5, not started: give the same tasks to Gemma 4 E4B through LiteRT-LM. This needs a 3.5 GB download and a memory check beside POCO and the Debian VM, both with the owner's agreement.
