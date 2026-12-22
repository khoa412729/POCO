# sh run.sh <backend> <tag> [model]
node "$POCO_TERMINAL" -T -c "cd /data/local/tmp/poco-npu && logcat -c -b main 2>/dev/null; date +%T; LD_LIBRARY_PATH=v9:lib timeout 170 ./npu_run ${3:-qwen3_a16w8.litertlm} $1 $PWDD/data/local/tmp/poco-npu/lib cache prompts.txt 2>&1; echo RC=\$?; date +%T; ls -la cache"
echo RUN_END
