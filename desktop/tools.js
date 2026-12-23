const spaceTools = (() => {
  let account, panel, showing = false;
  function gallery() { showing = false; }

  function mount(main, uid, api) {
    if (account !== uid) {
      account = uid;
      panel = null;
      gallery();
    }
    if (showing) {
      panel ??= transcription(uid, api);
      if (main.firstElementChild !== panel) main.replaceChildren(panel);
      return;
    }
    main.innerHTML = `<div class="grid gap-4 sm:grid-cols-2 xl:grid-cols-3">
      <button class="text-left rounded-2xl border border-slate-200 bg-white p-6 shadow-sm hover:border-blue-400 hover:shadow-md transition">
        <svg class="text-blue-700 bg-blue-50 rounded-xl p-2 mb-5" width="44" height="44" viewBox="0 0 24 24" stroke="currentColor" stroke-linecap="round" stroke-width="2"><path d="M2 10v4m4-8v12m4-15v18m4-14v10m4-12v14m4-9v4"/></svg>
        <strong class="block text-base mb-2">Transcribir audio →</strong>
        <span class="text-sm text-slate-500">Convierte un archivo local o un vídeo de X en texto y subtítulos con WhisperX.</span>
      </button></div>`;
    main.querySelector('button').onclick = () => {
      showing = true;
      mount(main, uid, api);
    };
  }

  function transcription(uid, api) {
    const pane = document.createElement('section');
    pane.className = 'audio-tool mx-auto max-w-3xl space-y-4 text-sm';
    pane.innerHTML = `<style>
      .audio-tool article,.audio-tool details{background:white;border:1px solid #dce3ee;border-radius:16px;padding:20px}
      .audio-tool button,.audio-tool select,.audio-tool input[type=url]{border:1px solid #d5deed;border-radius:9px;background:white;padding:9px 14px;font-weight:500}
      .audio-tool button:hover,.audio-tool button[aria-pressed=true]{background:#edf4ff;color:#1847ac;border-color:#9cb8ef}
      .audio-tool button[data-start]{background:#2356ce;color:white;border-color:#2356ce}
      .audio-tool :disabled{opacity:.55;cursor:wait}
      .audio-tool [hidden]{display:none!important}
      .audio-tool [data-row]{display:flex;gap:8px;align-items:center;flex-wrap:wrap}
      .audio-tool [data-drop]{display:block;width:100%;border:2px dashed #c8d5ec;padding:32px 12px;background:#f8faff;overflow-wrap:anywhere}
      .audio-tool [data-drop]:hover,.audio-tool [data-drop].over{border-color:#2356ce;background:#edf4ff}
    </style>
    <button data-back>← Tools</button>
    <h2 class="text-2xl font-semibold">Transcribir audio</h2>
    <p class="text-slate-500">WhisperX procesa el audio en este equipo. Los resultados se guardan localmente.</p>
    <details><summary class="cursor-pointer font-semibold">Configuración de WhisperX</summary>
      <p class="my-3">Selecciona whisperx.exe o el python.exe del entorno donde instalaste WhisperX.</p>
      <input data-path readonly aria-label="Ruta de WhisperX" class="w-full p-2 bg-slate-50 mb-3" placeholder="Detección automática">
      <div data-row><button data-detect>Detectar automáticamente</button><button data-browse>Examinar</button><button data-reset>Restablecer</button></div>
    </details>
    <article class="space-y-4">
      <div data-row><button data-local aria-pressed="true">Archivo local</button><button data-x aria-pressed="false">Enlace de X</button></div>
      <input data-file hidden type="file" accept=".wav,.mp3,.mp4,.m4a,.ogg,.flac">
      <button data-drop><b>Selecciona o arrastra un archivo</b><span class="block text-xs mt-2 text-slate-500">MP3 · WAV · M4A · MP4 · FLAC · OGG</span></button>
      <div hidden data-link><input class="w-full" type="url" aria-label="Enlace de X" placeholder="https://x.com/usuario/status/…">
        <p class="text-xs text-slate-500 mt-2">Solo publicaciones que tengas permiso de descargar. Máximo 250 MB. Requiere yt-dlp y FFmpeg.</p></div>
      <div data-row class="justify-between"><label>Idioma <select><option value="auto">Automático</option><option value="es">Español</option><option value="en">Inglés</option></select></label>
      <button data-start>Iniciar transcripción</button></div>
    </article>
    <p role="status" class="whitespace-pre-wrap break-words"></p>
    <article data-result hidden class="space-y-4">
      <h3 class="font-semibold text-lg">Transcripción completada</h3>
      <p data-name class="break-all"></p>
      <div data-row><button data-copy>Copiar texto completo</button><button data-open>Abrir resultados</button></div>
      <div data-row data-exports></div>
      <h4 class="font-semibold">Vista previa</h4><div data-preview class="whitespace-pre-wrap break-words max-h-80 overflow-auto select-text"></div>
      <p data-limit hidden>Vista limitada a 25 000 caracteres. Copia o guarda el TXT para leer el texto completo.</p>
    </article>`;
    const get = selector => pane.querySelector(selector);
    const key = 'clusiv.whisperx.' + uid;
    const path = get('[data-path]'), drop = get('[data-drop]'), link = get('[data-link]');
    const result = get('[data-result]'), status = get('[role=status]');
    let file, busy = false;
    path.value = localStorage.getItem(key) || '';
    const call = (action, fields) => api('transcription', {action, ...fields}, uid);
    function message(text, error = false) {
      status.textContent = text;
      status.style.color = error ? '#b42318' : '#194bb1';
    }
    async function perform(fn) {
      if (busy) return;
      busy = true;
      const controls = pane.querySelectorAll('button:not([data-back]),select,input');
      controls.forEach(c => c.disabled = true);
      message('');
      try { await fn(); }
      catch (e) { message(e.message, true); }
      finally {
        busy = false;
        controls.forEach(c => c.disabled = false);
      }
    }
    get('[data-back]').onclick = () => {
      const main = pane.parentElement;
      gallery();
      mount(main, uid, api);
    };
    function configure(action) {
      return perform(async () => {
        const {exe} = await call(action);
        if (exe) {
          localStorage.setItem(key, exe);
          path.value = exe;
          message('WhisperX configurado.');
        } else if (action === 'detect') {
          get('details').open = true;
          message('No se encontró WhisperX. Selecciona el ejecutable con Examinar.', true);
        }
      });
    }
    get('[data-detect]').onclick = () => configure('detect');
    get('[data-browse]').onclick = () => configure('browse');
    get('[data-reset]').onclick = () => { localStorage.removeItem(key); path.value = ''; message('Se usará la detección automática.'); };
    if (!path.value) configure('detect');

    function mode(local) {
      link.hidden = local;
      drop.hidden = !local;
      get('[data-local]').setAttribute('aria-pressed', String(local));
      get('[data-x]').setAttribute('aria-pressed', String(!local));
      result.hidden = true;
      message('');
    }
    get('[data-local]').onclick = () => mode(true);
    get('[data-x]').onclick = () => mode(false);
    function choose(selected) {
      if (busy || !selected) return;
      if (!/\.(wav|mp3|mp4|m4a|ogg|flac)$/i.test(selected.name) || !selected.size)
        return message('Selecciona un archivo compatible con contenido.', true);
      file = selected;
      drop.querySelector('b').textContent = file.name;
      result.hidden = true;
      message('');
    }
    drop.onclick = () => get('[data-file]').click();
    get('[data-file]').onchange = e => choose(e.target.files[0]);
    drop.ondragover = e => { e.preventDefault(); drop.classList.add('over'); };
    drop.ondragleave = () => drop.classList.remove('over');
    drop.ondrop = e => { e.preventDefault(); drop.ondragleave(); choose(e.dataTransfer.files[0]); };
    get('input[type=url]').oninput = () => result.hidden = true;

    async function send(fields, audio) {
      const session = await fetch('/api/session', {cache:'no-store'});
      if (!session.ok) throw Error('Reinicia el servidor local de Clusiv Space.');
      const headers = {'X-Clusiv-Space-Token': (await session.json()).token,
        'Content-Type': audio ? 'application/octet-stream' : 'application/json'};
      const body = JSON.stringify({uid, ...fields});
      if (audio) headers['X-Audio-Options'] = encodeURIComponent(body);
      const response = await fetch('/api/transcription' + (audio ? '/upload' : ''),
        {method:'POST', headers, body: audio || body});
      if (!response.ok) throw Error((await response.json()).error);
      return response;
    }
    get('[data-start]').onclick = () => perform(async () => {
      const local = link.hidden, url = get('input[type=url]').value.trim();
      if (local && !file) throw Error('Selecciona un archivo.');
      if (!local && !url) throw Error('Pega un enlace de X.');
      result.hidden = true;
      message(local ? 'Transcribiendo con WhisperX…' : 'Descargando y convirtiendo a MP3…');
      const response = await send({action:'start', exe:path.value, language:get('select').value,
        ...(local ? {ext:file.name.split('.').pop().toLowerCase()} : {url})}, local ? file : null);
      let output;
      if (local) output = await response.json();
      else {
        message('Transcribiendo con WhisperX…');
        output = JSON.parse((await response.text()).trim().split('\n').pop());
      }
      if (output.error) throw Error(output.error);
      const {id, text, files} = output;
      const name = local ? file.name.replace(/\.[^.]+$/, '') : 'X-' + url.split(/[?#]/)[0].split('/').filter(Boolean).pop();
      get('[data-name]').textContent = local ? file.name : name;
      get('[data-copy]').onclick = () => perform(async () => {
        await navigator.clipboard.writeText(text);
        message('Texto copiado.');
      });
      get('[data-open]').onclick = () => perform(() => call('open', {id}));
      const exports = get('[data-exports]');
      exports.replaceChildren();
      for (const ext of files) {
        const button = document.createElement('button');
        button.textContent = 'Guardar ' + ext.toUpperCase();
        button.onclick = () => perform(async () => {
          const blob = await (await send({action:'download', id, ext})).blob();
          const a = document.createElement('a');
          a.href = URL.createObjectURL(blob);
          a.download = name + '.' + ext;
          a.click();
          setTimeout(() => URL.revokeObjectURL(a.href), 60000);
        });
        exports.append(button);
      }
      get('[data-preview]').textContent = text.slice(0, 25000) || 'El TXT está vacío.';
      get('[data-limit]').hidden = text.length <= 25000;
      message('');
      result.hidden = false;
    });
    return pane;
  }
  return {gallery, mount};
})();
