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
  - In t0b, with fresh operands, the oracle passed, but "144" never appeared in any observation: Calculator's accessibility tree showed only "0" after `=`. The model did the sum itself.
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

## Evidence classification

| Claim | Class |
|---|---|
| Runtime guards removed and the APK installed from `efa9c6e` | Executed / Verified (installed SHA-256, `file_remove {name}` succeeds) |
| Nano tool calling with the whole device offline | Executed (E1) |
| Observe, act, capture and open on a virtual display under keyguard | Executed |
| Generic tools on an unseen Settings task | Executed, 1/1 PASS (n=1, not a reliability estimate) |
| Generic tools on file, browser and multi-app tasks | Executed, 0/3 PASS |
| Repetition and drift as the dominant failure | Observed in 3/3 failures; untested remedies need the owner's decision |
| Device-wide offline task success | Feasible but untested (E1 was blocked by the old guard; not re-run after PR #23) |
| Cross-process checkpoint/resume (`--respawn`) | Feasible but untested in v20 |

## Next

1. Repeat t1–t4 with n≥3 and fresh operands.
2. Re-run E1 offline after PR #23, when the owner agrees to cut the network.
3. Run the controlled memory comparison (none / generic / textual / structured) on the repeat-prone tasks.
4. Decide with the owner whether the loop should report repeated identical calls back to the model. That is a behaviour change, not a guard, but it still needs the owner's yes.
