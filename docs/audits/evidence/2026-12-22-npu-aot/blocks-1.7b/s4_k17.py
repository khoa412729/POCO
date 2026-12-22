import time,os
from litert_torch.generative.export_hf.experimental.npu_export import config_manager as cm, stages
A=os.path.abspath
cfg=cm.build_pipeline_config(A('hf17'),'mediatek','mt6899',prefill_lengths=[128],cache_length=4096,max_calibration_decode_steps=24);cfg.calibration_eval_task_names=['mixed'];t=time.time()
stages.npu_quantize(cfg,A('k17/export/model.litertlm'),A('k17/quant.litertlm'),A('k17/calib'));print('QUANT_S',round(time.time()-t),flush=True)
