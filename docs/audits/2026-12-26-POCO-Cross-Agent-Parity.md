# What each AI client can do with POCO

26 December 2026. The owner asked that Claude be able to use the phone through AI Connector as well as ChatGPT can: take a request in plain words, choose the tools, do the work, check it and recover. This record says what was compared, what was missing, what was added, and what is still open. Times are ICT (UTC+7).

## Sources

Read: both repositories with their history, issues and receipts, the runtime's own catalog, the files on the phone, the Desktop Commander call history, and the plugins that Codex in Debian had fetched from the owner's ChatGPT account. The owner's ChatGPT conversations and ChatGPT's memory cannot be read from here, and nothing below comes from them.

State during the work: AI Connector 5.5.2/140, everything ready, phone locked with the screen off.

## What was missing

Every client reaches the same phone through the same commands. The gap was in knowledge and in one missing tool, not in access.

| Gap | Cause | What was done |
| --- | --- | --- |
| Claude used the phone slowly, with a new small driver for each task | The session interface speaks JSON lines over one open pipe, which separate calls cannot hold | [`app_session.py`](../../README.md#driving-one-app): `open`, `do` and `close` with short text steps |
| One look at a page cost 17 KB | Raw observation only | `look` says the same in 1.5 KB |
| Claude did not know which way was cheapest | Spread over several documents | The table in [runtime knowledge](../../runtime/RUNTIME-LEARNED.md#driving-an-app-from-separate-calls), with measured times |
| Experience with single apps was lost with the chat it came from | Only general, untested cards | [App cards](https://github.com/khoa412729/Fundamentals/blob/main/ai-skills/local/universal-hci/references/app-cards.md) with date and result |
| The skill named the entry but not how to choose, recover or work with long tasks | It was a list of pointers | One [POCO skill](https://github.com/khoa412729/Fundamentals/blob/main/ai-skills/local/poco/SKILL.md) for all clients |
| Debian held a separate copy of Universal HCI and none of the POCO skill | Copied by hand | Links into Debian's Fundamentals checkout; `--skill-context` returns both |

## New sessions given only the request

Each was a new session with no history, given one Vietnamese sentence that named no tool.

| Client | Request | Result |
| --- | --- | --- |
| Claude Code in Debian | Size and rating of VLC in Google Play, saved to a file in Download | Right, 63 s, 4 calls. It loaded the skill first and read the file back from Android |
| Claude Code in Debian | 128 × 3,5 in the Calculator, the three most viewed YouTube videos on a subject, a picture of the results | Right. It used two hidden displays at once, looked at the picture, and closed both. It stumbled on two forms of a step, which `app_session.py` now accepts |
| Claude with Desktop Commander only, no shell and no project folder, as in Claude Chat | First sentence of a Wikipedia article in Chrome, and the music volume | Right, 66 s. It left the article's tab open in Chrome; the card now says how to close it |
| Claude Code in Debian | Table of size, rating and downloads of five apps, saved as CSV | Right, 169 s. It waited in vain for words that the page does not use, on all five pages, then looked and went on. A step that finds nothing now says what the page does have |
| Claude with Desktop Commander only | Battery level and temperature every 15 seconds for two minutes, in the background | Right. It started a `poco-job` in Debian, reported the first reading and ended after 47 s, with the job still running |
| Another one, which knew nothing of the job | "How did the battery measurement turn out?" | Right, 42 s. It found the job in the list and read all nine readings. It also asked another open Claude session on the phone, which was not needed; the skill now names `poco-job list` |
| Codex in Debian | Battery, free storage, the time set in the Clock's timer | Right, 49 s, on the second try (02:20 on 27 December, Vietnam time). It chose the skill in its first sentence, read battery and storage from Android and the timer on a hidden display, and closed it. It also read the old Universal HCI plugin. The first try had ended at the ChatGPT usage limit |
| ChatGPT in the owner's app, after the owner pasted the project text and removed the two old plugins | The same question as Codex | Right, 1 min 11 s at 02:28 on 27 December. Its first call was `--skill-context`, then `android core`, then the Clock on a hidden display. `tap "Hẹn giờ"` failed once because the page title says the same as the tab; `app_session.py` now takes the button |

## Checked by hand on the same day

Through Desktop Commander unless noted.

| Ability | Result |
| --- | --- |
| Native commands without Debian: device, network, media, notifications, jobs | 0.3 s each |
| Reading, tapping, typing Vietnamese, scrolling, links, OCR, pictures on a hidden display | Clock, Calculator, YouTube, Chrome, Google Play |
| Known presses run by the phone itself (`chain`) | Four pages in 1.5 s, against 3.7 s for each page step by step |
| Two apps at once | Two pairs |
| Display opened again in the middle of work (`recover`) | New display, nothing sent twice, the next steps worked |
| Work that outlives the connection (`poco-job`) | Followed from another connection to its end |
| Files both ways, typed plan `open_text_file` | Content checked |
| The way a Claude Remote Control session uses (`poco_connect.py --run`) | Whole list of a page read |

## Parity

| Area | ChatGPT / Codex | Claude now |
| --- | --- | --- |
| Android shell, native commands, Debian, files, jobs | Verified earlier | Verified |
| Apps on hidden displays, OCR, pictures | Verified earlier (Wild Rift, Drive, Settings, Messenger drafts) | Verified on five apps |
| Looking at a picture itself | Yes | Yes, through Desktop Commander's `read_file` or a file in Debian |
| Release to the phone | By the workflow, with the owner's yes | The same; done several times since 20 December |
| Loading the knowledge without being told | The same skill, tested once in each. The plugins of 13 December are gone | Skill, tested in new sessions |

## Not verified

- Codex and ChatGPT on a longer task. Each has done the one above.
- Claude Chat in the owner's own app. The test above has the same tools but ran in Debian.
- Wild Rift by Claude. The app plays sound and needs much memory, so it was not started without the owner. The evidence is the run of 17 December.
- Messenger. Reading marks messages as read, and the reply test is shelved by the owner.

## Real limits

- An app that is open on the owner's screen, even behind the lock, cannot also be driven on a hidden display.
- The keyboard cannot type on a hidden display while the owner uses another app. Text goes in through Accessibility instead.
- Without Wi-Fi there is no ADB for sessions inside Debian.
- Each step in an app takes 1.5 to 2 s, most of it Android's own window checks. Known presses in a `chain` avoid this.
- A Desktop Commander call returns after 3 s, and its free plan has about 10,000 calls a month. Claude Remote Control has neither limit.
- Claude Chat reaches the phone only through a connector.
