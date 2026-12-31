#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""不依赖 Android SDK 的静态自检：确认 3.27 / 3.28 关键改动都在仓库文件里，防止回退。

用法：python3 tools/static-check.py
"""
import io, os, sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
def read(rel):
    return io.open(os.path.join(ROOT, rel), encoding="utf-8").read()

checks = []
def want(cond, msg):
    checks.append((bool(cond), msg))

html = read("web/index.html")
java = read("android/java/app/locallm/MainActivity.java")
tts  = read("android/java/app/locallm/TtsEngine.java")
patch = read("web/patch.py")

# --- web/index.html ---
want("function lmTrimToBudget" not in html and "lmTrimToBudget" in patch or "lmTrimToBudget" in html, "上下文按字符预算裁剪 lmTrimToBudget 存在")
want("const PAINT_GAP = 100;" in html, "流式渲染节流 PAINT_GAP")
want("ds27-css" in html and ".askbox{z-index:96}" in html and ".toast{z-index:99}" in html, "设置页之上弹窗/toast 层级修复")
want("sbclist" not in html and "srclist__h" in html, "联网搜索来源列表样式")
want("id=\"kbThr\"" in html and "id=\"tgAutoTitle\"" in html and "id=\"apiSearch\"" in html and "data-import" in html, "设置页新增控件（引用阈值/自动标题/搜索URL/导入备份）")
want("typeof NATIVE !== 'undefined' && NATIVE && NATIVE.saveText" in html, "导出走原生 saveText（不再用 window.NATIVE）")
want("界面未支持" in html, "语言列表标注未支持项")
want("3.31 (51)" in html, "版本号 3.31 (51)")
# --- 3.28：深度搜索 Agent + 通话页 ---
want("dsCanLLM" in html and "dsDeepSearch" in html and "dsQuick" in html, "深度搜索 Agent（dsDeepSearch/dsQuick）")
want("dsApplyCitations" in html and "dsTraceRow" in html and "dsTraceSay" in html and "dsTraceFinish" in html, "过程块渲染与 [n] 引用角标")
want("id=\"callBtn\"" in html and "id=\"ds28-call\"" in html and "id=\"callSheet\"" in html, "通话全屏页与朗读音色弹层")
want("window.__dsPreMsg" in html and "ds-answer-done" in html and "dsttsplay" in html, "预建消息 / 回答完成事件 / 朗读完成事件接线")
want("!think.__trace" in html, "深度搜索过程块不被自动折叠")
# --- 3.29：深度搜索 & 通话优化 ---
want("function dsCorpusChars" in html and "…（节选）…" in html, "资料正文按上下文预算裁剪（dsCorpusChars）")
want("r.jina.ai" in html and "dsFetchReader" in html and "dsMarkdownText" in html, "阅读代理 r.jina.ai 兜底")
want("parseBingHtml" in html and "cn.bing.com" in html and "dsCleanHref" in html, "Bing HTML 解析 / cn 镜像 / 跳转链接还原")
want("dsNormUrl" in html and "hostN[hn] || 0) >= 2" in html, "URL 归一化去重 + 同站限 2 条")
want("改写成 JSON" in html and "选最值得精读" in html, "规划 / 挑选 JSON 补问重试")
want("function dsStopped" in html and "已停止搜索" in html and "window.__dsStop = true" in html, "搜索阶段可中止")
want("window.__dsLiveText" in html and "function startCap" in html and "function stopCap" in html, "通话实时字幕 / 搜索进度")
want("window.addEventListener('popstate'" in html and "history.pushState({ dsCall: 1 }" in html, "返回键挂断通话")
want("keepScreenOn" in html and "keepScreenOn" in java, "通话屏幕常亮（keepScreenOn）")
want("NATIVE.httpGetEx" in html and "public void httpGetEx(" in java and "decodeSmart" in java, "httpGetEx 字符集嗅探（GBK/GB18030/Big5）")
want("window.NATIVE" not in html.replace("不能用 window.NATIVE 判断", ""), "不再残留 window.NATIVE 误用")
# --- patch.py ---
want("ev.type === 'tts'" in patch and "dstts" in patch, "patch.py 转发 tts 事件为 dstts")
want("ev.type === 'save'" in patch, "patch.py 处理 save 事件")
want("ev.type === 'ttsplay'" in patch and "dsttsplay" in patch, "patch.py 转发 ttsplay 为 dsttsplay")
want("dsCallOnAsr" in patch, "patch.py 把 asr 事件优先交给通话页")
want("ev.kept" in patch and "正在续传" in patch, "patch.py 处理断点续传/保留进度")
# --- Java ---
want("public void saveText(" in java and "void saveTextFile(" in java, "Bridge.saveText 写文件")
want("setRequestProperty(\"Range\"" in java and "parseCrTotal" in java, "downloadModel 支持 Range 续传")
want("freeBytes(" in java and "StatFs" in java, "下载/导入前剩余空间检查")
want("public String ttsInit()" in java and "ttsIniting" in java and '\\"loading\\"' in java and '"type\\":\\"tts\\"' in java, "ttsInit 异步化")
want("setAllowFileAccess(false)" in java and "setAllowContentAccess(false)" in java, "WebView 关闭本地文件访问")
want("boolean openExternal(" in java, "外部链接交给系统浏览器")
want("static boolean isReady()" in tts and "inited = true" in tts, "TtsEngine.isReady / inited 标志")
want("static boolean isPlaying()" in tts and "playFrames" in tts, "TtsEngine.isPlaying 播放状态检测")
want("public String ttsSpeakAsync(" in java and "ttsGen" in java and '\"ttsplay\"' in java, "ttsSpeakAsync 异步朗读 + ttsplay 事件")
want("OnUtteranceProgressListener" in java, "系统 TTS 播完回调")

# --- 3.30：适配 MiniCPM-o 5.5 ---
want("minicpmo55-q4" in html and "openbmb/MiniCPM-o-5_5-gguf" in html and "MiniCPM-o-5_5-Q4_K_M.gguf" in html, "模型市场 MiniCPM-o 5.5 条目")
want("mmproj:'MiniCPM-o-5_5-vision-F16.gguf'" in html and "mmprojPath:'vision/MiniCPM-o-5_5-vision-F16.gguf'" in html and "minRam:24" in html, "视觉塔子目录路径 + 内存门槛")
want("mmprojPath || m.mmproj" in patch, "patch.py 下载视觉塔使用 mmprojPath")
want("NATIVE.ramMb" in patch and "内存不足" in patch and "minRam" in patch, "patch.py 启动前内存检查")
want("askBox(msg, '仍然启动')" in patch and "仍要尝试启动吗" in patch and "已取消启动" in patch, "3.31 内存不足改为确认弹窗（mmap 说明）")
want("public long ramMb()" in java and "totalMem" in java and "/proc/meminfo" in java, "Bridge.ramMb 总内存读取")
want("new File(remotePath).getName()" in java and "/resolve/main/\" + remote" in java, "downloadModel 支持远程子目录路径")

bad = 0
for ok, msg in checks:
    print(("ok   " if ok else "FAIL ") + msg)
    if not ok: bad += 1
print("%d checks, %d failed" % (len(checks), bad))
sys.exit(1 if bad else 0)