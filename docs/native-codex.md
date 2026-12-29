# Native Codex in AI Connector

AI Connector packages the verified Android ARM64 Codex and its Code Mode helper, under the installed app UID. This is hosted agent execution, not offline model inference. A separate private HOME and CODEX_HOME preserve this installation's own login, and Android system trust roots keep TLS verification enabled. The existing Android shell, Node runtime, authenticated capability endpoint and RDC process lifecycle are reused. No guest boot is required for these native processes.

For the production build the release cache is `~/AI-Workspace/Environments/codex-android-0.180.0-poco-hostfix-run9.tar.gz` (or `POCO_CODEX_ARCHIVE`), SHA-256 `7ae73353476ff9edef5374950a91c70bec0247a4b242ff24b3d68fda04c61c80`. The 0.180.0 main executable comes from [CI run 52462119536](https://github.com/khoa412729/POCO/actions/runs/52462119536) (candidate archive SHA-256 `c5c7488e2a961e732eb0a28de8f11d74c6bd588b2528a309617bfe8a9467d159`; codex SHA-256 `8c058c2fd30d4553ed7768f0c7d11474672bbc218a6f11751fde50f3407b4948`). It uses the Android APK host lookup patch and vendored OpenSSL; its ELF NEEDED entries are Bionic system libraries only. The unchanged 0.180.0 helper comes from the prior pinned Android archive `codex-android-0.180.0.tar.gz` (SHA-256 `4053eaf5197a9b53414cabaee72c37fd5d71d99820c92a8e2ce7b8156788c130`; helper SHA-256 `847dcf4f8e339d5955fd425202ce3d353552cd442841be0dde080aed1fd3de97`), identical to the installed 143 helper. Run 9's freshly rebuilt helper still required Termux OpenSSL 4, so it is not packaged. The next native build covers both independently compiled executables. To reproduce the release cache, verify both source archives and extract only the main executable and original helper into `hybrid/bin/`, chmod 755, then run `tar --sort=name --mtime=@0 --owner=0 --group=0 --numeric-owner --format=gnu -cf - -C hybrid . | gzip -n -6`; verify the assembled digest above. Binaries stay outside Git and are extracted during APK assembly.

From the existing Android app shell, e.g. RDC:

```sh
node "$POCO" codex --version
node "$POCO" codex login status
node "$POCO" codex login --device-auth
node "$POCO" codex app-server
```

The last command exposes the upstream stdio JSON-RPC protocol while managing the upstream loopback Code Mode helper; a JSON-RPC client can initialize, open/resume threads, start turns and receive tool/model events. Normal account authorization, provider availability and upstream execution/sandbox policy apply. No login is copied from Debian. The packaged executable and private-state presence appear in Công cụ and the existing computing status. A private login file alone does not prove a currently valid account. Native Android model/tool behavior, provider Remote Control hosting and guest-off operation require separate real tests.
