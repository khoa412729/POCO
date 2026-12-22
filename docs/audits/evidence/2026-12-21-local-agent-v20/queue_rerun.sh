#!/system/bin/sh
# Repeat every run of 22 Dec during which the screen was off (Nano stalls or is refused then), whatever its verdict.
# Waits for queue_t34, sets such run dirs aside as screenoff-<dir>, then runs the same task:suffix again. Usage: sh queue_rerun.sh <queue_t34 pid>
cd "$(dirname "$0")" || exit 1
echo "$(date +%H:%M:%S) queue_rerun pid=$$ waits for queue_t34 pid=$1" >> batch_b.log
while kill -0 "$1" 2>/dev/null; do sleep 15; done
node screenoff_list.cjs > screenoff_list.txt || exit 1
echo "$(date +%H:%M:%S) queue_rerun list: $(tr '\n' ' ' < screenoff_list.txt)" >> batch_b.log
B=$(grep '^t0_calc:b' screenoff_list.txt | tr '\n' ' '); C=$(grep '^c[0-9]_' screenoff_list.txt | tr '\n' ' '); T=$(grep '^t[34]_' screenoff_list.txt | tr '\n' ' ')
[ -n "$C" ] && sh queue_c.sh agent_run2.cjs specs_c.cjs "--stuck 6" $C
[ -n "$B" ] && sh queue_c.sh agent_run2.cjs specs_b.cjs "--stuck 0" $B
[ -n "$T" ] && sh queue_c.sh agent_run2.cjs specs.cjs "--stuck 0" $T
echo "$(date +%H:%M:%S) RERUN_DONE" >> batch_b.log
