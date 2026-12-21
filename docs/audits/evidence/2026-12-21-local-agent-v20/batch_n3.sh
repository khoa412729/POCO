#!/system/bin/sh
# Repeated v20 runs. Usage: sh batch_n3.sh <specs file> <task:suffix>...  (skips a pair whose run dir already has summary.json)
# Logs the shell and agent PIDs so an external kill (memory pressure, 22:40 ICT 21 Dec) can be told apart from a run failure.
cd "$(dirname "$0")" || exit 1
SPEC="$1"; shift
echo "$(date +%H:%M:%S) batch_n3 pid=$$ pgid=$(ps -o PGID= -p $$ 2>/dev/null) spec=$SPEC" >> batch_b.log
for p in "$@"; do
  t="${p%%:*}"; s="${p#*:}"; tag="${t}-$s"
  for d in "$tag"-*; do [ -f "$d/summary.json" ] && { echo "$(date +%H:%M:%S) skip $tag (done: $d)" >> batch_b.log; continue 2; }; done
  node agent_run.cjs "$SPEC" --task "$t" --tag "$tag" > "$tag.out" 2>&1 &
  a=$!; echo "$(date +%H:%M:%S) start $tag agent_pid=$a avail_kb=$(grep MemAvailable /proc/meminfo | tr -s ' ' | cut -d' ' -f2)" >> batch_b.log
  wait $a; rc=$?
  echo "$(date +%H:%M:%S) end $tag rc=$rc avail_kb=$(grep MemAvailable /proc/meminfo | tr -s ' ' | cut -d' ' -f2)" >> batch_b.log
done
echo "$(date +%H:%M:%S) BATCH_DONE batch_n3 $SPEC" >> batch_b.log
