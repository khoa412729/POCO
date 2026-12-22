# sh pieces17.sh <piece>...: rebuild each block of layers from public weights, compile it for the NPU by itself, keep only the compiled file
D=/data/local/tmp/poco-npu
for p in "$@"; do echo "== $p $(date +%T)"; node rebuild17.cjs sk17/$p hf17 t17.tflite || exit 1
 node serve.cjs t17.tflite & sleep 1
 node "$POCO_TERMINAL" -T -c "cd $D && mkdir -p p17; sleep 5 | nc 127.0.0.1 47681 > p17/in.tflite; ls -la p17/in.tflite | cut -c24-50; rm -rf jc; mkdir -p jc; LD_LIBRARY_PATH=v9:lib timeout 240 ./npu_piece p17/in.tflite $D/lib $D/jc p17/$p.tflite > p17/$p.log 2>&1; echo RC=\$?; rm -rf jc p17/in.tflite; grep -E 'Partitioned|COMPILE_MS|WROTE|ERROR:? ' p17/$p.log | cut -c1-200; grep MemAvail /proc/meminfo"; done; rm -f t17.tflite; echo PIECES_END $(date +%T)
