#!/system/bin/sh
# t3 (browser) and t4 (multi-app) x3, interleaved, approved by the owner on 22 Dec 2026 after batch A reached Chrome's Password Manager
# and Xiaomi's Feedback form. Same tasks and tools as batch A; agent_run2 with the stuck stop off, comparable with the t0-t2 baseline.
# Waits for the long queue so that only one agent runs at a time. Usage: sh queue_t34.sh <long_queue pid>
cd "$(dirname "$0")" || exit 1
echo "$(date +%H:%M:%S) queue_t34 pid=$$ waits for long_queue pid=$1" >> batch_b.log
while kill -0 "$1" 2>/dev/null; do sleep 15; done
grep -q LONG_QUEUE_DONE batch_b.log || { echo "$(date +%H:%M:%S) queue_t34: long queue ended without LONG_QUEUE_DONE, not started" >> batch_b.log; exit 1; }
sh queue_c.sh agent_run2.cjs specs.cjs "--stuck 0" t3_browser:r1 t4_multiapp:r1 t3_browser:r2 t4_multiapp:r2 t3_browser:r3 t4_multiapp:r3
echo "$(date +%H:%M:%S) T34_DONE" >> batch_b.log
