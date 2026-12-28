# 运行库与语音模型

| 组件 | 用途 | 来源 |
| --- | --- | --- |
| sherpa-onnx | 语音唤醒、端点检测和转写。AAR 包含多架构库，APK 仅打包 arm64-v8a | [项目](https://github.com/k2-fsa/sherpa-onnx) · [许可证](licenses/sherpa-onnx.txt) |
| ONNX Runtime | 向量推理。工程使用 Java 类库、JNI 库和独立命名的 libxiaojirtime.so | [项目](https://github.com/microsoft/onnxruntime) · [许可证](licenses/onnxruntime.txt) |
| Zipformer WenetSpeech 3.3M mobile | 检测中文唤醒词 | [KWS 模型](https://github.com/k2-fsa/sherpa-onnx/releases/tag/kws-models) |
| Silero VAD | 检测语音区间 | [模型发布页](https://github.com/k2-fsa/sherpa-onnx/releases/tag/asr-models) |
| SenseVoice INT8 | 中文等语音转文字 | [模型仓库](https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17) |
| BGE-small-zh-v1.5 | 中文向量检索 | [模型仓库](https://huggingface.co/Xenova/bge-small-zh-v1.5) |

模型权重从上游单独下载，请查看各自条款。AndroidX、Kotlin、Compose、协程、Robolectric 等依赖版本列在 Gradle 构建脚本中。以上许可仅适用于对应第三方组件。
