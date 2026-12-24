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

## Result

The owner chose A and B at 16:30 on 24 December. How they work and how to use them is in the [guest guide](../../embedded/README.md#jobs-that-outlive-a-connection). The part in Debian was installed that afternoon. The app part came with AI Connector 5.3.3, installed at 17:12 with the owner's agreement. All three conditions above were seen on the phone, so phase 4 is done.

- **B works.** Debian was powered off at 16:54:00 with three jobs running and was up again 5 s later. The job without a mark and a command sent from Android read as cut off because Debian stopped, and neither ran again. The job marked with `--repeat 1` ran a second time in its own folder and ended with its own exit code, 3. The caller on Android heard of the cut at 16:54:05.
- **A works against forced cuts.** Before the install, the new client ran on the phone from a temporary folder, next to the installed app. A command that printed a line a second for 20 s and one that asked Android a question nine times lost their connections twice. Both callers received everything and the true exit codes, 7 and 0, and the command had run once. A short command took 878 ms, against 754 ms without a job.
- **Its own unit instead of `systemd-run`.** `poco-job` moves its watcher into a systemd scope of its own. That way the command keeps the caller's folder and environment, and the output stays with the job.
- **Found on the way.** Under load, the first version failed while connecting to a command that had just ended, and the client then took it as not started and ran it again. The guest now says explicitly when nothing was started, and only then is a command sent another way.
- **A works through a real network change.** With 5.3.3 installed, a cloud session started a command through Desktop Commander at 17:13:20 that printed a line a second for 45 minutes. The phone lost its Wi-Fi at 17:17:47 and was back on it at 17:39:20. In between it ran on mobile data, apart from 14 s at 17:23 when it tried to join again; the owner also switched Wi-Fi off at 17:33:24 and on at 17:36:08. The caller received all 2,700 lines in order and the true exit code, 7, and the command had run once.
- **That change reset nothing.** The command's connection was still the first one at 17:39:55, so the change itself did not make the client connect again. The connection was therefore closed twice from Debian, at 17:40:26 and 17:40:34, with a reset like the one Android sends. The installed client was connected again within 3 s each time, and those lines are part of the 2,700.
- **A session in Debian.** A job was started from a temporary service in Debian, which was then stopped, as when a session ends. The job ran on, and `follow` from elsewhere gave all of its output and its exit code, 4. A network change does not touch such a job, because no connection to Android is involved.
