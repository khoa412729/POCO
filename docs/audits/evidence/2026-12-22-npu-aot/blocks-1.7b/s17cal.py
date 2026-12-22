import time,os,sys
from litert_torch.generative.export_hf.experimental.npu_export import config_manager as cm, stages
A=os.path.abspath;s=sys.argv[1]
cfg=cm.build_pipeline_config(A('hf17'),'mediatek','mt6899',prefill_lengths=[128],cache_length=4096,max_calibration_decode_steps=8);cfg.calibration_eval_task_names=['mixed'];t=time.time()
stages.npu_calibrate(cfg,A('k17/export/model.litertlm'),A('cal17/'+s),A('cal17/out'+s));print('CALIB_S',round(time.time()-t),flush=True)
