#!/system/bin/sh
# Unattended queue for v20b and C: batch_n3.sh with a runner argument and extra runner arguments.
# Usage: sh queue_c.sh <runner.cjs> <specs file> "<extra runner args>" <task:suffix>...
# One agent at a time; logs PIDs and available RAM; skips a pair whose run dir already has summary.json.
cd "$(dirname "$0")" || exit 1
RUNNER="$1"; SPEC="$2"; EXTRA="$3"; shift 3
echo "$(date +%H:%M:%S) queue_c pid=$$ pgid=$(ps -o PGID= -p $$ 2>/dev/null) runner=$RUNNER spec=$SPEC extra=$EXTRA" >> batch_b.log
for p in "$@"; do
  t="${p%%:*}"; s="${p#*:}"; tag="${t}-$s"
  for d in "$tag"-*; do [ -f "$d/summary.json" ] && { echo "$(date +%H:%M:%S) skip $tag (done: $d)" >> batch_b.log; continue 2; }; done
  node "$RUNNER" "$SPEC" --task "$t" --tag "$tag" $EXTRA > "$tag.out" 2>&1 &
  a=$!; echo "$(date +%H:%M:%S) start $tag agent_pid=$a avail_kb=$(grep MemAvailable /proc/meminfo | tr -s ' ' | cut -d' ' -f2)" >> batch_b.log
  wait $a; rc=$?
  echo "$(date +%H:%M:%S) end $tag rc=$rc avail_kb=$(grep MemAvailable /proc/meminfo | tr -s ' ' | cut -d' ' -f2)" >> batch_b.log
done
echo "$(date +%H:%M:%S) BATCH_DONE queue_c $SPEC" >> batch_b.log
