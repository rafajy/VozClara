# Variantes cuantizadas de DPDFNet para el banco de pruebas (bloque 7). Uso: python nbits.py entrada.onnx salida.onnx 8 [nivel]
import onnx, sys, numpy as np
from onnx import numpy_helper, helper
src, dst, bits = sys.argv[1], sys.argv[2], int(sys.argv[3])
m = onnx.load(src); g = m.graph
inits = {i.name: i for i in g.initializer}
consts = {}
for n in g.node:
    if n.op_type == "Constant": consts[n.output[0]] = n
def arr(name):
    if name in inits: return numpy_helper.to_array(inits[name])
    if name in consts: return numpy_helper.to_array(consts[name].attribute[0].t)
    return None
# Gemm(A, B^T, C) con A 2D -> MatMul(A, B') + Add(C)
nuevos = []
cambiados = 0
for n in list(g.node):
    if n.op_type == "Gemm":
        at = {a.name: helper.get_attribute_value(a) for a in n.attribute}
        W = arr(n.input[1])
        if W is None or at.get("transA", 0) or at.get("alpha", 1.0) != 1.0 or at.get("beta", 1.0) != 1.0:
            nuevos.append(n); continue
        if at.get("transB", 0): W = W.T
        wname = n.input[1] + "_mm"
        g.initializer.append(numpy_helper.from_array(np.ascontiguousarray(W.astype(np.float32)), wname))
        mid = n.output[0] + "_mm"
        nuevos.append(helper.make_node("MatMul", [n.input[0], wname], [mid if len(n.input) > 2 else n.output[0]], name=n.name + "_mm"))
        if len(n.input) > 2 and n.input[2]:
            nuevos.append(helper.make_node("Add", [mid, n.input[2]], [n.output[0]], name=n.name + "_add"))
        cambiados += 1
    else:
        nuevos.append(n)
del g.node[:]; g.node.extend(nuevos)
print("Gemm convertidos:", cambiados)
tmp = dst + ".mm.onnx"; onnx.save(m, tmp)
from onnxruntime.quantization.matmul_nbits_quantizer import MatMulNBitsQuantizer, DefaultWeightOnlyQuantConfig
cfg = DefaultWeightOnlyQuantConfig(block_size=32, is_symmetric=True, accuracy_level=int(sys.argv[4]) if len(sys.argv)>4 else 0, bits=bits)
q = MatMulNBitsQuantizer(onnx.load(tmp), algo_config=cfg)
q.process(); q.model.save_model_to_file(dst, use_external_data_format=False)
