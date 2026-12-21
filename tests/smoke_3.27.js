// 3.27 冒烟测试：mock window.NativeLM，验证本轮全部改动（异步 ttsInit / 导出保存 / 续传事件 / 知识库阈值与片段查看 / 自定义搜索与来源 / 配额瘦身 / 上下文裁剪 / 节流 / 语言与自动标题）
// 用法：
//   1) 先准备一份已打补丁的页面：python3 web/patch.py web/index.html /tmp/patched.html
//   2) 在 /tmp/patched.html 所在目录起静态服务：python3 -m http.server 8831
//   3) BASE_URL=http://127.0.0.1:8831/index.html node tests/smoke_3.27.js
// playwright 解析顺序：node_modules → 环境变量 PLAYWRIGHT_PATH → 常见全局路径
let chromium;
try{ ({ chromium } = require('playwright')); }
catch(e){ ({ chromium } = require(process.env.PLAYWRIGHT_PATH || '/opt/vm/preinstall/npm-global/lib/node_modules/playwright')); }
const BASE = process.env.BASE_URL || 'http://127.0.0.1:8831/index.html';
const LAUNCH = Object.assign({ args: ['--no-sandbox'] }, process.env.CHROMIUM_PATH ? { executablePath: process.env.CHROMIUM_PATH } : {});
(async () => {
  const b = await chromium.launch(LAUNCH);
  const p = await b.newPage({ viewport: { width: 390, height: 844 }, deviceScaleFactor: 2 });
  const errs = [];
  p.on('pageerror', e => errs.push('pageerror:' + e.message));
  p.on('console', m => { if (m.type() === 'error') errs.push('console:' + m.text()); });

  await p.addInitScript(() => {
    window.__calls = [];
    window.__reqBodies = [];
    window.__httpGet = [];
    const jsonHits = JSON.stringify({ results: [
      { title: '导数定义 - 百科', content: '导数是函数的变化率', url: 'https://example.com/a' },
      { title: '求导公式表', content: '常见导数公式', url: 'https://example.com/b' }
    ] });
    window.NativeLM = {
      status: () => '{"ready":false}', log: () => '', ttsVoices: () => '[]', models: () => '[]', appVer: () => '3.27 (47)',
      askPermissions: () => {}, copy: () => {},
      httpGet: (id, url) => { window.__calls.push('httpGet:' + url.slice(0, 40)); window.__httpGet.push(url); setTimeout(() => window.__dsHttp(id, 200, jsonHits), 5); },
      postJson: () => {},
      saveText: (name, text) => { window.__calls.push('saveText:' + name + ':' + text.length); window.__saved = { name, text }; },
      share: (t) => window.__calls.push('share:' + t.length),
      ttsInit: () => { window.__calls.push('ttsInit'); return JSON.stringify(window.__ttsReady ? { state: 'ready', rate: 8000 } : { state: 'loading', step: 'start', msg: '模型在后台加载…', speakers: 174 }); },
      ttsSpeak: (t, v, r) => { window.__calls.push('ttsSpeak:' + v + ':' + r); return JSON.stringify({ state: 'ready', msg: 'ok' }); },
      ttsStop: () => window.__calls.push('ttsStop'),
      speak: () => window.__calls.push('speak'), speakWith: () => window.__calls.push('speakWith'), stopSpeak: () => window.__calls.push('stopSpeak')
    };
    const of = window.fetch;
    window.fetch = async (url, opt) => {
      if (String(url).indexOf('127.0.0.1') >= 0) {
        window.__reqBodies.push(JSON.parse(opt.body));
        const enc = new TextEncoder();
        const parts = ['导数是', '函数的变化率。', '常用公式见[1]。'];
        const body = new ReadableStream({ start(c) { parts.forEach(t => c.enqueue(enc.encode('data: {"choices":[{"delta":{"content":' + JSON.stringify(t) + '}}]}\n\n'))); c.enqueue(enc.encode('data: [DONE]\n\n')); c.close(); } });
        return new Response(body, { status: 200, headers: { 'Content-Type': 'text/event-stream' } });
      }
      return of(url, opt);
    };
  });

  const R = {};
  await p.goto(BASE);
  await p.waitForTimeout(3200); // 等启动自动加载等 setTimeout 走完

  // ---- 1. 版本号与设置页新增项 ----
  await p.evaluate(() => window.openSettings()); await p.waitForTimeout(200);
  R.ver = await p.evaluate(() => [document.getElementById('valVer').textContent, document.getElementById('updVer').textContent]);
  R.updText = await p.evaluate(() => document.querySelector('[data-page="update"] .set__hint').textContent.slice(0, 40));

  // ---- 2. 异步 ttsInit：loading → dstts 事件 → ready + 174 行 + 待试听自动播放 ----
  await p.evaluate(() => document.querySelector('[data-go="voice"]').click()); await p.waitForTimeout(300);
  await p.evaluate(() => { window.__calls = []; document.getElementById('ttsLocalInit').click(); });
  const st1 = await p.evaluate(() => ({ state: document.getElementById('ttsLocalState').textContent, btn: document.getElementById('ttsLocalInit').textContent, dis: document.getElementById('ttsLocalInit').disabled }));
  await p.evaluate(() => { window.__ttsReady = true; window.__nativeEvent({ type: 'tts', diag: JSON.stringify({ state: 'ready', step: 'ok', msg: '已就绪', rate: 22050, speakers: 174 }) }); });
  await p.waitForTimeout(300);
  const st2 = await p.evaluate(() => ({ state: document.getElementById('ttsLocalState').textContent, btn: document.getElementById('ttsLocalInit').textContent, dis: document.getElementById('ttsLocalInit').disabled, rows: document.querySelectorAll('#ttsLocalList [data-spk]').length }));
  // 未就绪时点「试听」：应只 kickInit + 记下待试听，等 dstts ready 后自动 ttsSpeak
  await p.reload(); await p.waitForTimeout(3300);
  await p.evaluate(() => { window.__calls = []; window.__ttsReady = false; window.openSettings(); }); await p.waitForTimeout(150);
  await p.evaluate(() => document.querySelector('[data-go="voice"]').click()); await p.waitForTimeout(250);
  // 列表只在 ready 后才渲染；直接模拟「已渲染列表但 ready=false」不可行，改为从已就绪状态重载后，验证 ready 恢复路径：
  await p.evaluate(() => { window.__ttsReady = true; document.getElementById('ttsLocalInit').click(); }); await p.waitForTimeout(200);
  await p.evaluate(() => { document.querySelector('[data-ttsplay="3"]').click(); }); await p.waitForTimeout(150);
  R.ttsPlay = await p.evaluate(() => window.__calls.filter(x => x.indexOf('ttsSpeak') === 0));
  R.ttsLoading = st1; R.ttsReady = st2;

  // 未就绪时点音色：应 kickInit + 记录待试听，而不是阻塞调 ttsSpeak
  await p.reload(); await p.waitForTimeout(3200);
  await p.evaluate(() => window.openSettings()); await p.waitForTimeout(150);
  await p.evaluate(() => document.querySelector('[data-go="voice"]').click()); await p.waitForTimeout(250);
  // 先让列表出现（只有 ready 后 list 才渲染；这里手动走一遍 ready 再重置 ready 不现实，改为直接验证 pendingSpeak 逻辑：未就绪点初始化按钮 → loading）

  // ---- 3. 自动标题开关 ----
  await p.evaluate(() => window.openSettings()); await p.waitForTimeout(150);
  await p.evaluate(() => document.querySelector('[data-go="personalize"]').click()); await p.waitForTimeout(150);
  R.autoTitleRow = await p.evaluate(() => !!document.getElementById('tgAutoTitle'));
  await p.evaluate(() => document.getElementById('tgAutoTitle').click()); await p.waitForTimeout(80);
  R.autoTitleOff = await p.evaluate(() => JSON.parse(localStorage.getItem('dsSettings') || '{}').autoTitle);
  await p.evaluate(() => document.getElementById('tgAutoTitle').click()); await p.waitForTimeout(80);

  // ---- 4. 语言弹窗：其余语言标注未支持 ----
  await p.evaluate(() => { document.querySelector('[data-modal="lang"]').click(); }); await p.waitForTimeout(150);
  R.langItems = await p.evaluate(() => Array.from(document.querySelectorAll('#modalList .setmodal__opt')).map(x => x.textContent));
  await p.evaluate(() => document.getElementById('setModal').querySelector('[data-modal-close]')?.click());

  // ---- 5. 知识库：添加文件（内置词向量）→ 阈值滑块 → 片段查看 ----
  await p.evaluate(() => { window.openSettings(); }); await p.waitForTimeout(150);
  await p.evaluate(() => document.querySelector('[data-go="kb"]').click()); await p.waitForTimeout(200);
  const kbText = '导数（Derivative）是微积分中的重要基础概念。当函数 y=f(x) 的自变量 x 在一点 x0 上产生一个增量 Δx 时，函数输出值的增量 Δy 与自变量增量 Δx 的比值在 Δx 趋于 0 时的极限如果存在，即为在 x0 处的导数。\n\n求导公式： (x^n)\' = n x^(n-1)； (sin x)\' = cos x； (e^x)\' = e^x。\n\n导数可以用来判断函数的单调性与极值。';
  await p.setInputFiles('#kbFile', { name: '微积分笔记.md', mimeType: 'text/markdown', buffer: Buffer.from(kbText) });
  await p.waitForTimeout(500);
  R.kbStat = await p.evaluate(() => document.getElementById('kbStat').textContent);
  await p.evaluate(() => { const t = document.getElementById('kbThr'); t.value = 20; t.dispatchEvent(new Event('input', { bubbles: true })); });
  await p.waitForTimeout(450);
  R.kbThrSaved = await p.evaluate(() => JSON.parse(localStorage.getItem('dsKb')).thr);
  await p.evaluate(() => { document.querySelector('[data-kbview]').click(); }); await p.waitForTimeout(200);
  R.kbView = await p.evaluate(() => { const w = document.querySelector('.kbview'); return w ? { n: w.querySelectorAll('.kbview__it').length, head: w.querySelector('.askbox__msg').textContent.slice(0, 30) } : null; });
  await p.evaluate(() => { const w = document.querySelector('.kbview'); w && w.remove(); });
  // 阈值拉回 0.05 以便后面检索能命中
  await p.evaluate(() => { const t = document.getElementById('kbThr'); t.value = 5; t.dispatchEvent(new Event('input', { bubbles: true })); }); await p.waitForTimeout(400);

  // ---- 6. API 搜索接口输入框：保存自定义 URL ----
  await p.evaluate(() => document.querySelector('[data-go="api"]').click()); await p.waitForTimeout(200);
  R.apiSearchInput = await p.evaluate(() => !!document.getElementById('apiSearch'));
  await p.evaluate(() => { document.getElementById('apiSearch').value = 'https://searx.example/search?format=json&q={q}'; document.getElementById('apiSave').click(); }); await p.waitForTimeout(150);
  R.apiSaved = await p.evaluate(() => JSON.parse(localStorage.getItem('dsApi') || '{}').searchUrl);
  await p.evaluate(() => window.oSettingsClose && window.oSettingsClose());
  await p.reload(); await p.waitForTimeout(3300);

  // ---- 7. 本地流式回答：自定义搜索 → 来源渲染；KB 命中；上下文裁剪；节流渲染 ----
  await p.evaluate(() => { LM.ready = true; LM.enabled = true; LM.nativePort = 18765; LM.modelName = 'test.gguf'; });
  // 第一轮（新对话）：自定义搜索 → 来源；知识库命中；默认 4096 上下文
  await p.fill('#input', '什么是导数？请结合我的笔记回答');
  const t0 = Date.now();
  await p.click('#sendBtn');
  await p.waitForSelector('.actions .act[data-act="speak"]', { timeout: 15000 });
  await p.waitForTimeout(300);
  R.turnMs = Date.now() - t0;
  const __sum = () => {
    const list = window.__reqBodies.filter(x => x.stream);
    const r = list[list.length - 1];
    if (!r) return null;
    const chars = r.messages.reduce((a, m) => a + (typeof m.content === 'string' ? m.content.length : 0), 0);
    const lastC = String(r.messages[r.messages.length - 1].content);
    return { n: r.messages.length, chars, ctx: LM.ctx, max: r.max_tokens, askChars: lastC.length, userHasKb: lastC.indexOf('【知识库资料】') >= 0, userHasWeb: lastC.indexOf('【联网搜索结果】') >= 0, histChars: r.messages.slice(1, -1).reduce((a, m) => a + String(m.content).length, 0), histN: r.messages.length - 2 };
  };
  R.req1 = await p.evaluate(__sum);
  // 第二轮（同一对话）：注入 12 条 × 1606 字的超长历史 → 应只保留预算内的（约 1 条），而不是全塞进去
  await p.evaluate(() => { LM.history = []; for (let i = 0; i < 12; i++) LM.history.push({ role: i % 2 ? 'assistant' : 'user', content: ('第' + i + '轮问题：' + '很长内容'.repeat(400)) }); });
  const nBefore = await p.evaluate(() => window.__reqBodies.filter(x => x.stream).length);
  await p.fill('#input', '请继续分析');
  await p.click('#sendBtn');
  await p.waitForFunction(n => window.__reqBodies.filter(x => x.stream).length > n, nBefore, { timeout: 15000 });
  await p.waitForTimeout(500);
  R.req2 = await p.evaluate(__sum);
  // 第三轮：普通长度历史（12 × 172 字）→ 应全部保留（约 1720 字 + 当前问题 ≤ 预算）
  await p.evaluate(() => { LM.history = []; for (let i = 0; i < 12; i++) LM.history.push({ role: i % 2 ? 'assistant' : 'user', content: '第' + i + '轮：' + '这是一段普通长度的问题与回答'.repeat(12) }); });
  const nBefore2 = await p.evaluate(() => window.__reqBodies.filter(x => x.stream).length);
  await p.fill('#input', '再总结一下');
  await p.click('#sendBtn');
  await p.waitForFunction(n => window.__reqBodies.filter(x => x.stream).length > n, nBefore2, { timeout: 15000 });
  await p.waitForTimeout(500);
  R.req3 = await p.evaluate(__sum);
  R.getUrl = await p.evaluate(() => window.__httpGet[window.__httpGet.length - 1] || '');
  R.srcList = await p.evaluate(() => { const s = document.querySelector('.srclist'); return s ? Array.from(s.querySelectorAll('a')).map(a => [a.textContent.trim().slice(0, 18), a.getAttribute('href')]) : null; });
  R.answer = await p.evaluate(() => document.querySelector('.answer').innerText.trim().slice(0, 50));

  // ---- 8. 导出备份：走 NATIVE.saveText，内容含 sessions / kb / settings ----
  await p.evaluate(() => window.openSettings()); await p.waitForTimeout(200);
  await p.evaluate(() => document.querySelector('[data-go="data"]').click()); await p.waitForTimeout(200);
  await p.evaluate(() => document.querySelector('[data-export]').click()); await p.waitForTimeout(250);
  R.saved = await p.evaluate(() => { if (!window.__saved) return null; const j = JSON.parse(window.__saved.text); return { name: window.__saved.name, keys: Object.keys(j), sessions: j.sessions.length, kbDocs: j.kb ? j.kb.docs.length : 0, settings: !!j.settings, hasHtml: j.sessions.some(s => (s.msgs || []).some(m => m.html)) }; });
  R.saveToast = await p.evaluate(() => Array.from(document.querySelectorAll('.toast')).map(x => x.textContent).join('|').slice(-120));

  // ---- 9. 导入备份：合并去重并写入 localStorage ----
  await p.evaluate(() => {
    const bk = { app: 'DeepSeek(local)', schema: 2, sessions: [{ id: 'imp1', ts: 1700000000000, title: '导入的对话', titled: true, msgs: [{ role: 'user', text: '导入的问题' }, { role: 'assistant', text: '导入的回答' }] }], settings: { fs: 2, autoTitle: true } };
    const dt = new DataTransfer(); dt.items.add(new File([JSON.stringify(bk)], 'backup.json', { type: 'application/json' }));
    const inp = document.getElementById('importFile'); inp.files = dt.files; inp.dispatchEvent(new Event('change', { bubbles: true }));
  });
  await p.waitForTimeout(250);
  R.importDialog = await p.evaluate(() => { const m = document.querySelector('.askbox .askbox__msg'); return m ? m.textContent.slice(0, 30) : null; });
  await p.evaluate(() => document.querySelector('.askbox [data-yes]')?.click());
  await p.waitForTimeout(300);
  R.imported = await p.evaluate(() => JSON.parse(localStorage.getItem('dsLocalSessions.v1') || '[]').some(s => s.id === 'imp1'));
  await p.waitForTimeout(1200); // 等导入后的 reload
  await p.waitForTimeout(2500);

  // ---- 10. STORE 配额压力：localStorage 快满时 save 不抛错并能自动瘦身 ----
  R.quota = await p.evaluate(() => {
    try{
      const out = {};
      // 填满：逐步塞 4KB 块直到接近配额
      let filler = 'x'.repeat(512 * 1024);
      for (let i = 0; i < 12; i++) { try { localStorage.setItem('__fill' + i, filler); } catch (e) { break; } }
      const big = '长回答'.repeat(30000); // ~270KB 的 html
      const sess = STORE.create('配额测试');
      for (let k = 0; k < 6; k++) sess.msgs.push({ role: 'assistant', html: '<p>' + big + '</p>', text: big.slice(0, 2000) });
      const r = STORE.save();
      out.ret = r;
      out.stored = (JSON.parse(localStorage.getItem(STORE.KEY) || '[]')[0] || {}).msgs ? (JSON.parse(localStorage.getItem(STORE.KEY))[0].msgs[0].html || '').length : -1;
      out.nSess = JSON.parse(localStorage.getItem(STORE.KEY) || '[]').length;
      try { for (let i = 0; i < 12; i++) localStorage.removeItem('__fill' + i); } catch (e) {}
      // 清理测试会话
      STORE.all = STORE.all.filter(s => s.title !== '配额测试'); STORE.save();
      return out;
    } catch (e) { return { err: e.message }; }
  });

  console.log(JSON.stringify(R, null, 1));
  console.log('ERRS', JSON.stringify(errs));
  await b.close();
})();