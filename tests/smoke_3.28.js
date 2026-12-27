// 3.28 冒烟测试 + 截图：深度搜索（原版搜索样式：关键词→搜索→选读→[n] 角标）+ 通话全屏页 / 朗读音色弹层
// 用法：
//   1) python3 web/patch.py web/index.html /tmp/patched28/index.html
//   2) 在 /tmp/patched28 起静态服务：python3 -m http.server 8832
//   3) CHROMIUM_PATH=/usr/local/bin/chromium BASE_URL=http://127.0.0.1:8832/index.html node tests/smoke_3.28.js
// 截图输出到 docs/screenshots/shot_28_*.png
let chromium;
try{ ({ chromium } = require('playwright')); }
catch(e){ ({ chromium } = require(process.env.PLAYWRIGHT_PATH || '/opt/vm/preinstall/npm-global/lib/node_modules/playwright')); }
const BASE = process.env.BASE_URL || 'http://127.0.0.1:8832/index.html';
const LAUNCH = Object.assign({ args: ['--no-sandbox'] }, process.env.CHROMIUM_PATH ? { executablePath: process.env.CHROMIUM_PATH } : {});
const sleep = ms => new Promise(r => setTimeout(r, ms));
(async () => {
  const b = await chromium.launch(LAUNCH);
  const p = await b.newPage({ viewport: { width: 390, height: 844 }, deviceScaleFactor: 2 });
  const errs = [];
  p.on('pageerror', e => errs.push('pageerror:' + e.message));
  p.on('console', m => { if (m.type() === 'error' && !/Failed to load resource/.test(m.text())) errs.push('console:' + m.text()); });

  await p.addInitScript(() => {
    window.__calls = [];
    window.__qseq = 0;
    window.__ttsReady = true;
    window.NativeLM = {
      status: () => '{"ready":true,"port":18765,"model":"test.gguf","ctx":2048}',
      models: () => '[{"file":"test.gguf","size":1000000,"valid":true}]',
      log: () => '', ttsVoices: () => '[]', appVer: () => '3.28 (48)', askPermissions: () => {}, copy: () => {},
      httpGet: (id, url) => {
        if (url.indexOf('bing.com') >= 0) {
          const m = url.match(/[?&]q=([^&]+)/);
          const q = decodeURIComponent(m ? m[1] : 'q');
          const k = (window.__qseq++ % 3);
          let items = '';
          for (let i = 0; i < 3; i++) {
            items += '<item><title>关于「' + q + '」的资料' + (i + 1) + '</title><link>https://d' + k + '-' + i + '.example.com/p' + i + '</link><description>' + q + ' 的摘要：介绍相关原理、应用场景与对比。</description></item>';
          }
          setTimeout(() => window.__dsHttp(id, 200, '<?xml version="1.0"?><rss version="2.0"><channel>' + items + '</channel></rss>'), 360);
        } else if (url.indexOf('icons.duckduckgo.com') >= 0) {
          setTimeout(() => window.__dsHttp(id, 404, ''), 30);
        } else if (url.indexOf('example.com') >= 0) {
          const body = '<html><head><title>文章 ' + url.split('/').pop() + '</title></head><body><nav>首页 登录 注册</nav><article><h1>搜索量化详解</h1><p>搜索量化（Quantized Search）是指在向量检索（如 RAG、语义检索）中，对海量的文档嵌入向量进行压缩，以降低内存占用并加速检索。</p><p>主流路线包括标量量化（Scalar Quantization）：把 FP32 映射为 Int8，通常能实现 4 倍压缩，检索质量 nDCG@10 仅下降约 1%～2%；以及乘积量化（Product Quantization，PQ）：把高维向量切分为多个低维子空间分别编码。</p><p>Int4、Int2 则用于更极致的压缩场景。混合精度、缩放因子等参数需要在精度与体积之间权衡。</p></article><footer>版权所有</footer></body></html>';
          setTimeout(() => window.__dsHttp(id, 200, body), 220);
        } else {
          setTimeout(() => window.__dsHttp(id, 404, ''), 30);
        }
      },
      listen: () => { window.__calls.push('listen'); },
      stopListen: () => { window.__calls.push('stopListen'); },
      ttsInit: () => { window.__calls.push('ttsInit'); return JSON.stringify(window.__ttsReady ? { state: 'ready', rate: 8000, speakers: 174 } : { state: 'loading', step: 'start', msg: '模型在后台加载…', speakers: 174 }); },
      ttsSpeak: (t, v, r) => { window.__calls.push('ttsSpeak:' + v); return JSON.stringify({ state: 'ready', msg: 'ok' }); },
      ttsSpeakAsync: (t, v, r) => { window.__calls.push('ttsSpeakAsync:' + v + ':' + (t || '').slice(0, 24)); setTimeout(() => window.__nativeEvent({ type: 'ttsplay', state: 'done', src: 'local' }), 1400); return JSON.stringify({ state: 'ready', msg: 'ok' }); },
      ttsStop: () => window.__calls.push('ttsStop'),
      speak: () => window.__calls.push('speak'), speakWith: (t) => { window.__calls.push('speakWith:' + (t || '').slice(0, 20)); setTimeout(() => window.__nativeEvent({ type: 'ttsplay', state: 'done', src: 'sys' }), 1200); }, stopSpeak: () => window.__calls.push('stopSpeak')
    };
    const of = window.fetch;
    const ANSWER = '搜索量化通常指在向量检索中对嵌入向量做量化，以节省内存并加速检索[1]。\n\n主流路线有两条：\n\n- **标量量化（Scalar Quantization）**：把 FP32 映射为 Int8，通常能实现 4 倍压缩，检索质量仅下降约 1%～2%[1][2]。\n- **乘积量化（Product Quantization, PQ）**：把高维向量切分为多个低维子空间分别编码[2][3]。';
    window.fetch = async (url, opt) => {
      if (String(url).indexOf('127.0.0.1') >= 0) {
        const body = JSON.parse(opt.body || '{}');
        const sys = (body.messages && body.messages[0] && body.messages[0].content) || '';
        if (!body.stream) {
          let content = '';
          if (sys.indexOf('联网搜索助手') >= 0) content = JSON.stringify({ thought: '用户想了解「搜索量化」这个概念。我需要从概念定义、主流技术路线、不同量化方法的对比等几个角度搜索。', queries: ['搜索量化 向量检索 含义', '标量量化 乘积量化 区别', 'RAG 向量量化 压缩'] });
          else if (sys.indexOf('网页阅读助手') >= 0) content = JSON.stringify({ thought: '搜索结果里有多篇讲向量量化的文章。我打算打开前 3 篇精读，重点看标量量化和乘积量化的原理与对比。', pick: [1, 2, 3] });
          return new Response(JSON.stringify({ choices: [{ message: { content } }] }), { status: 200, headers: { 'Content-Type': 'application/json' } });
        }
        window.__calls.push('stream');
        const enc = new TextEncoder();
        const parts = ANSWER.match(/[\s\S]{1,14}/g);
        const stream = new ReadableStream({ async start(c) {
          for (const t of parts) { c.enqueue(enc.encode('data: {"choices":[{"delta":{"content":' + JSON.stringify(t) + '}}]}\n\n')); await new Promise(r => setTimeout(r, 12)); }
          c.enqueue(enc.encode('data: [DONE]\n\n')); c.close();
        } });
        return new Response(stream, { status: 200, headers: { 'Content-Type': 'text/event-stream' } });
      }
      return of(url, opt);
    };
  });

  const R = {};
  await p.goto(BASE); await sleep(3200);

  // ================= 1. 深度搜索（原版搜索样式） =================
  await p.evaluate(() => { state.search = true; LM.ready = true; LM.enabled = true; LM.nativePort = 18765; LM.modelName = 'test.gguf'; LM.ctx = 2048; });
  await p.fill('#input', '搜索量化是什么？');
  await p.click('#sendBtn');
  await sleep(260);
  await p.screenshot({ path: '../docs/screenshots/shot_28_search_live.png' });   // 搜索过程中的样子（还在搜）
  R.live = await p.evaluate(() => { const th = document.querySelector('.msg--ai .think'); return th ? { label: th.querySelector('.think__label').textContent, steps: th.querySelectorAll('.tstep').length, rows: th.querySelectorAll('.srow').length } : null; });
  console.log('LIVE', JSON.stringify(R.live));
  await p.waitForSelector('.msg--ai sup.cite', { timeout: 15000 });
  await sleep(3400);
  await p.screenshot({ path: '../docs/screenshots/shot_28_search.png' });
  R.search = await p.evaluate(() => {
    const msg = document.querySelector('.msg--ai:last-of-type') || document.querySelectorAll('.msg--ai')[document.querySelectorAll('.msg--ai').length - 1];
    const th = msg.querySelector('.think');
    return {
      traceOn: th.classList.contains('trace-on'),
      label: th.querySelector('.think__label').textContent,
      steps: Array.from(th.querySelectorAll('.tstep')).map(x => x.textContent.slice(0, 30)),
      rows: Array.from(th.querySelectorAll('.srow')).map(x => ({ k: x.getAttribute('data-kind'), t: x.querySelector('.srow__t').textContent, favs: x.querySelectorAll('.fav').length, fb: x.querySelectorAll('.fav--l').length })),
      cites: Array.from(msg.querySelectorAll('sup.cite a')).map(a => ({ n: a.textContent, u: a.getAttribute('href') })),
      favHtml: Array.from(msg.querySelectorAll('.srow .fav')).slice(0, 3).map(x => x.className + ':' + x.textContent.slice(0, 3)),
      srcs: msg.querySelectorAll('.srclist__i').length,
      open: th.classList.contains('open')
    };
  });
  console.log('SEARCH', JSON.stringify(R.search));

  // ================= 2. 通话功能 =================
  await p.click('#callBtn'); await sleep(700);
  await p.screenshot({ path: '../docs/screenshots/shot_28_call_listen.png' });
  R.call1 = await p.evaluate(() => ({ show: document.getElementById('call').classList.contains('show'), st: document.getElementById('callStateTxt').textContent, timer: document.getElementById('callTimer').textContent, orb: document.getElementById('callOrb').getAttribute('data-state'), calls: window.__calls.filter(x => x === 'listen') }));
  // 模拟：开始说话 → 部分结果 → 结束 → 最终结果
  await p.evaluate(() => { window.__nativeEvent({ type: 'asr', state: 'start' }); });
  await p.evaluate(() => { window.__nativeEvent({ type: 'asr', state: 'partial', text: '什么是标量量化' }); });
  await sleep(200);
  await p.evaluate(() => { window.__nativeEvent({ type: 'asr', state: 'end' }); });
  await p.screenshot({ path: '../docs/screenshots/shot_28_call_think.png' });
  R.callThink = await p.evaluate(() => document.getElementById('callStateTxt').textContent);
  await p.evaluate(() => { window.__nativeEvent({ type: 'asr', state: 'final', text: '什么是标量量化？' }); });
  await sleep(500);
  R.callSpeakSt = await p.evaluate(() => ({ st: document.getElementById('callStateTxt').textContent, calls: window.__calls.filter(x => x.indexOf('ttsSpeakAsync') === 0).length }));
  await p.screenshot({ path: '../docs/screenshots/shot_28_call_speak.png' });
  await sleep(2100);   // 等 ttsplay done → 自动回到聆听
  R.callLoop = await p.evaluate(() => ({ st: document.getElementById('callStateTxt').textContent, listens: window.__calls.filter(x => x === 'listen').length, tts: window.__calls.filter(x => x.indexOf('ttsSpeakAsync') === 0) }));
  console.log('CALL listen', JSON.stringify(R.call1), 'think', R.callThink, 'speak', JSON.stringify(R.callSpeakSt), 'loop', JSON.stringify(R.callLoop));
  // 设置弹层
  await p.click('#callCfg'); await sleep(450);
  await p.screenshot({ path: '../docs/screenshots/shot_28_call_sheet.png' });
  // 切到第 2 个音色 → 确认
  await p.click('#csDots [data-vi="1"]'); await sleep(200);
  R.sheet = await p.evaluate(() => ({ name: document.getElementById('csName').textContent, desc: document.getElementById('csDesc').textContent, on: document.querySelector('#csDots i.on').getAttribute('data-vi') }));
  await p.click('#csOk'); await sleep(300);
  R.voiceSaved = await p.evaluate(() => localStorage.getItem('dsCallVoice'));
  // 暂停 / 继续 / 挂断
  await p.click('#callMic'); await sleep(250);
  R.paused = await p.evaluate(() => document.getElementById('callStateTxt').textContent);
  await p.screenshot({ path: '../docs/screenshots/shot_28_call_pause.png' });
  await p.click('#callMic'); await sleep(250);
  R.resumed = await p.evaluate(() => document.getElementById('callStateTxt').textContent);
  // 文字输入
  await p.click('#callTxt'); await sleep(200);
  await p.fill('#callInput', '再讲讲乘积量化'); await p.click('#callSend'); await sleep(1800);
  R.typed = await p.evaluate(() => ({ st: document.getElementById('callStateTxt').textContent, tts: window.__calls.filter(x => x.indexOf('ttsSpeakAsync') === 0).length }));
  await sleep(1500);
  await p.click('#callHang'); await sleep(300);
  R.hang = await p.evaluate(() => ({ show: document.getElementById('call').classList.contains('show'), st: document.getElementById('callState').getAttribute('data-st') }));
  console.log('SHEET', JSON.stringify(R.sheet), 'saved', R.voiceSaved, 'pause', R.paused, 'resume', R.resumed, 'typed', JSON.stringify(R.typed), 'hang', JSON.stringify(R.hang));
  R.errs = errs;
  console.log('ERRS', JSON.stringify(errs));
  await b.close();
  const ok = R.search.traceOn && R.search.cites.length >= 3 && R.search.srcs === 3 && R.search.rows.length === 2 && R.call1.show && R.callLoop.listens >= 2 && R.hang.show === false;
  console.log(ok ? 'SMOKE 3.28 PASS' : 'SMOKE 3.28 FAIL');
  process.exit(ok && !errs.length ? 0 : 1);
})().catch(e => { console.error('FATAL', e); process.exit(2); });