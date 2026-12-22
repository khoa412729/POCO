# run every missing shard, one at a time, after the running ones have ended
while pgrep -f "bin/python s4cal.py" >/dev/null; do sleep 2; done
for s in 0 1 2; do grep -aq CALIB_S cal4/log$s.txt || { rm -rf cal4/out$s; t/bin/python s4cal.py $s > cal4/log$s.txt 2>&1; }; done
grep -a CALIB_S cal4/log*.txt; ls cal4/out*
