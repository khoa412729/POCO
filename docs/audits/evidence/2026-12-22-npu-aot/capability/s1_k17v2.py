import time,sys,os
from litert_torch.generative.export_hf.experimental.npu_export import config_manager as cm, stages
cfg=cm.build_pipeline_config(os.path.abspath('hf17'),'mediatek','mt6899',prefill_lengths=[128],cache_length=4096)
cfg.print_summary();t=time.time()
print('OUT',stages.npu_export(cfg,os.path.abspath('k17/export'),use_v2=True,delete_in_memory_params=True),round(time.time()-t),'s')
