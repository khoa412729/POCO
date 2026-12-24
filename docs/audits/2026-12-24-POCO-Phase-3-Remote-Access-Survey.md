# Phase 3 survey: reaching the phone without Desktop Commander

24 December 2026, times in ICT (UTC+7). The survey itself changed nothing on the phone; what followed the owner's choice is under [Result](#result). It updates the [research of 17 December](https://github.com/khoa412729/Fundamentals/blob/main/agent-harness/operational/RDC-INDEPENDENCE-RESEARCH.md) for the Claude side and for what is on the phone now. The goal stays the same: stop depending on Desktop Commander alone, not remove it.

## What depends on Desktop Commander

| Work | Without Desktop Commander |
| --- | --- |
| A cloud session (Claude or ChatGPT) using the phone | **Stops.** This is the only way in for them |
| Starting Debian from far away with a command | Stops, but AI Connector starts Debian again by itself when it finds it down and the owner's resume setting is on (read in `VmStartup.kt`, not tried today) |
| Building and installing a release | Works: GitHub's runner in Debian. Today's 5.3.2 release was picked up 5 s after the push |
| An agent inside Debian using Android | Works, see below |
| A PC on the same Wi-Fi | Works: PeerBridge |

In the app the dependency sits in `EmbeddedRdc.kt`, `NodePayload.kt` and `embedded/host.cjs`; the screens only read its state. Desktop Commander has one advantage to keep: it runs in the Android app, so it still answers when Debian is down. Its free plan allows 10,000 tool calls a month and the paid one is 20 dollars a month ([pricing](https://desktopcommander.app/pricing/)).

## Checked on the phone at 13:51

- From Debian, through the paired ADB socket and `poco_connect.android_client`, the native service answered in about 0.5 s a call, `ui-current` returned the app on screen, and the full runtime reported `connected`. Desktop Commander only carried the command that started the check. Calling the runtime in Debian without that socket does not reach Android, so a session there needs the forward set up.
- Claude Code 2.1.357 and Codex CLI 0.179.0 are installed in Debian and signed in. Both have a `remote-control` command. Neither is running.
- Debian has 3.9 GB of memory, 3.4 GB of it available, and 34 GB of free disk.
- User services do not start with Debian (`Linger=no`), so a service has to be a system one, as the runner and PeerBridge already are.

## Choices

| | A. Claude Remote Control in Debian | B. Rescue button on GitHub | C. Own MCP server on a public address | D. Codex Remote Control in Debian |
| --- | --- | --- | --- | --- |
| What the owner gets | POCO appears in the Claude app and at claude.ai/code; sessions run on the phone itself | A workflow, also started by hand from the GitHub app, that reports state and restarts a way in | Cloud sessions keep working as they do now, through our own server | The same as A for ChatGPT |
| New way in from the network | None: outgoing HTTPS only | None: the runner already exists | **Yes**, a public HTTPS address with its own sign-in | None: a relay by OpenAI |
| Work | One system service and one confirmation by the owner | One small workflow | The most: server, sign-in, tunnel, upkeep | One service and pairing |
| Limits | Exits after about 10 minutes without a network, so the service must restart it. Stops with Debian. Session transcripts are stored by Anthropic, as for cloud sessions | Fixed actions only, because the repository and its logs are public. Stops with Debian | Claude only: OpenAI offers custom MCP servers to Business, Enterprise and Edu, on the web. Tailscale Funnel would give the address; it is in beta | OpenAI documents only Mac and Windows hosts; the command is marked experimental |

Sources: [Claude Remote Control](https://code.claude.com/docs/en/remote-control), [Claude custom connectors](https://support.claude.com/en/articles/11175166-get-started-with-custom-connectors-using-remote-mcp), [OpenAI custom MCP servers](https://help.openai.com/en/articles/12584461-connecting-custom-mcp-servers-in-chatgpt), [OpenAI remote connections](https://learn.chatgpt.com/docs/remote-connections), [Tailscale Funnel](https://tailscale.com/docs/features/tailscale-funnel).

Not known yet: whether a cloud session can also attach to the folder that A serves. Claude's documentation describes that only through the Claude Desktop app. Today the session's list of the owner's computers is empty.

## Proposal

1. **A**, as a system service in Debian that starts with it and comes back after a network loss.
2. **B**, so that a broken way in can be restarted from the GitHub app.
3. Keep Desktop Commander as it is, as the way in that survives a stopped Debian.
4. Try **D** after A works. Leave **C** until a real need remains.

Phase 3 is done when, with Desktop Commander switched off, the owner can use the Claude app to have an agent read the phone's screen, open an app on a background display, run a command in Debian and switch Desktop Commander on again; and when A returns by itself after a Wi-Fi change and after a Debian restart.

Nothing here adds a guard. Claude's account setting "Require trusted devices" is off by default and is the owner's choice.

## Result

The owner chose A and B at about 14:00 on 24 December. No new app version was needed.

- **A runs.** `poco-claude-remote.service` started at 14:03 and connected in 3 s, and the owner's account lists a session named POCO. The server and its first session use about 290 MB of memory. No consent was answered on the owner's behalf: Remote Control had been accepted and the checkout trusted before. See [Claude Remote Control](../../embedded/README.md#claude-remote-control).
- **Android without Desktop Commander.** `poco_connect.py --run` gives one command a private socket. Through it the runtime reported `connected` and an Android shell answered as UID 2000. A Claude session started in Debian found this in `AGENTS.md` by itself and named the app on screen and the lock state correctly, reading only.
- **B works.** [POCO rescue](https://github.com/khoa412729/POCO/actions/workflows/poco-rescue.yml) answered 27 s after the press. Its restart of Desktop Commander took 15 s on the phone, and the cloud session that depended on it could work again.
- **Network loss.** With only this service cut off, the first version lost its connection for 10 minutes, exited and came back with a new, empty session next to the old one. A wrapper now stops the server cleanly after 7 minutes and waits for a network. In a second cut of 12 minutes, from 14:23:36, it stopped at 14:30:25 and was connected again at 14:36:01, 25 s after the network returned, with the same session. A normal restart and a hard kill keep the session too.
- **A fault found by the cut.** `systemctl` still said `active` while the connection was down, and the first version of the button repeated it. The button now reports the server's own connection state.
- **Not seen:** a cloud session's list of the owner's computers stays empty with A running, so cloud sessions still need Desktop Commander.
- **The owner's own use works.** At 14:55 the owner asked the POCO session in the Claude app, in one sentence, to name the app on screen, open Settings on a secondary display and switch Desktop Commander on again. Desktop Commander was off (`REMOTE_ACCESS_OFF`) when the session looked. The session ran its commands in Debian and reached Android through `poco_connect.py --run`. It named the launcher at 14:56, read and captured Settings on a display of its own at 14:57 and released that display; the launcher stayed on the main screen. `tools/rescue.py desktop-commander` then had Desktop Commander `connected` within 17 s, by 14:58:12.
- **Permission prompts.** During this the owner asked for the prompts to stop. The phone commands are now allowed in the checkout's `.claude/settings.local.json`, which Git ignores. Whether the prompts are gone has not been checked. The rules match a command that starts with `python3`, not one with `cd … &&` in front, and `poco_connect.py --run` runs whatever command follows it.
- **A Debian restart works.** At the owner's word Debian was powered off cleanly at 15:49:15, with the phone locked and on mobile data, so without ADB. Terminal reported the VM stopped at 15:49:18 and AI Connector had it starting again at 15:49:21. Claude Remote Control was connected about 10 s later and the runner listened for jobs at 15:49:53. The same session came back with its conversation. ext4 mounted without recovery and no unit stayed failed.
- **A Wi-Fi change works.** The phone left Wi-Fi for mobile data at 15:41:23 and the server logged no break. It returned to Wi-Fi at 15:58:05: the server logged `Reconnecting` at 15:58:16 and `Reconnected after 47s` at 15:59:03, in the same session. ADB needs Wi-Fi for Wireless debugging. It was off in between, so a session in Debian could not use Android, and it came back by itself at 15:58:33.
- **A second fault in the button.** It did not know the word `Reconnected`, so after the Wi-Fi change it went on saying `reconnecting`. `tools/rescue.py` now reads it as connected.

Phase 3 is done: every point under [Proposal](#proposal) has been seen on the phone. Without Wi-Fi, Desktop Commander is the only way to Android.
