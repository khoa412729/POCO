#!/bin/bash
# Prepares the simulated phone on Debian or Ubuntu: apt-get install toybox mksh bc; then bash setup.sh. The model needs: pip install litert-lm==0.21.0
set -e; cd "$(dirname "$0")"; B=${SIM_BIN:-/data/sim}; mkdir -p "$B/tb" "$B/fakebin"
for c in $(toybox); do ln -sf "$(command -v toybox)" "$B/tb/$c"; done; ln -sf "$(command -v mksh)" "$B/tb/sh"; ln -sf "$(command -v awk)" "$B/tb/awk"; ln -sf "$(command -v bc)" "$B/tb/bc"
install -m 755 android_commands.mksh "$B/fakebin/.android"; for c in am cmd content dumpsys getprop input monkey pm screencap settings svc uiautomator wm; do ln -sf .android "$B/fakebin/$c"; done
curl -fsS -o iana.html https://www.iana.org/help/example-domains
