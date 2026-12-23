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
