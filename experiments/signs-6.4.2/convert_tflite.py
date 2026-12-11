"""Convert the validated 640 export, with training-only INT8 calibration."""
from pathlib import Path
from onnx2tf import convert
P=Path(__file__).resolve().parent
convert(input_onnx_file_path=str(P/"models/signs-640.onnx"),
        output_folder_path=str(P/"models/tflite-v2"),
        output_integer_quantized_tflite=True,
        custom_input_op_name_np_data_path=[["images",str(P/"models/calibration-v2.npy"),[[[[0.,0.,0.]]]],[[[[1.,1.,1.]]]]]])
