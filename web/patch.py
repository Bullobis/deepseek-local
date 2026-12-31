import io, re, sys, json

import os
BASE = os.path.dirname(os.path.abspath(__file__))
# 用法：
#   python3 web/patch.py <未打补丁的网页 index.html> [输出文件，默认原地改写]
# 默认作用于同目录的 index.html（即 web/index.html），
# 也可以按 Android 工程的布局：python3 patch.py proj/assets/www/index.html
P = sys.argv[1] if len(sys.argv) > 1 else os.path.join(BASE, "index.html")
_OUT = sys.argv[2] if len(sys.argv) > 2 else P
s = io.open(P, encoding="utf-8").read()
orig_len = len(s)

def rep(old, new, count=1):
    global s
    n = s.count(old)
    assert n == count, "anchor count %d != %d for: %s" % (n, count, old[:60])
    s = s.replace(old, new)

# ---------- A. 原生引擎对象 ----------
A_OLD = """const LM = {
  engine:null, cdn:null, loaded:false, ready:false, busy:false, enabled:false,
  modelId:'minimind3-q8', modelName:'', customName:'',
  ctx:4096, temp:0.7, max:2048, ctrl:null, history:[], tps:0
};
"""
A_NEW = A_OLD + r"""
/* ---------- APK 内置原生引擎（llama.cpp 编成 arm64 可执行文件，跑在手机本地） ----------
   window.NativeLM 由 Android 侧注入：status()/models()/log()/start()/stop()/download()/pick()/remove()，
   事件通过 window.__nativeEvent 推回页面。推理走同机 127.0.0.1 的 /v1/chat/completions（SSE）。 */
const NATIVE = (typeof window.NativeLM !== 'undefined') ? window.NativeLM : null;
if(NATIVE){
  LM.native = true;
  LM.nativeFiles = [];
  LM.nativeSel = '';
  LM.nativePort = 0;
  LM.nativeState = 'idle';
  window.__nativeEvent = onNativeEvent;
}

function lmFmtSize(b){
  b = +b || 0;
  if(b >= 1073741824) return (b / 1073741824).toFixed(2) + ' GB';
  if(b >= 1048576) return Math.round(b / 1048576) + ' MB';
  return Math.max(1, Math.round(b / 1024)) + ' KB';
}

function lmNativeRender(){
  const files = LM.nativeFiles || [];
  const rows = LM_MODELS.map(m => {
    const f = files.find(x => x.file === m.file);
    return lmNativeRow(m.name, m.meta, m.file, f, m.tag);
  });
  files.filter(x => !LM_MODELS.some(m => m.file === x.file)).forEach(x => {
    rows.push(lmNativeRow(x.file.replace(/\.gguf$/i, ''), '手动导入 · ' + lmFmtSize(x.size), x.file, x, ''));
  });
  $('#lmModels').innerHTML = rows.join('');
  $$('#lmModels .lm__model').forEach(el => {
    el.addEventListener('click', e => {
      const act = e.target.closest('[data-act]');
      const file = el.dataset.file;
      const has = (LM.nativeFiles || []).some(f => f.file === file);
      if(act){
        e.stopPropagation();
        const a = act.dataset.act;
        if(a === 'dl') lmNativeDownload(file);
        else if(a === 'ld'){
          if(LM.busy) return;
          LM.nativeSel = file;
          lmNativeRender();
          lmNativeStart();
        }
        else if(a === 'rm') lmNativeDelete(file);
        return;
      }
      if(LM.busy) return;
      LM.nativeSel = file;
      lmNativeRender();
      if(has) lmStatus('已选 ' + file + ' · 点行内「加载」或下方「加载所选模型」');
      else lmStatus('已选 ' + file + ' · 还没下载，点行内「下载」');
    });
  });
}

function lmNativeRow(name, meta, file, f, tag){
  const sel = file === LM.nativeSel;
  const state = f ? (f.valid === false
      ? '<em class="lm__mine" style="color:#e5484d">' + lmFmtSize(f.size) + ' · 文件损坏</em>'
      : '<em class="lm__mine">' + lmFmtSize(f.size) + '</em>') : '';
  // 下载与加载分成两个独立按钮：先下载，再加载
  const act = f
    ? '<button class="lm__mini' + (f.valid === false ? ' lm__mini--warn' : '') + '" data-act="ld">加载</button>'
      + '<button class="lm__mini" data-act="dl">重新下载</button>'
      + '<button class="lm__mini" data-act="rm">删除</button>'
    : '<button class="lm__mini" data-act="dl">下载</button>';
  return `
    <div class="lm__model${sel ? ' sel' : ''}" data-file="${lmEsc(file)}">
      <span class="body">
        <span class="n">${lmEsc(name)}${tag ? ' <span class="lm__tag">' + tag + '</span>' : ''}${state}</span>
        <span class="m">${lmEsc(meta)}</span>
      </span>
      ${act}
      <span class="ck"><svg class="icon"><use href="#i-check"/></svg></span>
    </div>`;
}

function lmNativeRefresh(){
  try{ LM.nativeFiles = JSON.parse(NATIVE.models() || '[]'); }catch(e){ LM.nativeFiles = []; }
  let st = {};
  try{ st = JSON.parse(NATIVE.status() || '{}'); }catch(e){ st = {}; }
  if(!LM.nativeSel || !LM.nativeFiles.some(f => f.file === LM.nativeSel)){
    const first = LM_MODELS.find(m => LM.nativeFiles.some(f => f.file === m.file));
    LM.nativeSel = first ? first.file : (LM.nativeFiles[0] ? LM.nativeFiles[0].file : '');
  }
  LM.nativePort = st.ready ? st.port : 0;
  LM.ready = !!st.ready;
  if(st.ready){
    LM.modelName = st.model || LM.nativeSel;
    LM.enabled = true;
  }
  lmNativeRender();
  lmSyncEntry();
  if(st.ready) lmStatus('引擎就绪 · ' + (st.model || '') + '（原生 llama.cpp，上下文 ' + (st.ctx || LM.ctx) + '）', 'ok');
}

function lmNativeDownload(file){
  if(LM.busy) return;
  const m = LM_MODELS.find(x => x.file === file);
  if(!m){ toast('未知模型'); return; }
  lmBusyUI(true);
  lmStatus('开始下载 ' + m.name + (m.mmproj ? '（含视觉塔）' : '') + '…');
  try{
    NATIVE.download(m.repo, m.file);
    if(m.mmproj) setTimeout(() => { try{ NATIVE.download(m.repo, m.mmprojPath || m.mmproj); }catch(e){} }, 400);   // 3.30：视觉塔可位于仓库子目录（如 vision/），远程按子路径取、本机按文件名存
  }
  catch(e){ lmBusyUI(false); lmStatus('下载失败：' + e.message); }
}

function lmNativeDelete(file){
  if(LM.busy) return;
  try{
    NATIVE.remove(file);
    LM.nativeFiles = LM.nativeFiles.filter(f => f.file !== file);
    if(LM.nativeSel === file) LM.nativeSel = '';
    lmNativeRefresh();
    lmStatus('已删除 ' + file);
  }catch(e){ lmStatus('删除失败：' + e.message); }
}

function lmNativeStart(){
  const file = LM.nativeSel || (LM.nativeFiles[0] && LM.nativeFiles[0].file);
  if(!file){ toast('还没有模型文件，先下载或从手机导入一个 .gguf'); return; }
  LM.ready = false; LM.enabled = false; LM.nativePort = 0;
  lmBusyUI(true);
  lmSyncEntry();
  // 上下文必须容得下「提示 + 最大输出」，否则长回答会被硬截断
  const ctxEff = Math.max(LM.ctx, (+LM.max || 2048) + 1024);
  if(ctxEff !== LM.ctx){ LM.ctx = ctxEff; }
  lmStatus('正在启动内置引擎（' + file + '，上下文 ' + ctxEff + '，最大输出 ' + LM.max + '）…');
  const threads = Math.max(2, Math.min(6, (navigator.hardwareConcurrency || 4) - 1));
  const mm = (LM_MODELS.find(x => x.file === file) || {}).mmproj || '';
  const haveMm = !mm || LM.nativeFiles.some(f => f.file === mm);
  if(mm && !haveMm){ lmBusyUI(false); lmStatus('这个模型还需要视觉塔文件，点「下载」一并获取'); toast('缺少视觉塔文件'); return; }
  // 3.31：内存低于模型建议值（minRam，GB）时不再硬拦 —— llama-server 默认 mmap 按需换页，权重文件不必整份驻留内存；
  // 但内存装不下大部分专家权重时，每步都要反复从存储换入，慢到几乎不可用，还可能被系统回收。
  // 所以改成弹窗让用户自己决定：取消 = 不启动；确认 = 照常启动。
  const __m = LM_MODELS.find(x => x.file === file) || {};
  const doStart = () => {
    try{
      if(NATIVE.startEx) NATIVE.startEx(file, LM.ctx, threads, mm || '');
      else NATIVE.start(file, LM.ctx, threads);
    }
    catch(e){ lmBusyUI(false); lmStatus('启动失败：' + e.message); }
  };
  if(__m.minRam){
    let ramMb = 0;
    try{ if(NATIVE.ramMb) ramMb = +NATIVE.ramMb() || 0; }catch(e){ ramMb = 0; }
    if(ramMb > 0 && ramMb / 1024 < __m.minRam){
      lmBusyUI(false); LM.ready = false; LM.enabled = false; lmSyncEntry();
      const ramGB = (ramMb / 1024).toFixed(1);
      const msg = '本机总内存约 ' + ramGB + ' GB，低于 ' + __m.name + ' 的建议值 ' + __m.minRam + ' GB。\n引擎默认用 mmap 按需把权重从存储换入内存，理论上有机会跑起来；但大部分专家权重不在内存里时会反复读盘，速度可能慢到几乎不可用，也可能被系统回收。\n仍要尝试启动吗？';
      lmStatus('内存不足：本机约 ' + ramGB + ' GB，' + __m.name + ' 建议 ' + __m.minRam + ' GB（等待确认是否仍要启动）');
      if(typeof window.askBox === 'function'){
        window.askBox(msg, '仍然启动').then(ok => {
          if(!ok){ lmStatus('已取消启动：内存不足（' + ramGB + ' GB / 建议 ' + __m.minRam + ' GB）'); return; }
          lmBusyUI(true); lmSyncEntry();
          lmStatus('正在启动内置引擎（' + file + '，上下文 ' + LM.ctx + '，内存不足，靠 mmap 按需换页，可能很慢）…');
          doStart();
        });
      } else {
        toast('内存不足：本机约 ' + ramGB + ' GB，' + __m.name + ' 建议 ' + __m.minRam + ' GB，未启动');
      }
      return;
    }
  }
  doStart();
}

function onNativeEvent(ev){
  if(!ev || !ev.type) return;
  if(ev.type === 'tts'){            // 3.27：ttsInit 后台加载完成（或失败）后回推
    try{ window.dispatchEvent(new CustomEvent('dstts', { detail: ev })); }catch(e){}
    return;
  }
  if(ev.type === 'ttsplay'){        // 3.28：ttsSpeakAsync 播完 / 系统 TTS onDone → 通话页接着聆听
    try{ window.dispatchEvent(new CustomEvent('dsttsplay', { detail: ev })); }catch(e){}
    return;
  }
  if(ev.type === 'save'){           // 3.27：导出备份写文件结果
    if(ev.ok) toast('已保存到 ' + (ev.where || ev.name));
    else toast('保存失败：' + (ev.error || '未知错误'));
    return;
  }
  if(ev.type === 'embed'){
    try{ window.dispatchEvent(new CustomEvent('dsembed', { detail: ev })); }catch(e){}
    return;
  }
  if(ev.type === 'image'){
    if(!ev.ok){ toast('选图失败：' + (ev.error || '未知错误')); return; }
    attachImage(ev.data);
    return;
  }
  if(ev.type === 'filetext'){
    if(!ev.ok){ toast(ev.error || '读取文件失败'); return; }
    attachFile(ev.name, ev.text, ev.truncated);
    return;
  }
  if(ev.type === 'asr'){
    try{ if(typeof window.dsCallOnAsr === 'function' && window.dsCallOnAsr(ev)) return; }catch(e){}   // 3.28：通话页接管
    const vb = $('#voiceBtn');
    if(ev.state === 'start'){ vb.classList.add('rec'); toast('我在听…'); }
    else if(ev.state === 'partial'){ const t = $('#input'); t.value = ev.text; autosize(); }
    else if(ev.state === 'end'){ vb.classList.remove('rec'); }
    else if(ev.state === 'final'){
      vb.classList.remove('rec');
      const t = $('#input'); t.value = (ev.text || '').trim(); autosize();
      if(t.value) send(); else toast('没听清，再说一次');
    } else { vb.classList.remove('rec'); toast(ev.error || '语音识别失败'); }
    return;
  }
  if(ev.type === 'models'){ lmNativeRefresh(); return; }
  if(ev.type === 'download'){
    if(ev.done){
      lmProgress(0, false); lmBusyUI(false);
      lmStatus('已下载 ' + ev.file + '（' + lmFmtSize(ev.total || ev.bytes) + '），点「启动引擎」开始');
      lmNativeRefresh();
    } else if(ev.error){
      lmProgress(0, false); lmBusyUI(false);
      if(ev.kept && ev.bytes > 0){
        lmStatus('下载中断：' + ev.error + '（已保留 ' + lmFmtSize(ev.bytes) + (ev.total > 0 ? ' / ' + lmFmtSize(ev.total) : '') + '，再点「下载」会接着下）');
      } else {
        lmStatus('下载失败：' + ev.error + '（可换用「从手机导入 GGUF」）');
      }
    } else {
      lmProgress(ev.pct >= 0 ? ev.pct : 3, true);
      const head = ev.resume ? '正在续传 ' + ev.file + '（从已下载的 ' + lmFmtSize(ev.bytes) + ' 继续）' : ('正在下载 ' + ev.file);
      lmStatus(head + (ev.pct >= 0 ? ' · ' + ev.pct + '%' : ' · ' + lmFmtSize(ev.bytes)));
    }
    return;
  }
  if(ev.type === 'import'){
    lmStatus(ev.ok ? ('已导入 ' + ev.file) : ('导入失败：' + ev.error));
    if(ev.ok) lmNativeRefresh();
    return;
  }
  if(ev.type === 'server'){
    LM.nativeState = ev.state;
    if(ev.state === 'ready'){
      LM.nativePort = ev.port || 18080;
      LM.ready = true; LM.enabled = true;
      LM.modelName = ev.model || LM.nativeSel;
      try{ localStorage.setItem('dsLastModel', LM.nativeSel || LM.modelName || ''); }catch(e){}
      LM.busy = false;
      lmBusyUI(false);
      lmProgress(0, false);
      lmStatus('引擎就绪 · ' + LM.modelName + '（原生 llama.cpp，上下文 ' + LM.ctx + '）', 'ok');
    } else if(ev.state === 'starting'){
      lmStatus('正在启动引擎…');
    } else if(ev.state === 'loading'){
      lmStatus('正在加载模型权重到内存…');
    } else if(ev.state === 'error'){
      LM.ready = false; LM.enabled = false; LM.nativePort = 0; LM.busy = false;
      lmBusyUI(false);
      lmStatus('引擎启动失败：' + (ev.error || '未知错误'));
    } else if(ev.state === 'stopped'){
      LM.ready = false; LM.enabled = false; LM.nativePort = 0;
    }
    lmSyncEntry();
    lmNativeRender();
    return;
  }
}
"""
rep(A_OLD, A_NEW)

# ---------- B. 面板渲染分流 ----------
rep("""function lmRenderModels(){
  const list = LM_MODELS.filter""",
    """function lmRenderModels(){
  if(NATIVE) return lmNativeRender();
  const list = LM_MODELS.filter""")

# ---------- C. 打开面板时刷新原生模型 ----------
rep("function lmOpen(){ lmRenderModels(); lmSyncEntry(); $('#lm').classList.add('show'); }",
    "function lmOpen(){ if(NATIVE){ try{ lmNativeRefresh(); }catch(e){ lmRenderModels(); } } else { lmRenderModels(); } lmSyncEntry(); $('#lm').classList.add('show'); }")

# ---------- D. streamLocal：原生 SSE 分支 ----------
rep("""    if(LM.engineKind === 'v3'){""",
    """    if(LM.nativePort){
      const res = await fetch('http://127.0.0.1:' + LM.nativePort + '/v1/chat/completions', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          messages, max_tokens: LM.max, temperature: LM.temp, top_p: 0.9,
          stream: true, cache_prompt: true
        }),
        signal: LM.ctrl.signal
      });
      if(!res.ok || !res.body){
        let extra = '';
        try{ extra = (await res.text()).slice(0, 200); }catch(e){}
        throw new Error('引擎返回 HTTP ' + res.status + (extra ? '：' + extra : ''));
      }
      const reader = res.body.getReader();
      const dec = new TextDecoder();
      let buf = '';
      while(true){
        const r2 = await reader.read();
        if(r2.done) break;
        buf += dec.decode(r2.value, { stream: true });
        let nl;
        while((nl = buf.indexOf('\\n')) >= 0){
          const line = buf.slice(0, nl).trim();
          buf = buf.slice(nl + 1);
          if(!line.startsWith('data:')) continue;
          const payload = line.slice(5).trim();
          if(!payload || payload === '[DONE]') continue;
          let j;
          try{ j = JSON.parse(payload); }catch(e){ continue; }
          const d = j.choices && j.choices[0] && j.choices[0].delta;
          if(!d) continue;
          if(d.reasoning_content){
            if(!thinkBody) thinkBody = lmThinkBlock(thinkEl);
            think += d.reasoning_content;
            dirty = true;
          }
          if(d.content){
            text += d.content;
            nTok++;
            dirty = true;
          }
          if(j.timings){
            nativeStats.prompt = j.timings.prompt_n;
            nativeStats.out = j.timings.predicted_n;
            nativeStats.tps = j.timings.predicted_per_second;
            nativeStats.cached = j.timings.cache_n;
          }
        }
        if(dirty && !rafPending){ rafPending = true; requestAnimationFrame(paint); }
        if(stopRequested){ try{ reader.cancel(); }catch(e){} break; }
      }
    } else if(LM.engineKind === 'v3'){""")

# ---------- E. respond 分流 ----------
rep("""  if(LM.ready && LM.enabled && LM.engine) streamLocal(q);""",
    """  if(LM.ready && LM.enabled && (LM.engine || LM.nativePort)) streamLocal(q);""")

# ---------- F. 按钮事件分流 ----------
rep("$('#lmLoad').addEventListener('click', lmLoad);",
    "$('#lmLoad').addEventListener('click', () => NATIVE ? lmNativeStart() : lmLoad());")
rep("$('#lmFile').addEventListener('click', () => $('#lmFileInput').click());",
    "$('#lmFile').addEventListener('click', () => NATIVE ? NATIVE.pick() : $('#lmFileInput').click());")
rep("$('#lmClear').addEventListener('click', lmClearCache);",
    """$('#lmClear').addEventListener('click', () => {
  if(!NATIVE) { lmClearCache(); return; }
  if(!LM.nativeFiles.length){ lmStatus('本机还没有模型文件'); return; }
  if(!confirm('删除手机上已下载的全部模型文件？')) return;
  LM.nativeFiles.forEach(f => { try{ NATIVE.remove(f.file); }catch(e){} });
  LM.nativeSel = ''; LM.ready = false; LM.enabled = false; LM.nativePort = 0;
  lmNativeRefresh(); lmStatus('已清除全部模型文件');
});""")

# ---------- G. 原生模式下的文案 ----------
rep("""$('#lmNote').innerHTML =""", """if(NATIVE){
  $('.lm__sub').textContent = '推理引擎内置在本 App 里（llama.cpp 原生 arm64 编译，已含 MiniCPM-o 5.5 文字+视觉支持），模型权重只存在手机本地，对话不出设备、不经过浏览器沙箱。';
  $('.lm__lab').textContent = '模型（小模型直接跑；MiniCPM-o 5.5 35B-A3B 需约 24 GB 内存）';
  $('#lmLoad').textContent = '启动引擎';
  $('#lmFile').textContent = '从手机导入 GGUF';
  $('#lmFileInput').style.display = 'none';
  $$('#lmUrl,#lmUrlLoad').forEach(e => e.closest('.lm__row').style.display = 'none');
  const st = document.createElement('style');
  st.textContent = '.lm__mine{font-style:normal;font-size:11px;color:var(--text-3);margin-left:6px}' +
    '.lm__mini{margin-left:auto;height:24px;padding:0 9px;border-radius:7px;border:1px solid var(--line);' +
    'background:transparent;color:var(--text-2);font-size:11.5px;font-family:inherit;flex:none}' +
    '.lm__mini:hover{color:var(--brand-500);border-color:var(--brand-500)}' +
    '.lm__mini+.lm__mini{margin-left:6px}' +
    '.lm__mini--warn{color:#e5484d;border-color:rgba(229,72,77,.45)}' +
    '.lm__model[data-file]{cursor:pointer}';
  document.head.appendChild(st);
  $('#lmNote').innerHTML =
    '引擎：<b>llama.cpp</b>（arm64 原生可执行文件，随 App 一起安装，无需联网加载 WASM）。<br>' +
    '模型：可直接在下方选择并下载（默认 hf-mirror.com），也可用「从手机导入 GGUF」选择本机任意 .gguf。<br>' +
    '速度：手机 CPU 原生推理，64M 级模型通常可达几十 tok/s，0.5B 级约几到十几 tok/s，取决于机型。<br>' +
    '切换模型或改上下文后点「重启引擎」生效；关闭 App 时引擎进程会一起结束。';
} else {
$('#lmNote').innerHTML =""")

rep("""  '手机内置浏览器若提示存储后端不可用，会自动改用内存缓存（模型不落盘，刷新后需重新加载）；0.5B 级模型建议在桌面浏览器跑。';

lmRenderModels();
lmSyncEntry();""",
    """  '手机内置浏览器若提示存储后端不可用，会自动改用内存缓存（模型不落盘，刷新后需重新加载）；0.5B 级模型建议在桌面浏览器跑。';
}

lmRenderModels();
lmSyncEntry();
if(NATIVE) lmNativeRefresh();""")

# ---------- E2. 原生模式下按实际运行的模型选系统提示 ----------
rep("""  const m = LM_MODELS.find(x => x.id === LM.modelId);
  const msg = window.__dsPreMsg || addAssistant();
  window.__dsPreMsg = null;""",
    """  const m = LM.nativePort
    ? (LM_MODELS.find(x => x.file === LM.modelName) || LM_MODELS.find(x => x.file === LM.nativeSel))
    : LM_MODELS.find(x => x.id === LM.modelId);
  const msg = window.__dsPreMsg || addAssistant();
  window.__dsPreMsg = null;""")

# ---------- E3. 原生模式让「深度思考」开关真正生效（Qwen3 等支持 enable_thinking 的模板） ----------
rep("""          messages, max_tokens: LM.max, temperature: LM.temp, top_p: 0.9,
          stream: true, cache_prompt: true""",
    """          messages, max_tokens: LM.max, temperature: LM.temp, top_p: 0.9,
          stream: true, cache_prompt: true,
          ...((m && m.think) ? { chat_template_kwargs: { enable_thinking: !!state.think } } : {})""")


# ---------- E4. 非思考模型也真的「深度思考」：提示词推理 + 分块渲染 ----------
rep("""    .concat(LM.history.slice(-keep));""",
"""    .concat(LM.history.slice(-keep));
  const DS_PLAN = String(window.__DS_PLAN || '');
  window.__DS_PLAN = '';
  const PTHINK = !!(state.think && !(m && m.think) && !DS_PLAN);

  if(DS_PLAN && messages[0]){
    messages[0].content += ['', '', '【已生成的解题计划】', DS_PLAN, '', '要求：严格按计划作答，正文不要复述计划本身，也不要写“计划”二字。'].join(String.fromCharCode(10));
  } else if(PTHINK && messages[0]){
    messages[0].content += String.fromCharCode(10, 10) + '回答规则：先用「思考过程：」开头写一段简短推理（分析问题、列出考虑点、检查易错处），再用「最终回答：」开头写正式答案。不要输出这两个标签本身以外的任何说明。';
  }""")



io.open(_OUT, "w", encoding="utf-8").write(s)
print("patched ok, %d -> %d bytes" % (orig_len, len(s)))
