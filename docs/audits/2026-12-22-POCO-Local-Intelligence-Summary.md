# POCO Local Intelligence: summary for the next agent (17–25 December 2026)

Start here before continuing the research, whether you are Codex, ChatGPT or Claude Code. It covers ChatGPT's work (17–21 December) and Claude Code's work (21–25 December). Times are Vietnam time (ICT, UTC+7). Every figure comes from the linked record; if they differ, the record wins.

**Status: closed by the owner on 26 December, without reaching the goal below.** Reopen it only at the owner's word. Gemma 4 E4B was tried twice in the cloud (24 and 25 December) and once on the phone (26 December). The research put nothing into the product, except the removal of POCO's own runtime guards (PR #23).

**What others have (GitHub, 26 December):** a search by keyword, mostly of project pages. Offline chat on Android is common ([PocketPal](https://github.com/a-ghorbani/pocketpal-ai), [MNN Chat](https://github.com/alibaba/MNN)). For control of the phone, the widely used agents leave the thinking to a model elsewhere ([Mika](https://github.com/wangzan101/Mika), [OmniBot](https://github.com/omnimind-ai/OmniBot)). [PokeClaw](https://github.com/agents-io/PokeClaw) runs Gemma 4 E2B on the phone. It reports 4 of 4 short single tasks on a Pixel 8 Pro at about 2.5 minutes each, and lists flows across apps under its cloud mode. No measured figures for this phone's chip were found.

## The goal, and where it sits

The owner's words on 22 December: like ChatGPT or Claude without a network, and able to use the phone as an assistant does through Remote Desktop Commander.

That is phase 5 of the [roadmap](https://github.com/khoa412729/Fundamentals/blob/main/agent-harness/operational/POCO-PRE-UXUI.md#execution-grouping-and-roadmap) (Native Intelligence & Adoption). Phases 1 to 4 are done since 24 December; phase 5 has started with those trials.

## The answer so far

- **The phone can do its part.** A local model runs with no network at all, and POCO can run commands, handle files, and open, read and tap apps, also on a locked phone.
- **The model is the weak part.** Gemini Nano (`nano-v4-fast`) is good at short questions and short tasks in one app. It has not finished a task across several apps with general tools.
- **A larger model did not change that.** On a simulated phone in the cloud, Gemma 4 E4B was right in Settings and the calculator (6 of 6 runs) and finished none of 6 runs across several apps ([record][e4b]). With tools that do the exact work it finished 2 of 11 ([record][exact]). On POCO itself it runs, but takes nearly all free memory ([26 December](2026-12-24-POCO-Gemma-4-E4B-Cloud-Trial.md#on-poco-itself-26-december)).

## What works, with evidence

| Question | Result | Record |
|---|---|---|
| Local inference with the whole phone offline | Yes: 2 of 2 tasks, about 134 s without any network, on battery, locked, held awake | [v20 §11][v20] |
| Working on a locked phone | Yes: observe, act, capture and open on a POCO virtual display | [v20 §3][v20] |
| Structured tool calls from Nano | Yes: right tool in 4 of 4 | [AICore][aicore] |
| A long task with tools made for it | 5 of 5 valid runs directly on Android; 1 of 5 in the earlier version through Debian | [native agent][native], [v18–v19][long] |
| Local search over documents | Vector search: right first hit in 5 of 6, in the top three in 6 of 6 | [RAG][rag] |
| Own model on the CPU and GPU | Qwen3-0.6B INT4: about 39 and 36 tokens/s | [evidence map][map] |
| Own model on the NPU | Yes. Qwen3-0.6B: 678-token prompt in 0.95 s, 30 tokens/s. Qwen3-1.7B: 8.2 tokens/s, 8 of 10 short questions, beside POCO and the Debian VM | [NPU][npu] |
| Vietnamese speech output without a network voice | Yes | [Android][android] |
| Xiaomi HyperAI from a normal app | No: 15 of 15 services returned no connection | [Android][android] |

## Nano as an agent with general tools

Finished runs since 21 December, on several versions of the tools. These are counts, not success rates. The 24 runs of the memory study are listed apart.

| Task | Passed | Main finding |
|---|---|---|
| Read facts in Settings | 6 of 6 | One of them fully offline |
| One sum in the calculator | 11 of 14 | No pass was shown to come from the screen; Nano mostly worked the sum out itself |
| Read a web page into a file | 1 of 3 | Both failures were faults of our reading tool, now fixed |
| Sort five files and write an index | 0 of 4 | Same misfiling each time, then one call repeated to the limit |
| Several apps, one long goal | 0 of 4 | Skipped steps, invented results |
| Several apps, one short step at a time | 0 of 3 | The last run did all steps in order and got one value wrong |

**Memory of earlier runs** did not raise the number of full passes in 24 runs (n=2 per cell). It made one task shorter, but a general hint did the same.

## What to carry over into a future agent

1. **Give the model short steps, not the whole task.** This repaired skipped steps. See `evidence/2026-12-22-agent-steps/`.
2. **Ask "what are you looking for" before the tap.** Right first tap in 18 of 18, against 4 of 6 without it.
3. **Let it name an element by its text, not by a line number.** 6 of 6 against 0 of 6 on the same screens.
4. **Keep random text out of the prompt.** Changing only a random folder name in the tool texts turned one wrong tap into the right one.
5. **Tell it when it repeats a call.** 3 of 3 against 1 of 3 in the calculator task, n=3 each. Whether the product does this is the owner's decision.
6. **Let the program copy values.** Nano finds the right line, but chose the wrong part of `16 BP2A.250605.031.A3`. Four ways of asking were tried on 9 questions, and none was right every time. With `read_value` and `{name}` (25 December) the program copies exactly and types a sum exactly, but E4B still chose the wrong value in 5 of 9 long runs across apps.
7. **Prefer a direct command to reading the screen** where Android offers one. This is a proposal: the runs with tools made for the task passed, those with general tools across apps did not.
8. **Judge by the real result.** A pass by the final file did not prove that the model had read the screen, and a check of the format accepted invented numbers.

## Traps that cost time

- **Sleep:** on battery, Nano stalled in 3 of 3 runs when the phone slept. With an ordinary wake lock, both offline tasks finished.
- **Memory:** heavy load made Android kill POCO and then the Debian VM, on 21 December at 22:41 and on 22 December at 14:04. Check free memory before loading a model. The NPU library keeps a spare copy of about 2.9 GB that must be released.
- **NPU library:** use `libneuronusdk_adapter.9.mtk.so` (9.2.1). The default 8.2.26 rejects part of the model. INT4 weights are not accepted.
- **Calculator:** Xiaomi's calculator shows injected text but does not evaluate it. Tap its keys. Its package is `com.miui.calculator`, and its keys are named in Vietnamese words.
- **Temperature:** `dumpsys battery` is stale while the phone sleeps. Read the thermal service.
- **Chrome** reports one sentence in several pieces. `screen_text.cjs` joins them.
- **Private screens:** with general tools the model reached the password manager, a feedback form with a live send button, and Chrome's share sheet. Nothing was sent. Raw screens stay on the phone.
- **AICore gives no large model here:** asking for `FULL` still returned `nano-v4-fast`, without an error.

## Not known

- How fast Gemma 4 E4B is on POCO with nothing else running. One run beside POCO and the VM gave 2 to 9 tokens/s and pushed the owner's other apps out of memory ([26 December](2026-12-24-POCO-Gemma-4-E4B-Cloud-Trial.md#on-poco-itself-26-december)).
- Power use of any model.
- Success rates: most counts above come from changing versions of the tools.
- Whether an app, not only the shell, can use the NPU route.
- The 1.7B model with prompts over 41 tokens, or a context over 1,024 tokens on the phone.

## Owner's decisions that still apply

- Leave Android's own guards alone. Keep POCO's runtime guards open. **Add no protection mechanism without asking the owner and getting a yes.**
- Research does not go into the product without the owner's decision.
- Ask before a large download on mobile data. Ask before loading a large model onto the phone.
- The Debian VM keeps running until the owner says otherwise.
- Keep research files that would have to be downloaded or built again.

## Where things are

| What | Where |
|---|---|
| Agent runs, both one-step probes, short steps | [v20 record][v20], `evidence/2026-12-21-local-agent-v20/`, `evidence/2026-12-22-agent-grounding/`, `evidence/2026-12-22-agent-steps/` |
| NPU build, compile and run | [NPU record][npu], `evidence/2026-12-22-npu-aot/` |
| Gemma 4 trials, the simulated phone and the exact tools | [first record][e4b], `evidence/2026-12-24-gemma4-e4b-cloud/`; [second record][exact], `evidence/2026-12-25-gemma4-e4b-tools/` |
| Earlier research by ChatGPT | [evidence map][map] and the records it lists |
| On the phone | Raw runs in `research-local-intelligence-20261221/claude-s2`, small rebuild files and tools in `/data/local/tmp/poco-npu`. All models were [removed on 25 December](2026-12-24-POCO-Phase-1-C-to-F.md#25-december-leftovers-from-before-ai-connector) with the owner's agreement; a new trial downloads and rebuilds them. The research app `local.poco.research` was uninstalled the same day; its v20 APK is in `Knowledge/Local-Intelligence/research-v20` in Debian |

Tests that need no phone: `node test_steps.cjs` (26), `test_screen.cjs` (11), `test_grounding.cjs` (13), `test_specs.cjs` (7), `test_tap.cjs` (12), `test_tools_e.cjs` (8), `test_sim.cjs` (13), `test_tools.cjs` (21).

## Next

- **Paused since 25 December.** The owner chose C of the [three ways after the second trial][exact-means]: wait for a better model. Do not start new trials without the owner's word.
- **When a better model appears:** run it on the simulated phone first, with `trial.cjs` and `kind_probe.cjs` of 25 December. Ask the owner before loading it onto POCO, because the load may push POCO and the VM out of memory.
- **Not chosen, still possible:** the program holds the steps of known tasks, and the local model only picks the task, fills in its words and answers short questions. It could build on the shared list of commands and states (`native.catalog`), chains of steps that the phone runs by itself (`job_run`), saved processes in the app, and jobs in Debian that outlive a dropped connection.
- **Paused, not cancelled:** three more runs of the multi-app task with Nano on one fixed version of the tools, and round 3 of the memory study.

[e4b]: 2026-12-24-POCO-Gemma-4-E4B-Cloud-Trial.md
[exact]: 2026-12-25-POCO-Gemma-4-E4B-Exact-Tools-Trial.md
[exact-means]: 2026-12-25-POCO-Gemma-4-E4B-Exact-Tools-Trial.md#what-it-means
[v20]: 2026-12-21-POCO-Generic-Agent-v20-Research.md
[npu]: 2026-12-22-POCO-NPU-AOT-Research.md
[map]: 2026-12-19-POCO-Local-Intelligence-Evidence-Map.md
[native]: 2026-12-21-POCO-Native-Receipt-Learning-Research.md
[long]: 2026-12-21-POCO-Local-Agent-Long-Horizon-Research.md
[aicore]: 2026-12-17-POCO-AICore-Empirical-Followup.md
[rag]: 2026-12-19-POCO-Local-RAG-Research.md
[android]: 2026-12-19-POCO-Android-Intelligence-Research.md
