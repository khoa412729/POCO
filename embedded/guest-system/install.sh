#!/bin/sh
# Apply POCO's guest system settings. Run inside the Debian guest with sudo.
# Idempotent; keeps the original avahi configuration as avahi-daemon.conf.poco-orig.
set -eu
here=$(cd "$(dirname "$0")" && pwd)
runner=$(systemctl list-unit-files --no-legend --plain 'actions.runner.*.service' | awk 'NR==1{print $1}')

install -d -m 0755 /etc/systemd/journald.conf.d
install -m 0644 "$here/journald.conf.d/50-poco-durable.conf" /etc/systemd/journald.conf.d/
if [ -n "$runner" ]; then
  install -d -m 0755 "/etc/systemd/system/$runner.d"
  install -m 0644 "$here/actions.runner.service.d/50-poco-stop.conf" "/etc/systemd/system/$runner.d/"
fi
for unit in shutdown-runner forwarder-guest-launcher storage-balloon-agent; do
  install -d -m 0755 "/etc/systemd/system/$unit.service.d"
  install -m 0644 "$here/terminal-agent.service.d/50-poco-retry.conf" "/etc/systemd/system/$unit.service.d/"
done
install -m 0644 "$here/units/poco-clock-epoch.service" "$here/units/poco-clock-epoch.timer" \
  "$here/units/poco-shutdown-sync.service" "$here/units/poco-adb-connect.service" /etc/systemd/system/

conf=/etc/avahi/avahi-daemon.conf
[ -e "$conf.poco-orig" ] || cp -p "$conf" "$conf.poco-orig"
sed -i 's/^use-ipv6=yes$/use-ipv6=no/' "$conf"

systemctl daemon-reload
systemctl enable --now poco-clock-epoch.timer
systemctl enable poco-shutdown-sync.service poco-adb-connect.service
echo "applied; journald, avahi and the Terminal agents take effect at the next guest boot"
