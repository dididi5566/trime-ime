# 语音输入

引擎：sherpa-onnx v1.12.28（Apache-2.0）+ SenseVoiceSmall int8 模型（FunASR 模型许可），完全离线。

选型依据：
- 中文：AISHELL-1 CER 约 1.7%（第三方汇总），优于 Whisper Small（约 2.1%）且体积一半；Vosk 中文小模型 CER 17% 以上，不可用。
- 中英混说：CS-Dialogue 中英混说基准零样本混合错误率 6.71%，为参测模型最低（Whisper Large-V2 15.29%）。
- 自带标点与数字规整，中英混说输出英文原样；另加专有名词纠正（GitHub、TikTok 等）。

体积：引擎库约 25MB 随包；模型首次使用时从 sherpa-onnx 官方发布（k2-fsa/sherpa-onnx asr-models，压缩包约 163MB）下载，带 gh-proxy/ghproxy 镜像兜底，压缩包与解包后的 model.int8.onnx/tokens.txt 均做 SHA-256 校验，之后离线。

用法：长按空格（麦克风）触发，首次需麦克风权限与模型下载；说完点「完成」，文字直接上屏。
