date +%T; cd npu
node get.cjs https://raw.githubusercontent.com/khoa412729/POCO/cdc6e61ad07925e5c41ab4c4eff1b27c3a61fbe9/docs/audits/evidence/2026-12-22-npu-aot/skeleton-split4/main.map.json skel3/main.map.json d044c5fd40ebf66507fe7fcc47a3e50653ae59732d3eef66bb271cf3263ee243
node get.cjs https://raw.githubusercontent.com/khoa412729/POCO/cdc6e61ad07925e5c41ab4c4eff1b27c3a61fbe9/docs/audits/evidence/2026-12-22-npu-aot/skeleton-split4/main.skel.br skel3/main.skel.br 44161bdbfaa8446500d49508fcc419fa5544472d3effd34fb9221a7f37609629
node get.cjs https://raw.githubusercontent.com/khoa412729/POCO/cdc6e61ad07925e5c41ab4c4eff1b27c3a61fbe9/docs/audits/evidence/2026-12-22-npu-aot/skeleton-split4/derive.cjs skel3/derive.cjs 3f935afe962990bbefc10e6ae0a6c270c7b09fb7bceef7a36e74ed1da1f304c7
node get.cjs https://raw.githubusercontent.com/khoa412729/POCO/cdc6e61ad07925e5c41ab4c4eff1b27c3a61fbe9/docs/audits/evidence/2026-12-22-npu-aot/skeleton-split4/rebuild.cjs skel3/rebuild.cjs a56f87411d19ad1d80b3c7a2a78e279e9073a7abead167e95a27a3682dafddde
node get.cjs https://huggingface.co/litert-community/Qwen3-0.6B/resolve/8d42ab5f1db14cad987fac57aeb17d070f9e180d/Qwen3-0.6B_dynamic_wi4b32_afp32.litertlm wi4.litertlm bf1aba9ce8d963124407353c6aa4cbf72eba78db21ae133de983eac672ce83e0
SHA=9940129c0c287b1eb7da01c7e7f07123b966cce5f02e56021afe094eabe51eb6 node skel3/derive.cjs skel 609764096 dv3
node skel3/rebuild.cjs skel3/main model.safetensors t3/main.tflite && node skel/rebuild.cjs skel/embed model.safetensors t3/embed.tflite && node skel/assemble.cjs dv3 t3 qwen3_split4.litertlm
node serve.cjs qwen3_split4.litertlm wi4.litertlm & sleep 1.5
node "$POCO_TERMINAL" -T -c "cd /data/local/tmp/poco-npu && { sleep 12 | nc 127.0.0.1 47671 > qwen3_split4.litertlm & sleep 12 | nc 127.0.0.1 47672 > wi4.litertlm & wait; }; sha256sum qwen3_split4.litertlm wi4.litertlm"
date +%T; echo BUILD_END
