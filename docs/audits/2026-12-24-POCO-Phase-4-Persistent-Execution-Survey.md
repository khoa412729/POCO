# Phase 4 survey: work that survives a cut

24 December 2026, times in ICT (UTC+7). Read and measured only: nothing was installed and no setting was changed. Two short test commands and one temporary unit ran in Debian and were removed.

Work running on POCO is cut in two ways. Either the connection to Debian drops while Debian keeps running, or Debian itself stops.

## When the connection drops

Android resets its open connections to Debian when the phone changes its default network, seven times from 21 to 24 December ([guest guide](../../embedded/README.md#guest-system-settings)). `embedded/compute.cjs` runs each command directly in one SSH channel and keeps nothing in Debian, so a dropped connection ends in `COMMAND_OUTCOME_UNKNOWN`. This cloud session met that twice, both early on 24 December.

To see what happens to the command itself, two were started and their clients killed after 3 s, which closes the connection as a drop does:

| Command | What happened in Debian |
| --- | --- |
| Silent: waits 6 s, then writes a file | Ran to its end. Nobody received the result |
| Printing one line a second for 6 s | Died at its next line, after 2 of 6 |

So "unknown" covers two opposite outcomes, and builds and tests, which print as they go, are of the second kind. Running the command again is right for one and wrong for the other.

Who is affected:

- **Affected:** everything sent from Android into Debian, which means cloud sessions through Desktop Commander and callers of `computing exec`.
- **Not affected:** a Claude session inside Debian and the GitHub runner. Their commands start in Debian and do not use this connection.
- **Already covered:** Android UI jobs. `NativeJobEngine` keeps a journal for each job; of 107 jobs since 14 December one was interrupted by a restart, and it says so.

## When Debian stops

Every stop in the guest's journal from 21 December to 16:08 on 24 December, matched with Android's exit records and earlier audits. Failed starts are left out.

| Cause | Stops |
| --- | --- |
| Asked for: the power-off command that AI Connector's own exit uses | 23/12 06:54, 24/12 00:15 |
| Asked for: a restart at the owner's word | 24/12 15:49 |
| Terminal closed or crashed | 22/12 00:35 (apps cleared from recents), 24/12 01:25 (Terminal's own icon), 24/12 10:54 (Terminal crashed, cause not known) |
| Out of memory while a local model was loaded: Android killed AI Connector, and Debian went with it | 21/12 22:41, 22/12 14:04 |
| Phone restarted | 21/12 09:04 |
| Not explained | 21/12 08:41 and 24/12 09:20 (both ran the full shutdown sequence), 22/12 23:10 (cut after 0.6 s) |

- Debian depends on AI Connector staying alive because Terminal's window sits on a display that AI Connector owns. When that process dies the display goes, the window closes and Terminal stops the VM ([log of 21 December](2026-12-21-POCO-Generic-Agent-v20-Research.md)). App updates do not cause this: Debian ran through the installs at 11:49 and 12:54 on 24 December.
- AI Connector starts Debian again by itself. On 24 December it had it starting 3 s after the stop at 15:49. On 21 and 22 December a Terminal process that was still alive blocked the restart twice, until that process ended.
- Whatever ran in Debian is lost and nothing says so. Claude Remote Control returns with the same conversation, but the task it was on waits for the owner's next message.

## What Debian already offers

`systemd-run` as a system unit under the user `droid` is not tied to any connection. A test unit started from one connection was read from another after it had ended: complete output and the real exit code, 7. It costs about 60 ms, against 0.8 s for a whole `exec`. User units are not suitable, because `Linger=no` ends them with the last login. Debian has 35 GB of free disk.

## Choices

| | A. Commands with a record | B. Know what a stop cut off | C. Keep Debian alive when AI Connector dies | D. Avoid the drop |
| --- | --- | --- | --- | --- |
| What the owner gets | A network change no longer loses work. The caller reconnects, reads the rest of the output and gets the real result | After Debian starts again, each unfinished job reads "cut off by a stop". A job whose sender marked it as safe to repeat runs again | Low memory or a crash of AI Connector no longer takes Debian down | Connections survive a network change |
| How | A small job tool in Debian on `systemd-run`, then `exec` uses it | The same record, read once at boot | The display that holds Terminal must outlive AI Connector and be taken over by its next process | Not known yet: Android closes the connections itself |
| New app version | The tool: no. `exec`: one install | No | Yes | Probably |
| Risk | Low. The record holds commands and output, so it stays in Debian, private to `droid`, and old records are deleted | Low. Nothing is repeated unless its sender said so | Higher: it changes how Debian is started and hosted | Unknown |

## Proposal

1. **A in two steps.** First the tool in Debian, usable at once by every session. Then `exec` through it, in the next app version, after asking the owner once.
2. **B** together with the tool.
3. Leave **C** on the monitor list. Both cases came while a local model was loaded, and that research is paused.
4. Drop **D**. With A a dropped connection costs a few seconds and no work.

Phase 4 is done when all of these have been seen on the phone:

- A command of about 10 minutes that prints throughout runs through a real change from Wi-Fi to mobile data and back, and its caller receives the complete output and the true exit code, with the command run once.
- Debian is restarted during a job. The job then reads as cut off, not as unknown, and only a job marked as safe to repeat runs again.
- The same holds for a cloud session through Desktop Commander and for a session in Debian.

Nothing here adds a guard, a limit or a confirmation.
