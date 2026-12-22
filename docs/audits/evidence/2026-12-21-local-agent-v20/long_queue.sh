#!/system/bin/sh
# Long unattended queue after the baseline n=3 (23:2x ICT 21 Dec). memory_c.json must already exist (built and checked by hand).
# 1. Runner check: one t1 run on agent_run2 (stuck stop off) to compare harness time with the baseline t1 runs.
# 2. v20b: tap by visible text, t0 x3, stuck stop off so it stays comparable with the baseline.
# 3. C: 3 tasks x 4 memory conditions x 3 repeats, condition order rotated per task and repeat; stuck stop after 6 identical call+result.
cd "$(dirname "$0")" || exit 1
[ -f memory_c.json ] || { echo "$(date +%H:%M:%S) long_queue: memory_c.json missing" >> batch_b.log; exit 1; }
sh queue_c.sh agent_run2.cjs specs.cjs "--stuck 0" t1_settings:x1
sh queue_c.sh agent_run2.cjs specs_b.cjs "--stuck 0" t0_calc:b1 t0_calc:b2 t0_calc:b3
sh queue_c.sh agent_run2.cjs specs_c.cjs "--stuck 6" \
  c0_calc_mul__none:r1 c0_calc_mul__generic:r1 c0_calc_mul__textual:r1 c0_calc_mul__structured:r1 \
  c1_settings_patch__generic:r1 c1_settings_patch__textual:r1 c1_settings_patch__structured:r1 c1_settings_patch__none:r1 \
  c2_files_ext__textual:r1 c2_files_ext__structured:r1 c2_files_ext__none:r1 c2_files_ext__generic:r1 \
  c0_calc_mul__generic:r2 c0_calc_mul__textual:r2 c0_calc_mul__structured:r2 c0_calc_mul__none:r2 \
  c1_settings_patch__textual:r2 c1_settings_patch__structured:r2 c1_settings_patch__none:r2 c1_settings_patch__generic:r2 \
  c2_files_ext__structured:r2 c2_files_ext__none:r2 c2_files_ext__generic:r2 c2_files_ext__textual:r2 \
  c0_calc_mul__textual:r3 c0_calc_mul__structured:r3 c0_calc_mul__none:r3 c0_calc_mul__generic:r3 \
  c1_settings_patch__structured:r3 c1_settings_patch__none:r3 c1_settings_patch__generic:r3 c1_settings_patch__textual:r3 \
  c2_files_ext__none:r3 c2_files_ext__generic:r3 c2_files_ext__textual:r3 c2_files_ext__structured:r3
echo "$(date +%H:%M:%S) LONG_QUEUE_DONE" >> batch_b.log
