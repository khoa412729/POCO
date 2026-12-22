# waits for the running agent, compiles for the NPU, runs the prompts, then resumes the queue
while kill -0 $1 2>/dev/null; do sleep 0.5; done
echo "$(date +%H:%M:%S) note: NPU compile and run start" >> batch_b.log
node "$POCO_TERMINAL" -T -c "cd /data/local/tmp/poco-npu && grep MemAvail /proc/meminfo; rm -rf jc && mkdir jc; date +%T; LD_LIBRARY_PATH=v9:lib timeout 240 ./npu_jit qwen3_a16w8.litertlm /data/local/tmp/poco-npu/lib /data/local/tmp/poco-npu/jc qwen3_npu.litertlm 2>&1; echo JIT_RC=\$?; date +%T; ls -la . ; ls -laR jc; grep MemAvail /proc/meminfo" > npu/jit2.log 2>&1
if grep -q ^PACKED npu/jit2.log; then sh npu/run.sh npu n2 qwen3_npu.litertlm > npu/run_n3.log 2>&1; fi
kill -CONT $2; echo "$(date +%H:%M:%S) note: NPU test done, queue_c resumed" >> batch_b.log
