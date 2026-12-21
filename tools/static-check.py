#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""不依赖 Android SDK 的静态自检：确认 3.27 关键改动都在仓库文件里，防止回退。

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
want("3.27 (47)" in html, "版本号 3.27 (47)")
want("window.NATIVE" not in html.replace("不能用 window.NATIVE 判断", ""), "不再残留 window.NATIVE 误用")
# --- patch.py ---
want("ev.type === 'tts'" in patch and "dstts" in patch, "patch.py 转发 tts 事件为 dstts")
want("ev.type === 'save'" in patch, "patch.py 处理 save 事件")
want("ev.kept" in patch and "正在续传" in patch, "patch.py 处理断点续传/保留进度")
# --- Java ---
want("public void saveText(" in java and "void saveTextFile(" in java, "Bridge.saveText 写文件")
want("setRequestProperty(\"Range\"" in java and "parseCrTotal" in java, "downloadModel 支持 Range 续传")
want("freeBytes(" in java and "StatFs" in java, "下载/导入前剩余空间检查")
want("public String ttsInit()" in java and "ttsIniting" in java and '\\"loading\\"' in java and '"type\\":\\"tts\\"' in java, "ttsInit 异步化")
want("setAllowFileAccess(false)" in java and "setAllowContentAccess(false)" in java, "WebView 关闭本地文件访问")
want("boolean openExternal(" in java, "外部链接交给系统浏览器")
want("static boolean isReady()" in tts and "inited = true" in tts, "TtsEngine.isReady / inited 标志")

bad = 0
for ok, msg in checks:
    print(("ok   " if ok else "FAIL ") + msg)
    if not ok: bad += 1
print("%d checks, %d failed" % (len(checks), bad))
sys.exit(1 if bad else 0)