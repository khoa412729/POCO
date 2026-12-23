# DroidPilot Nova — UX/UI overhaul preparation
Baseline: 5.1.45-nova / protocol 2 / versionCode 105. Installed ARM64 R8 candidate, 20,528,379 bytes. This is a design brief, not implemented functionality.

## Product intent
Turn the legacy server setup screen into an Android agent operations console. Surface existing functionality without changing execution semantics, authentication, permissions or foreground behavior. Use existing Material 3 / Android Views / Kotlin dependencies as the initial implementation route. Dark and light themes, edge-to-edge layouts, responsive navigation, usable text scaling; proposed visual direction: graphite + restrained dark jade accents. No new runtime dependencies solely for appearance.

## Proposed navigation
- Home: runtime health, current connection, accessibility enabled vs bound, embedded shell/ADB readiness, active jobs, update summary, device essentials, actionable errors.
- Apps: installed app browser, tracked sources, source discovery, update checks, release/asset selection, APK/split inspection, downloads, installation sessions, reconciliation, schedules, import/export sources, receipts. Existing Android installer and native backends are presented by actual availability.
- Automation: app/window observation, UI tree and screenshot inspector, gesture and input tools, job history/detail, run/cancel, execution outcomes. Distinguish dispatched vs verified vs uncertain. Use existing labs as diagnostics, not as the primary UX.
- Tools: file bridge and shared folder browser, image preview/OCR, interactive terminal, device/audio/media/notifications. Use user-selected targets and current Android permissions. Terminal uses existing stream protocol with ready/stdout/stderr/exit and resize/input support; ANSI rendering requires implementation. No claim of a local AI model.
- Settings: server, auth (masked), permissions, wireless ADB pairing/recovery, embedded shell/installer backend health, logs, diagnostics, theme and about.

## UX behavior
Use asynchronous loading and real backend state; show unavailable and actionable error states, not fake OK. Keep long-running work independent from screen lifecycle. Render structured fields, searchable lists, progress, receipts and details rather than raw JSON modals; retain raw JSON as optional developer detail. Navigation never triggers device actions by itself. Opening the console must not be necessary for background operation. Reuse backend operations and existing data rather than clone business logic. Do not store terminal or notification content in logs by default. Use native Android confirmations and existing authorization boundaries.

## Implementation sequence (proposed)
1. App shell, navigation, theme tokens, reusable state/list/detail components, real runtime overview.
2. App lifecycle and connections workflows, permission center.
3. Jobs and automation inspector; add missing job list/detail read API from existing journal, since current summary exposes counts only.
4. Files, OCR, terminal, notifications/media/device tools; retain and reorganize diagnostic labs.
5. Verify real operations, no foreground capture, lifecycle behavior, R8 and size impact; compare new UI against this catalog and identify any unsupported operations. Keep technical primitives accessible through developer detail when no direct end-user button is appropriate.

## Source-backed capability coverage
The following 69 advertised native operations are mapped exactly once. This is coverage planning, not a requirement for 69 buttons.

### Overview / Device (7)
`catalog`, `device`, `network`, `audio_get`, `audio_set`, `intent_view`, `intent_settings`

### Apps & updates (33)
`apk_install`, `apk_status`, `apk_install_info`, `apk_release`, `apk_download`, `apk_inspect`, `apk_track`, `apk_tracked`, `apk_untrack`, `apk_check`, `apk_check_all`, `apk_install_set`, `apk_select`, `apk_prepare`, `apk_unpack`, `apk_schedule`, `apk_schedule_status`, `apk_schedule_cancel`, `apk_reconcile`, `apk_reconcile_all`, `apk_update`, `apk_external_install`, `apk_install_archive`, `apk_import_sources`, `apk_export_sources`, `apk_sessions`, `apk_open_confirmation`, `apk_cancel_session`, `apk_external_handlers`, `apk_fixture_inspect`, `apk_source_search`, `apk_community_config`, `apk_update_health`

### Files & OCR (14)
`file_begin`, `file_chunk`, `file_finish`, `file_info`, `file_read`, `file_list`, `file_remove`, `file_share`, `tree_list`, `tree_import`, `tree_export`, `image_info`, `image_thumbnail`, `image_ocr`

### Connections & permissions (10)
`apk_installer_connection`, `apk_install_shizuku`, `apk_install_embedded`, `apk_install_adb`, `embedded_shell_status`, `embedded_shell_probe`, `adb_status`, `adb_connect`, `adb_disconnect`, `adb_probe`

### Activity & automation (1)
`jobs`

### Device / notifications & media (4)
`notifications`, `notification_reply`, `media_list`, `media_control`

## Additional protocol surfaces outside the 69-op catalog
Core: ping, core_info, capability, get_device_info. Automation: ui_apps, ui_current, foreground_package, ui_open/open_app, ui_install_apk, ui_observe/get_ui_tree, ui_act, ui_screenshot/screenshot, press_key. Job engine: job_run, job_status, job_cancel. Terminal: open, stdin, resize, eof, terminate. Existing semantic actions and coordinate gestures include click/long click, directional scrolling, text selection and editing, tap/double tap/swipe/pinch/rotate. Verify support by backend and target before displaying outcome.

## Known gaps / current evidence
MainActivity uses a single layout and 750 ms status refresh, job dialog displays summary JSON, installer activity only delegates to Android picker, terminal transport is socket-based with session bound to connection. UI needs a real job list and terminal renderer; catalog reports no local AI model, shared folder not granted at inspection time. Notification access and listener connected at inspection time. Existing APK optimized release has smoke-tested ADB/OCR/WebSocket but not full terminal/PTY regression. No app source or production settings are changed by this brief.
