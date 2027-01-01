#!/usr/bin/env bash
set -Eeuo pipefail
umask 077
action=${1:?Usage: poco-release.sh build|sign|install|verify|setup}
cfgroot="${XDG_CONFIG_HOME:-$HOME/.config}"
config="$cfgroot/poco-release"
if [[ ! -d "$config" && -d "$cfgroot/nova-release" ]]; then config="$cfgroot/nova-release"; fi
envdir="${POCO_ENVIRONMENT_DIR:-$HOME/AI-Workspace/Environments}"
releases="$HOME/AI-Workspace/Releases"
sdk="$envdir/android-sdk"
signer="$sdk/build-tools/34.0.0/apksigner"
pkg=com.mobilemcp.pro
# The certificate every update must carry, as one digest from the app on the phone.
identity="$config/signer.sha256"
cert() {
  "$signer" verify --print-certs "$1" | sed -n 's/^Signer #1 certificate SHA-256 digest: //p'
}
# The Android SDK's zipalign is x86-64; use the same guest emulation
# already used for aapt2, independently of Debian's ADB library ABI.
zipalign_check() {
  local tool="$sdk/build-tools/34.0.0/zipalign"
  if [[ "$(uname -m)" == aarch64 ]]; then
    /usr/bin/qemu-x86_64 -L /usr/x86_64-linux-gnu "$tool" -c -p 4 "$1"
  else
    "$tool" -c -p 4 "$1"
  fi
}
root="$(cd "$(dirname "$0")/.." && pwd)"
cd "$root"

# Signing and device pairing are local owner setup, never repository secrets.
setup() {
  mkdir -p "$config"
  chmod 700 "$config"
  read -r -s -p 'Existing keystore password: ' password; printf '\n'
  printf '%s\n' "$password" > "$config/keystore.pass"
  unset password
  chmod 600 "$config/keystore.pass"
  read -r -p 'Wireless debugging pairing address (IP:port): ' pairing
  adb pair "$pairing"
  read -r -p 'Wireless debugging connection address (IP:port): ' target
  adb connect "$target"
  test "$(adb -s "$target" get-state)" = device
  serial="$(adb -s "$target" shell getprop ro.serialno | tr -d '\r\n')"
  test -n "$serial"
  installed="$(adb -s "$target" shell pm path "$pkg" | sed -n 's/^package:\(.*base\.apk\).*/\1/p')"
  test -n "$installed"
  copy="$(mktemp -d)"
  adb -s "$target" pull "$installed" "$copy/base.apk" >/dev/null
  cert "$copy/base.apk" > "$identity"
  rm -r -- "$copy"
  test -s "$identity"
  printf '%s\n' "$serial" > "$config/device.serial"
  printf '%s\n' "$target" > "$config/device.endpoint"
  printf 'Signing configuration and ADB pairing ready.\n'
}
if [[ "$action" == setup ]]; then setup; exit; fi

sha="$(git --no-replace-objects rev-parse HEAD)"
if [[ "$action" == verify && -n "${2:-}" ]]; then
  sha="$(git --no-replace-objects rev-parse --verify --end-of-options "$2^{commit}")"
fi
out="$releases/ci/$sha"
mkdir -p "$out"
unsigned="$out/POCO-$sha-unsigned.apk"
signed="$out/POCO-$sha-arm64.apk"
# Stage logs stay on the builder. Never relay untrusted build output, paths
# or device identifiers as workflow commands.
stage="$(mktemp -d "$out/.stage.XXXXXXXX")"
trap 'rm -rf -- "$stage"' EXIT
if [[ "${GITHUB_ACTIONS:-}" == true ]]; then
  exec 3>&1
  exec >>"$out/stages.log" 2>&1
  trap 'echo "POCO release stage failed. Reconcile local receipts before retry." >&3' ERR
fi
handoff() { python3 -IB tools/release_receipt.py "$1" "$sha" "${@:2}"; }
case "$action" in
  build)
    handoff check
    export ANDROID_HOME="$sdk" ANDROID_SDK_ROOT="$sdk"
    export POCO_NATIVE_PAYLOAD="${POCO_NATIVE_PAYLOAD:-$envdir/poco-native-463d499}"
    if [[ ! -d "$POCO_NATIVE_PAYLOAD" ]]; then
      python3 tools/prepare-native-upstream.py \
        "$envdir/native-upstream-463d499/candidate.zip" \
        "${POCO_SCRCPY_SERVER:-$HOME/AI-Workspace/Runtime/POCO-Agent/scrcpy-focus-server}" \
        "$POCO_NATIVE_PAYLOAD" \
        --sha256 18644a76af0efb7781ed65aa18da7073f6871539cf34b81e3ab356db85f49e16
    fi
    export POCO_CODEX_ARCHIVE="${POCO_CODEX_ARCHIVE:-$envdir/codex-android-0.180.0-poco-hostfix-run9.tar.gz}"
    test -f "$POCO_CODEX_ARCHIVE" || { echo 'Native Codex release archive missing; restore the pinned Android ARM64 artifact.'; exit 1; }
    export POCO_CLAUDE_ARCHIVE="${POCO_CLAUDE_ARCHIVE:-$envdir/claude-android-2.1.357.tar.gz}"
    test -f "$POCO_CLAUDE_ARCHIVE" || { echo "Native Claude release archive missing"; exit 1; }
    export POCO_BASH_PREFIX="$envdir/claude-bash-145/unpack/data/data/com.termux/files/usr"
    export POCO_OMIT_SOURCE_MAPS="${POCO_OMIT_SOURCE_MAPS:-1}"
    printf 'sdk.dir=%s\n' "$sdk" > local.properties
    # Preserve the reviewed cache locations and isolate the build environment.
    mkdir "$stage/home" "$stage/tmp"
    export POCO_BUILD_PAYLOAD="${POCO_BUILD_PAYLOAD:-$stage/payload}"
    inputs=()
    for name in JAVA_HOME GRADLE_USER_HOME POCO_NATIVE_PAYLOAD POCO_CODEX_ARCHIVE \
      POCO_CLAUDE_ARCHIVE POCO_BASH_PREFIX POCO_OMIT_SOURCE_MAPS POCO_SCRCPY_SERVER \
      POCO_BUILD_PAYLOAD POCO_ADB_DEPENDENCY_CACHE ANDROID_HOME ANDROID_SDK_ROOT; do
      if [[ -v "$name" ]]; then inputs+=("$name=${!name}"); fi
    done
    env -i HOME="$stage/home" TMPDIR="$stage/tmp" PATH="$PATH" LANG="${LANG:-C.UTF-8}" \
      POCO_ENVIRONMENT_DIR="$envdir" npm_config_cache="${npm_config_cache:-$HOME/.npm}" \
      POCO_RELEASE_BUILD=1 "${inputs[@]}" bash tools/build-local-offline.sh :app:testReleaseLocal :app:assembleRelease \
      3>&- 2>&1 | tee "$out/build.log"
    built=app/build/outputs/apk/release/app-release-unsigned.apk
    zipalign_check "$built"
    handoff publish unsigned "$built" "$unsigned"
    sync -- "$unsigned" "$out/build.log" "$out"
    ;;
  sign)
    handoff consume unsigned "$unsigned" "$stage/input.apk"
    test -s "$config/keystore.pass" || { echo 'One-time signing setup required (tools/poco-release.sh setup).'; exit 1; }
    keystore="${POCO_RELEASE_KEYSTORE:-$HOME/AI-Workspace/PrivateMigration/.android/debug.keystore}"
    alias="${POCO_RELEASE_KEY_ALIAS:-androiddebugkey}"
    expected="$(cat "$identity")"
    test -n "$expected"
    "$signer" sign --ks "$keystore" --ks-key-alias "$alias" \
      --ks-pass "file:$config/keystore.pass" \
      --out "$stage/output.apk" "$stage/input.apk" </dev/null
    actual="$(cert "$stage/output.apk")"
    test "$actual" = "$expected"
    zipalign_check "$stage/output.apk"
    handoff publish signed "$stage/output.apk" "$signed"
    if [[ -f "$stage/output.apk.idsig" ]]; then mv -f "$stage/output.apk.idsig" "$signed.idsig"; fi
    # APK replacement may interrupt the guest holding the runner and its dirty pages.
    sync -- "$signed" "$out/signed.sha256" "$out"
    if [[ -f "$signed.idsig" ]]; then sync -- "$signed.idsig"; fi
    ;;
  install|verify)
    args=()
    if [[ "$action" == install ]]; then
      digest="$(handoff consume signed "$signed" "$stage/input.apk")"
      signed="$stage/input.apk"
      args+=(--expected-sha256 "$digest")
    fi
    test -s "$signed"
    expected="$(cat "$identity")"
    test -n "$expected" && test "$(cert "$signed")" = "$expected" || {
      echo 'Signing identity mismatch'; exit 1; }
    if [[ "$action" == verify && -s "$out/signed.sha256" ]]; then
      recorded="$(cut -d' ' -f1 < "$out/signed.sha256")"
      test -n "$recorded" && test "$recorded" = "$(sha256sum "$signed" | cut -d' ' -f1)" || {
        echo 'Signed artifact digest mismatch'; exit 1; }
    elif [[ "$action" == verify ]]; then
      echo 'Original digest unavailable. Checking signed artifact against the installed bytes.'
    fi
    receipt="$out/deploy.receipt"
    if [[ "$action" == verify ]]; then args+=(--check); receipt="$out/verify.receipt"; fi
    python3 -B tools/deploy.py "${args[@]}" --config "$config" --receipt "$receipt" --commit "$sha" "$signed"
    ;;
  *) echo "Unknown stage: $action"; exit 2 ;;
esac
if [[ "${GITHUB_ACTIONS:-}" == true ]]; then echo "POCO release stage complete." >&3; fi
