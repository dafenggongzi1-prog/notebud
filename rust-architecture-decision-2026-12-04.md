# 笔记助理 Rust 架构决策（2026-12-04）

## 结论
先用最简单方案把产品做出来（空间版 TypeScript，语音优先首页+快速分类夯实），核心逻辑抽成纯函数层并冻结接口契约；APK 阶段置换为 Rust 核心 + 薄原生 UI。不现在全 Rust 重写。

## 第一性原理
- 痛点是快速语音分类，瓶颈在语音识别可用性与分类准确，不在计算性能；分类/时间解析/检索排序是毫秒级文本处理，TS 与 Rust 体感无差。
- 轻量主要来自不打包浏览器/模型：空间版零安装；APK 用系统语音识别（不带 Whisper 模型，tiny 也 75MB）才轻。
- 当前构建环境无 Rust 工具链（cargo/rustc 不存在，2026-12-04 实测），空间 artifact 运行时为 TypeScript，硬塞 Rust/WASM 增加体积与故障面，与轻量目标冲突（同 BTC 看板先例）。

## 置换路径（APK 阶段）
- Rust 核心 crate：意图路由（多意图数组）、中文时间解析、否定/取消判定、检索排序、相关笔记、导出序列化；纯函数、无 IO 依赖，同一套验收试句作回归。
- 桥接：UniFFI 生成 Kotlin 绑定，Rust 编 .so 打入 APK；UI 用薄 Kotlin/Compose，语音用 Android 原生 SpeechRecognizer，通知用原生 AlarmManager/Notification。
- 备选 Tauri 2（Rust 核心+系统 WebView，包体小、移动端语音走原生引擎插件），但 WebView 语音/通知仍需原生插件，成熟度低于原生薄 UI 路线，列为备选。
- DeepSeek 调用：Rust reqwest 或 Kotlin 均可，key 只存设备安全存储。

## 现在要守的契约
- 核心逻辑（分类/时间/检索）与 UI/存储/网络分离，输入输出为纯数据结构（多意图数组 [{类别,字段,置信度,理由}]）。
- 验收试句表为跨语言回归集，置换后 15 句全过才算等价。
