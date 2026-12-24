# Review of every AI Connector command

24 December 2026. The owner asked which parts of AI Connector had hardly been used, and then to look at everything once and fix it in one go. Times are ICT (UTC+7).

## What was reviewed

Every command of 5.3.3 that can run without touching the owner's screen, messages, clipboard or accounts was run on the phone: from Debian, on hidden displays, with files and app sources made for the test. `device_primitives.py`, `device_computing.py` and `device_receipts.py` passed.

Not run, on purpose: sending a message or a reply (stopped by the owner), copying to the clipboard, and what needs the owner's screen. Typing through the keyboard on a hidden display fails while the owner uses another app, which is [Android's limit](../rebirth.md#current-handoff).

## What was wrong, and what 5.3.4 does

What can be tested without a phone had a failing test before its fix. What only Android can show (the shared folder, `display_id`, song titles, the two controls on the app page, the picture itself) is checked on a running system. In an Android 14 emulator the turned photo, the unknown transfer, the network errors, the daily switch and **Bỏ theo dõi** worked. The rest waits for the phone.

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

## Known limits

- After an app has changed a field silently, the first step still fails or is tried again; the one after it works. On Android 11 and 12 the old behaviour stays.
- A GitHub source checked only by its page still answers `APK_INSPECTION_REQUIRED` until the file has been looked at.

## On the phone

Not installed yet.
