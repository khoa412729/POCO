# POCO Local Intelligence — living empirical research map (19 Dec 2026)

Research checkpoint, not production integration decision or completion claim. Target POCO X8 Pro (2511FPC34G), MT6899 Dimensity 8500-Ultra, Mali-G720 MC8, Android16 HyperOS3, 12GB/512GB advertised; observed native RAM total ~11.06 GiB and filesystem ~478 GiB in initial audit. Current production 5.2.11/code130, existing Debian AVF, capability registry, unified runtime, native jobs, adaptive execution and Runtime Knowledge retained. v1–v17 separate research app only. No Cloud LLM inference backend; external assistant exercised research harnesses. Internet for data/downloads is compatible with intended local inference. No product scope, policy, or production backend selected.

**Evidence labels:** D detected; V verified actual accessible interface; E executed actual output; B benchmarked observed workload; C plausible candidate not empirically run; X unavailable/failed under observed configuration, not universal impossibility. Multiple labels contextual.

## 1. Hardware Capability Map & Backend Accessibility

| Hardware/interface | Android native normal app | Debian AVF | Proof / limitations |
|---|---|---|---|
| CPU ARM64 | V/B NEON, SVE2, i8mm, dotprod, BF16, FP16; LiteRT-LM full model | B llama.cpp Qwen3 and LiteRT-LM, 8 vCPU | Native CPU and AVF same-model 4-thread comparison in v16; guest -march=native SIGILL earlier; portable armv8-a worked |
| Mali GLES/Vulkan/OpenCL | B actual GLES3.2 / Vulkan 1.3.278 / OpenCL 3 compute, normal app; GPU LLM 100% model subgraph delegation | V/B llvmpipe CPU Vulkan; physical GPU passthrough not established | Matrix 128x128 Vulkan native 0.722ms vs guest 23.07ms; separate workloads; no physical utilization counters |
| MediaTek NPU/APU | B LiteRT2.5 MediaTek compiler & dispatch with Neuron SDK8.2.26 small 2-op full delegation; B explicit NNAPI Neuron/MDLA FC | X direct device NPU access not demonstrated | NPU full LLM not established; MT6899 not in consulted documented target table; exact model compatibility matters |
| DSP | B explicit NNAPI DSP FP32 add | X direct not found | FP32 add correct; FC not supported by tested DSP driver |
| NNAPI | B vendor drivers DSP/MDLA/Neuron, CPU reference, explicit single-device graph selection | not demonstrated | Android deprecated interface, useful research path; no direct silicon counters |
| LiteRT-LM | B C API 1.2 with Android CPU/GPU, generic INT4 Qwen 0.6B | B Linux ARM64 API 0.21 | Kotlin SDK0.21 Java25 incompatible with current JDK17; alternative C/Python API works |
| RAM/virtualization | B snapshots PSS, free/available memory, swap, thermal | V ~3.8GiB guest, ~981MiB swap, available ~3.4GiB in samples | No static budget inferred; simultaneous AVF/native inference proved |
| Storage | V UFS volume free observed; local model files SHA verified | E model loading from local disk | model mmap/storage throughput, power and swap/zRAM compression rates not isolated yet |

## 2. On-device AI Inventory
- **AICore:** Nano v2 / Nano v4 Fast available via normal research app, not just Labs. Text response, multimodal synthetic GUI labels, native FunctionCall objects, tool round-trips to real runtime, streaming events, persistent session and context evidence. Nano v4 advertised context16384; v2 queried sentinel value not proven context. Nano v2 lacks function calling (error16); Nano4 4/4 tool names, schema correction enabled 2/2 end-to-end read-only tasks. Conditional branches and recovery: actual missing task-owned file -> device read -> report write -> verified readback, 9.448s. Not production POCO APK integration. Model downloads/lifecycle observed. AICore offline and continuous locked-screen lifecycle not qualified.
- **AICore Agent/Embeddings/Decisions:** Agent stateful actual answers and cross-process history persistence; EmbeddingGemma v2 768 dimensions, advertised 128/256/512/768 output, 256 tokens. Model download callback stalled previously, model subsequently available. Decisions stable after retry 7/7 fixtures (low confidence in two); preview unavailable. Agent tool use via AppFunctions not demonstrated.
- **Xiaomi HyperAI:** normal AI_ABILITY present/granted, 15/15 exported AIService connections returned null binding; AICR Core Binder transaction denied UID, Cognition Binder alive descriptor but operational interface not demonstrated; LLM/TranslateSdk signatures privileged, not granted. Actual access through documented authorized SDK not established. Model availability, local vs cloud and internal lifecycle not proved.
- **Android intelligence:** TextClassifier executed synthetic email confidence1.0; TTS English & Vietnamese actually synthesized WAV using advertised no-network voices. SpeechRecognizer on-device advertised available only, no ASR execution yet. AppSearch actual vector and text index; 17 AppFunctions service declarations and 109 indexed metadata entries; caller EXECUTE_APP_FUNCTIONS internal|privileged unavailable to normal app. OnDeviceIntelligenceManager present, no arbitrarily accessible inference method shown.

## 3. Custom Model Compatibility Matrix

| Model / model family | Container & role | Status on actual POCO |
|---|---|---|
| Gemini Nano 2 | System AICore text | B, small EN/VI tasks; function calls unsupported |
| Gemini Nano 4 Fast | System AICore text/image/function calls | B; model-driven read/write/recovery fixture, multimodal 2/2 synthetic, actual UI grounding not established |
| EmbeddingGemma v2 | system AICore embeddings | B; native 18 actual Runtime Knowledge docs, top3 6/6 |
| Decisions stable | system AICore classifiers | B; Boolean4/4 choice3/3, 197–270ms warm |
| Qwen3 0.6B Q8_0 | GGUF, AVF CPU | B 33.87t/s 8 threads; exact quality1/7 plus grammar validity2/2 / semantic1/2 |
| Qwen3 1.7B Q4_K_M | GGUF, AVF CPU | B 8.35t/s 8 threads; exact2/7; grammar valid2/2 semantic2/2 |
| Qwen3 0.6B dynamic INT4 | LiteRT-LM 343.49MB Android CPU/GPU and AVF CPU | B; metadata text/context4096/dynamic, CPU/GPU only; exact test config context1024. Advertises no native function calling or thinking capability; prompt/grammar and conventional runtime tool parsing distinct |
| Gemma 3 270M | LiteRT-LM candidate | D; model access attempt HTTP401, authorization not bypassed |
| Gemma 4 E2B/E4B; Gemma 3 1B | multimodal/text candidate weights | C; check exact public variant/license/format and measured memory before execution; no test |
| Qwen3.5 0.8B/2B, Qwen4 | newer candidate families | C; official model cards and LiteRT-LM release support not proof of target artifact/hardware compatibility |
| Phi-4-mini, Llama 3.2 1B/3B, SmolLM3 3B, MobileLLM | reasoning candidates | C; compare actual quantization, language quality, structured output, load, context, not parameter count alone |
| Whisper-family, Vosk/ASR; Piper or system TTS; OCR ML Kit; CLIP/SigLIP; multilingual translation and rerank models | specialist perception | platform TTS E, built-in OCR present; others C unless measured in separate records |
| MT6899-targeted NPU LLM | vendor compiled model | X exact public compiled artifact not located by HF search MT6899; generic Qwen metadata CPU/GPU only; negative availability observation, no universal NPU impossibility |

Frameworks assessed: LiteRT and LiteRT-LM actual executed; TensorFlow Lite/XNNPACK/YNNPACK delegates evidenced; llama.cpp actual AVF CPU; MediaTek NeuroPilot driver and LiteRT2.5 plugin actual small-graph execution; ONNX Runtime Android NNAPI, ExecuTorch Android CPU/Vulkan/NPU, MNN CPU/OpenCL/Vulkan, NCNN Vulkan candidates not yet independently run. ExecuTorch MediaTek official target listed D9300/D9400 and x86-64 NeuroPilot converter wheels: cross-build candidate for user's Windows host or other permitted existing environment, not MT6899 proof. Sources https://onnxruntime.ai/docs/execution-providers/NNAPI-ExecutionProvider ; https://docs.pytorch.org/executorch/stable/backends-mediatek.html ; https://docs.pytorch.org/executorch/stable/backends-section.html ; https://github.com/alibaba/MNN ; https://github.com/Tencent/ncnn ; https://github.com/google-ai-edge/LiteRT-LM/releases/tag/v0.21.0 ; https://huggingface.co/Qwen/Qwen3.5-0.8B ; https://huggingface.co/HuggingFaceTB/SmolLM3-3B ; https://huggingface.co/meta-llama/Llama-3.2-1B.

## 4. Benchmark Evidence & Resource Consumption Profile

| Bench | Result | Caveat |
|---|---|---|
| LiteRT 2.5 tiny ADD native | CPU 0.0215ms / GPU1.888ms / NPU0.454ms median warm; 24/24 correct | tiny graph overhead; not LLM |
| Native NNAPI quant8 16x1024x1024 | MDLA2.624ms, Neuron2.969ms, CPU9.7ms | explicit target, graph-specific |
| LiteRT-LM native CPU/GPU & AVF CPU | 4-thread longer prompt decode 39.342/35.634/17.609 tok/s; native GPU prefill 68–81t/s, CPU31–40 | same model, per-backend output token counts 42/51/42; AVF warm cache, uncontrolled thermal, no sustained comparison |
| AICore real report recovery | correct 9.448s | research harness, one actual goal |
| Local RAG | 18 corpus chunks median embed281ms, index 5.578s, FTS 4/6 top1 &5/6 top3 vs vector 5/6 &6/6; query embed253–343ms, search3–11ms; grounding9.253s | small in-domain fixture, not standardized |
| Decisions | first5.437s; warm197–270ms | 7/7, low confidence two choices |
| Persistence | 18/18 no reindex, RK12 exact, query6/14ms; Agent history recall across process5.87s | process restart, not reboot |
| Native LLM dozing | display159, physical unchanged, all six samples Dozing; v16 CPU/GPU 6/6 generation calls | separate virtual display, not persistent background service, internet available |
| AICore RAG RAM | Android available min1.00GiB; AICore max1.47GiB PSS; app max121MiB; guest available ~3.38GiB stable | sampled PSS not continuous peak |
| Native v16 RAM | Android available min1.51GiB, post2.23GiB; CPU PSS sampled max836MiB GPU1125MiB; guest stable | session init/close; no fixed allocation |
| Thermal/power | v16 transient current HAL CPU/GPU86.577C status3, global0, then55.991C; battery service45.3→44.4C unplugged | concurrent earlier build, different cached/current temp; no isolated energy or sustained throttling proof |

## 5. Integration Opportunities and local memory (research alternatives)
Reuse `agent_gateway.CAPABILITIES/SCHEMA/OUTPUTS`, `unified_runtime.catalog/discover/run_plan/advance`, NativeJobEngine Kotlin, `goal_agent.plan_for/advance`, `adaptive_runtime.wait_transition/OrderedPageSearch`, `graph_learning.record_transitions/commit`, existing native input/perception, authenticated Android bridge, virtual display, embedded shell, Debian computing. **Do not duplicate executor.** Local model can select typed capabilities; runtime performs actual action, verification receipts go into working history; exact state and checkpoint resume remain existing execution capabilities. Deterministic operations and planner can coexist. Already successful device->audio, missing file->observe->write->verify. RAG over accumulated knowledge proven separately. A fully combined RAG->plan->execute->verify->learn run is not yet qualified.
- Working: per-task session/context and checkpoint (actual persisted Agent recall).
- Episodic: receipt/checkpoint history and synthetic session serialization; actual cross-process readback.
- Semantic: EmbeddingGemma and AppSearch, exact runtime knowledge provenance retained.
- Procedural: existing RUNTIME-LEARNED, Adaptive Runtime, graph learning source; retrieval verified, acquisition of new skill and strategy improvement not independently benchmarked.
- Learning distinction: append experience/logs vs retrieve updated knowledge vs change strategies vs weight training. No fine-tuning performed or required for demonstrated RAG.

## 6. Architecture options (not a decision)
A. System-native intelligence: Nano4/Agent/Decisions/EmbeddingGemma -> typed capability registry/execution -> receipts; system model weights not duplicated, dependency on AICore availability/quotas, no need to own inference weights. 
B. Custom native: LiteRT-LM C API CPU/GPU plus LiteRT specialized NPU graphs, model store and existing registry; native GPU full graph proved. Requires model capability/quality evaluation, NPU model compilation, model lifecycle and cache tests.
C. Debian local reasoning: llama.cpp or LiteRT-LM Linux ARM64 plus existing authenticated bridge; full process execution already proved, constrained output and model portability; AVF GPU currently CPU llvmpipe, native CPU outperformed guest in measured model.
D. Hybrid research: choose deterministic known skill or appropriate inference backend on actual task measurements, use system semantic/vision plus native models and guest tools, only load needed backend; resource-aware measured behavior, no production routing policy selected. 
Quantization, mmap, KV reuse, context compression, model sharing, speculative decoding, concurrent inference, thermal scheduling need separate controlled tests. Current model loading/releasing and coexistence shown, no hardcoded production limits.

## 7. Technical Blockers & actual root causes
- Prototype/tool failures resolved: Gradle duplicate classes, JDK25 bytecode incompatible with JDK17, missing cached dependency, earlier incorrect Agent coroutine/API and AppSearch mutable vector bug; C API path worked; SurfaceFlinger association failure avoided for nonvisual computation by existing secondary_display lifecycle; stale paired ADB endpoint reconciled via authorized runtime after network change. No reset or privilege changes.
- Xiaomi caller authentication/permission, AppFunctions privilege actual restriction; exported or metadata presence not full callable API.
- NPU generic LLM metadata CPU/GPU, target model/toolchain dependency; NNAPI and LiteRT delegate succeed small graphs, do not infer NPU LLM unavailable in principle.
- AICore preview Decision unavailable, Nano v2 function unsupported; first stable decision download error later recovered; exact root unknown.
- Download-gated model HTTP401 not bypassed.
- Thermal status current HAL3 transient vs global0, no sustained evidence; do not define allocation limits from isolated samples.

## 8. Autonomy assessment and gap
Empirically proven local sensing (synthetic image, actual device state), text/semantic retrieval/decisions, typed model-selected tool calls, multi-step conditional tasks, actual successful action and missing-file recovery, receipt verification and persisted memory. User does not need a Cloud LLM for these on-device inference components. However previous research harnesses are externally orchestrated; production still not independently selecting and scheduling arbitrary goals. Existing local endpoints can support a prototype loop but general autonomous operation is not yet established. Needed evidence: 10+ step novel tasks with real GUI grounding/click and cross-app operations, resumed task after process/AVF restart, concurrent workloads with sustained thermal/power measurements, exact device-wide disconnected-network and continuous keyguard/Doze test for system services, safe user-owned test fixtures for ASR, context/TTFT/cold-warm, model reasoning/function placement and learning from novel receipts. Product decisions remain user's.

## 9. Evidence index (canonical detailed receipts)
- [Initial research](2026-12-17-POCO-Local-Intelligence-Research.md), [AICore empirical followup](2026-12-17-POCO-AICore-Empirical-Followup.md), [Qwen multistep](2026-12-17-POCO-Qwen3-Multistep-Research.md).
- [Native accelerators and real model recovery](2026-12-19-POCO-Native-Acceleration-Research.md) commit a38b3d4.
- [Xiaomi and Android intelligence](2026-12-19-POCO-Android-Intelligence-Research.md) commit 55a096b.
- [Custom Qwen comparison](2026-12-19-POCO-Custom-LLM-Comparison.md) commit 5fd4eae.
- [AICore Agent and Embeddings](2026-12-19-POCO-AICore-Agent-Memory-Research.md) commit 726ab38.
- [Local RAG](2026-12-19-POCO-Local-RAG-Research.md) commit 7eadac0.
- [Persistent memory, multimodal and Decisions](2026-12-19-POCO-Persistence-Multimodal-Decisions.md) commit 95bf3b7.
- [LiteRT native NPU](2026-12-19-POCO-LiteRT-Native-Research.md) commit dae62f1.
- [Native LLM C API GPU/CPU](2026-12-19-POCO-LiteRT-LM-Native-Research.md) commit 4cb6936.
- Detailed evidence folders next to reports; heavy artifacts and complete raw logs retained in on-device research directory. No production changes. This map is a living checkpoint and does not end the research.

### v17 evidence update (08:05–08:10)
- [No-network-entitlement CPU/GPU and NPU-request investigation](2026-12-19-POCO-LiteRT-LM-v17-Research.md): CPU/GPU completed 6/6 generations without APK INTERNET entitlement. NPU-request path generated 2 answers but XNNPACK and a missing TF_LITE_AUX were logged; no NPU LLM acceleration confirmed. Native receipt collection through Embedded Shell Binder independently works while guest transport errors. Global offline, sustained and long-horizon tests remain open.


### 2026-12-21 long-horizon v18/v19 update
- [Actual local Agent task, recovery and replication](2026-12-21-POCO-Local-Agent-Long-Horizon-Research.md): five real runs, v18 0/3, v19 1/2. First v19 23 receipts in 77.8s, automatically repaired wrong stream, wrong real Calculator expression and file report after goal feedback; repeat failed after 36 receipts. No claim of general autonomy. Nano4 app INTERNET permission denied, system service still online. Runtime knowledge, native registry, actual GUI, file verification integrated in one experimental loop. Source and full raw evidence archive retained.
- MT6899 explicit in upstream LiteRT MediaTek compiler plugin and installed compiler binary; small graph JIT previously executed; LLM NPU not yet verified.

### 2026-12-21 Android-native agent and receipt-learning update
- [Native receipt learning research](2026-12-21-POCO-Native-Receipt-Learning-Research.md): 5/5 verified final task results after correcting harness input syntax, successful real Calculator and file transfer on Virtual Displays with Wireless ADB disabled, native Node.js and Embedded Shell Binder; no Debian in execution loop. Actual structured recovery trace extraction and one reuse: avoided wrong calculation on dirty seed; 13 vs 20–21 receipts, but skipped required initial-read/observe order; no causal or generalized learning claim. Resource/thermal evidence and source archives retained.
