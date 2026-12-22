# sh join17.sh: run in the phone tool folder as the shell user
set -e
o=qwen17_npu.litertlm
cp h0.bin $o
tail -c +4849 p17/decode_0.tflite | head -c 202481860 >> $o
head -c 3900 /dev/zero >> $o
tail -c +5009 p17/decode_1.tflite | head -c 202476468 >> $o
head -c 1100 /dev/zero >> $o
tail -c +5009 p17/decode_2.tflite | head -c 202476468 >> $o
head -c 1100 /dev/zero >> $o
tail -c +5025 p17/decode_3.tflite | head -c 202476468 >> $o
head -c 1100 /dev/zero >> $o
tail -c +5025 p17/decode_4.tflite | head -c 202476468 >> $o
head -c 1100 /dev/zero >> $o
tail -c +5025 p17/decode_5.tflite | head -c 202476468 >> $o
head -c 1100 /dev/zero >> $o
tail -c +5041 p17/decode_6.tflite | head -c 202488432 >> $o
head -c 1424 /dev/zero >> $o
tail -c +1665 p17/decode_7.tflite | head -c 312585304 >> $o
head -c 936 /dev/zero >> $o
tail -c +5409 p17/prefill_128_0.tflite | head -c 164577488 >> $o
head -c 3888 /dev/zero >> $o
tail -c +5313 p17/prefill_128_1.tflite | head -c 202472728 >> $o
head -c 744 /dev/zero >> $o
tail -c +5345 p17/prefill_128_2.tflite | head -c 202472728 >> $o
head -c 744 /dev/zero >> $o
tail -c +5377 p17/prefill_128_3.tflite | head -c 202472728 >> $o
head -c 744 /dev/zero >> $o
tail -c +5377 p17/prefill_128_4.tflite | head -c 202472728 >> $o
head -c 744 /dev/zero >> $o
tail -c +4769 p17/prefill_128_5.tflite | head -c 189764120 >> $o
head -c 3560 /dev/zero >> $o
tail -c +5249 p17/prefill_128_6.tflite | head -c 206716924 >> $o
head -c 8196 /dev/zero >> $o
cat embed.tflite tail.bin >> $o
[ $(stat -c %s $o) = 3418115800 ] && echo JOINED 3418115800
