# DeepSeek(local)

**把 DeepSeek 网页版复刻进一个单文件 HTML，并把 llama.cpp 塞进 Android APK，在手机上离线跑本地 GGUF 大模型。**

- 纯本地推理：llama.cpp 交叉编译成 arm64 原生可执行文件（`llama-server`），随 App 安装，对话不出手机。
- 一个页面就是整个前端：`web/index.html`（约 900 KB，无任何前端框架），所有 UI、状态、逻辑都在单文件里。
- 原生桥接只有三个 Java 文件：`MainActivity.java`（WebView + llama-server 进程管理 + 模型下载/导入 + 语音识别 + HTTP 桥）、`TtsEngine.java`（sherpa-onnx 离线语音合成）、`FileProviderLite.java`。
- 离线中文神经语音：内置 [aishell3](https://huggingface.co/csukuangfj/vits-icefall-zh-aishell3) VITS 模型（30 MB，174 个音色），音色名由 AISHELL-3 官方说话人属性（性别 / 年龄组 / 口音）+ 实测音高生成。
- 设置页每一个开关都是真的：本地模型管理、知识库（内置词向量 / API 嵌入 / 本地 GGUF 嵌入）、API 接入、朗读音色、推理方式、联网搜索……没有占位按钮。

> 本项目是非官方的个人学习作品，与 DeepSeek 官方无关。DeepSeek 名称、鲸鱼图标、FAQ 文案等权利归杭州深度求索人工智能基础技术研究有限公司所有，详见文末[免责声明](#免责声明)。

---

## 截图

| 朗读音色 | 检查更新 | 对话附件 |
| --- | --- | --- |
| ![voice](docs/screenshots/shot_26_voice.png) | ![update](docs/screenshots/shot_26_update.png) | ![attach](docs/screenshots/shot_26_attach.png) |

| 设置主页 | 知识库 | 深度思考 |
| --- | --- | --- |
| ![settings](docs/screenshots/shot_settings.png) | ![kb](docs/screenshots/shot_kb.png) | ![think](docs/screenshots/shot_think.png) |

| 模型管理 | 最大输出 |
| --- | --- |
| ![models](docs/screenshots/shot_models_split.png) | ![max](docs/screenshots/shot_max.png) |

---

## 功能

### 界面
- 空态 / 对话态、顶栏、侧栏历史、两胶囊（深度思考 / 智能搜索）、`＋` 面板（拍照 / 相册 / 文件）、语音输入、设置中心（外观、字体、语言、个性化、推理方式、知识库、API 接入、朗读音色、数据管理、帮助与反馈 46 条官方 FAQ、服务协议、检查更新）。
- 会话管理：置顶（单独「置顶」分组）、重命名（含示例会话持久化）、删除确认、分享（写入分享管理 + 复制 + 系统分享）、对话信息弹窗、历史搜索高亮。
- Markdown 渲染（含代码高亮与复制、KaTeX 公式、表格）、思考块折叠、消息操作行（朗读 / 复制 / 重试 / 赞踩 / 分享 / 本轮额度）。

### 本地推理
- 内置模型市场（从 `hf-mirror.com` / `huggingface.co` 下载，下载完校验 `Content-Length` 与 GGUF 魔数，落盘后校验长度）。
- 下载与加载拆分为独立按钮：`下载` / `加载` / `重新下载` / `删除`，损坏文件标红。
- 模型目录固定在 `getExternalFilesDir("models")`，重启后不会重复下载；`onCreate` 会把旧目录的 `.gguf` 收拢过来，并清理残留的孤儿 `llama-server` 进程。
- 上下文 1024 / 2048 / 4096（默认）/ 8192 可调；最大输出 16–8192（默认 2048），启动时自动保证 `ctx ≥ max + 1024`。
- 支持视觉模型（SmolVLM-500M + mmproj 视觉塔）。
- 推理引擎四档：自动 / 只用原生 / 强制两段式 / 关闭（"两段式"用于给没有原生思考能力的模型补一个「先列计划再作答」的流程）。

| 模型 | 大小 | 说明 |
| --- | --- | --- |
| MiniMind-3 64M | ~65 MB | 推荐，验证链路用 |
| MiniMind-3 64M F16 | ~122 MB | |
| MiniMind-3-MoE 4×64M | ~201 MB | 激活 64M |
| Qwen2.5-0.5B-Instruct | ~469 MB | |
| SmolVLM-500M | ~417 MB + 104 MB | 看图，需视觉塔 |
| Qwen3-0.6B | ~378 MB | 原生深度思考 |
| MiniCPM5-1B Q4/Q8 | ~656 MB / ~1.1 GB | 思考/非思考双模式 |
| bge-small-zh-v1.5 | ~25 MB | 嵌入模型（512 维） |
| nomic-embed-text-v1.5 | ~80 MB | 嵌入模型（768 维） |

### 知识库
- 支持 `.txt / .md / .csv / .json`，本机分片后向量化，检索时取 top-3 注入对话。
- 三种嵌入方式：内置二元组哈希词向量（全程离线）/ API 嵌入 / 本地 GGUF 嵌入（`llama-server --embeddings` 另起独立端口）。
- 文档列表、清空、大小统计。

### API 接入
- 对话接口：Base URL / API Key / 模型（默认 `https://api.deepseek.com` + `deepseek-chat`）。
- 嵌入接口：独立 Base / Key / 模型，可一键测试。
- 请求由原生 `Bridge.postJson` 经系统 HTTP 发出，绕开 WebView 跨域；Key 只存本机 `localStorage`。

### 语音
- 系统音色列表（读取手机 TTS 引擎）+ 试听。
- 本地神经音色 aishell3：174 个说话人，点「初始化」解包 30 MB 模型，点整行选中为朗读音色，点「试听」先听；第一次启动后自动预热。
- 消息朗读按钮二次点击会同时停掉本地语音与系统 TTS；朗读速度 0.5×–2.0× 同时作用于本地与系统。
- 自动朗读默认关闭（与顶栏静音按钮一致，状态持久化）。
- 语音输入：原生 `SpeechRecognizer` → 识别结果直接填入输入框并发送。

### 联网 / 附件
- 智能搜索：开启后提问先经原生 GET 请求 Bing RSS（失败退避后用 DuckDuckGo HTML 兜底），6 秒超时、失败后 60 秒内不重试；结果以 `[1][2]` 编号注入 prompt。
- 附件：`＋ → 文件` 选择文本文件会在输入区显示附件 chip，发送时把文件内容（最长 12000 字）拼进 user 消息；选到 `.gguf` 则导入为模型；选到图片等同相册选图。
- 选图后若当前模型不是视觉模型会提示切换。

### 系统提示词
每次请求实时生成：

```
你是 DeepSeek，由深度求索公司制作。回答使用简体中文，简洁、准确、直接。
当前时间：YYYY-MM-DD 星期X HH:MM（UTC+8，北京时间）。
```

---

## 架构

```
┌─────────────────────────── Android App (app.locallm) ───────────────────────────┐
│                                                                                │
│  WebView (appassets.androidplatform.net/assets/www/index.html)                 │
│    ├─ 单文件前端：UI / 会话 / 知识库 / API / 设置 / TTS 前端桥接               │
│    ├─ window.NativeLM  ← @JavascriptInterface  Bridge（MainActivity 内部类）    │
│    │     status/models/start/startEx/stop/remove/download/pick/pickImage/       │
│    │     capturePhoto/listen/share/copy/postJson/httpGet/appVer/tts*/embed*…    │
│    └─ window.__nativeEvent / window.__dsHttp  ← evaluateJavascript 回调         │
│                                                                                │
│  MainActivity                                                                  │
│    ├─ 进程：assets/bin/llama-server（解包到 filesDir/bin 后 ProcessBuilder 启动）│
│    │     └─ http://127.0.0.1:<port>/v1/chat/completions  (SSE 流式)             │
│    ├─ 进程：llama-server --embeddings（可选，本地嵌入）                          │
│    ├─ TtsEngine：sherpa-onnx OfflineTts(VITS aishell3) + AudioTrack 播放        │
│    └─ SpeechRecognizer / TextToSpeech / 下载器 / 文件导入                        │
│                                                                                │
│  lib/arm64-v8a/：libonnxruntime.so、libsherpa-onnx-{c,cxx,jni}.so               │
└────────────────────────────────────────────────────────────────────────────────┘
```

网页也可以直接用浏览器打开（此时没有 `window.NativeLM`，会自动退回内置演示回答 / wllama WebAssembly 引擎，页面顶部会标「浏览器模式」）。App 里则完全走原生 `llama-server`。

### 目录结构

```
.
├── web/
│   ├── index.html          # 单文件前端（未打补丁的源）
│   └── patch.py            # 把原生桥接、TTS 脚本、音色数据等注入 index.html
├── android/
│   ├── AndroidManifest.xml
│   ├── java/app/locallm/
│   │   ├── MainActivity.java
│   │   ├── TtsEngine.java
│   │   └── FileProviderLite.java
│   └── res/                # 图标与 file_paths
├── tools/build.sh          # 一条命令出签名 APK 的脚本（说明见 docs/BUILD.md）
├── docs/
│   ├── BUILD.md            # 工具链与依赖文件清单、编译步骤
│   └── screenshots/
├── LICENSE
└── README.md
```

---

## 快速开始

1. 到 [Releases](../../releases) 下载最新 `DeepSeek-local-3.26.apk`（arm64-v8a，Android 9+，约 58 MB）。
2. 安装后打开，点右上角 `＋` → 本地模型面板 → 选择模型点「下载」（默认走 hf-mirror）。
3. 下载完点行内「加载」，等状态变成「引擎就绪」就可以对话了。
4. 朗读音色：设置 → 朗读音色 → 「初始化」→ 选一个音色；或直接选系统音色。

要在电脑上先看网页：直接用 Chrome 打开 `web/index.html`（需联网加载 marked / KaTeX / wllama 的 CDN）。

---

## 构建

完整的工具链清单、依赖文件来源、编译命令见 [docs/BUILD.md](docs/BUILD.md)。简述：

```bash
# 1) 编译 sherpa-onnx Java API（一次性，产出 build/jcs）
# 2) 编译 Java → d8 得到 classes.dex
javac --release 8 -nowarn -classpath "sdk/android-34/android.jar:jcs" -d jc android/java/app/locallm/*.java
d8 --release --min-api 28 --lib sdk/android-34/android.jar --output jd $(find jc jcs -name "*.class")

# 3) 打补丁：把 web/index.html + 原生桥接合成 App 页面
cp web/index.html build/proj/assets/www/index.html
python3 web/patch.py build/proj/assets/www/index.html

# 4) aapt2 / zipalign / apksigner 打包签名（tools/build.sh 全套）
./tools/build.sh 46 3.26
```

---

## 版本历史（要点）

| 版本 | 内容 |
| --- | --- |
| 3.26 | 全面排查：朗读按钮可真正停止本地语音；本地朗读遵循语速；修复相册选图请求码冲突；文本文件成为对话附件；置顶 / 重命名 / 对话信息 / 分享 / 退出登录全部可用；联网搜索；版本号动态读取 |
| 3.25 | 默认最大输出 512 → 2048，上限 8192；上下文默认 4096 并保证 `ctx ≥ max + 1024` |
| 3.22–3.24 | 下载与加载拆分为独立按钮；修复补丁脚本写入丢失 |
| 3.20–3.21 | 模型目录固定修复「重启后要重新下载」；GGUF 校验；清理孤儿引擎进程 |
| 3.16–3.19 | aishell3 174 音色按官方属性命名；系统提示词加入身份与当前时间 |
| 3.11–3.15 | TTS 原生库注入 `lib/arm64-v8a` 修复初始化报错；`@JavascriptInterface` 方法移入 Bridge |
| 3.5–3.7 | 文件上传、知识库嵌入模型三档、TTS 接入起步 |

---

## 已知限制

- 仅提供 arm64-v8a 的原生库与 `llama-server`；x86 设备/模拟器只能看到浏览器模式。
- 手机内存决定能跑多大的模型：0.5B 级一般 10 tok/s 上下，1B 级更慢且需要 4 GB 以上可用内存。
- 联网搜索依赖 Bing RSS / DuckDuckGo HTML 的公开页面结构，接口变动可能失效。
- 系统 TTS 音色的名称与数量完全取决于手机装了什么引擎。
- 非视觉模型发图片只会在提示里标注「［图片］」，不会被理解。

---

## 致谢 / 依赖

- [llama.cpp](https://github.com/ggml-org/llama.cpp)（MIT）—— 原生推理引擎
- [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx)（Apache-2.0）—— 离线语音合成
- [vits-icefall-zh-aishell3](https://huggingface.co/csukuangfj/vits-icefall-zh-aishell3) —— 中文 VITS 模型（AISHELL-3 数据集）
- 各 GGUF 模型仓库（见页面内置模型列表，均为其各自许可证）
- [marked](https://github.com/markedjs/marked)、[KaTeX](https://katex.org/)、highlight.js、[wllama](https://github.com/ngxson/wllama)（浏览器模式用 CDN）

---

## 免责声明

- 本项目为个人学习、研究用途的非官方作品，**与 DeepSeek 官方及其关联公司没有任何关系**，也不代表官方立场。
- 复刻界面中所使用的 DeepSeek 名称、鲸鱼图形标识、FAQ 文案等知识产权归杭州深度求索人工智能基础技术研究有限公司所有；如权利方有异议，请联系删除。
- 本地模型由用户自行下载，模型输出内容的准确性与合规性由用户自行判断，项目作者不承担任何责任。
- 请勿将本项目用于商业宣传、冒充官方或任何违法违规用途。

## License

[MIT](LICENSE) © 2026 Bullobis