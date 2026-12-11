# Local converter compatibility patch

The TensorFlow backend of onnx2tf 2.6.9 raised AttributeError in utils/common_functions.py, inside disable_unnecessary_transpose, when a producer was a Constant.

The local conversion environment replaces graph_node_input_1.inputs[0].op and graph_node_input_2.inputs[0].op with getattr(producer, 'op', 'Constant'). This keeps the Transpose optimization conditional on an actual Transpose producer.

This recovery produced TensorFlow-backed TFLite files, but they require FlexSplitV and failed in the standalone LiteRT Interpreter. They remain rejected conversion trials. The validated FP16 artifact comes from make_fp16_weights.py applied to the working direct FP32 artifact.
