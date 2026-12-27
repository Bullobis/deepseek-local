// 3.29 冒烟测试 + 截图：深度搜索优化（上下文预算 / 阅读代理兜底 / Bing HTML + DDG 跳转解码 / JSON 补问 / 中止）
//                      + 通话优化（返回键挂断 / 屏幕常亮 / 实时字幕与搜索进度 / 文字条自动收起）
// 用法：先在打过 3.29 补丁的页面目录起 python3 -m http.server 8832，再 BASE_URL=http://127.0.0.1:8832/index.html CHROMIUM_PATH=/usr/local/bin/chromium node tests/smoke_3.29.js
const { chromium } = require(process.env.PLAYWRIGHT_PATH || '/opt/vm/preinstall/npm-global/lib/node_modules/playwright');
const BASE = process.env.BASE_URL || 'http://127.0.0.1:8832/index.html';
const LAUNCH = { executablePath: process.env.CHROMIUM_PATH || '/usr/local/bin/chromium', args: ['--no-sandbox'] };
const sleep = ms => new Promise(r => setTimeout(r, ms));
const OUT = process.env.SHOT_DIR || '../docs/screenshots';

(async () => {
  const b = await chromium.launch(LAUNCH);
  const p = await b.newPage({ viewport: { width: 390, height: 844 }, deviceScaleFactor: 2 });
  const errs = [];
  p.on('pageerror', e => errs.push('pageerror:' + e.message));
  p.on('console', m => { if (m.type() === 'error' && !/Failed to load resource/.test(m.text())) errs.push('console:' + m.text()); });

  await p.addInitScript(() => {
    window.__m = { getEx: 0, get: 0, reader: 0, mode: 'a', bodies: [], repairPlan: 0, repairPick: 0, ttsAsync: 0, keep: [], listen: 0, slow: 0 };
    window.__calls = [];
    window.__qseq = 0;
    const article = (k) => '<html><head><meta charset="utf-8"><title>文章' + k + '</title></head><body><nav>首页 登录</nav><article><h1>搜索量化详解 ' + k + '</h1>' +
      Array.from({ length: 8 }, (_, i) => '<p>第' + (i + 1) + '段：搜索量化是指在向量检索中对嵌入向量做量化以降低内存占用并加速检索，标量量化把 FP32 映射为 Int8 通常能实现四倍压缩，检索质量仅下降百分之一到百分之二，乘积量化则把高维向量切分为多个低维子空间分别编码。</p>').join('') +
      '</article><footer>版权</footer></body></html>';
    const rssFor = (q) => {
      if (/触发HTML|触发DDG/.test(q)) return '<?xml version="1.0"?><rss version="2.0"><channel></channel></rss>';
      const k = (window.__qseq++ % 3);
      let items = '';
      for (let i = 0; i < 3; i++) items += '<item><title>关于「' + q + '」的资料' + (i + 1) + '</title><link>' + (i === 1 ? 'https://js.example.com/app' : 'https://d' + k + '-' + i + '.example.com/p' + i) + '</link><description>' + q + ' 的摘要：介绍相关原理、应用与对比。</description></item>';
      return '<?xml version="1.0"?><rss version="2.0"><channel>' + items + '</channel></rss>';
    };
    const bingHtml = (q) => {
      if (!/触发HTML/.test(q)) return '<html><body>no results</body></html>';
      const ck = 'https://www.bing.com/ck/a?u=a1' + btoa('https://example.net/ba-page').replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '') + '&ntb=1';
      return '<html><body><ol id="b_results">' +
        '<li class="b_algo"><h2><a href="' + ck + '">必应跳转链接的结果</a></h2><div class="b_caption"><p>这是 Bing 结果页解析出来的摘要一。</p></div></li>' +
        '<li class="b_algo"><h2><a href="https://b1.example.com/x">Bing 结果二</a></h2><div class="b_caption"><p>摘要二。</p></div></li>' +
        '</ol></body></html>';
    };
    const ddgHtml = (q) => '<html><body><div class="result results_links"><h2><a class="result__a" href="//duckduckgo.com/l/?uddg=' + encodeURIComponent('https://ddg.example.com/doc?utm_source=x') + '">DDG 跳转结果</a></h2><a class="result__snippet">DDG 摘要</a></div></body></html>';
    const handleGet = (id, url) => {
      if (url.indexOf('bing.com/search?format=rss') >= 0) {
        const q = decodeURIComponent((url.match(/[?&]q=([^&]+)/) || [])[1] || '');
        return setTimeout(() => window.__dsHttp(id, 200, rssFor(q)), window.__m.slow || 260);
      }
      if (url.indexOf('bing.com/search?count=') >= 0) {
        const q = decodeURIComponent((url.match(/[?&]q=([^&]+)/) || [])[1] || '');
        return setTimeout(() => window.__dsHttp(id, 200, bingHtml(q)), 200);
      }
      if (url.indexOf('html.duckduckgo.com/html') >= 0) {
        const q = decodeURIComponent((url.match(/[?&]q=([^&]+)/) || [])[1] || '');
        return setTimeout(() => window.__dsHttp(id, 200, /触发DDG/.test(q) ? ddgHtml(q) : '<html></html>'), 200);
      }
      if (url.indexOf('icons.duckduckgo.com') >= 0) return setTimeout(() => window.__dsHttp(id, 404, ''), 30);
      if (url.indexOf('r.jina.ai/') >= 0) {
        window.__m.reader++; window.__m.readerUrl = url;
        const md = 'Title: 应用页面标题\n\nURL Source: https://js.example.com/app\n\nMarkdown Content:\n# 应用渲染内容\n\n' +
          Array.from({ length: 8 }, (_, i) => '阅读代理第' + (i + 1) + '段：这个页面需要 JavaScript 渲染，直连只能拿到空壳，r.jina.ai 阅读代理把渲染后的正文转成了 markdown，内容包含标量量化与乘积量化的对比说明。').join('\n\n');
        return setTimeout(() => window.__dsHttp(id, 200, md), 240);
      }
      if (url.indexOf('js.example.com') >= 0) {   // 需要 JS 渲染的页面：直连只有空壳
        return setTimeout(() => window.__dsHttp(id, 200, '<html><head><title>App</title></head><body><div id="app"></div><script src="/app.js"></script><noscript>请开启 JavaScript</noscript></body></html>'), 220);
      }
      if (url.indexOf('example.com') >= 0 || url.indexOf('example.net') >= 0) {
        return setTimeout(() => window.__dsHttp(id, 200, article(url.split('/').slice(-1)[0] || 'x')), 220);
      }
      return setTimeout(() => window.__dsHttp(id, 404, ''), 30);
    };
    window.NativeLM = {
      status: () => '{"ready":true,"port":18765,"model":"test.gguf","ctx":4096}',
      models: () => '[{"file":"test.gguf","size":1000000,"valid":true}]',
      log: () => '', ttsVoices: () => '[]', appVer: () => '3.29 (49)', askPermissions: () => {}, copy: () => {},
      httpGet: (id, url) => { window.__m.get++; handleGet(id, url); },
      httpGetEx: (id, url) => { window.__m.getEx++; handleGet(id, url); },
      keepScreenOn: (on) => { window.__m.keep.push(!!on); },
      listen: () => { window.__m.listen++; }, stopListen: () => {},
      ttsInit: () => JSON.stringify({ state: 'ready', rate: 8000, speakers: 174 }),
      ttsSpeak: () => JSON.stringify({ state: 'ready', msg: 'ok' }),
      ttsSpeakAsync: (t, v) => { window.__m.ttsAsync++; setTimeout(() => window.__nativeEvent({ type: 'ttsplay', state: 'done', src: 'local' }), 900); return JSON.stringify({ state: 'ready', msg: 'ok' }); },
      ttsStop: () => {}, speak: () => {},
      speakWith: (t) => { window.__m.ttsAsync++; setTimeout(() => window.__nativeEvent({ type: 'ttsplay', state: 'done', src: 'sys' }), 900); },
      stopSpeak: () => {},
      pick: () => {}, pickImage: () => {}, capturePhoto: () => {}, share: () => {}, download: () => {}, remove: () => {}, start: () => {}, startEx: () => {}, stop: () => {}, hasPermission: () => true, postJson: () => {}, stop: () => {}
    };
    const of = window.fetch;
    const ANSWER = '搜索量化通常指在向量检索中对嵌入向量做量化，以节省内存并加速检索[1]。\n\n主流路线有两条：\n\n- **标量量化（Scalar Quantization）**：把 FP32 映射为 Int8，通常能实现 4 倍压缩，检索质量仅下降约 1%～2%[1][2]。\n- **乘积量化（Product Quantization, PQ）**：把高维向量切分为多个低维子空间分别编码[2][3]。';
    window.fetch = async (url, opt) => {
      if (String(url).indexOf('127.0.0.1') >= 0) {
        const body = JSON.parse(opt.body || '{}');
        const sys = (body.messages && body.messages[0] && body.messages[0].content) || '';
        if (!body.stream) {
          let content = '';
          window.__m.bodies.push(body);
          const um = (body.messages[1] && body.messages[1].content) || '';
          if (sys.indexOf('联网搜索助手') >= 0) {
            if (window.__m.mode === 'a' && !window.__m.didPlan) { window.__m.didPlan = 1; return new Response(JSON.stringify({ choices: [{ message: { content: '我觉得应该从搜索量化的含义、标量量化与乘积量化的区别这几个方面去搜索。' } }] }), { status: 200 }); }
            if (window.__m.mode === 'a') content = JSON.stringify({ thought: '用户想了解「搜索量化」，我从概念、技术路线与应用三个角度搜索。', queries: ['搜索量化 含义', '标量量化 区别', '向量量化 应用'] });
            else content = JSON.stringify({ thought: '用户想了解搜索量化，先搜「触发HTML」和「触发DDG」这两个特殊词来验证多引擎。', queries: ['触发HTML 搜索', '触发DDG 搜索'] });
          } else if (um.indexOf('选最值得精读') >= 0) {
            window.__m.repairPick++;
            content = JSON.stringify({ thought: '前 3 篇最相关，先读它们。', pick: [1, 2, 3] });
          } else if (um.indexOf('改写成 JSON') >= 0) {
            window.__m.repairPlan++;
            content = JSON.stringify({ thought: '用户想了解「搜索量化」这个概念，需要从含义、技术路线、应用三个角度搜索资料。', queries: ['搜索量化 含义', '标量量化 区别', '向量量化 应用'] });
          } else if (sys.indexOf('网页阅读助手') >= 0) {
            if (window.__m.mode === 'a' && !window.__m.didPick) { window.__m.didPick = 1; return new Response(JSON.stringify({ choices: [{ message: { content: '我觉得第 1、2、3 篇都不错，都可以读一下。' } }] }), { status: 200 }); }
            content = JSON.stringify({ thought: '搜索结果里前 3 篇信息量最大，重点看标量量化和乘积量化的原理与对比。', pick: window.__m.mode === 'a' ? [1, 2, 3, 4] : [1, 2, 3] });
          } else content = '{}';
          return new Response(JSON.stringify({ choices: [{ message: { content } }] }), { status: 200, headers: { 'Content-Type': 'application/json' } });
        }
        window.__m.streams = (window.__m.streams || 0) + 1;
        window.__m.lastStream = body;
        const enc = new TextEncoder();
        const parts = ANSWER.match(/[\s\S]{1,12}/g);
        const stream = new ReadableStream({ async start(c) {
          for (const t of parts) { c.enqueue(enc.encode('data: {"choices":[{"delta":{"content":' + JSON.stringify(t) + '}}]}\n\n')); await new Promise(r => setTimeout(r, 36)); }
          c.enqueue(enc.encode('data: [DONE]\n\n')); c.close();
        } });
        return new Response(stream, { status: 200, headers: { 'Content-Type': 'text/event-stream' } });
      }
      return of(url, opt);
    };
  });

  const R = {};
  await p.goto(BASE); await sleep(3200);
  await p.evaluate(() => { state.search = true; LM.ready = true; LM.enabled = true; LM.nativePort = 18765; LM.modelName = 'test.gguf'; LM.ctx = 4096; LM.max = 2048; });

  // ============ 0. 纯函数：跳转解码 / URL 归一化 / 预算 ============
  R.unit = await p.evaluate(() => {
    const d = window.__dsDbg;
    const ck = 'https://www.bing.com/ck/a?u=a1' + btoa('https://example.net/ba-page').replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '') + '&ntb=1';
    return {
      ck: d.dsCleanHref(ck), uddg: d.dsCleanHref('//duckduckgo.com/l/?uddg=' + encodeURIComponent('https://ddg.example.com/doc?utm_source=x')),
      norm: [d.dsNormUrl('https://www.A.com/p/?utm_source=1&x=2'), d.dsNormUrl('https://a.com/p?x=2'), d.dsNormUrl('https://a.com/p?x=2#top')],
      budget: d.dsCorpusChars()
    };
  });
  console.log('UNIT', JSON.stringify(R.unit));

  // ============ 1. 深度搜索 mode a：JSON 补问 + 阅读代理 ============
  await p.fill('#input', '搜索量化是什么？');
  await p.click('#sendBtn');
  await p.waitForSelector('.msg--ai sup.cite', { timeout: 25000 });
  await sleep(800);
  await p.screenshot({ path: OUT + '/shot_29_search.png' });
  R.a = await p.evaluate(() => {
    const msg = document.querySelectorAll('.msg--ai'); const m = msg[msg.length - 1];
    const body = window.__m.lastStream || {};
    const um = body.messages && body.messages[1] ? body.messages[1].content : '';
    return {
      repairPlan: window.__m.repairPlan, repairPick: window.__m.repairPick,
      reader: window.__m.reader, getEx: window.__m.getEx, get: window.__m.get,
      trace: { label: m.querySelector('.think__label').textContent, rows: Array.from(m.querySelectorAll('.srow')).map(x => x.querySelector('.srow__t').textContent), steps: Array.from(m.querySelectorAll('.tstep')).map(x => x.textContent.slice(0, 18)) },
      cites: m.querySelectorAll('sup.cite a').length,
      augLen: um.length, truncated: um.indexOf('…（节选）…') >= 0, hasReader: um.indexOf('应用渲染内容') >= 0 || um.indexOf('阅读代理第') >= 0,
      srcs: m.querySelectorAll('.srclist__i').length
    };
  });
  console.log('A', JSON.stringify(R.a));

  // ============ 2. 深度搜索 mode b：Bing HTML / DDG 跳转 / 中止 ============
  await p.evaluate(() => { window.__m.mode = 'b'; window.__m.qseq = 0; });
  await p.evaluate(() => resetChat()); await sleep(400);
  await p.evaluate(() => { state.search = true; });
  await p.fill('#input', '再搜一次'); await p.click('#sendBtn');
  await p.waitForSelector('.msg--ai sup.cite', { timeout: 25000 });
  await sleep(500);
  R.b = await p.evaluate(() => {
    const msg = document.querySelectorAll('.msg--ai'); const m = msg[msg.length - 1];
    return { cites: Array.from(m.querySelectorAll('sup.cite a')).map(a => a.getAttribute('href')), srcs: Array.from(m.querySelectorAll('.srclist__i')).map(a => a.getAttribute('href')), rows: Array.from(m.querySelectorAll('.srow')).map(x => x.querySelector('.srow__t').textContent) };
  });
  console.log('B', JSON.stringify(R.b));

  // 中止：slow=1600ms，点击发送后 350ms 点停止
  await p.evaluate(() => { window.__m.slow = 1600; window.__m.streams = 0; window.__m.didPlan = 1; });
  await p.evaluate(() => resetChat()); await sleep(400);
  await p.evaluate(() => { state.search = true; });
  await p.fill('#input', '会被中止的搜索'); await p.click('#sendBtn');
  await sleep(400);
  await p.screenshot({ path: OUT + '/shot_29_search_stopping.png' });
  await p.click('#sendBtn');   // 停止
  await sleep(4200);          // 各引擎依次兜底约 3.4s 后才会走到中止判断
  R.abort = await p.evaluate(() => ({ streaming: state.streaming, streams: window.__m.streams || 0, aiMsgs: document.querySelectorAll('.msg--ai').length, sendIcon: document.getElementById('sendBtn').getAttribute('aria-label') }));
  console.log('ABORT', JSON.stringify(R.abort));

  // ============ 3. 通话（mode b 快速跑通 + 字幕 + 返回键） ============
  await p.evaluate(() => { window.__m.slow = 0; window.__m.mode = 'b'; window.__m.qseq = 0; window.__m.didPlan = 1; window.__m.didPick = 1; window.__m.keep = []; });
  await p.evaluate(() => resetChat()); await sleep(400);
  await p.evaluate(() => { state.search = true; });
  await p.click('#callBtn'); await sleep(600);
  R.call0 = await p.evaluate(() => ({ show: document.getElementById('call').classList.contains('show'), keep: window.__m.keep.slice(), hist: history.state && history.state.dsCall, listens: window.__m.listen }));
  await p.evaluate(() => { window.__nativeEvent({ type: 'asr', state: 'start' }); window.__nativeEvent({ type: 'asr', state: 'partial', text: '搜索量化' }); window.__nativeEvent({ type: 'asr', state: 'end' }); window.__nativeEvent({ type: 'asr', state: 'final', text: '搜索量化是什么' }); });
  await sleep(1500);
  R.callMid = await p.evaluate(() => ({ st: document.getElementById('callStateTxt').textContent, sub: document.getElementById('callSubs').textContent.slice(0, 70), live: String(window.__dsLiveText || '').slice(0, 20) }));
  await p.screenshot({ path: OUT + '/shot_29_call_caption.png' });
  await sleep(5800);     // 回答流完(约 4s) → speaking → 900ms 后 ttsplay done → 回聆听
  R.callEnd = await p.evaluate(() => ({ st: document.getElementById('callStateTxt').textContent, tts: window.__m.ttsAsync, listens: window.__m.listen }));
  await p.screenshot({ path: OUT + '/shot_29_call_listen2.png' });
  // 文字条：点「文」→ 发送 → 播完回到聆听时输入条应自动收起
  await p.click('#callTxt'); await sleep(200);
  R.typeOpen = await p.evaluate(() => document.getElementById('callType').classList.contains('show'));
  await p.fill('#callInput', '再说一次'); await p.click('#callSend');
  await sleep(7800);
  R.typeAfter = await p.evaluate(() => ({ bar: document.getElementById('callType').classList.contains('show'), st: document.getElementById('callStateTxt').textContent, tts: window.__m.ttsAsync }));
  // 返回键挂断：history.back() → popstate → endCall
  await p.evaluate(() => history.back());
  await sleep(500);
  R.back = await p.evaluate(() => ({ show: document.getElementById('call').classList.contains('show'), keep: window.__m.keep.slice(), state: history.state }));
  console.log('CALL0', JSON.stringify(R.call0), '\nMID', JSON.stringify(R.callMid), '\nEND', JSON.stringify(R.callEnd), '\nTYPE', R.typeOpen, JSON.stringify(R.typeAfter), '\nBACK', JSON.stringify(R.back));
  R.errs = errs; console.log('ERRS', JSON.stringify(errs));

  const ok = R.unit.ck === 'https://example.net/ba-page' && R.unit.uddg === 'https://ddg.example.com/doc?utm_source=x'
    && R.unit.norm[0] === R.unit.norm[1] && R.unit.norm[1] === R.unit.norm[2] && R.unit.budget < 2200 && R.unit.budget > 800
    && R.a.repairPlan === 1 && R.a.repairPick === 1 && R.a.reader >= 1 && R.a.getEx > 0 && R.a.truncated && R.a.hasReader && R.a.cites >= 3 && R.a.srcs === 3 && R.a.augLen < 3200
    && R.b.srcs.includes('https://example.net/ba-page') && R.b.srcs.includes('https://ddg.example.com/doc?utm_source=x') && R.b.cites.length >= 2
    && R.abort.streaming === false && R.abort.streams === 0 && R.abort.aiMsgs === 0 && R.abort.sendIcon === '发送'
    && R.call0.show && R.call0.keep[0] === true && R.call0.hist === 1
    && R.callMid.live.length > 0 && R.callEnd.st === '正在聆听' && R.callEnd.tts >= 1
    && R.typeOpen === true && R.typeAfter.bar === false && R.typeAfter.tts >= 2
    && R.back.show === false && R.back.keep[R.back.keep.length - 1] === false && !R.back.state;
  console.log(ok ? 'SMOKE 3.29 PASS' : 'SMOKE 3.29 FAIL');
  await b.close();
  process.exit(ok ? 0 : 1);
})().catch(e => { console.error('FATAL', e); process.exit(2); });