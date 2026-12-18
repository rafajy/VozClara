# Cuantización dinámica int8 (Gemm/MatMul) para el banco de pruebas (bloque 7). Uso: python quant.py entrada.onnx salida.onnx Gemm,MatMul
import sys
from onnxruntime.quantization import quantize_dynamic, QuantType
src, dst = sys.argv[1], sys.argv[2]
ops = sys.argv[3].split(",") if len(sys.argv) > 3 else None
quantize_dynamic(src, dst, weight_type=QuantType.QInt8, op_types_to_quantize=ops, per_channel=True)
