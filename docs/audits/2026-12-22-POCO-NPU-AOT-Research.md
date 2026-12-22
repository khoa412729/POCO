# POCO Local Intelligence — compiling an LLM for the MT6899 NPU (research branch A)

Research only, 22 Dec 2026. Export, quantization and calibration ran in a Linux x86-64 container. The final model is rebuilt, compiled and run on the phone.

**Result: an LLM runs fully on the phone's NPU.** Every prefill and decode operator of an own Qwen3-0.6B build runs there. Compared with the public 4-bit model on the CPU it reads a 678-token prompt about 4 times faster, writes at about half the speed, and uses about 1/50 of the CPU time. Details are in "On the phone's NPU".

## Question

The [v17 probe](2026-12-19-POCO-LiteRT-LM-v17-Research.md) asked LiteRT-LM for the NPU with the public generic Qwen3-0.6B and got CPU fallback. Is the chip unsupported, or is the model in the wrong format?

## Tools

- `ai-edge-litert` 2.5.0 and `ai-edge-litert-sdk-mediatek` 2.5.0 from PyPI. The SDK package downloads NeuroPilot host libraries 8.0.10, 9.0.2 and 9.0.3.
- The compiler looks for the SDK at the relative path `external/neuro_pilot/v8_latest/host/lib/`. With the pip packages alone it fails with "Failed to load NeuronAdapter shared library". A symbolic link at that path fixes it (`ap.sh`).

## Results

| Test | Result |
|---|---|
| Is MT6899 a compiler target? | Yes. The compiler plugin and all three SDK versions contain `mt6899`, and the plugin logs "SoC model mt6899 is supported". Google's documentation and the Python `SocModel` list both omit it. |
| Two-ADD test graph for MT6899 | Compiled with SDK v8 and v9: 2 of 2 operators, 1 partition |
| Generic Qwen3-0.6B (`dynamic_wi4b32_afp32`, SHA-256 `bf1aba9c…`) for MT6899 | Failed, no output |
| Same model for MT6991 (Dimensity 9400) | Failed with the same rejections and counts |

Operators rejected in the generic model, the same on both chips:

| Operator | Count | Note |
|---|---:|---|
| `FULLY_CONNECTED` with INT4 weights | 113 | "Int4 is not supported" |
| `STABLEHLO_COMPOSITE` | 112 | matches the 28 each of `odml.qkv_norm_rope`, `odml.cache_update`, `odml.sdpa_transposed` and `odml.swiglu`; `odml.rms_norm` (57) is not in the count |
| `EMBEDDING_LOOKUP` | 1 | |

The mapping of the 112 to those four names is inferred from the counts; the log gives only the operator number.

**Conclusion so far:** the generic model is in a format this compiler does not take. That is not specific to MT6899.

## What a working MediaTek model looks like

`Qwen3-0.6B.mediatek.mt6993.litertlm` (SHA-256 `cc87c8a3…`, 1.20 GB), published for the Dimensity 9500, is built differently:

- `prefill_128` and `decode` are one `DISPATCH_OP` each, so the whole transformer runs as one NPU block with INT16 inputs.
- The embedding table is a separate model.
- A third model (`tf_lite_aux`) computes the mask, the rotary position values and the cache update outside the NPU block. This is the `TF_LITE_AUX` section that v17 reported missing.

No public LLM build for MT6899 was found. Public MediaTek LLM builds in the litert-community collection target MT6989, MT6991 and MT6993.

## Own build of Qwen3-0.6B for MT6899

Pipeline: `litert-torch` 0.11.1 (`npu_export` stages: export, calibrate, quantize), then the MediaTek compiler. Source: `Qwen/Qwen3-0.6B`, `model.safetensors` SHA-256 `f47f7117…`. Prefill length 128, context 1024.

| Stage | Result |
|---|---|
| Export in split-cache layout (INT8 weights, float activations) | 134 s. Every operator was translated, but the NPU took 0 of 2,055 and 0 of 1,968: "Bias should be floating point type" on the mixed INT8/float layers |
| Calibration (16 prompts, 24 generated tokens each) and quantization to INT16 activations, INT8 weights | 501 s + 26 s |
| Compile for MT6899, SDK v8 | 25 s. Prefill 1,616 of 1,616 operators, decode 1,573 of 1,574, one partition each. Output 1.04 GB, SHA-256 `8a79f505…` |
| Compile for MT6899, SDK v9 | 38 s, same partitioning. SHA-256 `7ca2937e…` |

The operator left out of decode is the output layer (`lm_head`, 151,936 × 1,024, INT8), which would run on the CPU for each generated token. Apart from that layer the structure matches the published MT6993 model: one `DISPATCH_OP` for each of prefill and decode. In the MT6993 model the output layer is inside the NPU block too.

The phone has both NeuronAdapter libraries (`libneuronusdk_adapter.mtk.so` and `libneuronusdk_adapter.9.mtk.so`).

### Quality check on the container CPU

Ten short questions that were not used for calibration, greedy decoding, thinking switched off, up to 24 new tokens. An answer counts if it contains the expected text (`prompts.py`, `ev_torch.py`, `ev_q.py`, `quality-*.log`).

| Version | Correct |
|---|---:|
| Original, FP32 in PyTorch | 6/10 |
| INT8 weights, float activations (export stage) | 6/10 |
| INT8 weights, INT16 activations (the version compiled for the NPU) | 5/10 |

The integer version lost one question the other two got right: it answered "Japan" for the capital of Japan. Ten questions are too few to measure a small loss. The original itself fails 4 of them, so Qwen3-0.6B is a test of the NPU route and not a candidate for the agent.

### Getting the model to the phone without publishing it

The phone can rebuild the quantized model from the public checkpoint. All 198 large weight tensors (197 in the transformer, 1 embedding) equal `clamp(round(weight / scale))` exactly, so only a 1.1 MB skeleton has to be sent (`skeleton/`). `rebuild.cjs` produced both files bit-identical to the originals in the container (12 s for the transformer) and refuses to write a file whose SHA-256 differs. The NPU compilation then has to happen on the phone.

**On the phone (08:12–08:18 ICT 22 Dec).** The public checkpoint downloaded in about one minute. `rebuild.cjs` and `assemble.cjs` produced the 771 MB bundle in 28 s, with the expected SHA-256 `6ee71e1d…`.

Compiling needs 3.6 GB of peak memory on x86. Two compilations of the same input gave different output hashes, so a compiled file cannot be checked by hash.

### First run on the phone: silent CPU fallback

`npu_run` (LiteRT-LM 0.21.0 C API, Android shell, no new APK) loaded the bundle with `backend=npu` and the MediaTek dispatch and compiler libraries beside it. LiteRT-LM announced "NPU JIT compilation caching enabled" but never loaded the compiler plugin, and every operator went to XNNPACK on the CPU. No error was reported. I stopped the run before the first answer. **`backend=npu` alone therefore does not prove that the NPU is used.**

LiteRT applies the plugin only if its environment names a compiler plugin directory (`compiled_model.cc`, v2.5.0). The log shows no plugin being loaded in this run, although the library was in the dispatch directory. The model therefore has to be compiled first. `npu_jit.c` does that on the phone with LiteRT 2.5.0 and writes a bundle with the compiled model.

## On the phone's NPU (08:19–08:58 ICT 22 Dec)

`npu_run` and `npu_jit` ran in the Android shell. No APK was installed. The research queue was paused between runs or already finished, so no agent run overlapped with these measurements. The phone was charging, with thermal status 0.

### What it took

1. **The newer adapter.** The phone's default `libneuronusdk_adapter.mtk.so` reports version 8.2.26. It rejected 110 prefill operators and split the model into 111 and 114 partitions, so I stopped it. `libneuronusdk_adapter.9.mtk.so` (9.2.1) takes them all. `npu_jit` finds it through a symbolic link under the default name in a private directory that comes first in `LD_LIBRARY_PATH`. No system file was changed.
2. **The output layer inside the NPU.** With one operator left out (the 151,936-wide output layer, INT16/INT8), decode ran at 1.2 tokens/s with one CPU thread busy. Keeping that layer in float made the compiler reject the whole decode part ("Bias should be floating point type"). Splitting it into four layers plus a concatenation (`split_head.py`) works: 1,616 of 1,616 prefill and 1,578 of 1,578 decode operators, one partition each, in the container and on the phone.
3. **Calibration with long prompts** (below).

| Build | Decode operators on the NPU | First token | Decode |
|---|---|---:|---:|
| Output layer on the CPU (`run_n3`) | 1,573 of 1,574 | 1.05 s | 1.2 tokens/s |
| Output layer split in four (`run_n5`) | 1,578 of 1,578 | 0.16 s | 30 tokens/s |

Medians over the same 13 short prompts (20–41 tokens). Compiling on the phone takes 106 s, 150 CPU-seconds and 4.1 GB of peak memory. It is needed once per model and phone software version. The compiled bundle is 1.20 GB.

### NPU, CPU and GPU

CPU and GPU ran the public generic `Qwen3-0.6B` (`dynamic_wi4b32_afp32`, INT4 weights, 343 MB) with the same runtime, LiteRT-LM 0.21.0. The weights therefore differ: the table compares the routes that are available on this phone, not the same file on three processors. Medians of 4 rounds.

| | NPU | CPU | GPU |
|---|---:|---:|---:|
| First token, 206-token prompt | 0.32 s | 1.06 s | 0.59 s |
| First token, 433-token prompt | 0.61 s | 2.40 s | 1.18 s |
| First token, 678-token prompt | 0.95 s | 4.10 s | 1.63 s |
| Prefill, 678-token prompt | 744 tokens/s | 166 tokens/s | 424 tokens/s |
| Decode, 64 tokens | 30 tokens/s | 60 tokens/s | 36 tokens/s |
| CPU time per round (4 prompts) | 1.0 s | 51 s | 1.6 s |
| Peak resident memory | 1.82 GB | 0.81 GB | 0.85 GB |

- CPU time per round is the difference between a 4-round and a 1-round process, divided by 3, so loading is excluded.
- An agent reads long screens and writes short tool calls. In the v20 runs the largest prompts were 2–16 thousand tokens. That is the NPU's strong side. This build has a context of 1,024 tokens, so agent-sized prompts are not tested.
- Resident memory does not include memory held by the NPU or GPU drivers. Power was not measured because the phone was charging.

### Prompts over 128 tokens failed at first, because of the calibration

These speeds were measured with the first calibration, and its answers to the three long prompts were wrong: chat text in two cases and only blank lines in the third. The CPU gave 13, 32 and 58 where 13, 31 and 57 were expected, and the GPU 13, 32 and 68.

- **Not the NPU.** On the container's CPU the integer model answered a similar prompt with 8 lines (5, correct) and failed on the 206-token one (chat text instead of 13). Its float version gave a number each time: 5, 3 and 31 where 5, 13 and 31 were expected (`long-*.log`).
- **Cause.** All 16 calibration prompts were shorter than one prefill block of 128 tokens. The prefill graph therefore never saw a filled KV cache, and 110 tensors in the transformer and 61 in the auxiliary model were calibrated with a range of exactly zero.
- **Fix.** Six more prompts of 178–861 tokens (`longcal.py`, 80 s in three parallel parts), merged by taking the wider range (`merge.py`). No tensor has a zero range any more.

**After the fix.**

| Prompt (expected) | Container CPU, integer model | Phone NPU |
|---|---|---|
| 8 lines (5) | started a sentence, cut at 8 tokens | not run |
| 20 lines (13) | 13 | 5 |
| 45 lines (31) | 31 | 32 |
| 72 lines (57) | not run | 65 |

The phone prompts end with `/no_think` and the container prompts do not, so the two columns are not the same test.

- The garbage is gone: the NPU now answers every long prompt with a number, the same one in 3 of 3 rounds.
- **The numbers are still wrong, 0 of 3.** The 4-bit model gets 1 of 3 on the CPU and on the GPU. A 0.6B model is too weak for this lookup on every processor, and three prompts cannot show whether the integer build is weaker still.
- Speed did not change: 0.95 s for the 678-token prompt, 26–31 tokens/s decode on the long prompts.
- The ten short questions give 6 of 10 on the NPU, before and after the fix. The original model also gets 6.

## Longer context and larger models (container only, from 09:00 ICT 22 Dec)

Nothing in this section ran on the phone, which was left free for another session.

### A 4,096-token build of the 0.6B model compiles

- Same steps as above with `cache_length=4096`. Three more calibration prompts (1,347, 2,012 and 3,514 tokens) fill the later cache positions. Their ranges were merged with those of the 1,024-token build, and no tensor has a zero range.
- The MediaTek compiler takes every operator: 1616 of 1616 for prefill and 1578 of 1578 for decode, one partition each.
- Compiling took 38 s and 5.9 GB of memory in the container. The compiled graph is 1,035,379,520 bytes. The phone's own compiler has not been tried with this build. It needed 4.0 GB for the 1,024-token build.

### Is the model good enough for the agent?

Before building a larger model for the NPU, the original weights were tested on the container CPU (`cap.py`, float32, greedy, thinking off). The tests are small and home-made, so they rank models only roughly.

| Test | Qwen3-0.6B | Qwen3-1.7B | Qwen3.5-2B |
|---|---|---|---|
| Ten short questions | 6/10 | 8/10 | 9/10 |
| Find the line number of one item in a list of 20, 45, 72 or 150 lines | 3/12 | 8/12 | **12/12** |

**Choosing the next tap** depends strongly on how the question is asked. The first version marked every line `[clickable]` and asked in English. Later versions list plain lines.

| Test (right / asked) | Qwen3-0.6B | Qwen3-1.7B | Qwen3.5-2B |
|---|---|---|---|
| First 8 goals, 3 shuffles, `[clickable]` lines, English | 1/24 | 5/24 | 9/24 |
| The same, plain lines, Vietnamese | 0/24 | **18/24** | 10/24 |
| 16 new goals, 2 shuffles, plain lines, English | 5/32 | **22/32** | not run |
| The same, Vietnamese | 0/32 | **22/32** | not run |
| The same, Vietnamese, one sentence before the answer | 12/32 | 5/32 | not run |

- **Qwen3-1.7B is the best candidate for the NPU.** It picks the right line in 22 of 32 new cases in one short answer, and it has the same architecture as the 0.6B model, whose operators the NPU takes completely.
- The 0.6B model fails when it answers at once. Writing one sentence first lifts it to 12/32, still too low.
- Qwen3.5-2B reads long lists best (12/12), and picks steps worse than the 1.7B model once the lines are plain. 18 of its 24 layers use linear attention, which the exporter unrolls into a 128-step loop, so it is also the riskier build.
- Scoring: an answer counts only if its final number is the right line. An earlier scorer also accepted answers that merely repeated the item's name, which made the 0.6B model look far better in one test (15/24 instead of 1/24 on the text that was logged). Those numbers are not used here.
- Its own thinking mode is too slow for single taps: Qwen3.5-2B did not finish one screen in 400 tokens, over 13 s at the 30 tokens/s seen on the phone.
- These screens are made up and have 18 lines. Real screens and whole tasks are not tested.

### Exporting the 1.7B model

- The default exporter needs more than the container's 15 GB and was killed. The V2 converter with `delete_in_memory_params` reads the weights from disk: 511 s, 9.6 GB peak, a 2,056,917,840-byte model with a 4,096-token context. It needs a newer TensorFlow (`tf-nightly` 2.23.0.dev20261203).

### Calibrating, quantizing and compiling the 1.7B model (12:00–13:30 ICT)

- The exported float model answers 9 of the 10 questions.
- Calibration ran in three parts (650, 411 and 326 s, 12.6–13.0 GB peak). Quantizing took 42 s and 8.5 GB. The output layer is split into four parts, as for the 0.6B model.
- The container compiled the whole model for the NPU: decode 1,578 of 1,578 operators and prefill 1,616 of 1,616, one partition each, 120 s. The result is 3,100,545,384 bytes, because decode and prefill each keep a full copy of the weights.
- **Compiling the whole model needs 14 GB of memory**, more than this 12 GB phone has. Compiling only one of the two graphs still needs 12.5 GB (decode) or 11.6 GB (prefill).

### Compiling one block of layers at a time (13:30–14:00 ICT)

Cutting the graph into blocks inside one file helps little, because the compiler keeps every finished block in memory: seven blocks still needed 11.1 GB. Compiling each block as a separate model solves it.

`piece.py` writes the 1.7B model as 15 small models: seven blocks of layers for prefill, seven for decode, and the output layer. The phone rebuilds each block from the public weights and a small skeleton (`sk17.tar`, 2.4 MB for everything), checks its SHA-256, compiles it with `npu_piece` and deletes the source.

| Where | What | Peak memory | Time | NPU operators |
|---|---|---:|---:|---|
| Container | whole model | 14.0 GB | 120 s | 3,194 of 3,194 |
| Container | one block of layers | 1.7–1.8 GB | 7–8 s | all |
| **Phone** | each of the 14 blocks of layers | 1.0–1.3 GB | 10–13 s | all |
| **Phone** | output layer | 1.9 GB | 13 s | all |

**All 15 blocks compiled on the phone (13:50–13:57 ICT)**, on battery at 43 °C, in under seven minutes including rebuilding the weights. The 0.6B model compiled whole needs 4.1 GB there. The container peaks come from `RssAnon` plus file pages; the phone's from `getrusage`. Details: `blocks-1.7b/phone-blocks.txt`.

`asm17.py` then joins the compiled blocks into one model with the original inputs and outputs, where every block is one NPU call. The phone wrote the joined bundle (3,418,115,800 bytes) in 14 s.

The integer version of the model answered 7 of the ten questions in the container, the float export 9 (`blocks-1.7b/quality-1.7b-int.log`). Both missed spelling "phone" backwards. The integer version also missed the translation of "con mèo" and the count of `.txt` files. Quantization therefore costs some quality here; ten questions are too few to say how much.

### First load on the phone: it runs, but it pushes other apps out

With the owner's agreement the joined model was loaded once (14:04:33 ICT, one short prompt, `phone-load.txt`):

| | Qwen3-1.7B |
|---|---:|
| Loading | 71.5 s |
| First token, 28-token prompt | 1.42 s |
| Decode, 11 tokens | 8.4 tokens/s |
| Answer to "23 + 19" | "23 + 19 = 42", correct |
| Lowest available memory while loading | 0.24 GB (2.25 GB before) |

- **The POCO app, AICore and the Debian VM went down** while the model loaded (process start times and `uptime`; the kill log was not read). POCO was running again at 14:05:29 and the VM at 14:06:00; this session did not restart them. Debian showed no failed unit. The owner noticed the phone lagging.
- The speed is one run under memory pressure. It is not a benchmark, and it is not comparable with the 0.6B medians above.
- **In that form the 1.7B model was not usable next to normal phone use** (the next sections fix most of it). The prefill blocks (1.38 GB) and the decode blocks (1.73 GB) each carry their own copy of the weights. A build that reads the prompt with the decode blocks alone would need roughly half the memory, at the price of slow prompt reading. That is untested.

### Why the 1.7B model needs so much memory, and what removes it

Single blocks were loaded and timed alone on the phone (`npu_time`, `phone-block-times.txt`), with over 4 GB available, so without memory pressure:

| Block | Size | Median time per call | Memory taken after loading |
|---|---:|---:|---:|
| Four decode layers, 1 token | 202 MB | 9.7–12.9 ms | about 0.45 GB |
| Four prefill layers, 128 tokens | 202 MB | 73.7 ms | about 0.49 GB |
| Output layer | 313 MB | 9.9–10.5 ms | about 0.6 GB |

- **Every block is held twice.** One copy is in the NPU's memory. The other, of the same size, is ordinary private memory (`RssAnon` 203 MB for a 202 MB block). LiteRT's source says that `NeuronModel_restoreFromCompiledNetwork` copies the bytecode and that only the V3 call avoids it. V3 needs NeuronAdapter 10; this phone's 9.2.1 library does not contain it.
- **The private copy can be given back.** After loading, `madvise(MADV_DONTNEED)` on that region returned 0.18–0.3 GB per block. Twenty more runs gave the same output bytes as before, for a layer block and for the output layer. This relies on undocumented behaviour of the 9.2.1 library.
- **A second saving is one set of weights** for reading and writing. MediaTek's `--extract-static-data` does this in principle, but one 50 MB layer did not finish in 45 s and used 4.8 GB. One graph with a small token window for both jobs would also do it. Its speed is not measured.

**The release now happens during loading** (`release_copy.h`, used by `npu_run`): when the next block is loaded, the previous copy is given back. With the Qwen3-0.6B bundle, ordinary private memory after loading fell from 1,098 MB to 176 MB. The 13 answers were byte-identical, also in a second round, and the program ended normally (`phone-release-copy.txt`). A first version also released the allocator's header and died in cleanup, after all answers; the fixed version leaves the edges of the region alone.

### The whole 1.7B model with released copies

The owner agreed to a second load (17:33:50–17:34:28 ICT, 13 prompts, `phone-load2.txt`):

| | First load, 14:04 | With released copies, 17:33 |
|---|---:|---:|
| Loading | 71.5 s | 8.7 s |
| Lowest available memory | 0.24 GB | 1.23 GB |
| POCO, Debian VM, AICore | all went down | all kept running |
| Median first token, 20–41 token prompts | 1.42 s (one prompt) | 0.82 s |
| Median decode | 8.4 tokens/s (one prompt) | 8.2 tokens/s |

- **It now runs next to POCO and the Debian VM.** Android still closed 38 background app processes, 10 of them from installed apps.
- **Answers:** 8 of the ten questions by the fixed rule. It got the letters of "phone" backwards right but wrote them with spaces. It counted 3 `.txt` files instead of 2. The container's CPU run of the same integer model got 7, so the NPU does not lose quality on this small test.
- **Speed is below what the single blocks suggested** (10–13 tokens/s). The cause is not known.
- The 0.6B build writes about 30 tokens/s on the same NPU. At 8 tokens/s a 60-token tool call takes about 7 s, before reading the screen.

**One set of weights is probably not worth it.** One graph with a small token window could both read and write, and would save roughly another 1.4 GB. A straight line between the measured block times (11 ms for 1 token, 74 ms for 128) gives this estimate; no such graph was built:

| | Decode | Prefill |
|---|---:|---:|
| Two graphs, as now | 11 tokens/s | 250 tokens/s |
| One graph, window of 16 tokens | 7 tokens/s | 115 tokens/s |
| One graph, window of 32 tokens | 5 tokens/s | 165 tokens/s |

These figures add up single blocks, and the whole model decodes about 30 % more slowly than that. An agent reads prompts of 2,000 tokens and more, so slower reading costs more than the memory gains.

## Not established

- That the integer versions keep the quality of the originals beyond the short tests above.
- The speed of the 1.7B model with prompts longer than 41 tokens, and why it decodes more slowly than its blocks.
- That releasing the private copies is safe over a long session.
- A context over 1,024 tokens on the phone, tool calling, and a model large enough to be useful for the agent.
- Power use, and speed when the phone is hot or on battery.
- Use from an app. All runs were in the Android shell (uid 2000). Whether an app may load the 9.2.1 adapter is not tested.

## Next

1. Decide whether the 1.7B model is worth more work as a second local model beside Gemini Nano. It fits in memory now, but it is slow for an agent and answered 8 of ten short questions.
2. Load the compiled model from the research APK instead of the shell.
3. Measure power on battery against Gemini Nano and the CPU.

Evidence: [`evidence/2026-12-22-npu-aot/`](evidence/2026-12-22-npu-aot/) (compiler logs, wrapper, operator lister). `$WORK` in the logs replaces the working directory. The "MVPU" and OpenCL errors in the logs also appear in the compilations that succeeded.
