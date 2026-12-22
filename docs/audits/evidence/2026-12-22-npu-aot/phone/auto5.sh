D=/data/local/tmp/poco-npu
for x in npu:qwen3_npu4.litertlm cpu:wi4.litertlm gpu:wi4.litertlm; do b=${x%%:*}; m=${x#*:}; for rep in 1 4; do echo "== $b rep=$rep $(date +%T)"; node "$POCO_TERMINAL" -T -c "cd $D && export LD_LIBRARY_PATH=v9:lib; time timeout 100 ./npu_run $m $b $D/lib cache long.txt $rep > l_$b$rep.log 2>&1; grep -E '^(INIT|RUN|OUT|DONE|FAIL)' l_$b$rep.log"; done; done
echo LONG_END
