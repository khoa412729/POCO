#!/bin/bash
# ap.sh <model> <soc> <out> [v8|v9] ; prints partition stats and errors
cd $WORK/run; V=${4:-v8}; X=""; [ $V = v9 ] && X="--mediatek_sdk_version_type=version9"
L=$WORK/v/lib/python3.12/site-packages/ai_edge_litert_sdk_mediatek/data/v8_0_10/host/lib; [ $V = v9 ] && L=$WORK/v/lib/python3.12/site-packages/ai_edge_litert_sdk_mediatek/data/v9_0_3/host/lib
LD_LIBRARY_PATH=$L:/usr/lib/x86_64-linux-gnu timeout ${T:-100} $WORK/v/lib/python3.12/site-packages/ai_edge_litert/tools/apply_plugin_main --cmd=apply --model=$1 --o=$3 --soc_manufacturer=MediaTek --soc_model=$2 --libs=$WORK/v/lib/python3.12/site-packages/ai_edge_litert_sdk_mediatek/vendors/mediatek/compiler $X > $3.log 2>&1; rc=$?
echo "$(basename $1) $2 $V rc=$rc out=$(stat -c %s $3 2>/dev/null)"; grep -E "Partitioned|ERROR|rror:" $3.log | sort | uniq -c | sort -rn | head -8 | cut -c1-260
