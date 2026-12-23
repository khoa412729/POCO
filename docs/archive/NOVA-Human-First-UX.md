# NOVA — Human-first UX/UI overhaul

## User direction

The current UI feels AI/developer-friendly rather than human-friendly. The owner cannot conveniently use it or understand what Nova is doing. Improve the experience, not merely the number of backend capabilities exposed. The owner retains product direction; Codex implements.

## Current evidence (5.1.47, commit 53809b3)

MainActivity/activity_main.xml prioritizes Server Status, IP address, connection count, start/stop, Workspace, Accessibility, ADB, permissions and Log. OperationsActivity has four sections, filters, manual Refresh, generic cards and text dialogs. Native jobs show state, step counts, opaque ID, phase, reason and receipt metrics. Its load() reads native jobs/job_list, not whole-system work in the companion runtime. Unified Runtime has separate persisted states/results and typed checkpoints. Live native job summary: 34 total, zero active, including historical interrupted and uncertain outcomes. This does not prove the whole system idle. Source inspection only, no new visual or interaction test.

## Desired outcome

A person opening Nova can immediately understand: whether it is ready; whether work is running; who or what initiated known work; the human-readable task, target app, current step and progress; whether it runs in background; what happened and whether intervention is useful. They can use existing tools without needing protocol terminology or a chat with AI. Maintain the machine interface and all useful functionality.

## Proposed experience (adapt the layout to implementation and actual user needs)

- Home: clear current state, active work, useful quick actions and recent results. If no work is observed, describe the scope of the observation; never infer global idle from native job count alone. Distinguish readiness from activity.
- Activity: current and historical work across available native, Python and virtual execution paths. Group child operations into the parent task when correlation exists. Show a readable task title, source (if known), current step, start/update times, progress if measurable, result and useful reason/recovery action. Show unknown source/progress explicitly instead of fabricating it. Native receipts and technical IDs remain accessible in details. Use existing supported controls to cancel/pause/resume where actually available; do not create mandatory approvals or pretend unsupported controls work.
- Tools: task-oriented entry points for applications/updates, files, OCR, automation, terminal and device utilities. Retain developer diagnostics, catalog and advanced controls without requiring technical vocabulary for normal use. Reuse existing implementations; no need to expose each API as its own button.
- Settings: connection, Android permissions, startup preferences, language, appearance, and diagnostics. Explain what each readiness issue means and provide the corresponding existing corrective action where available.
- Visual design: cohesive native Android typography, spacing, icons, readable cards and navigation; support system light/dark theme and text scaling. Vietnamese-first plain language with English technical terms/details available; dark jade accent is a candidate visual direction, not a binding requirement. Home/Activity/Tools/Settings is a proposed structure, not a mandated screen count.

## Activity visibility is the main functional gap

Use actual task data and existing lifecycle/receipt sources. Native jobs, Python unified/adaptive/goal checkpoints and relevant session/request lifecycle may have different semantics. Reuse existing identifiers, state and events when possible; add only missing metadata or a minimal reporting interface needed to make human activity visible. Do not expose private message contents, tokens, model prompts or raw sensitive payloads by default. No new universal execution engine, telemetry platform or policy layer solely for UI. Avoid excessive polling and foreground disruption. Do not invent a progress percent or report an action acknowledgment as a completed outcome. External or unobservable work should be marked unknown, not silently omitted as idle.

## Acceptance by human workflows

Verify on POCO with actual installed UI, not just unit tests or source inspection. Demonstrate that the owner can distinguish ready/idle/running/interrupted/finished work; see an actual AI-driven companion task (not only a native lab job) change progress and complete; inspect a meaningful outcome or reason; reach existing app/update, file and OCR functions without reading JSON; find connection and developer controls; and verify background operation does not unnecessarily disrupt physical use. Check visual readability in light/dark and at ordinary phone size. Test existing backend APIs and representative workflows for regressions. No arbitrary test count, UI framework, feature removal, screen count or approval gate is prescribed.

Codex should implement and verify the actual experience, not stop at mockups. Report any genuinely unavailable activity data or control honestly. Preserve useful existing capabilities and current production continuity.
