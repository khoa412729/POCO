date +%T; cd npu
node get.cjs https://raw.githubusercontent.com/khoa412729/POCO/805c5b8a1486432b8053f3adaa3029fa72497082/docs/audits/evidence/2026-12-22-npu-aot/skeleton-longcal/main.map.json skel4/main.map.json d4e37c9d5b8c74f75e1c406eed899c32a3a5d40479d31ec2f0fd02eaf96b9ce4
node get.cjs https://raw.githubusercontent.com/khoa412729/POCO/805c5b8a1486432b8053f3adaa3029fa72497082/docs/audits/evidence/2026-12-22-npu-aot/skeleton-longcal/main.skel.br skel4/main.skel.br d9d3c392df4ce4e750582129c02c901bd14fefb469da101e8aac77aa87b95908
node get.cjs https://raw.githubusercontent.com/khoa412729/POCO/805c5b8a1486432b8053f3adaa3029fa72497082/docs/audits/evidence/2026-12-22-npu-aot/skeleton-longcal/derive.cjs skel4/derive.cjs c538672fbf2685b6329f6281ebdfd07cf9a3d9c988101e51fb68bcb824395dbc
node get.cjs https://raw.githubusercontent.com/khoa412729/POCO/805c5b8a1486432b8053f3adaa3029fa72497082/docs/audits/evidence/2026-12-22-npu-aot/skeleton-longcal/aux.br skel4/aux.br c1692a7d15a5d3cbfe161c89becc97a3e2159bb5416f1b283e572256340e1b5c
SHA=0ae10373364d0c7fc6939c55236a9b3a4bdb559cb0368536fe67989460a924ef node skel4/derive.cjs skel 609764096 dv4 skel4/aux.br 20064
node skel3/rebuild.cjs skel4/main model.safetensors t3/main4.tflite; mkdir -p t4; ln -sf ../t3/main4.tflite t4/main.tflite; ln -sf ../t3/embed.tflite t4/embed.tflite; node skel/assemble.cjs dv4 t4 qwen3_long4.litertlm
node serve.cjs qwen3_long4.litertlm & sleep 1.5
D=/data/local/tmp/poco-npu
node "$POCO_TERMINAL" -T -c "cd $D && sleep 12 | nc 127.0.0.1 47681 > qwen3_long4.litertlm; sha256sum qwen3_long4.litertlm; rm -rf jc; mkdir -p jc; LD_LIBRARY_PATH=v9:lib timeout 240 ./npu_jit qwen3_long4.litertlm $D/lib $D/jc qwen3_npu5.litertlm > jit5.log 2>&1; echo JIT_RC=\$?; rm -rf jc; grep -E 'Partitioned|COMPILE_MS|PACKED' jit5.log"
date +%T
node "$POCO_TERMINAL" -T -c "cd $D && export LD_LIBRARY_PATH=v9:lib; time timeout 100 ./npu_run qwen3_npu5.litertlm npu $D/lib cache long.txt 3 > l5.log 2>&1; grep -E '^(INIT|MEM|RUN|OUT|DONE|FAIL|ERROR)' l5.log; timeout 100 ./npu_run qwen3_npu5.litertlm npu $D/lib cache prompts.txt > p5.log 2>&1; grep -E '^(INIT|RUN|OUT|DONE|FAIL|ERROR)' p5.log"
date +%T; echo BUILD_END
