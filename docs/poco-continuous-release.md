# POCO continuous release and recovery

[Workflow](../.github/workflows/poco-continuous-release.yml) · [release stages](../tools/poco-release.sh) · [device verification](../tools/deploy.py) · [ADB recovery](../runtime/poco_connect.py)

**Pushing to rebirth can replace the production APK.** The release job runs on rebirth for push or manual dispatch. Keep documentation on main. PRs and pushes to main do not trigger this release. A rebirth push that changes only `docs/**`, Markdown, license or lineage files is ignored by the release trigger, because none of them are packaged; use `workflow_dispatch` to rebuild deliberately. The runner uses its own checkout with labels `self-hosted, Linux, ARM64, poco`. Native upstream rebuild and runner smoke are separate workflows.

## Resume before making changes

```sh
git ls-remote origin refs/heads/main refs/heads/rebirth
gh run list -R khoa412729/POCO
gh run view 51751536731 -R khoa412729/POCO --json headSha,status,conclusion,jobs
gh api repos/khoa412729/POCO/actions/runs/51751536731 --jq '[.run_attempt,.status,.conclusion]'
```

The example is the release that installed 5.5.2; the [current handoff](rebirth.md#current-handoff) names the one installed now, and the [archive](archive/rebirth-handoffs.md) the earlier ones. Follow active jobs by ID. Check current runner registration, labels, Debian availability and service separately. A queued smoke does not invalidate an installed release. Preserve runner work, the Terminal task, VM state and private records.

## Runner recovery after a guest restart

The original [smoke run](https://github.com/khoa412729/POCO/actions/runs/50294867688) succeeded on 18 December 2026. A later guest boot showed that an enabled service can exit before time synchronization. In this case GitHub rejected an expired assertion because the guest clock lagged by hours. The listener subsequently printed a misleading registration-deleted message. Check the underlying OAuth error and timestamps before changing enrollment.

From the enrolled runner directory on Debian, inspect the service name in `.service` and its current state. Compare `date -u` with server time, the current boot journal and the latest local `_diag/Runner_*.log`. Keep logs private.

```sh
unit=$(cat .service)
systemctl show "$unit" -p ActiveState -p SubState -p Result -p After
timedatectl show -p NTPSynchronized
```

If the same clock error is confirmed, time has synchronized and the listener remains inactive, check queued work and start the existing service with `sudo -n systemctl start "$unit"`. Confirm a new session and “Listening for Jobs” in diagnostics. On this guest the same enrollment succeeded after sync. No duplicate smoke, token replacement or re-registration was necessary. If another error persists, diagnose that error separately. On 19 December 2026 (ICT), the existing enrolled runner received a systemd unit drop-in with `Wants=systemd-time-wait-sync.service` and `After=systemd-time-wait-sync.service`. The manager was reloaded without restarting the existing runner; the time-wait service completed successfully and NTP was already synchronized. This changes only runner startup ordering, not enrollment or other guest services. The next observed guest boot verified this ordering under clock skew. The guest recovered an old 01:04 UTC timestamp, synchronized at 03:58:40 UTC and listened for jobs at 03:58:50. Two queued releases succeeded. See the [Master Plan](https://github.com/khoa412729/Fundamentals/blob/main/agent-harness/operational/POCO-PRE-UXUI.md#current-state) for scope and remaining device checks.

## Existing Debian builder

1. In a clean runner checkout, `bash tools/poco-release.sh build` sets SDK paths, writes local.properties, uses the cached payload and runs release tests and assembly. See [embedded inputs](../embedded/README.md). It verifies alignment and flushes output. Keep local developer edits outside that checkout.
2. The `sign` stage uses the existing private keystore and alias with SDK 34.0.0 apksigner. The signer digest must match `signer.sha256` in the enrolled config, one line that `setup` takes from the installed app. It replaced the NOVA 5.2.7 APK on 24 December 2026. Verify zip alignment, signed.sha256 and the signed artifact. Signing inputs, pairing data, raw logs and credentials stay on the host.
3. The `install` stage compares installed bytes, preserves the guest where needed and records intent before in-place replacement. Read back the package, APK digest, foreground service, authenticated version and running listener, plus Terminal handoff and primary display samples. Check post-job cleanup independently. Verify RDC and companion state separately.

The enrolled config is under the private XDG config root in poco-release, with nova-release fallback. For initial enrollment only, `bash tools/poco-release.sh setup` prompts locally for the existing keystore password and Android pairing and connection details. Preserve working enrollment. Use native discovery and paired Debian serial verification for rotating ports. Inspect the cached endpoint and Android sync flag independently.

After an Android boot or a Wi-Fi return, POCO waits for an addressed Wi-Fi network, writes Wireless debugging on and keeps the episode open until the setting reads on at two consecutive ticks. If Android turns it back off, `last_restore` reads `system_reverted` and POCO writes again after 10, 30 and 60 s (four writes in all), then stops with `restore_pending=false` (status `restore_attempts`, `wifi_ready`). Once the episode has closed, Wireless debugging that reads off counts as the owner's choice and stays off, also when it was turned off from Debian. From 5.5.1 this takes 15 s of reading off on the network on which it was last on. An off on another network number is a Wi-Fi return that POCO did not see, and is repaired like any other; to rotate the port, run off and on in one detached Android shell. When the owner has delegated it (`connectivity` action `guest_restore` with `enabled`, shown as `guest_restore` in the status), `python3 poco_connect.py --request-restore` in the companion writes one HMAC-signed request. POCO claims it on its next guest observation, rejects replayed, expired (over 120 s on the guest clock) or unsigned requests, requests Wireless debugging and writes `adb-restore.ack`. The command then waits for the enrolled device over ADB.

## Release integrity and private diagnostics

The hosted [runtime checks](../.github/workflows/runtime-checks.yml) exercise [stage receipts](../tools/release_receipt.py) with disposable fixtures. The fixture copies bytes through stand-ins. It has no real signer or device. Merging on main does not update the release branch or the installed app.

- Each release stage verifies the actual tracked files against the original commit without Git replacement refs. Use a clean checkout. In Actions it also checks the official workflow, event, source SHA and current public release ref. A stale ref or lookup failure stops that release. A local build uses the local checkout and existing caches without a remote ref lookup.
- The build receives a fresh home, temporary directory and default payload workspace. It gets selected build settings and cache paths. Native release inputs need provenance matching the reviewed upstream revision and archive pin. Staged native files use separate copies. Restore missing provenance from the verified archive with the existing preparation tool.
- The producer writes a local checksum and passes a separate receipt through the existing Actions step output. The receipt covers workflow, commit, run, attempt, stage and SHA-256. The consumer hashes a private copy before use. A changed APK and replacement local checksum cannot satisfy the old step output. Installation checks the signed digest again after display handoff and retains the existing uncertain-delivery reconciliation.
- Inspect stage diagnostics privately in `stages.log` beside the release receipts. Public build output is reduced to stage results. Smoke and rescue report bounded status values. A temporary copy needs additional free space. If an interrupted rename leaves inconsistent evidence, compare with the earlier trusted receipt and installed bytes before recovering only the affected stage.
- For manual recovery outside Actions, set `POCO_EXPECTED_SHA256` for the one consuming invocation when an independently retained digest is available. Local checksums alone cannot identify who built an artifact. The installed signer pin and enrolled device checks still apply. The existing verify command can reconcile older releases.

The trusted runner, SDK, workflow and cache owners remain part of the release boundary. A clean child environment does not prevent another process with the same filesystem rights from modifying inputs. Keep external builds on disposable hosts without release access. The repository cannot enforce account permissions or branch protection. A ref can move after a check.

## Lost receipt or interrupted install

Inspect nonempty files in `~/AI-Workspace/Releases/ci/<full-source-sha>/` including build.log, signed.sha256 and deploy.receipt. Preserve prior receipts privately before writing another. Check the signed APK against the accepted digest and certificate. When fresh device reconciliation is needed, give `verify` the **original release commit**, in a checkout of main that contains it:

```sh
# Example for 5.5.2
bash tools/poco-release.sh verify 4caaa03c2f415f2a6c2d0d529826bc7bac4336ed
```

Use main's script. The one in 4930e30 and older commits still asks for the NOVA 5.2.7 APK, which was deleted on 24 December 2026, so the workflow runs of those commits cannot be repeated either.

This checks the existing installation and writes verify.receipt without installing. With a missing original checksum, verify compares the surviving signed artifact with installed bytes. Reconcile independent evidence before inferring success. A failed workflow can still have installed successfully, as happened on 128. When only the install step failed because ADB was off, as on 25 December 2026 without Wi-Fi, the signed file is still there: once ADB is back, run `bash tools/poco-release.sh install` in a clean checkout of the same commit, through `poco-job` so that a dropped connection does not end it. Never repeat an installation merely to recreate a receipt. See [release history](rebirth.md) and the [current handoff](https://github.com/khoa412729/Fundamentals/blob/main/agent-harness/operational/POCO-PRE-UXUI.md).
