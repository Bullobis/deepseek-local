# 测试

不依赖 Android SDK 的冒烟测试：把 `web/index.html` 打上补丁后，在 Chromium（Playwright）里用 `addInitScript` 注入一个 mock 的 `window.NativeLM`，再用 mock 的 `fetch` 返回本地 SSE 流，逐项验证页面逻辑。

## 运行

```bash
# 1) 生成已打补丁的页面并准备静态目录
mkdir -p /tmp/patched && python3 web/patch.py web/index.html /tmp/patched/index.html && cp -r web/assets /tmp/patched/
# 2) 起静态服务
(cd /tmp/patched && python3 -m http.server 8831 &)
# 3) 跑冒烟（本机需已装 Node 与 playwright）
BASE_URL=http://127.0.0.1:8831/index.html node tests/smoke_3.27.js
```

- `tests/smoke_3.27.js`：版本号与更新说明、`ttsInit` 异步（loading → dstts 事件 → ready/174 行）、TTS 试听、自动标题开关、语言弹窗标注、知识库添加/引用阈值持久化/片段查看、自定义搜索接口保存、流式回答（KB 命中 / 联网来源渲染 / 来源链接）、三种历史长度下的上下文裁剪（0 条 / 1 条 / 11 条）、导出备份走 `saveText`、导入合并去重、`localStorage` 接近配额时 `STORE.save()` 自动瘦身。
- `tests/make_screenshots_3.27.js`：重新生成 `docs/screenshots/shot_27_*.png`。
- 可用环境变量：`BASE_URL`（页面地址）、`CHROMIUM_PATH`（Chromium 可执行文件，不设则用 Playwright 自带）、`PLAYWRIGHT_PATH`（`require('playwright')` 失败时的备用路径）。

## 静态检查（不需要浏览器）

```bash
python3 tools/static-check.py                          # 3.27 关键改动是否都在
python3 web/patch.py web/index.html /tmp/p.html && python3 tools/check-js.py /tmp/p.html
```
