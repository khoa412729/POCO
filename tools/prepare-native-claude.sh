#!/usr/bin/env bash
# Prepare from the official Claude and verified Termux glibc package. No credentials.
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
claude="$(realpath "$1")"; glibc="$(realpath "$2")"; patchelf="$(realpath "$3")"; out="$(realpath -m "$4")"
printf '%s  %s\n' 24c6673a7169401174a57bda888e38ed27fa0d8823b6214db9c90d907b285754 "$claude" | sha256sum -c -
printf '%s  %s\n' 5392d254e84c436e96783bcb6ffffe429d6b24c7ad00490f23f06f66c4769fb6 "$glibc" | sha256sum -c -
printf '%s  %s\n' 046856f95f4636f1fc7c3a12bf4f3cd5634c2fc5145c3fdf7395d4f349fa69c7 /lib/aarch64-linux-gnu/libgcc_s.so.1 | sha256sum -c -
w="$(mktemp -d)"; trap 'rm -rf "$w"' EXIT
mkdir "$w/payload"; dpkg-deb -x "$glibc" "$w/pkg"
p="$w/pkg/data/data/com.termux/files/usr/glibc/lib"
for pair in ld:ld-linux-aarch64.so.1 c:libc.so.6 m:libm.so.6 pthread:libpthread.so.0 dl:libdl.so.2 rt:librt.so.1 resolv:libresolv.so.2; do
 a=${pair%%:*}; b=${pair#*:}; cp -L "$p/$b" "$w/payload/libpoco_claude_$a.so"
done
cp -L /lib/aarch64-linux-gnu/libgcc_s.so.1 "$w/payload/libpoco_claude_gcc.so"
aarch64-linux-gnu-gcc -fPIC -shared -nostdlib -fno-stack-protector -Wl,--build-id=none -o "$w/payload/libpoco_claude_compat.so" "$root/native/claude/compat.c"
cp "$claude" "$w/payload/libpoco_claude.so"
# Android extracts signed native libs read-only, and preparation refreshes their aliases.
home=/data/user/0/com.mobilemcp.pro/no_backup/computing/native-claude
"$patchelf" --set-interpreter "$home/ld-linux-aarch64.so.1" "$w/payload/libpoco_claude.so"
{ printf "%s\n" "GNU C Library 2.44, Termux glibc packages (https://github.com/termux-pacman/glibc-packages); GNU libgcc from Debian (GCC Runtime Library Exception applies). Upstream source: https://sourceware.org/glibc/; https://gcc.gnu.org/."; cat /usr/share/common-licenses/LGPL-2.1 /usr/share/common-licenses/GPL-3; } > "$w/payload/glibc-copyright.txt"
tar --sort=name --mtime=@0 --owner=0 --group=0 --numeric-owner -C "$w/payload" -cf - . | gzip -n -1 > "$out"
sha256sum "$out"
