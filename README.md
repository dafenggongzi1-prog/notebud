# 笔记助理 NoteBud

原生 Java 安卓应用：说一句话或打一句话，自动判断是笔记、任务、提醒、研究还是查知识，并自动安排闹钟与手机日历。中英文双语界面，离线语音识别，不依赖系统语音引擎。

## 功能

- **一句话自动分拣**：笔记 / 任务 / 提醒 / 研究 / 查知识五类；复合句自动拆分（如「研究签证，周五提醒我看结果」拆研究 + 提醒）；否定句不误建；模糊句进待确认。
- **判断方式可选**：Jev（jevmodel.org / TypeSafe 官方端点）、Coarena、DeepSeek、本地规则；无 key 或调用失败自动回落本地规则，结果卡明示来源与置信度。低置信进待确认，不硬判。
- **时间识别**：中英时间表达抽取（明天 / 下周一 / 下午3点 / 2小时后 / 明天之前 / tomorrow 3pm / by Friday 等），区分事件时间、截止时间与提醒时间；推断时刻明确标注，识别不到明示未识别。
- **自动安排**：提醒自动排精确闹钟（全屏响铃 + 震动，锁屏可见，可稍后提醒）；带时间的任务自动写入手机日历，改期/删除/完成同步更新。
- **离线语音**：内置 X-ASR-zh-en int8 模型（sherpa-onnx + Silero VAD），中英混说带标点，VAD 分段逐段上屏；全屏任意位置长按录音、松开结束；长按桌面图标直达录音。
- **列表与操作**：主屏按性质分列表（全部/最近/笔记/任务/提醒/研究），左滑标记/详情/删除，笔记置顶，删除可撤销；今日页、知识库带出处问答、详情编辑与改类。
- **自测台**：设置页内置 Jev / Coarena / 本地规则 28 题专项对比与时间识别 28 题专项，无 key 明示未测。
- **隐私**：所有 API key 由用户在设置页自填，AndroidKeyStore 加密存手机本地，不硬编码、不进日志；笔记存本地 SQLite。

## 构建

需要 JDK 21 与 Android SDK。语音模型与 sherpa-onnx AAR 体积较大，未随源码入库，构建前需自行放入：

- `app/libs/sherpa-onnx-2.0.3.aar`（sherpa-onnx 官方发布）
- `app/src/main/assets/asr/` 下的 X-ASR-zh-en int8 模型文件：`encoder.onnx`、`decoder.onnx`、`joiner.onnx`、`bpe.model`、`tokens.txt`，及 `silero_vad.onnx`

然后：

```sh
gradle assembleDebug
```

签名 keystore 未入库（`.gitignore` 已排除），自行生成 debug keystore 即可。

## 结构

- `app/src/main/java/com/sophia/noteassistant/` — 全部源码（路由、时间抽取、安排策略、离线 ASR、闹钟、日历同步、Jev/Coarena/DeepSeek 客户端等，核心逻辑为纯 Java 可单测）
- `test/` — 纯逻辑单元测试（Router / Time / JevPolicy / HoldGesture / SwipeGesture / Bench / Coarena）
- `ACCEPTANCE-TEST-SET.md` — 验收试句表
- `comparative-test-and-plan-2026-12-04.md` — 对标商业软件的功能测试与修改方案
- `rust-architecture-decision-2026-12-04.md` — Rust 核心置换架构决策记录
