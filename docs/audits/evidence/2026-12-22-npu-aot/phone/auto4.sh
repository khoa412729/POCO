D=/data/local/tmp/poco-npu
while ! grep -q BUILD_END npu/build3.log || ! grep -q RERUN_DONE batch_b.log; do sleep 1; done
echo "$(date +%H:%M:%S) note: NPU test 4 (split output layer) start" >> batch_b.log
node "$POCO_TERMINAL" -T -c "cd $D && rm -rf jc && mkdir -p jc; date +%T; LD_LIBRARY_PATH=v9:lib timeout 240 ./npu_jit qwen3_split4.litertlm $D/lib $D/jc qwen3_npu4.litertlm 2>&1; echo JIT_RC=\$?; date +%T; rm -rf jc" > npu/jit4.log 2>&1
sh npu/run.sh npu n5 qwen3_npu4.litertlm > npu/run_n5.log 2>&1
sh npu/run.sh cpu c1 wi4.litertlm > npu/run_c1.log 2>&1
sh npu/run.sh gpu g1 wi4.litertlm > npu/run_g1.log 2>&1
echo "$(date +%H:%M:%S) note: NPU test 4 done" >> batch_b.log
