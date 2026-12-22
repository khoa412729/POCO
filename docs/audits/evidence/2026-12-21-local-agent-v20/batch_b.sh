#!/system/bin/sh
# Sequential v20 runs on unseen tasks (one research display at a time). Usage: sh batch_b.sh <suffix> <task>...
cd "$(dirname "$0")" || exit 1
S="$1"; shift
for t in "$@"; do
  echo "$(date +%H:%M:%S) start $t" >> batch_b.log
  node agent_run.cjs specs.cjs --task "$t" --tag "${t}-$S" > "${t}-$S.out" 2>&1
  echo "$(date +%H:%M:%S) end $t rc=$?" >> batch_b.log
done
echo "$(date +%H:%M:%S) BATCH_DONE $S" >> batch_b.log
