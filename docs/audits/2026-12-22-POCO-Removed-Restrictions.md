# Restrictions removed from the POCO runtime

22 December 2026. The owner asked for every blocker, constraint and restriction that earlier agent work had added without asking to be found and removed. This continues [pull request 23](https://github.com/khoa412729/POCO/pull/23). Android's own guards and the bearer token on the local service are unchanged.

About 460 refusals in the Debian runtime, 90 coded ones in the app and the errors of the Node programs were read. Most report a fact, such as an app that is not installed. The ones below refused work that Android and the screen allow.

## Debian runtime

| Removed | What it did |
| --- | --- |
| Incomplete page | Refused any page with more content than one reading holds: no taps, pictures, scrolling or text. Also in the older Node commands (`legacy.cjs`) |
| Unfinished edit | One edit without a confirmed result stopped every later action until someone deleted a file. The record stays, for information |
| 90-second plan limit | Paused every longer plan. A limit applies only if the owner sets `POCO_BUDGET_SECONDS` |
| Screen streaming | Held every plan while the screen was being streamed |
| Stopped plan | Refused to resume a plan whose last step had an uncertain result. It still reports the uncertainty; whoever resumes decides |
| Declared effect and confirmation | `dispatch_control` required both. They are now optional and decide nothing |
| Scrolling | Refused pages with a text field, pages with several lists, and most kinds of list |
| Search box with text | Refused to search. It now empties the box |
| Files | Accepted only a bare file name in Downloads, and only `.txt` for opening |
| Labels and text | Refused line breaks in labels and control characters in text |
| Moving between apps | Refused controls with a checkbox, the same app as destination, and any app in between |
| Branches | Only four answers could decide a branch and two could prove a goal. Any yes-or-no answer can |
| Unknown Settings page | Every Settings route failed while Settings was open on a page the map does not have. It now goes back until it knows the page |

## App

Installed on 22 December 2026 at 22:48 ICT from `c64da7b`.

| Removed | What it did |
| --- | --- |
| Changed screen | Refused taps and gestures by position when anything on the screen had changed since the last reading. Same window and same position are still required |
| Picture retry | Gave up on a picture when something moved on the page |
| Declared effect | Refused edits and copies without a matching `effect` |
| Editing keys | Allowed three keys. Every Android key name works |
| Action key | Pressed only Search, and only with the expected text. It now does what the field asks for |
| Field types | Refused the keyboard connection for password, number and phone fields |
| Background jobs | Required an effect for a tap and the old text for an edit; ignored incomplete pages |

## Kept, with the reason

- **Wrong target.** A label found twice, or an element replaced since it was read, is still refused: the runtime cannot tell which one is meant.
- **The owner's screen.** An app open on the main display is not pulled to a background display. Explicit physical mode still works.
- **Disconnect.** The owner's disconnect button in AI Connector still stops everything.
- **Transfer size.** One message holds about 1.4 MB of picture. A picture is compressed until it fits.
- **One reading, one action.** The app remembers only the newest reading of each display, and a gesture uses it up. The runtime reads again by itself; a direct caller has to.
- **Time limits.** One scrolling search stops after 90 seconds. The guest's request to restore the connection expires after 120 seconds.
- **Background jobs.** A job still states what the screen should show after each step; that is how it knows it succeeded.
- **Wireless debugging.** AI Connector stops switching it back on after Android has reverted it four times.

## Checks

- 125 Python and 160 Android unit tests pass on the build host. Sixteen new Python and four new Android tests cover the behaviour above; the Python ones failed on the old code.
- The Debian part was copied to the phone from `54bd9e8` and `03488da`, with backups in the guest's `Checkpoints`. On background displays with the phone locked, a plan of ten steps over Settings, Calculator, Gallery and a file manager completed in 35 s. It found "Pin" in Settings after four scrolls, on a page the old rules refused. Receipts, routing and lost-connection tests pass.
- **After the installation**, with the phone locked: returning to the top of a long Settings page passed three times out of three, in 9 to 12 s. It failed before with `SCREEN_CHANGED`, because the page was still gliding after a swipe. Receipts, routing, Clock and Settings, and Accessibility rebind pass.
- **Open:** `device_transport.py` failed once, right after the installation, and then passed three times out of three. The failed answer had no `state` field and was not recorded, so the cause is unknown.
- `test_failure_codes`, `test_guest_restore` and `test_vm_startup_sync` have five tests that need the app's source and cannot run in the Debian copy.
