# POCO Local Intelligence — long-horizon real execution and recovery (v18–v19)

2026-12-21, ICT. Research only. POCO X8 Pro (MT6899), Android 16. Production companion observed 5.2.11-poco versionCode 130; listener RUNNING, accessibility bound. Source baseline of detached evidence worktree a7b5e7c (new Claude PR merged), unchanged production. Guest local checkout a56c6ad was not switched or reset. Existing authenticated paired ADB Unix socket route (poco_connect.android_client), virtual display and native file bridge reused; default localhost:8765 was not listening in guest, direct existing socket forwarding succeeded. No new execution engine.

## Model, task and actual environment

Native AICore ML Kit Prompt, model name `nano-v4-fast`. Research APK package local.poco.research v18 and v19; SHA256 receipts included. Both are updates of existing research-only APK, no INTERNET permission (runtime app_internet=-1); AICore system service itself and phone remained online, so no device-wide offline or independent system-service networking proof. Debian AVF ran the entirely local experiment harness. Two temporary displays (research + actual com.miui.calculator) were created and released. Physical foreground matched at entry/exit in all five runs, not continuous proof.

Task: retrieve real runtime experience via existing FTS corpus, read unique task-owned report; on missing, inspect device battery/charging, conditionally read music if charging else ring; perform 17+28 via actual Calculator UI; create precise report and verify actual file bytes and goal content. The goal explicitly provided arithmetic buttons and conditional rule; not an open-ended novel planner test. Tool functions selected by Nano, not externally scripted action order. Tool adapters call existing Android capability API, native_bridge._push, VirtualSession/scrcpy touch, and read actual accessibility geometry after each action. The harness returns a real missing/unavailable response on absent file_info, not a definitive missing-file error code. Existing file transfer is immutable; corrected report uses a fresh task-owned revision and preserves failed artifact (no file deletion). No production policy/guard, hardcoded runtime resource limit or integration decision. The 36-generation fixture budget bounds an individual experiment only.

## Results (five separate task runs)

| Research case | Receipts | Model generations | Wall s | Median model call ms | Median tool ms | Result |
|---|---:|---:|---:|---:|---:|---|
| v18 initial (8f912430) | 13 | 14 | 42.62 | 1000 | 1308 | FAIL: old expression 1 not cleared; wrote 145, byte integrity passed but actual goal wrong |
| v18 equals/readback feedback (2a5dc9c4) | 12 | 13 | 35.77 | 992 | 1142 | FAIL: arithmetic 45 but no report created |
| v18 missing/readback feedback (11cf469b) | 13 | 14 | 40.21 | 1051 | 1074 | FAIL: selected ring while charging, repeated wrong report |
| v19 goal verification and autonomous correction (d75b86f8) | 23 | 23 | 77.80 | 1558 | 1321 | PASS: 21 model-requested calls + 2 external fixture verification receipts |
| v19 repeat (d1a7a63c) | 36 | 36 | 161.10 | 2773 | 777.5 | FAIL: repeated incorrect ring-volume report; 9 writes, 9 goal checks, experiment budget exhausted |

v18 all 0/3 pass. v19 1/2 pass, not enough for reliability or controlled comparison; initial conditions and feedback varied. The second v19 run never corrected the audio branch despite specific feedback. Repeated same-content writes matched existing immutable file hash, so not nine distinct revisions; repeated work nonetheless. No model weight training or autonomous learned strategy improvement established. Model output and actual completion must be separated.

## Successful v19 run, observed recovery
- Seeded prior Calculator expression 9 using existing isolated native input; no '=' so stale input genuinely retained. Seed is intentionally controlled fixture. Nano model (actual log nano-v4-fast) chose ring despite device charging. First calc_tap encountered actual SurfaceFlinger association error; next model call re-established display 16. It computed 97+28=125 and wrote wrong report.
- Model attempted final answer; goal evaluation checked actual tool results and reported three unmet requirements (wrong stream, arithmetic, readback). The model itself selected music, read volume 8, repeated calculator input to obtain 17+28=45 and wrote separate revision. Native file readback verified size/hash and exact contents.
- Final output: `battery=100%; stream=music; volume=8; calculation=17+28=45`; SHA256 5923fa8a4966ad0d763d17a216c59c821126fef8ad724534a1f72780e43875aa, actual file `poco-research-long-d75b86f8296e43c681c7304ecac696ea-r2.txt`. 23 receipts including 12 calc_tap attempts (one surface association error); verification complete true.
- Second v19 run completed arithmetic correctly, but got stuck in a loop of wrong ring report, readback, false verification. Explicit feedback alone does not guarantee model convergence. It reached the experimental generation count and summary verified=false, no final PASS.
- Memory retrieval returned prior real RK28 and RK15; not new knowledge acquisition. Goal-state evidence sent back to model following final attempt; model's full history retained in process, not a cross-process recovery test. Existing runtime experience indexed separately.

## Resources
Minimum sampled Android available RAM, in chronological order: 1,383,530,496; 1,438,289,920; 1,479,491,584; 1,357,455,360; 1,363,218,432 bytes. Device charging at 100%; no isolated energy/thermal or continuous memory pressure experiment. v19 first 5 resource samples; model call sum 36.680s, tool sum 30.317s. Not sustained throughput.

## MediaTek NPU follow-up — distinguish support layers
- Device `getprop ro.soc.model` returns MT6899. Although [public supported-SoC guide](https://developers.google.com/edge/litert/next/mediatek) omits MT6899, the [upstream compiler plugin list pinned 2026-12-08](https://github.com/google-ai-edge/LiteRT/blob/abf75b190dd0576d574aefa7221e893a30753489/litert/vendors/mediatek/compiler/compiler_plugin.cc#L85-L100) explicitly includes mt6899. Static extraction from actual LiteRT MediaTek AAR 2.5.0 also contains mt6899 in compiler ELF. v15 actual graph JIT executed with matching Neuron SDK 8.2.26. This supports the compiler path, not proof of LLM delegation. v17 generic Qwen graph still fell back to CPU.
- [Official LLM-on-NPU documentation](https://developers.google.com/edge/litert/next/litert_lm_npu) gives MediaTek-specific models for MT6989/MT6991, not MT6899. [Qwen3 model card](https://huggingface.co/litert-community/Qwen3-0.6B) offers MT6993 variant, not proof of compatibility. Need actually compiled/packed compatible LLM artifact, not relabel the SoC or claim NPU by backend flag. AOT/JIT SDK compatibility and supported ops remain empirical questions.

## Evidence and open questions
[Source, receipts, summaries, model logs, resource samples and APK SHAs (tar.gz)](evidence/2026-12-21-local-agent/v18-v19-evidence.tar.gz). Archive SHA-256: `be3e657a52a3a316771a968a343807252f607748551a1ea07a949583cce98b6f`. Heavy APKs and complete runs stored on device in ~/AI-Workspace/Knowledge/Local-Intelligence/acceleration-apk-20261219/research-v18 and research-v19. This demonstrates a real local goal loop with recovery once, but another observed failure means it is not qualified as reliable general autonomy. Next experiments need diverse non-scripted tasks, correct branching under uncertainty, cross-process checkpoint resume and experience reuse, system-service offline, energy/thermal and actual NPU LLM acceleration. No production integration chosen.


Full uncompressed local evidence commit `8c5484054baef715a6bb2d21b80e17c107619947` in the separate research worktree. Git HTTPS push from guest required credentials not present; archive synchronized via authorized GitHub connector.
