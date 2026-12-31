// 3.31 冒烟测试 + 截图：MiniCPM-o 5.5 适配（模型条目 / 子目录视觉塔下载 / 内存不足改为确认弹窗，取消不启动、确认后带 mmproj 启动）
// 用法：BASE_URL=http://127.0.0.1:8832/index.html CHROMIUM_PATH=/usr/local/bin/chromium node build/smoke30.js
const { chromium } = require(process.env.PLAYWRIGHT_PATH || '/opt/vm/preinstall/npm-global/lib/node_modules/playwright');
const BASE = process.env.BASE_URL || 'http://127.0.0.1:8832/index.html';
const LAUNCH = { executablePath: process.env.CHROMIUM_PATH || '/usr/local/bin/chromium', args: ['--no-sandbox'] };
const sleep = ms => new Promise(r => setTimeout(r, ms));
const OUT = process.env.SHOT_DIR || '..';

(async () => {
  const b = await chromium.launch(LAUNCH);
  const p = await b.newPage({ viewport: { width: 390, height: 844 }, deviceScaleFactor: 2 });
  const errs = [];
  p.on('pageerror', e => errs.push('pageerror:' + e.message));
  p.on('console', m => { if (m.type() === 'error' && !/Failed to load resource/.test(m.text())) errs.push('console:' + m.text()); });
  await p.addInitScript(() => {
    window.__calls = { dl: [], start: [], ramMb: 0 };
    window.NativeLM = {
      status: () => '{"ready":false}', models: () => '[]', log: () => '', appVer: () => '3.30 (50)',
      askPermissions: () => {}, copy: () => {}, share: () => {}, pick: () => {}, pickImage: () => {}, capturePhoto: () => {},
      httpGet: () => {}, httpGetEx: () => {}, postJson: () => {}, keepScreenOn: () => {}, listen: () => {}, stopListen: () => {},
      ttsInit: () => JSON.stringify({ state: 'ready', rate: 8000, speakers: 174 }), ttsSpeak: () => '{}', ttsSpeakAsync: () => '{}', ttsStop: () => {},
      speak: () => {}, speakWith: () => {}, stopSpeak: () => {}, ttsVoices: () => '[]',
      download: (repo, file) => { window.__calls.dl.push([repo, file]); },
      remove: () => {}, stop: () => {},
      start: (f, c, t) => { window.__calls.start.push(['start', f, c, t, '']); },
      startEx: (f, c, t, mm) => { window.__calls.start.push(['startEx', f, c, t, mm]); },
      ramMb: () => window.__calls.ramMb, hasPermission: () => true,
      httpGetEx: () => {}
    };
  });
  await p.goto(BASE); await sleep(2600);

  const R = {};
  R.entries = await p.evaluate(() => {
    const m = LM_MODELS.find(x => x.id === 'minicpmo55-q4');
    return m ? { name: m.name, file: m.file, mmproj: m.mmproj, mmprojPath: m.mmprojPath, repo: m.repo, vision: !!m.vision, apkOnly: !!m.apkOnly, minRam: m.minRam } : null;
  });
  R.listShown = await p.evaluate(() => { lmOpen(); return $('#lmModels').textContent.indexOf('MiniCPM-o 5.5') >= 0; });
  await p.evaluate(() => { const el = $('#lmModels').lastElementChild; if(el && el.scrollIntoView) el.scrollIntoView({ block: 'center' }); });
  await sleep(300);
  await p.screenshot({ path: OUT + '/shot_31_models.png' });

  // 1) 缺视觉塔 → 拦下
  R.noMm = await p.evaluate(() => {
    LM.nativeFiles = [{ file: 'MiniCPM-o-5_5-Q4_K_M.gguf', size: 21170000000, valid: true }];
    LM.nativeSel = 'MiniCPM-o-5_5-Q4_K_M.gguf'; lmNativeRender();
    window.__calls.start = [];
    lmNativeStart();
    return { st: $('#lmStatus').textContent, start: window.__calls.start.length, busy: LM.busy };
  });

  await sleep(2400);   // 等上一步的 toast 消失再截图
  // 2) 有视觉塔但本机只有 4GB → 弹确认框（不直接拦死），取消则不启动
  await p.evaluate(() => {
    LM.nativeFiles = [{ file: 'MiniCPM-o-5_5-Q4_K_M.gguf', size: 21170000000, valid: true }, { file: 'MiniCPM-o-5_5-vision-F16.gguf', size: 1110000000, valid: true }];
    window.__calls.ramMb = 4096; window.__calls.start = [];
    LM.busy = false;
    lmNativeStart();
  });
  await sleep(250);
  R.lowRam = await p.evaluate(() => ({
    st: $('#lmStatus').textContent,
    start: window.__calls.start.length,
    busy: LM.busy,
    dialog: !!document.querySelector('.askbox'),
    msg: (document.querySelector('.askbox__msg') || {}).textContent || ''
  }));
  await p.screenshot({ path: OUT + '/shot_31_ram_confirm.png' });

  // 2b) 点「取消」→ 不启动
  await p.evaluate(() => { const b = document.querySelector('.askbox [data-no]'); if (b) b.click(); });
  await sleep(200);
  R.cancel = await p.evaluate(() => ({ st: $('#lmStatus').textContent, start: window.__calls.start.length, dialog: !!document.querySelector('.askbox') }));

  // 3) 再点「加载」→ 点「仍然启动」→ 带视觉塔启动
  await p.evaluate(() => { LM.busy = false; lmNativeStart(); });
  await sleep(250);
  await p.evaluate(() => { const b = document.querySelector('.askbox [data-yes]'); if (b) b.click(); });
  await sleep(200);
  R.okRam = await p.evaluate(() => ({ st: $('#lmStatus').textContent, start: window.__calls.start }));

  // 3b) 32GB 设备：不弹窗，直接启动
  R.bigRam = await p.evaluate(() => {
    window.__calls.ramMb = 32768; window.__calls.start = [];
    LM.busy = false; lmNativeStart();
    return { start: window.__calls.start, dialog: !!document.querySelector('.askbox') };
  });

  // 4) 下载：主模型 + 视觉塔（远程走 vision/ 子路径）
  await p.evaluate(() => { LM.busy = false; window.__calls.dl = []; lmNativeDownload('MiniCPM-o-5_5-Q4_K_M.gguf'); });
  await sleep(900);
  R.dl = await p.evaluate(() => window.__calls.dl);

  // 5) SmolVLM 回归：不带子路径的 mmproj 仍按原名下载
  await p.evaluate(() => { LM.busy = false; window.__calls.dl = []; lmNativeDownload('SmolVLM-500M-Instruct-Q8_0.gguf'); });
  await sleep(900);
  R.dl2 = await p.evaluate(() => window.__calls.dl);

  console.log('RESULT', JSON.stringify(R, null, 1));
  const ok = R.entries && R.entries.mmproj === 'MiniCPM-o-5_5-vision-F16.gguf' && R.entries.mmprojPath === 'vision/MiniCPM-o-5_5-vision-F16.gguf' && R.entries.vision && R.entries.minRam === 24
    && R.listShown && /视觉塔/.test(R.noMm.st) && R.noMm.start === 0
    && /内存不足/.test(R.lowRam.st) && R.lowRam.start === 0 && R.lowRam.busy === false && R.lowRam.dialog === true && /mmap/.test(R.lowRam.msg) && /仍要尝试启动/.test(R.lowRam.msg)
    && R.cancel.start === 0 && /已取消启动/.test(R.cancel.st) && R.cancel.dialog === false
    && R.okRam.start.length === 1 && R.okRam.start[0][4] === 'MiniCPM-o-5_5-vision-F16.gguf'
    && R.bigRam.dialog === false && R.bigRam.start.length === 1 && R.bigRam.start[0][4] === 'MiniCPM-o-5_5-vision-F16.gguf'
    && R.dl.length === 2 && R.dl[0][1] === 'MiniCPM-o-5_5-Q4_K_M.gguf' && R.dl[1][1] === 'vision/MiniCPM-o-5_5-vision-F16.gguf'
    && R.dl2.length === 2 && R.dl2[1][1] === 'mmproj-SmolVLM-500M-Instruct-Q8_0.gguf'
    && errs.length === 0;
  console.log(ok ? 'SMOKE31 PASS' : 'SMOKE31 FAIL', errs.join(' | '));
  await b.close();
  process.exit(ok ? 0 : 1);
})();
