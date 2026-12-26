# POCO transferable runtime knowledge

Derived from the completed 144-champion / 1,304-retained-image workflow, 2026-12-17.
The following are reusable implementation techniques, not new mandatory policies.

## Perception and navigation
- Prefer the actual current framebuffer and geometry. An accessibility observation failure under keyguard does not prove the task-owned display is dead. APK updates may destroy a display; check display identity and actual surface, not only a cached logical ID.
- Use existing surface_display.ManagedSurfaceSession and SurfaceDisplay. Width, height, density and layout depend on device and application. Do not impose the tested POCO resolution on other devices.
- Use native_vision.region_ocr, region_labels, locate_region_label and locate_cell_label. Separate current title, breadcrumb, list cell, modal popup and action label. Crop narrow regions to avoid merged text or animated backgrounds. OCR may confuse O/0; pass evidenced aliases for the relevant label only. Do not globally equate distinct names.
- Use adaptive_runtime.OrderedPageSearch when the collection really is ordered: semantic anchors determine scroll direction, repeated pages trigger reversal, nearby targets use shorter steps. Do not apply alphabetic ordering to arbitrary lists. OCR can lose the dot of a file name (Zulu.txt was read as Zulutxt), so match anchors by native_vision.label_key and a unique word, then take the exact row from locate_entry with an accessibility frame. A long swipe coasts past rows; the search turns back for them, but do not read one pass as a full listing. tests/device_primitives.py shows the whole sequence on ordinary files.
- Use workflows.document_picker.heading_matches and locate_entry for Android DocumentsUI. Grid and list have different geometry. Inspect the last visible row; OCR the individual cell, not an oversized text crop. Confirm the opened destination from fresh evidence.
- Use adaptive_runtime.wait_transition when a caller designates a repeatable navigation operation and its source/destination predicates. Reobserve before replay; a dispatched external write is not assumed failed merely because confirmation is missing. Preserve failure frame, expected goal and actual observation.
- A managed display does not keep every window off the owner's screen. On 2026-12-22, opening the Xiaomi Themes app (com.android.thememanager) on POCO's own display made MSA (com.miui.msa.global) draw its launch advertisement on display 0. Closing Themes did not remove it; am force-stop com.miui.msa.global did. Do not open such preinstalled Xiaomi apps just to probe them, and check the focused window of display 0 after opening one.

## Driving an app from separate calls

Measured on the phone on 26 December 2026, locked and with the screen off, app 5.5.2. Times include the way from Desktop Commander into Debian only where noted.

Take the first way that can do the job:

| Way | Cost | Use for |
| --- | --- | --- |
| `poco.cjs android core`, `capability` | 0.3 s, no display | Readiness, battery, network, sound, notifications, files, media, installs |
| Android shell (`$POCO_TERMINAL`) | 0.3 s | `settings get`, `dumpsys`, `pm`; facts that would otherwise need the Settings app |
| Typed plan (`--execute`) | 5.7 s for checking and opening one text file | The listed operations, with checkpoint and resume |
| `app_session.py`: `go URL` | 1 s after opening | A page that has a link: web, Google Play (`market://details?id=…`), YouTube |
| `app_session.py`: `chain` | 1.5 s for four pages | Presses you already know. The phone checks each page by itself |
| `app_session.py`: `look`, `tap` | 1.7–2.1 s and 1.5–3.8 s | Unknown pages. Opening the session takes 7–8 s |
| `app_session.py`: `ocr`, `shot` | 3.2 s and 2.4 s | Games and pages without readable items |

- Read `core` (1.6 KB) before work, not `--discover` (37 KB). Take the command list from `--discover` only when looking for a command.
- One raw `observe` of the Clock page is 17 KB; `look` says the same in 1.5 KB. Give all steps you already know to one `do`: it stops at the first that fails.
- `text all` joins the pages of a list and keeps equal rows. In Chrome `text` returns the whole page without scrolling, because a web page also lists what lies outside the window.
- Text goes in with `type` (Accessibility, Vietnamese included), then `key enter`: this ran a YouTube search on a hidden display.
- `tap 1 2 8 nhân 3` reads the page once and touches each key. Separate taps read the page again each time.
- Two sessions ran side by side, YouTube and the Calculator. If the default 720x1280 cuts something off, open the app at the phone's own size, as in `open com.miui.calculator 1268x2756/520`. The Calculator's second tab was once cut off this way (recorded on 22 December); on 26 December, with the scientific keys open, it was there.
- `Target active on physical display` means that the owner has this app open, even behind the lock screen. Read the fact another way or wait. `--physical-session` works on the owner's screen and is only for a task that means it.
- `Launcher component not resolved` means that the app has no icon of its own, such as DocumentsUI. tests/device_primitives.py shows how to open it on a display that another app started.
- Choosing a file for a web page or an app (26 December, Chrome uploading to claude.ai): the tap opens Android's file picker on the same hidden display, and the session then answers `Secondary target changed` because another app is in front. Nothing is lost. Read the picker with the native `observe` (`package` `com.google.android.documentsui`, the `display_id` of the session, `include_text`), as tests/device_primitives.py does, and touch it with `input touchscreen -d DISPLAY tap X Y`. It opens in the folder used last; `input -d DISPLAY keyevent 4` goes up one. After the choice the session works again; read the file's name on the page before sending. Put the file in its own folder with a name that sorts first: scrolling a long Download list one page at a time took too long.
- The owner's own page of the app moves to the hidden display and back: after `close` the app stands in Recents on the page where it was left. In Chrome, `key back` closed the tab that `go` had opened. Leave the app as you found it.
- An app that plays media can sound on the phone's speaker from a hidden display. YouTube's result list started an audio track by itself, and it ended with the session. Whether it was muted was not checked.
- Picture for a client that can see: `shot /tmp/x.jpg`, then `node "$POCO" get "$HOME/x.jpg" /tmp/x.jpg` (the local path comes first), then Desktop Commander `read_file` on the copy. Delete the copies.

## Execution and data
- Use existing autonomous_runtime.atomic for durable checkpoints and run_independent_pipeline for independent producer/consumer tasks. A producer can progress while one consumer uploads; isolate failures by item. Reuse completed artifacts. A local dispatch receipt is distinct from remote verification.
- Use execution_engine.stage_verified_files for explicit file sets and reconcile_inventory for exact name/byte-length multisets, including duplicates. Do not scan unrelated user directories. Keep source artifacts and use a short task-owned staging folder where picker navigation is unreliable. Fixed staging folder names and old game-specific IDs are not universal requirements.
- Reopening the exact Drive link after a verified navigation failure can recover startup/account transitions. Account, destination and selected files must be distinguished from mere success of an input event. The Drive upload adapter's actual confirmation layout and language are application-specific, not general policies.
- Content QA: distinguish decode/hash/size, selected mode, subject identity, matching paired headers and completeness. Background animation can produce false similarity alerts. Sparse tables may be valid. A blank passive-stat panel is redundant only when actual content is absent; no assumption that every task requires a fixed count. Visible complete sentences do not prove there are no hidden panels or alternate variants.
- The completed workflow demonstrated multi-stage recovery, local parallel execution and verified retained inventory. It did not demonstrate novel-error autonomous reasoning, independently re-downloaded remote bytes for all images, or universal hidden-content discovery.

## Evidence and integration
- Existing sources: surface_display.py, local_vision.py, native_vision.py, adaptive_runtime.py, autonomous_runtime.py, execution_engine.py, workflows/document_picker.py.
- Generic entrypoints are advertised by unified_runtime.py --discover (shared_runtime_primitives). Game adapters remain separate from shared modules.
- Historical evidence and cleanup receipts: acceptance-runs/v72-batch-pilot/champions-full-qa-20261217.json and champions-clean-acceptance-20261217.json. Preserve historical receipts as observations at their respective times; do not interpret a deliberate cleanup as a failed past upload.
- Novel applications require real end-to-end validation with their own current UI and task semantics. The harvested algorithms can be called directly without importing the Wild Rift workflow.

## Adoption validation
- Live on Android Settings, 2026-12-17: opened Bluetooth settings through generic surface OCR and destination verification; did not change Bluetooth; physical activity unchanged; isolated display released. Receipt acceptance-runs/runtime-harvest-live-20261217.json.
- Recorded DocumentsUI bottom-row Sylas fixture reproduced and matched through shared picker; O/0 root heading alias remains caller-supplied. Existing four runtime selftests: 46 checks passed (mock/regression). New regression tests in tests/test_runtime_harvest.py.
- Shared primitives do not import champion modules or dated acceptance scripts. App-specific Drive confirmation for arbitrary file counts and full non-game cloud upload still need validation.

## Workflow retirement — 2026-12-17
The installed champion-specific entrypoints and adapters were removed from the live runtime and local repository on user request. Shared primitives and generic observation tests remain. Historical receipts and prior acceptance fixtures/scripts in acceptance-runs are evidence, not installed capabilities. The earlier checkpoint remains available as historical recovery material.
