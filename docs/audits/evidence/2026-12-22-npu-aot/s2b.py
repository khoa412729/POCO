# same calibration, but the output layer keeps float activations (INT8 weights, dynamic range) so that XNNPACK can run it on the CPU
import time,os
from litert_torch.generative.export_hf.experimental.npu_export import config_manager as cm, stages
from litert_torch.generative.export_hf.experimental.calib import quant_utils as qu
from litert_quantizer import qtyping
A=os.path.abspath;base=qu.add_main_model_quant_recipe
def patched(q,*a,**k):
    q=base(q,*a,**k);q.add_dynamic_config(regex='.*(lm_head|logits).*',operation_name=qtyping.TFLOperationName.FULLY_CONNECTED,num_bits=8);print('--- lm_head: dynamic INT8, float activations');return q
qu.add_main_model_quant_recipe=patched
cfg=cm.build_pipeline_config(A('hf'),'mediatek','mt6899',prefill_lengths=[128],cache_length=1024,max_calibration_decode_steps=24)
cfg.calibration_eval_task_names=['mixed'];t=time.time()
stages.npu_quantize(cfg,A('q/export/model.litertlm'),A('q2/quant.litertlm'),A('q/calib'));print('QUANT_S',round(time.time()-t),flush=True)
