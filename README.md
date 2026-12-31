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

3.31 新增 / 3.30 已有：适配 MiniCPM-o 5.5（35B-A3B 全模态，llama.cpp 文字+视觉）：

| 模型市场新增 MiniCPM-o 5.5 | 内存低于建议值：弹窗确认（mmap 说明），可取消也可「仍然启动」 |
| --- | --- |
| ![models31](docs/screenshots/shot_31_models.png) | ![ram31](docs/screenshots/shot_31_ram_confirm.png) |

3.29 新增 / 优化：

| 深度搜索（资料节选 + 引用角标） | 搜索中止（发送键变停止键） | 通话 · 思考阶段实时字幕 |
| --- | --- | --- |
| ![search29](docs/screenshots/shot_29_search.png) | ![stop29](docs/screenshots/shot_29_search_stopping.png) | ![cap29](docs/screenshots/shot_29_call_caption.png) |

3.28 新增：复刻原版「深度搜索」样式与「语音通话」：

| 深度搜索（原版样式） | 搜索进行中 | 通话 · 正在聆听 |
| --- | --- | --- |
| ![search28](docs/screenshots/shot_28_search.png) | ![searchlive28](docs/screenshots/shot_28_search_live.png) | ![call28](docs/screenshots/shot_28_call_listen.png) |

| 通话 · 正在回答 | 朗读音色弹层 | 通话 · 已暂停 |
| --- | --- | --- |
| ![callspeak28](docs/screenshots/shot_28_call_speak.png) | ![callsheet28](docs/screenshots/shot_28_call_sheet.png) | ![callpause28](docs/screenshots/shot_28_call_pause.png) |

3.27 新增 / 改动的界面：

| 更新说明 3.27 | 知识库（引用阈值） | 联网搜索来源 |
| --- | --- | --- |
| ![update27](docs/screenshots/shot_27_update.png) | ![kb27](docs/screenshots/shot_27_kb.png) | ![sources27](docs/screenshots/shot_27_sources.png) |

| 知识库片段查看 | API 接入（搜索接口） | 个性化（自动标题开关） |
| --- | --- | --- |
| ![kbview27](docs/screenshots/shot_27_kbview.png) | ![api27](docs/screenshots/shot_27_api.png) | ![personalize27](docs/screenshots/shot_27_personalize.png) |

3.26 及更早：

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
- **断点续传**：下载中的文件保存为 `<文件名>.part`，中断（断网 / 超时 / 切换来源）后不再删除，下次点「下载」带 `Range: bytes=<已下字节>-` 续传（206 追加；服务器忽略 Range 返回 200 时自动从头写；416 时重置 `.part` 重试）。同一来源最多尝试 3 次，再换镜像源继续同一个 `.part`。
- **空间预检**：拿到远端文件大小后先用 `StatFs` 检查剩余空间（要求 ≥ 文件大小 + 48 MB 余量），不够直接提示「存储空间不足：需要 X，剩余 Y」，不会下一半才失败；「从手机导入 GGUF」同样按 `OpenableColumns.SIZE` 预检。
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
| MiniCPM-o 5.5（35B-A3B） | ~21.2 GB + 1.1 GB | 看图（文字 + 视觉），Q4_K_M 主模型 + `vision/` 视觉塔，需约 24 GB 内存；音频输入 / 语音输出 llama.cpp 暂不支持 |
| Qwen3-0.6B | ~378 MB | 原生深度思考 |
| MiniCPM5-1B Q4/Q8 | ~656 MB / ~1.1 GB | 思考/非思考双模式 |
| bge-small-zh-v1.5 | ~25 MB | 嵌入模型（512 维） |
| nomic-embed-text-v1.5 | ~80 MB | 嵌入模型（768 维） |

### 知识库
- 支持 `.txt / .md / .csv / .json`，本机分片后向量化，检索时取 top-3 注入对话（拼在用户消息末尾的「【知识库资料】」段）。
- 三种嵌入方式：内置二元组哈希词向量（全程离线）/ API 嵌入 / 本地 GGUF 嵌入（`llama-server --embeddings` 另起独立端口）。
- **引用阈值可调**：知识库页滑块 0.01–0.60（默认 0.05），低于阈值的片段不引用；状态行实时显示 `文档数 · 片段数（上限 600）· 嵌入方式 · 阈值`。
- **片段查看**：点文档条目弹出该文档的全部入库片段（按入库顺序），可以核对分片是否合理；右上角 × 仍为删除。
- 片段上限 600：超出时截断并同步扣减各文档的片段计数，同时 toast 提示（不会再出现「段数对不上」）。

### 存储与备份
- 会话存 `localStorage`（`dsLocalSessions.v1`，最多 60 条）。单条回答的 html 超过 24 KB 不再落盘（只存纯文本，重开时转义后重新渲染）。
- **配额不足不再静默丢数据**：`STORE.save()` 捕获 `QuotaExceededError` → 先去掉超长 html 重试 → 仍不够则从最旧的会话开始移除直到能存下（至少保留 3 条），并 toast 提示。
- **导出 / 导入备份**：导出内容包含会话（纯文本）、知识库、设置、思考、置顶、标题、分享、统计、资料；原生 `Bridge.saveText` 写到 `下载/DeepSeekLocal/deepseek-local-backup-<时间>.json`（API 29+ 走 MediaStore；API 28 无权限时落到应用专属下载目录）；「从备份文件导入」按会话 id 去重合并、覆盖知识库/设置后自动刷新，兼容 3.26 及以前只含会话数组的旧导出。

### API 接入
- 对话接口：Base URL / API Key / 模型（默认 `https://api.deepseek.com` + `deepseek-chat`）。
- 嵌入接口：独立 Base / Key / 模型，可一键测试。
- **搜索接口（可选）**：填自建 SearXNG 等地址，用 `{q}` 表示关键词；返回 RSS、DuckDuckGo HTML 或 JSON（`results` / `items` / `data` 数组，每项含 `title`、`url`、`content` 或 `link`、`snippet`）都能解析；解析失败自动回退内置 Bing RSS → DuckDuckGo。
- 请求由原生 `Bridge.postJson` 经系统 HTTP 发出，绕开 WebView 跨域；Key 只存本机 `localStorage`。

### 语音
- 系统音色列表（读取手机 TTS 引擎）+ 试听。
- 本地神经音色 aishell3：174 个说话人，点「初始化」解包 30 MB 模型，点整行选中为朗读音色，点「试听」先听；第一次启动后自动预热。
- **`ttsInit` 异步化**：首次初始化在后台线程解包 30 MB 模型并加载 onnx，JS 桥立即返回 `loading`（按钮显示「加载中…」），完成后原生发 `{"type":"tts","diag":…}` 事件（页面转成 `dstts` 事件）再刷新 174 条音色列表；加载中点了某个音色/试听会记下来，就绪后自动用该音色试听。加载完成前点朗读会用系统 TTS 兜底，不会再卡住界面。
- 消息朗读按钮二次点击会同时停掉本地语音与系统 TTS；朗读速度 0.5×–2.0× 同时作用于本地与系统。
- 自动朗读默认关闭（与顶栏静音按钮一致，状态持久化）。
- 语音输入：原生 `SpeechRecognizer` → 识别结果直接填入输入框并发送。

### 深度搜索（3.28，原版搜索样式）
开启「智能搜索」且本地引擎 / API 可用时，回答前先跑一个搜索 Agent（全部提示词都要求模型只输出 JSON，解析失败有兜底）：

1. **模型决定搜索关键词**：`dsQuick()` 非流式调用（本地 `127.0.0.1:<port>/v1/chat/completions`，Qwen3 等思考模型自动带 `chat_template_kwargs.enable_thinking=false`；没本地引擎时走设置里的 API），返回 `{"thought":"…","queries":["…","…"]}`；`queries` 为空数组表示「不需要联网」直接作答；模型没按格式答就把问题本身当关键词。
2. **多路搜索去重**：各关键词并行走 `webSearchItems()`（自定义搜索接口 → Bing RSS → DuckDuckGo HTML），按 URL 去重汇总，得到「搜索到 N 个网页」。
3. **模型选择阅读哪些文章**：把前 14 条结果的「编号 / 标题 / 摘要 / 网址」交给模型，返回 `{"thought":"…","pick":[1,3,5]}`（最多 5 篇；没给出可解析的 JSON 时兜底读前 3 篇）。
4. **抓取正文**：`httpGet` 取 HTML（10 秒超时），`dsExtract()` 去 script/style/nav/footer 等、优先取 `<article>/<main>`、反转义实体、过滤碎片行，每篇最多 2600 字；抓取失败 / 非 HTML 自动跳过并如实说明「改用搜索摘要」。
5. **带编号作答 + 引用角标**：资料以 `[1]…[n]` 编号拼进提问，要求模型在句末标 `[n]`；回答渲染后 `dsApplyCitations()` 用 TreeWalker 只改动正文文本节点（跳过代码块 / 链接），把 `[n]` 变成可点击的 `<sup class="cite">` 角标（点开由系统浏览器打开原文），消息末尾同时给出「本次联网搜索来源」列表。

过程可视化：回答上方用原版思考块样式实时展示——`正在深入搜索… / 正在联网搜索… / 正在阅读网页正文… / 正在整合资料作答…`，结束后变为「已深度搜索（用时 X 秒）」并默认保持展开（不受「思考自动折叠」影响，可手动点标题收起）；块内是「• 思考要点」+「🔍 搜索到 N 个网页 + 站点图标行」+「📄 已浏览 M 个页面 + 站点图标行」。站点图标取 `icons.duckduckgo.com/ip3/<host>.ico`，失败或 2.6 秒未加载则退化为带域名首字母的彩色圆点。
若模型规划调用本身失败（引擎未就绪 / 返回空），自动降级为 3.27 的单查询搜索（`webSearch`）。
浏览器模式 / 演示模式没有可用 LLM 时行为与 3.27 一致。

### 3.30 适配 MiniCPM-o 5.5（35B-A3B 全模态）
面壁智能 2026-12-29 开源 MiniCPM-o 5.5（35B-A3B MoE，Apache-2.0；文本 / 图像 / 音频 / 视频输入 + 文本 / 语音输出；GGUF 仓库 `openbmb/MiniCPM-o-5_5-gguf`）。llama.cpp 于 2026-12-28 合入对它**文字 + 视觉**的支持（prompt 里的 `--mmproj` 视觉塔、`minicpmo5_5` projector 类型，语言塔是 Qwen3.5 MoE 架构 `qwen35moe`），音频输入与 TTS 不在 llama.cpp 中（只在 `llama.cpp-omni`）。

| 改动 | 做法 |
| --- | --- |
| 内置引擎升级 | `proj/assets/bin/llama-server` 用 NDK r27c（arm64-v8a，android-28，静态链接 `BUILD_SHARED_LIBS=OFF`，无 curl / OpenMP）从 llma.cpp master（2026-12-31 拉取，`1.2.0-dev`）重新编译，含 `qwen35moe` 语言架构与 `minicpmo5_5` 视觉 projector；旧版（2026-12-13 源码）不认识该模型，必须换。 |
| 模型市场条目 | 新增 `minicpmo55-q4`：`MiniCPM-o 5.5 · 35B-A3B（看图）`，repo `openbmb/MiniCPM-o-5_5-gguf`，主模型 `MiniCPM-o-5_5-Q4_K_M.gguf`（21.2 GB），视觉塔 `MiniCPM-o-5_5-vision-F16.gguf`（1.1 GB，仓库内位于 `vision/` 子目录），`vision:true`、`apkOnly:true`、`minRam:24`。 |
| 视觉塔子目录下载 | 模型条目用 `mmprojPath:'vision/MiniCPM-o-5_5-vision-F16.gguf'` 指明远程路径，`mmproj` 仍是本机文件名。`MainActivity.downloadModel` 改为「URL 用远程完整路径、落盘一律取 `new File(remotePath).getName()` 的文件名」，避免 `vision/` 子目录在手机上不存在导致保存失败；`lmNativeRefresh / lmNativeStart` 的「视觉塔是否已下载」检查仍按文件名比对。 |
| 启动前内存提示（3.31 改为确认弹窗） | 原生新增 `Bridge.ramMb()`（`ActivityManager.MemoryInfo.totalMem`，失败退回读 `/proc/meminfo`）。3.30 曾对 `minRam`（GB）做硬拦截；3.31 起改为弹窗确认：说明「`llama-server` 默认 mmap 按需换页，权重不必整份驻留内存，但内存装不下大部分专家时会反复读盘、极慢且可能被系统回收」，用户可选「取消」或「仍然启动」；内存 ≥ minRam 时不弹窗直接启动。 |
| 说明文案 | 本地模型面板抬头与副标题同步写明「已含 MiniCPM-o 5.5 文字+视觉支持」「MiniCPM-o 5.5 35B-A3B 需约 24 GB 内存」；非视觉模型的选图提示由「切到 SmolVLM-500M」改为「切到支持看图的模型（SmolVLM-500M / MiniCPM-o 5.5）」。 |
| 未包含 | 音频输入 / 语音输出（llama.cpp 未转换 audio / tts 部分，需另用 `llama.cpp-omni`，本项目未集成）；Q8_0（36.9 GB）/ BF16 分片（两片共 69 GB）受单文件与内存限制未上架；`LCO-*`（llama.cpp-omni 用）未用。 |

### 3.29 深度搜索优化（对应「搜索一下相关，还要优化项目」）
| 优化 | 做法 |
| --- | --- |
| 资料量按上下文预算裁剪 | `dsCorpusChars()`：本地引擎从 `LM.ctx` 倒推 —— 扣掉输出预留（`LM.max`，上限 `ctx*0.6`）、系统提示/作答要求/历史约 900 字后，得到「资料正文」总字数（4K 上下文 + 2048 输出时约 1480 字；API 模式 9000 字）。`perPage = 总预算 / 页数`（240～2600 字），超长正文保留开头 64% + 结尾 30%，中间标 `…（节选）…`，避免 4K 上下文把资料从中间截断或把来源挤掉。 |
| 中文网页不再乱码 | 原生新增 `Bridge.httpGetEx(id,url,headers)`（字节级取回再解码）：BOM → HTTP `Content-Type` 的 charset → 前 4KB 的 `<meta charset>` / `content="…charset=…"` → 严格 UTF-8 校验失败则按 GB18030；`gb2312/gbk` 归一为 `GB18030`，`big5*` 归一为 `Big5`。前端 `httpGet()` 优先调 `httpGetEx`，旧版 App 自动退回 `httpGet`。 |
| 抓不到正文时用阅读代理兜底 | 直连失败 / 非 HTML / 抽出的正文 < 160 字（典型是需要 JS 渲染的 SPA）时，再请求 `https://r.jina.ai/<url>`（带 `X-Return-Format: markdown`，无 key 约 20 次/分钟，14 秒超时），`dsMarkdownText()` 去图片/链接/代码块/标题记号后当作正文，标题取 `Title:` 行或首个 `#` 标题；同一 URL 本次会话内缓存，代理返回 JSON 报错或正文不足 80 字视为失败。 |
| 搜索链路兜底更全 | 自定义搜索接口 → Bing RSS（`www.bing.com` → `cn.bing.com` 镜像）→ **Bing 结果页 HTML**（`li.b_algo h2 a` + `.b_caption p` 摘要）→ DuckDuckGo 简版 HTML。`dsCleanHref()` 还原 Bing `/ck/a?…u=a1<base64url>` 与 DuckDuckGo `/l/?uddg=` 跳转链接，非 http(s) 链接丢弃。 |
| 来源去重与多样性 | `dsNormUrl()` 归一化（去 `www.`、去尾斜杠、去 `utm_* / spm / from / share…` 跟踪参数）后去重；同一站点最多保留 2 条；搜索引擎自身域名（bing/baidu/duckduckgo/google）不算结果。 |
| 模型没按 JSON 答时补问一次 | 规划（`queries`）和挑选（`pick`）两步解析失败时，追加一次「你只输出一个合法 JSON 对象」的小请求（约 200 tokens，0.1 温度，20 秒超时）让模型改写上一轮回答；补问仍失败才走原兜底（问题本身当关键词 / 读前 3 篇）。 |
| 搜索阶段可停止 | 进入 `window.respond` 就置 `state.streaming = true` + 发送键变停止键；点停止会置 `window.__dsStop` 并 `abort()`。深度搜索在每次 `await` 之后检查 `dsStopped()`，命中就返回 `{aborted:true}`：移除预建的过程块消息、复位按钮与状态，不再调用模型（不会再出现「点了停止还在搜、还在答」）。 |
| 调试导出 | `window.__dsDbg` 暴露 `dsCleanHref / dsNormUrl / parseBingHtml / parseDdg / dsCorpusChars / dsFetchPage` 供冒烟测试直接校验。 |

### 3.29 语音通话优化
| 优化 | 做法 |
| --- | --- |
| 返回键 / 返回手势 = 挂断 | 开始通话时 `history.pushState({dsCall:1})`；`popstate` 触发 `endCall(true)`；点挂断按钮则先收尾再 `history.back()` 把刚压入的历史弹掉。 |
| 通话期间屏幕常亮 | 原生 `Bridge.keepScreenOn(boolean)` 加/清 `FLAG_KEEP_SCREEN_ON`；开始通话置 true，挂断置 false。 |
| 思考阶段实时字幕 | 250ms 轮询：状态行显示最新过程文案（例如「正在联网搜索…」「正在阅读网页正文…」，结束的「已深度搜索…」不覆盖状态行）；下方字幕显示 `“问题” + 已生成回答的末尾 120 字`（`streamLocal` 每次渲染写入 `window.__dsLiveText`，去掉 `**` / `#` / 反引号等 markdown 记号）。进入朗读或回到聆听即停表。 |
| 回到语音自动收起文字条 | `callListen()` 里若「文」输入条开着就收起、失焦并复位「文」键高亮。 |
| 开始通话先停旧朗读 | `startCall()` 先 `ttsStop + stopSpeak`，并清空 `__dsLiveText`，避免和消息朗读按钮的旧朗读叠音。 |

### 语音通话（3.28）
- 顶栏电话按钮进入全屏通话页：左上标题（当前对话标题）+「通话中 mm:ss」计时，右上设置图标；中间是发光渐变球 + 状态文案（正在聆听 / 正在思考 / 正在回答 / 已暂停 / 出错），底部麦克风 · 红色挂断 ·「文」三键。
- 循环：`NATIVE.listen()`（系统 `SpeechRecognizer`）→ `final` 文本自动填入输入并 `send()`（同样走深度搜索 / 思考 / 知识库）→ `ds-answer-done` 事件拿到最终回答 → 去掉 Markdown 记号与 `[n]` 角标后朗读（前 900 字）→ 播完自动再次聆听。
- **朗读音色弹层**（右上设置图标）：渐变胶囊预览 + 音色名 + 副标题 + 圆点翻页，4 个预设：`云雀 · 清亮女声`（aishell3 #42）、`松风 · 沉稳男声`（#83）、`初雪 · 温柔少女`（#12）、`系统音色 · 跟随手机朗读引擎`；下方「回答设置 · 智能搜索」开关与底部胶囊同步；「确认」保存到 `dsCallVoice`。
- 本地音色朗读走新的 `Bridge.ttsSpeakAsync(text, sid, speed)`（后台线程合成 + 播放，播完原生发 `ttsplay` 事件）；本地模型尚在加载或合成失败时本次先用系统 TTS 兜底（`OnUtteranceProgressListener` 的 `onDone` 同样发 `ttsplay`），并带按字数估算的兜底计时器，个别机型不回调也能续上聆听。
- 麦克风键：聆听中点击 = 暂停（红色停止监听）；思考 / 回答中点击 = 打断（停朗读、`sendBtn` 中止生成）并立刻重新聆听；暂停后再点继续。
- 「文」键：底部弹出文字输入条，回车 / 发送直接把文字当作这一轮提问（不经过 ASR），再点「文」回到语音。
- 识别错误处理：没听清 / 超时自动重听（最多连续 5 次），「没有麦克风权限 / 本机没有可用的语音识别服务」直接提示并引导用「文」打字；挂断会停掉监听、本地 TTS 与系统 TTS。
- 通话期间 `maybeRead()` 自动朗读被屏蔽，避免与通话朗读重复出声。

### 联网 / 附件
- 智能搜索（3.27 旧路径，3.28 起作为深度搜索的降级路径保留）：开启后提问先经原生 GET 请求（自定义搜索接口 → Bing RSS → DuckDuckGo HTML），6 秒超时、全部失败后 60 秒内不重试；结果以 `[1][2]` 编号注入 prompt，回答结束后在消息下方渲染「本次联网搜索来源」列表（`[1] 标题`，点击由系统浏览器打开）。
- 附件：`＋ → 文件` 选择文本文件会在输入区显示附件 chip，发送时把文件内容（最长 12000 字）拼进 user 消息；选到 `.gguf` 则导入为模型；选到图片等同相册选图。
- 选图后若当前模型不是视觉模型会提示，并且**这张图片不会随消息发送**（避免把 `image_url` 发给没有视觉塔的引擎），切到 SmolVLM-500M / MiniCPM-o 5.5 这类带视觉塔的模型后可正常识图。

### 其它（3.27）
- 流式输出节流：`paint()` 最多每 100 ms 重排一次（原来每个 SSE chunk 都整段 `mdToHtml` + `innerHTML` 重写）。
- 上下文按字符预算裁剪：发送前估算 `ctx - 预留输出 - 系统提示` 还能放多少字（中文按 1 字 ≈ 1 token、混合文本取 0.8 折算），从最新往旧保留；当前提问超长时保留头 65% + 尾 25%，中间标注已截断。替换原来固定 `slice(-14)` 的条数裁剪。
- 自动生成标题改为可在 设置 → 个性化 开关（`dsSettings.autoTitle`，默认开），8 秒 `AbortController` 超时，同一时间只跑一个；仍只在会话未命名时触发。
- 外部链接（回答里的 Markdown 链接、来源条目）由 `shouldOverrideUrlLoading` 交给系统浏览器打开，不再把 WebView 本身导航走（之前点开链接会直接离开 App 界面）。
- WebView 关闭 `setAllowFileAccess(false)` / `setAllowContentAccess(false)`（页面经 `shouldInterceptRequest` 从 assets 读取，不需要本地文件访问）。
- 修复设置页里弹窗被遮挡：`.set` 的 `z-index` 是 90，而确认弹窗 `.askbox` 只有 60、`.toast` 只有 80 —— 以前在设置里点「清空知识库 / 退出登录 / 导入备份」弹出的确认框在真机上看不见，现在分别为 96 / 99。
- 修复 3 处 `window.NATIVE` 误用（NATIVE 是顶层 `const`，不是 `window` 属性）：导出备份、系统音色试听之前一直静默走了浏览器分支，在 App 里无效。
- 语言列表：只有简体中文界面包，其余语言明确标注「界面未支持」，不再假装可切换。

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
│    │     capturePhoto/listen/share/copy/saveText/postJson/httpGet/appVer/     │
│    │     tts*/embed*…                                                           │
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
├── tools/
│   ├── build.sh            # 一条命令出签名 APK 的脚本（说明见 docs/BUILD.md）
│   ├── check-js.py         # 抽出页面里每段 <script> 跑 node --check
│   └── static-check.py     # 3.27 / 3.28 / 3.29 关键改动静态自检（CI 用）
├── tests/
│   ├── smoke_3.29.js       # Playwright 冒烟 + 截图（3.29：上下文字预算、阅读代理、Bing/DDG 跳转、JSON 补问、中止、通话字幕/常亮/返回键）
│   ├── smoke_3.31.js       # Playwright 冒烟 + 截图（3.31：MiniCPM-o 5.5 条目、vision/ 子目录视觉塔下载、内存不足确认弹窗：取消不启动 / 仍然启动带 mmproj 启动 / 大内存不弹窗）
│   ├── smoke_3.28.js       # Playwright 冒烟 + 截图（mock NativeLM/fetch：深度搜索流程、通话状态循环、音色弹层）
│   ├── smoke_3.27.js       # Playwright 冒烟（mock NativeLM，覆盖 3.27 改动）
│   └── make_screenshots_3.27.js
├── .github/workflows/ci.yml
├── docs/
│   ├── BUILD.md            # 工具链与依赖文件清单、编译步骤
│   └── screenshots/
├── LICENSE
└── README.md
```

---

## 快速开始

1. 到 [Releases](../../releases) 下载最新 `DeepSeek-local-3.31.apk`（arm64-v8a，Android 9+，约 59 MB）。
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
./tools/build.sh 51 3.31
```

---

## 版本历史（要点）

| 版本 | 内容 |
| --- | --- |
| 3.31 | 内存检查从硬拦改为「提示 + 确认」：llama-server 默认 mmap（`--load-mode auto` → mmap）按需把权重从存储换入内存，模型文件不必整份常驻 RAM，所以 35B-A3B 在内存较小的设备上并非绝对跑不了；`lmNativeStart()` 在本机内存低于 `minRam` 时弹 `askBox`（说明 mmap 原理与代价：反复读盘极慢、可能被系统回收），取消则不启动，确认后带 `--mmproj` 照常启动；8K/24G 及以上设备不弹窗直接启动。 |
| 3.30 | 适配 MiniCPM-o 5.5（35B-A3B 全模态）：内置 `llama-server` 升级到 2026-12-31 的 llama.cpp master（含 2026-12-28 合入的 `qwen35moe` 语言塔 + `minicpmo5_5` 视觉 projector 支持）；模型市场新增 Q4_K_M（21.2 GB）+ 视觉塔（1.1 GB，仓库 `vision/` 子目录）；`downloadModel` 支持远程子目录路径（URL 带路径、落盘取文件名）；新增原生 `ramMb()` 与模型 `minRam`：内存不足直接拦截不硬加载。仅文字+视觉（llama.cpp 未含音频 / TTS） |
| 3.29 | 深度搜索：资料量按 `LM.ctx` 预算裁剪（`dsCorpusChars`，4K 上下文约 1480 字，保留头尾标 `…（节选）…`）；原生 `httpGetEx` 字节级字符集嗅探（GBK/GB18030/Big5 中文页不再乱码）；`r.jina.ai` 阅读代理兜底（需 JS 渲染 / 直连失败 / 正文过短）；搜索链路新增 Bing 结果页 HTML 解析与 `cn.bing.com` 镜像、Bing `/ck/a` 与 DDG `uddg` 跳转链接还原；URL 归一化去重 + 同站限 2 条；规划 / 挑选 JSON 补问重试；搜索阶段发送键变停止键、可立即中止。通话：返回键挂断、`keepScreenOn` 屏幕常亮、思考阶段实时字幕与搜索进度、回到语音收起文字条、开始通话先停旧朗读。修复：搜索阶段 `state.streaming` 未置位导致发送键仍是「发送」 |
| 3.28 | 原版搜索样式「深度搜索」：模型决定关键词（多条 JSON）→ 多路搜索去重 → 模型挑选要读的网页 → 抓正文 → 带可点击 `[n]` 引用角标的回答与来源列表；过程块实时显示思考要点 +「搜索到 N 个网页」/「已浏览 M 个页面」+ 站点图标行（失败退化为首字母圆点）。新增「语音通话」全屏页：发光球 + 正在聆听 / 思考 / 回答、计时、麦克风暂停/打断、挂断、「文」文字输入、朗读音色弹层（3 个本地 aishell3 预设 + 系统音色、智能搜索开关）；原生新增 `ttsSpeakAsync` 异步朗读与 `ttsplay` 播完事件、系统 TTS `UtteranceProgressListener`、`TtsEngine.isPlaying()` |
| 3.27 | 优化：下载断点续传 + 空间预检；`ttsInit` 异步不卡界面；会话存储配额自动瘦身并提示；流式渲染 100ms 节流；上下文按字符预算裁剪；知识库引用阈值/片段查看/上限计数修正；自定义搜索接口 + 可点击来源；导出完整备份（可写「下载/DeepSeekLocal」）与导入恢复；自动标题开关；外链走系统浏览器；WebView 关本地文件访问；修复设置页内弹窗/toast 被遮挡、3 处 `window.NATIVE` 误用 |
| 3.26 | 全面排查：朗读按钮可真正停止本地语音；本地朗读遵循语速；修复相册选图请求码冲突；文本文件成为对话附件；置顶 / 重命名 / 对话信息 / 分享 / 退出登录全部可用；联网搜索；版本号动态读取 |
| 3.25 | 默认最大输出 512 → 2048，上限 8192；上下文默认 4096 并保证 `ctx ≥ max + 1024` |
| 3.22–3.24 | 下载与加载拆分为独立按钮；修复补丁脚本写入丢失 |
| 3.20–3.21 | 模型目录固定修复「重启后要重新下载」；GGUF 校验；清理孤儿引擎进程 |
| 3.16–3.19 | aishell3 174 音色按官方属性命名；系统提示词加入身份与当前时间 |
| 3.11–3.15 | TTS 原生库注入 `lib/arm64-v8a` 修复初始化报错；`@JavascriptInterface` 方法移入 Bridge |
| 3.5–3.7 | 文件上传、知识库嵌入模型三档、TTS 接入起步 |

---

## 已知限制

- 仅提供 arm64-v8a 的原生库与 `llama-server`；x86 设备/模拟器只能看到浏览器模式（3.27 没有加 x86_64：需要再交叉编译一份 `llama-server` 并打进 4 个 x86_64 的 `.so`，APK 会再大 ~20 MB，且本机没有模拟器可验证，未做）。
- APK 58 MB 里约 32 MB 是内置的 aishell3 模型；没有改成「首次启动按需下载」，因为官方发布的是 `.tar.bz2`，Android 标准库没有 bz2/tar 解包，需要额外引入解压库或自建分发地址，暂未做。
- 手机内存决定能跑多大的模型：0.5B 级一般 10 tok/s 上下，1B 级更慢且需要 4 GB 以上可用内存。
- MiniCPM-o 5.5（35B-A3B）已在模型市场上架并适配文字 + 视觉，但 Q4_K_M 主模型 21.2 GB + 视觉塔 1.1 GB，建议 24 GB 级内存（如大内存平板 / 电脑）才谈得上流畅。引擎默认 mmap，内存小的设备也能点「仍然启动」试跑，但大部分专家权重不在内存时会反复读盘，速度可能慢到几乎不可用，且可能被系统回收——3.31 起不再硬拦，只弹窗说明。llama.cpp 目前不支持它的音频输入与语音输出，App 里的语音仍是系统 `SpeechRecognizer` + 内置 aishell3。
- 联网搜索依赖 Bing RSS / DuckDuckGo HTML 的公开页面结构，接口变动可能失效（可在 设置 → API 接入 里改用自己的搜索接口）。
- 深度搜索的「读取网页正文」优先直连解析静态 HTML；中文编码（GBK / GB18030 / Big5）由原生 `httpGetEx` 嗅探解码，需要 JS 渲染或直连失败的页面自动退回 `r.jina.ai` 阅读代理（公共免费服务，约 20 次/分钟，不可达时再退回搜索摘要作答并如实说明）；PDF 仍不解析。关键词规划 / 挑选文章各多一次非流式模型调用（本地小模型通常 1～3 秒，JSON 解析失败时会补问一次，弱机更久）；4K 上下文的本地模型每篇正文只能节选约 300～500 字，想要更完整的资料请在设置里把上下文调到 8K 或改用 API 模式。
- 通话的语音识别用的是手机系统自带的 `SpeechRecognizer`（多数国产 ROM 有内置识别服务，部分机型需联网）；若机内没有可用识别服务，通话页会提示并引导用「文」输入文字。手机浏览器 / 电脑浏览器没有原生桥接，通话按钮会提示需要安装 App。
- 知识库片段上限 600、会话最多 60 条，受 `localStorage`（约 5 MB）限制，超出会按上文策略裁剪/移除并提示。
- 系统 TTS 音色的名称与数量完全取决于手机装了什么引擎。
- 非视觉模型选图时只提示，不会把图片发给模型；只有 SmolVLM-500M 这类带视觉塔的模型能识图。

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