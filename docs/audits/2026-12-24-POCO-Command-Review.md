# Review of every AI Connector command

24 December 2026. The owner asked which parts of AI Connector had hardly been used, and then to look at everything once and fix it in one go. Times are ICT (UTC+7).

## What was reviewed

Every command of 5.3.3 that can run without touching the owner's screen, messages, clipboard or accounts was run on the phone: from Debian, on hidden displays, with files and app sources made for the test. `device_primitives.py`, `device_computing.py` and `device_receipts.py` passed.

Not run, on purpose: sending a message or a reply (stopped by the owner), copying to the clipboard, and what needs the owner's screen. Typing through the keyboard on a hidden display fails while the owner uses another app, which is [Android's limit](../rebirth.md#current-handoff).

## What was wrong, and what 5.4.0 does

What can be tested without a phone had a failing test before its fix. What only Android can show (the shared folder, `display_id`, song titles, the two controls on the app page, the picture itself) is checked on a running system. In an Android 14 emulator the turned photo, the unknown transfer, the network errors, the daily switch and **Bỏ theo dõi** worked. The rest is under [On the phone](#on-the-phone).

**Working on the screen**

| Before | Now |
| --- | --- |
| A step on the words in a row found nothing, because only the row takes a press | The innermost box around the words is pressed, in chains and in the short commands |
| A field could not be found by its hint once it held text | It can |
| A chain that stopped said only `DEADLINE` | It says at which step, whether that was sent, and how many places matched or why the window could not be read |
| Chains knew `open`, `click`, `set_text` and `assert` | Also `long_click`, `scroll_forward`, `scroll_backward` and `back` |
| `double_tap_xy` pressed for 320 ms twice, which no app takes for a double tap | 75 ms |
| On a hidden display, selecting text opened Android's own small windows, and from then on nothing could be read | The window with the input focus is read |
| Some apps change a field without telling Android. Every later step then failed with `NODE_CHANGED` | Android's memory of the screen is cleared and the next look is right. Needs Android 13 |
| Opening an app that the owner has in front answered "Command failed" | `APP_ON_MAIN_SCREEN`, and the other display errors have a code too |
| `ui_apps` took 2.4 s every time | Names are read once per app version |
| `intent_view` and `intent_settings` always used the owner's screen | They take `display_id` |

**Files, pictures and sound**

| Before | Now |
| --- | --- |
| Finishing a transfer that never began gave an unknown outcome | `STATE_MISMATCH`. A question that fails is a plain failure too, not an unknown outcome |
| Photos that a camera stores on their side were read and shown on their side | They are turned upright first |
| `tree_export` reported the name asked for, also when Android had added an extension | The real name |
| A file in the shared folder could be written but not removed | `tree_remove` |
| `media_list` did not say what was playing | Title and artist |

**App updates**

| Before | Now |
| --- | --- |
| No network, a wrong address, a rate limit and a project without releases all looked alike | `NETWORK_UNAVAILABLE`, `SOURCE_NOT_FOUND`, `SOURCE_REFUSED` and `NO_RELEASE`, with Vietnamese words in the app |
| GitLab projects that put the app in the release's text had no files | Those links are followed when the release lists no app file |
| Each preparation of the same release was downloaded again under a new name | One name per release, and a file that is already there is used. The timed check clears old files |
| A timed check that Android stopped replaced the last good result with an error | The last result stays |
| GitHub answers had no `source_type` | They do |
| The app page could show the timed check but not switch it, and could not stop tracking an app | A switch for a daily look, which never installs by itself, and **Bỏ theo dõi** |

**In Debian**

| Before | Now |
| --- | --- |
| Sessions and `--native-run` lost the receipt of a chain that stopped, or ended in a Python traceback | One JSON answer with status, code, sentence and receipt |
| Short commands failed without a code | They have one |
| A wrong goal or mode was refused without saying which are right | The allowed values are named |
| A command with a slow reader could print Node.js warnings into its error output | It waits quietly |

## In the owner's hands

Several commands worked only for the AI: the app did not show them. The owner asked for all of them in the app, on the pages that exist (24 December).

| Page | What the owner can do there |
| --- | --- |
| **Tiến trình** | See a picture of the hidden screen while the AI works on it |
| | Keep a finished job under a name with **Lưu để chạy lại**, then run, rename or remove it. The app writes a job's steps, typed text included, to the phone only when the owner saves it |
| | Read what a command printed in Debian and stop it. A running one stands with the rest of what runs now |
| **Công cụ** | See whether Claude runs in Debian and restart it |
| | Install an `.apk`, `.apks` or `.xapk` from a file or a link. Android still asks for its own confirmation |
| **Công cụ → Tệp** | Read the words in a photo, also through Android's share sheet |
| | Delete a file from the shared folder, copy a file into Debian (`AI-Workspace/Inbox`) and fetch one from there |
| **Công cụ → Ứng dụng và cập nhật** | Let an app install its new versions by itself, follow test versions, choose an older version or another file |
| | Add an app by link from GitHub, GitLab, Codeberg, F-Droid, IzzyOnDroid or a download page, export the list and import it, Obtainium's included |

New for the AI: `apk_versions` lists a source's releases, and `apk_inspect` reads `.apks` and `.xapk`.

**Taken out again in 5.5.0.** The owner asked whether the apps pages had ever been used, and they had not: AI Connector itself is installed from GitHub through ADB, and no app was tracked. On 25 December the owner had them removed for good, with the commands behind them: every `apk_` command except `apk_inspect`, `apk_install`, `apk_install_archive`, `apk_status` and `apk_open_confirmation`, the second and third installers (ADB and the embedded shell), `migrate-direct`, and Debian's `stream_status` and `observe_active_stream`, whose Android half was already gone by 15 December. A package file on the phone is still installed from **Công cụ → Tệp**. What this page says about them describes 5.4.

## Known limits

- After an app has changed a field silently, the first step still fails or is tried again; the one after it works. On Android 11 and 12 the old behaviour stays.
- A GitHub source checked only by its page still answers `APK_INSPECTION_REQUIRED` until the file has been looked at.

## On the phone

5.4.0-poco/136 from [10b1a89](https://github.com/khoa412729/POCO/commit/10b1a89) was installed at 21:53 on 24 December by [51607374455](https://github.com/khoa412729/POCO/actions/runs/51607374455). The installed SHA-256 `581d5f49…41981e` equals the signed artifact, and the owner's app stayed in front. The changed runtime files were then copied to Debian: all 79 tracked files match.

| Checked on the phone | Result |
| --- | --- |
| Chains on a hidden display | `click`, `long_click`, `scroll_forward`, `scroll_backward` and a field found by its hint work. A step that cannot go on says which one it was and why, and one that was sent without the expected result ends as `OUTCOME_UNCERTAIN` |
| `double_tap_xy`, swipe, pinch, rotate, three fingers | Each counted once by the test page |
| Selecting text on a hidden display | The window stayed readable for the 14 s it was watched |
| `ui_apps` | 3.7 s the first time, 53 ms after that |
| `intent_settings` with `display_id` | Opened on the hidden display |
| `apk_versions` | F-Droid, GitHub, GitLab and Codeberg answered in 0.7 to 1.7 s |
| `NO_RELEASE`, `SOURCE_NOT_FOUND`, `NETWORK_UNAVAILABLE` | Each came for its own cause |
| Shared folder | `tree_export` gave the real name, `tree_remove` removed the file and said so when asked again |
| A file into Debian and back | Same SHA-256 |
| Debian's log and the state of Claude, read as the pages read them | Both answered in 0.9 s |
| `device_primitives.py`, `device_receipts.py` | Passed. The first of six runs of `device_receipts.py` stopped at an assertion whose line was cut off in the output; the others passed. The cause is not known |

Typing through the keyboard on a hidden display still fails while the owner uses another app, as before.

The pages were looked at in the emulator only, because tests do not open the app in front of the owner. The picture of the hidden screen could not be seen there: Android leaves an emulator's extra display out of what accessibility reads. On the phone the screenshot command for such a window works, so the picture waits for the owner's first look.

**Found after the install.** A command that the AI sends to Debian without a name stood in **Tiến trình** as its raw text, starting with a line of the app's own. 5.4.1 says what it does ("Đẩy mã lên GitHub", "Xem tệp") and leaves the text to the sheet. It was installed at 22:19 the same evening. The new names have not been looked at on a screen.

**5.5.0-poco/138** was installed at 07:23 on 25 December from [d48975e](https://github.com/khoa412729/POCO/commit/d48975e). The installed SHA-256 `ab1cdd8f…5a64d` equals the signed artifact.

| Checked on the phone after 5.5.0 | Result |
| --- | --- |
| Taken-out commands (`apk_update_health`, `stream_status`) | Both answer `UNKNOWN_COMMAND` |
| Every part of the app's readiness (remote access, screen, ADB, shell, Debian, jobs, permissions) | Ready |
| PeerBridge | On and running, no restart since the install. It was not switched off on the phone |
| Debian, Claude Remote Control, Codex Remote Control, `ttyd`, the runner | Same boot as before, none restarted |
| Runtime files in Debian | All 79 tracked files match |
| `poco-job remove` on a finished job of this check | Removed |
| `device_receipts.py` | Passed |
| Tests in Debian | 134 runtime tests and 41 tests of `poco-job` and the Codex service pass from the checkout. In the runtime's own folder 5 of the 134 stop, because they read the app's Kotlin files, which are not there |

The new rows, the switch and the buttons that clear lists were seen in the emulator only.
