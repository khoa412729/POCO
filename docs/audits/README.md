# POCO audit archive (project formerly named NOVA)

This folder is the canonical location. The older copy under `~/AI-Workspace/Knowledge/Project-Nova/Audits/` no longer exists in the Debian workspace.
This archive is independent of versioned Sandbox directories.

| Record | Scope | Status |
|---|---|---|
| [Audit I](2026-12-15-Audit-I-System-Discovery.md) | System discovery, baseline, architecture, product identity | Partial full-system audit |
| [Audit II](2026-12-15-Audit-II-Runtime-Constraints.md) | Runtime compatibility, dependency graph, constraints, backend drift | Partial full-system audit |
| [Audit III](2026-12-15-Audit-III-Backend-Integration.md) | Backend availability, ACC integration, OCR, discovery | Partial full-system audit |
| [Audit IV](2026-12-15-Audit-IV-Execution-Intelligence.md) | Execution architecture, local intelligence, transport and outcome semantics | Partial full-system audit |
| [Audit V](2026-12-15-Audit-V-Source-Build-Provenance.md) | Source identity, build architecture and provenance | Partial full-system audit |
| [Audit VI](2026-12-15-Audit-VI-UX-Capability-Exposure.md) | UX/UI, capability exposure and human–AI interaction | Partial full-system audit |
| [Audit VII](2026-12-16-Audit-VII-Capability-Utilization.md) | Utilization, redundancy and real-world value | Partial full-system audit |
| [Audit VIII](2026-12-16-Audit-VIII-Consolidation-Rebirth.md) | Consolidation, product identity, Rebirth and Codex handoff | Synthesis complete; the later integrated acceptance is [item H, 22 December](../acceptance/2026-12-22-Clean-Foundation-Acceptance.md) |

**Rebirth entrypoint:** [Audit VIII](2026-12-16-Audit-VIII-Consolidation-Rebirth.md). Consolidated findings, candidate work packages and user-led product decisions. The work that followed is phases 1 to 4 of the [Master Plan](https://github.com/khoa412729/Fundamentals/blob/main/agent-harness/operational/POCO-PRE-UXUI.md#execution-grouping-and-roadmap), done since 24 December 2026.

## User-requested documentation practice

After each audit, save a separate Markdown record in this directory and update this index. Keep previous records; distinguish observed evidence, static inference, hypotheses, actual changes, verification and unresolved issues. Use a date and audit number in the filename. Record source paths and baseline versions where available. Do not report unexecuted tests as PASS. This is a documentation convention, not a runtime restriction or approval gate.

When this archive began, ChatGPT analyzed and verified and Codex made the technical changes. Now Codex and Claude Code are equal peers ([AGENTS.md](../../AGENTS.md)). The user decides product goals and scope.

The first two records are reconstructed from the actual Audit I/II conversation and tool results on 2026-12-15. They are not newly executed audits. Audits III–VII contain new live evidence; Audit VIII consolidates findings and rechecks the live baseline. No implementation work was performed to create this archive.


## POCO Local Intelligence research (living evidence index)

- **Start here: [summary for the next agent (17–24 December 2026)](2026-12-22-POCO-Local-Intelligence-Summary.md)** — goal, results, lessons, traps, open questions and where everything is.

- [Local Intelligence evidence map — 19 Dec 2026](2026-12-19-POCO-Local-Intelligence-Evidence-Map.md): hardware capability map, on-device services, model/backend compatibility, empirical benchmark, resource observations, integration alternatives, blockers and autonomy evidence.
- [Native accelerator execution](2026-12-19-POCO-Native-Acceleration-Research.md)
- [First evidence (17 December)](2026-12-17-POCO-Local-Intelligence-Research.md) and [Qwen3 with several steps (17 December)](2026-12-17-POCO-Qwen3-Multistep-Research.md)
- [AICore empirical followup](2026-12-17-POCO-AICore-Empirical-Followup.md)
- [Android & Xiaomi intelligence](2026-12-19-POCO-Android-Intelligence-Research.md)
- [Custom LLM comparison](2026-12-19-POCO-Custom-LLM-Comparison.md)
- [AICore Agent & memory](2026-12-19-POCO-AICore-Agent-Memory-Research.md)
- [Local RAG](2026-12-19-POCO-Local-RAG-Research.md)
- [Persistence, multimodal, Decisions](2026-12-19-POCO-Persistence-Multimodal-Decisions.md)
- [LiteRT native CPU/GPU/NPU](2026-12-19-POCO-LiteRT-Native-Research.md)
- [LiteRT-LM native CPU/GPU & AVF](2026-12-19-POCO-LiteRT-LM-Native-Research.md)

Research-only checkpoint; continued experiments do not imply adopting any backend for production.

- [LiteRT-LM v17: no-network-entitlement and NPU-request probe](2026-12-19-POCO-LiteRT-LM-v17-Research.md) — empirical native CPU/GPU; NPU LLM not established.

- [Local agent long-horizon v18/v19 (2026-12-21)](2026-12-21-POCO-Local-Agent-Long-Horizon-Research.md) — real goal recovery PASS once, replication FAIL; all evidence archived.

- [Native Android agent and receipt learning (2026-12-21)](2026-12-21-POCO-Native-Receipt-Learning-Research.md) — native no-ADB loop, goal recovery, automatically extracted structured experience, resource evidence; final-outcome versus sequence compliance distinguished.

- [Open runtime guards, locked-screen execution and generic-tool agent v20 (2026-12-21)](2026-12-21-POCO-Generic-Agent-v20-Research.md) — runtime guards removed (Android's kept), device-wide offline Nano run, observe/act under keyguard, one generic tool set on unseen tasks: Settings PASS, files and multi-app FAIL by repetition and drift, the browser task PASS once after two tool faults were corrected (§12), the multi-app task in short steps 0/3 with the last run right except for one value (§12); private surfaces reached, evidence redacted.

- [Compiling an LLM for the MT6899 NPU (2026-12-22)](2026-12-22-POCO-NPU-AOT-Research.md) — the generic Qwen3-0.6B is rejected for its format; an own INT8/INT16 build runs fully on the phone's NPU: a 678-token prompt in 0.95 s (CPU 4.1 s), 30 tokens/s decode (CPU 60), about 1/50 of the CPU time. Shell only, 1,024-token context. Qwen3-1.7B also compiled on the phone and runs beside POCO and the Debian VM, at about 8 tokens/s, once a spare copy of 3 GB is released.

- [Gemma 4 E4B on a simulated phone (2026-12-24)](2026-12-24-POCO-Gemma-4-E4B-Cloud-Trial.md) — the tasks given to Nano, repeated in the cloud with E4B and E2B: E4B is right in Settings and the calculator (6 of 6) and finishes none of 6 runs across several apps. Nothing was loaded onto the phone.
- [Gemma 4 E4B with tools that do the exact work (2026-12-25)](2026-12-25-POCO-Gemma-4-E4B-Exact-Tools-Trial.md): the same tasks with tools that copy values, sort and cut sentences. Files 2 of 2, tasks across apps 2 of 11. The owner closed phase 5 on 26 December, after [one run on the phone](2026-12-24-POCO-Gemma-4-E4B-Cloud-Trial.md#on-poco-itself-26-december).

## Agents using the phone

- [What each AI client can do with POCO (2026-12-26)](2026-12-26-POCO-Cross-Agent-Parity.md): Claude compared with ChatGPT and Codex, what was missing, `app_session.py` and the shared POCO skill, new sessions given only a request, what is not verified, and the real limits.

## Remote access

- [Reaching the phone without Desktop Commander (2026-12-24)](2026-12-24-POCO-Phase-3-Remote-Access-Survey.md): phase 3 survey and result. What depends on it, four choices, and what was set up and checked after the owner chose.

## Persistent execution

- [Android Terminal starting a second VM (2026-12-17)](2026-12-17-Terminal-AVF-lifecycle-collision.md): the first record of `cannot create runner`. POCO's answer to it is in the [Debian guide](../../embedded/README.md#use-the-poco-device).
- [Work that survives a cut (2026-12-24)](2026-12-24-POCO-Phase-4-Persistent-Execution-Survey.md): phase 4 survey. What happens to a command when its connection drops, why Debian stopped each time from 21 to 24 December, and four choices.

## Commands

- [Review of every AI Connector command (2026-12-24)](2026-12-24-POCO-Command-Review.md): what was run on the phone, what was wrong, what 5.4.0 and 5.4.1 changed, and the ten things the owner can now do in the app.

## Clean Foundation

- [Items C to F (2026-12-24)](2026-12-24-POCO-Phase-1-C-to-F.md): storage removed with proof, the eight shared primitives on ordinary files, the last old names, and the cause of each open defect.
- [Restrictions removed from the runtime (2026-12-22)](2026-12-22-POCO-Removed-Restrictions.md): what earlier agent work had added without asking, what was removed in Debian and in the app, and what was kept and why.
- [Commands and states: map, proposal and result (2026-12-22)](2026-12-22-POCO-Command-and-State-Proposal.md): item G. Four command lists, six places where the reported state is not true, and three steps to one description, one result vocabulary and one readiness report. Implemented and installed the same day, with the phone checks.
- [Runtime map and consolidation proposal (2026-12-22)](2026-12-22-POCO-Runtime-Map.md): callers, planners, import cycle and a three-step consolidation for items A and B, with the implementation record of steps 1 and 2.
