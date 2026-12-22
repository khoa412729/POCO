import time,sys,os
from litert_torch.generative.export_hf.experimental.npu_export import config_manager as cm, stages
cfg=cm.build_pipeline_config(os.path.abspath('hf'),'mediatek','mt6899',prefill_lengths=[128],cache_length=1024)
cfg.print_summary();t=time.time()
print('OUT',stages.npu_export(cfg,os.path.abspath('q/export')),round(time.time()-t),'s')
