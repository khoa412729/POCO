# POCO Local Intelligence — compiling an LLM for the MT6899 NPU (research branch A)

Research only, 22 Dec 2026. All export, quantization, compilation and quality checks ran in a Linux x86-64 container. Nothing in this file has run on the phone yet.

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

## Not established

- That the compiled model loads and runs on the phone, or how fast it is there. A successful compilation does not show that.
- That the integer version keeps the quality of the original beyond the ten questions above.

## Next

1. After the v20 queue: on the phone, download the public checkpoint (1.5 GB), rebuild, compile for the NPU, and run. Compare speed, memory and answers with the CPU and GPU results of v16.
2. If the NPU run works, repeat the pipeline with a larger model and a larger calibration set.

Evidence: [`evidence/2026-12-22-npu-aot/`](evidence/2026-12-22-npu-aot/) (compiler logs, wrapper, operator lister). `$WORK` in the logs replaces the working directory. The "MVPU" and OpenCL errors in the logs also appear in the compilations that succeeded.
