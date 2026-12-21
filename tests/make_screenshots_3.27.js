// 3.27 截图：更新说明 / 知识库（阈值+片段）/ API 搜索接口 / 个性化自动标题 / 回答来源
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
  await p.addInitScript(() => {
    const rss = '<?xml version="1.0"?><rss version="2.0"><channel><title>x</title><item><title>导数定义与几何意义</title><link>https://example.com/derivative</link><description>导数是函数在某一点处的瞬时变化率</description></item><item><title>常见求导公式表</title><link>https://example.com/formula</link><description>幂函数、三角函数的求导公式</description></item><item><title>导数的应用：单调性与极值</title><link>https://example.com/apply</link><description>利用导数判断函数单调区间</description></item></channel></rss>';
    window.NativeLM = { status:()=>'{"ready":false}', log:()=>'', ttsVoices:()=>'[]', models:()=>'[]', appVer:()=>'3.27 (47)', askPermissions:()=>{}, copy:()=>{},
      ttsInit:()=>JSON.stringify({state:'ready',rate:8000}),
      httpGet:(id,url)=>{ setTimeout(()=>window.__dsHttp(id,200,rss), 10); } };
    const of = window.fetch;
    window.fetch = async (url, opt) => {
      if (String(url).indexOf('127.0.0.1') >= 0) {
        const enc = new TextEncoder();
        const parts = ['导数是函数在某一点处的瞬时变化率，', '记作 f′(x₀)。\n\n', '常见公式：\n\n- $(x^n)\' = nx^{n-1}$\n- $(\\sin x)\' = \\cos x$\n\n', '导数可以用来判断函数的单调性：导数大于 0 的区间函数递增。'];
        const body = new ReadableStream({ start(c){ parts.forEach(t => c.enqueue(enc.encode('data: {"choices":[{"delta":{"content":' + JSON.stringify(t) + '}}]}\n\n'))); c.enqueue(enc.encode('data: [DONE]\n\n')); c.close(); } });
        return new Response(body, {status:200, headers:{'Content-Type':'text/event-stream'}});
      }
      return of(url, opt);
    };
  });
  await p.goto(BASE); await p.waitForTimeout(3200);
  await p.evaluate(() => window.openSettings()); await p.waitForTimeout(300);
  await p.evaluate(() => document.querySelector('[data-go="update"]').click()); await p.waitForTimeout(300);
  await p.screenshot({ path: require('path').join(__dirname, '..', 'docs', 'screenshots', 'shot_27_update.png') });
  await p.evaluate(() => document.querySelector('[data-page="update"] [data-back]').click()); await p.waitForTimeout(200);
  await p.evaluate(() => document.querySelector('[data-go="personalize"]').click()); await p.waitForTimeout(300);
  await p.screenshot({ path: require('path').join(__dirname, '..', 'docs', 'screenshots', 'shot_27_personalize.png') });
  await p.evaluate(() => document.querySelector('[data-page="personalize"] [data-back]').click()); await p.waitForTimeout(200);
  await p.evaluate(() => document.querySelector('[data-go="kb"]').click()); await p.waitForTimeout(250);
  const kbText = '导数（Derivative）是微积分中的重要基础概念。当函数 y=f(x) 的自变量 x 在一点 x0 上产生一个增量 Δx 时，函数输出值的增量 Δy 与自变量增量 Δx 的比值在 Δx 趋于 0 时的极限如果存在，即为在 x0 处的导数。\n\n求导公式： (x^n)\' = n x^(n-1)； (sin x)\' = cos x； (e^x)\' = e^x。\n\n导数可以用来判断函数的单调性与极值。';
  await p.setInputFiles('#kbFile', { name: '微积分笔记.md', mimeType: 'text/markdown', buffer: Buffer.from(kbText) });
  await p.waitForTimeout(500);
  await p.screenshot({ path: require('path').join(__dirname, '..', 'docs', 'screenshots', 'shot_27_kb.png') });
  await p.evaluate(() => document.querySelector('[data-kbview]').click()); await p.waitForTimeout(250);
  console.log('kbview?', await p.evaluate(() => { const w = document.querySelector('.kbview'); return w ? JSON.stringify(w.getBoundingClientRect()) + ' rows=' + w.querySelectorAll('.kbview__it').length : 'none'; }));
  await p.screenshot({ path: require('path').join(__dirname, '..', 'docs', 'screenshots', 'shot_27_kbview.png') });
  await p.evaluate(() => document.querySelector('.kbview')?.remove());
  await p.evaluate(() => document.querySelector('[data-page="kb"] [data-back]').click()); await p.waitForTimeout(200);
  await p.evaluate(() => document.querySelector('[data-go="api"]').click()); await p.waitForTimeout(300);
  await p.screenshot({ path: require('path').join(__dirname, '..', 'docs', 'screenshots', 'shot_27_api.png') });
  await p.reload(); await p.waitForTimeout(3300);
  await p.evaluate(() => { state.search = true; LM.ready = true; LM.enabled = true; LM.nativePort = 18765; LM.modelName = 'test.gguf'; });
  await p.fill('#input', '什么是导数？');
  await p.click('#sendBtn');
  await p.waitForSelector('.actions .act[data-act="speak"]', { timeout: 15000 });
  await p.waitForTimeout(600);
  await p.evaluate(() => window.scrollTo(0, document.body.scrollHeight));
  await p.screenshot({ path: require('path').join(__dirname, '..', 'docs', 'screenshots', 'shot_27_sources.png'), fullPage: false });
  console.log('shots done');
  await b.close();
})();