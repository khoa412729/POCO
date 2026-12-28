# Native Codex in AI Connector

AI Connector packages the verified Android ARM64 Codex and its Code Mode helper, under the installed app UID. This is hosted agent execution, not offline model inference. A separate private HOME and CODEX_HOME preserve this installation's own login, and Android system trust roots keep TLS verification enabled. The existing Android shell, Node runtime, authenticated capability endpoint and RDC process lifecycle are reused. No guest boot is required for these native processes.

For the production build the release cache is `~/AI-Workspace/Environments/codex-android-0.180.0.tar.gz` (or `POCO_CODEX_ARCHIVE`), SHA-256 `4053eaf5197a9b53414cabaee72c37fd5d71d99820c92a8e2ce7b8156788c130`. This is the Android archive verified in the separate December 28 probe. The binaries are kept outside Git and extracted during APK assembly.

From the existing Android app shell, e.g. RDC:

```sh
node "$POCO" codex --version
node "$POCO" codex login status
node "$POCO" codex login --device-auth
node "$POCO" codex app-server
```

The last command exposes the upstream stdio JSON-RPC protocol while managing the upstream loopback Code Mode helper; a JSON-RPC client can initialize, open/resume threads, start turns and receive tool/model events. Normal account authorization, provider availability and upstream execution/sandbox policy apply. No login is copied from Debian. The packaged executable and private-state presence appear in Công cụ and the existing computing status. A private login file alone does not prove a currently valid account. Native Android model/tool behavior, provider Remote Control hosting and guest-off operation require separate real tests.
