#!/bin/bash
# all.sh <folder with e4b.litertlm and e2b.litertlm> <out>: three rounds of the six tasks, then the value question, for each model
L=$(for i in 0 1 2; do for t in t1_settings t0_calc t2_files t3b_browser t4_multiapp; do printf 'whole:%s:%s,' $t $i; done; printf 'steps:t4_multiapp:%s,' $i; done); L=${L%,}
cd "$(dirname "$0")"; mkdir -p "$1/../cache"; for m in e4b e2b; do node run.cjs "$1/$m.litertlm" $m 4 "$2" "$L"; node probe.cjs "$1/$m.litertlm" $m 4 "$2" 2; done
