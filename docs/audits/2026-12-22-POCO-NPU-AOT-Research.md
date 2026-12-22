# POCO Local Intelligence — compiling an LLM for the MT6899 NPU (research branch A)

Research only, 22 Dec 2026. All compilation ran on a Linux x86-64 container. Nothing in this file has run on the phone yet.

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

## Not established

- That an LLM compiles for MT6899 in this format.
- That a compiled model loads and runs on the phone, which has NeuronAdapter 8.2.26, or how fast and accurate it is.

## Next

1. Export Qwen3-0.6B with `litert-torch export_hf --split_cache --externalize_embedder` and compile it for MT6899.
2. If it compiles, run it on the phone after the v20 queue has finished, and compare speed, memory and answers with the CPU and GPU results of v16.

Evidence: [`evidence/2026-12-22-npu-aot/`](evidence/2026-12-22-npu-aot/) (compiler logs, wrapper, operator lister). `$WORK` in the logs replaces the working directory. The "MVPU" and OpenCL errors in the logs also appear in the compilations that succeeded.
