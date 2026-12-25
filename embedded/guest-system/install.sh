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
  "$here/units/poco-shutdown-sync.service" "$here/units/poco-adb-connect.service" \
  "$here/units/poco-claude-remote.service" "$here/units/poco-codex-remote.service" \
  "$here/units/poco-jobs.service" "$here/units/poco-console-cursor.service" /etc/systemd/system/
install -m 0755 "$here/job/poco-job" /usr/local/bin/

conf=/etc/avahi/avahi-daemon.conf
[ -e "$conf.poco-orig" ] || cp -p "$conf" "$conf.poco-orig"
sed -i 's/^use-ipv6=yes$/use-ipv6=no/' "$conf"

# ttyd's page without the line that makes Terminal stop the VM on a dropped connection.
# Never restart ttyd here: a restart drops Terminal's connection, which is what this avoids.
ttyd_unit=$(systemctl show -p FragmentPath --value ttyd.service 2>/dev/null || true)
ttyd_dropin=/etc/systemd/system/ttyd.service.d/50-poco-reconnect.conf
install -d -m 0755 /usr/local/lib/poco
install -m 0755 "$here/ttyd/poco-ttyd" /usr/local/lib/poco/
if [ -n "$ttyd_unit" ] && python3 "$here/../ttyd_index.py" --binary /usr/local/bin/ttyd --unit "$ttyd_unit" \
    --out /var/lib/poco/ttyd --wrapper /usr/local/lib/poco/poco-ttyd --dropin "$ttyd_dropin"; then
  :
else
  rm -f "$ttyd_dropin"
  echo "ttyd keeps Debian's own page"
fi

systemctl daemon-reload
systemctl enable --now poco-clock-epoch.timer poco-console-cursor.service
systemctl enable poco-shutdown-sync.service poco-adb-connect.service poco-jobs.service
install -d -m 0755 /usr/local/lib/poco
install -m 0755 "$here/claude-remote/poco-claude-remote" "$here/codex-remote/poco-codex-remote" /usr/local/lib/poco/
systemctl enable --now poco-claude-remote.service poco-codex-remote.service
echo "applied; journald, avahi, ttyd and the Terminal agents take effect at the next guest boot"
